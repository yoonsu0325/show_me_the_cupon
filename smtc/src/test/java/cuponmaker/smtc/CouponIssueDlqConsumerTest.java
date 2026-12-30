package cuponmaker.smtc;

import cuponmaker.smtc.domain.issue.message.CouponIssueDlqConsumer;
import cuponmaker.smtc.domain.issue.message.CouponIssueMessage;
import cuponmaker.smtc.domain.issue.repository.CouponIssueRepository;
import cuponmaker.smtc.domain.issue.service.CouponIssueRedisService;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CouponIssueDlqConsumerTest {

    private final CouponIssueRedisService redisService = mock(CouponIssueRedisService.class);
    private final CouponIssueRepository issueRepository = mock(CouponIssueRepository.class);
    private final CouponIssueDlqConsumer consumer = new CouponIssueDlqConsumer(redisService, issueRepository);

    private final CouponIssueMessage message = new CouponIssueMessage(1L, 2L, LocalDateTime.now());

    @Test
    void 발급_내역이_없으면_선점을_취소한다() {
        when(issueRepository.existsByCouponEventIdAndUserId(1L, 2L)).thenReturn(false);

        consumer.consumeDlq(message, "db down", "coupon.issue");

        verify(redisService).cancelReservation(1L, 2L);
    }

    @Test
    void 이미_발급됐으면_선점을_취소하지_않는다() {
        when(issueRepository.existsByCouponEventIdAndUserId(1L, 2L)).thenReturn(true);

        consumer.consumeDlq(message, "db down", "coupon.issue");

        verifyNoInteractions(redisService);
    }
}
