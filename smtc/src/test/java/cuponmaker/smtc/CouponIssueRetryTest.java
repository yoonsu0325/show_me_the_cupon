package cuponmaker.smtc;

import cuponmaker.smtc.domain.issue.message.CouponIssueMessage;
import cuponmaker.smtc.global.exception.BaseException;
import cuponmaker.smtc.global.response.BaseResponseStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AnonymousQueue;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.RepublishMessageRecoverer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static cuponmaker.smtc.global.rabbitmq.RabbitMqProperties.COUPON_ISSUE_DLQ_ROUTING_KEY;
import static cuponmaker.smtc.global.rabbitmq.RabbitMqProperties.COUPON_ISSUE_MAX_ATTEMPTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * RabbitMqConfig 의 재시도 / DLQ 전달 정책 검증.
 *
 * 실제 rabbitListenerContainerFactory 를 사용하되 테스트 전용 큐로 메시지를 주고받는다.
 * 같은 브로커에 다른 앱 인스턴스가 붙어 있어도 테스트 메시지를 가로채지 못한다.
 */
@SpringBootTest
@ActiveProfiles("test")
class CouponIssueRetryTest {

    // DLQ 로 전달된 메시지는 실제 DLQ consumer 도 받으므로 존재하지 않는 이벤트/유저 ID 를 사용한다.
    private static final long NOT_EXISTING_ID = -1L;

    private static final long DLQ_WAIT_MS = 2_000L;

    @Autowired
    private RabbitTemplate rabbitTemplate;

    @Autowired
    @Qualifier("retryTestQueue")
    private Queue retryTestQueue;

    @Autowired
    @Qualifier("retryTestDlq")
    private Queue retryTestDlq;

    @Autowired
    private FailingListener listener;

    @BeforeEach
    void setUp() {
        while (rabbitTemplate.receive(retryTestDlq.getName()) != null) {
            // 이전 테스트의 메시지 제거
        }
    }

    @Test
    void 계속_실패하면_최대_3회_재시도_후_DLQ로_전달된다() {
        listener.failWith(new IllegalStateException("db down"), Integer.MAX_VALUE);

        send();

        Message dead = rabbitTemplate.receive(retryTestDlq.getName(), 15_000L);

        assertThat(dead).isNotNull();
        assertThat(listener.attempts()).hasSize(COUPON_ISSUE_MAX_ATTEMPTS).hasSize(4);
        assertThat((String) dead.getMessageProperties().getHeader(RepublishMessageRecoverer.X_EXCEPTION_MESSAGE))
                .contains("db down");

        // 백오프: 1초 → 2초 → 4초
        assertThat(listener.intervalMs(1)).isBetween(900L, 1_900L);
        assertThat(listener.intervalMs(2)).isBetween(1_900L, 3_500L);
        assertThat(listener.intervalMs(3)).isBetween(3_900L, 6_000L);
    }

    @Test
    void 재시도_중_성공하면_DLQ로_전달되지_않는다() {
        listener.failWith(new IllegalStateException("db down"), 2);

        send();

        await().atMost(Duration.ofSeconds(10)).until(() -> listener.attempts().size() == 3);

        assertThat(rabbitTemplate.receive(retryTestDlq.getName(), DLQ_WAIT_MS)).isNull();
        assertThat(listener.attempts()).hasSize(3);
    }

    @Test
    void 비즈니스_예외는_재시도_없이_바로_DLQ로_전달된다() {
        listener.failWith(new BaseException(BaseResponseStatus.COUPON_EVENT_CLOSED), Integer.MAX_VALUE);

        send();

        Message dead = rabbitTemplate.receive(retryTestDlq.getName(), 5_000L);

        assertThat(dead).isNotNull();
        assertThat(listener.attempts()).hasSize(1);
        assertThat((String) dead.getMessageProperties().getHeader(RepublishMessageRecoverer.X_EXCEPTION_MESSAGE))
                .contains(BaseResponseStatus.COUPON_EVENT_CLOSED.getMessage());
    }

    private void send() {
        rabbitTemplate.convertAndSend(
                "",
                retryTestQueue.getName(),
                new CouponIssueMessage(NOT_EXISTING_ID, NOT_EXISTING_ID, LocalDateTime.now())
        );
    }

    static class FailingListener {

        private final List<Long> attempts = new CopyOnWriteArrayList<>();
        private volatile RuntimeException exception;
        private volatile int failures;

        void failWith(RuntimeException exception, int failures) {
            this.attempts.clear();
            this.exception = exception;
            this.failures = failures;
        }

        List<Long> attempts() {
            return attempts;
        }

        long intervalMs(int retry) {
            return (attempts.get(retry) - attempts.get(retry - 1)) / 1_000_000;
        }

        @RabbitListener(queues = "#{retryTestQueue.name}")
        public void consume(CouponIssueMessage message) {
            attempts.add(System.nanoTime());

            if (attempts.size() <= failures) {
                throw exception;
            }
        }
    }

    @TestConfiguration
    static class RetryTestConfig {

        @Bean
        Queue retryTestQueue() {
            return new AnonymousQueue();
        }

        /**
         * receive(timeout) 은 임시 consumer 를 붙였다 떼므로 auto-delete 큐면 첫 수신 후 삭제된다.
         * exclusive 만 지정해 연결이 끊길 때 정리되게 한다.
         */
        @Bean
        Queue retryTestDlq() {
            return new Queue("test.coupon.issue.dlq." + UUID.randomUUID(), false, true, false);
        }

        /** 실제 DLX 에 테스트용 큐를 함께 바인딩해 DLQ 로 가는 메시지의 사본을 받는다. */
        @Bean
        Binding retryTestDlqBinding(
                @Qualifier("retryTestDlq") Queue retryTestDlq,
                @Qualifier("couponIssueDlx") DirectExchange couponIssueDlx
        ) {
            return BindingBuilder.bind(retryTestDlq).to(couponIssueDlx).with(COUPON_ISSUE_DLQ_ROUTING_KEY);
        }

        @Bean
        FailingListener failingListener() {
            return new FailingListener();
        }
    }
}
