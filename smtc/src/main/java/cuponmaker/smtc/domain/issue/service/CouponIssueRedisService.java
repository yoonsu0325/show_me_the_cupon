package cuponmaker.smtc.domain.issue.service;

import cuponmaker.smtc.global.exception.BaseException;
import cuponmaker.smtc.global.response.BaseResponseStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

@Service
@Slf4j
@RequiredArgsConstructor
public class CouponIssueRedisService {

    private final StringRedisTemplate redisTemplate;
    private final RedisScript<Long> couponReserveScript;
    private final RedisScript<Long> couponCancelScript;
    private final RedisScript<Long> couponRollbackOnceScript;

    private static final long ROLLBACK_MARKER_TTL_SECONDS = 60 * 60 * 24;

    // coupon-reserve.lua 반환 코드
    private static final long RESERVE_SUCCESS = 1L;
    private static final long RESERVE_EVENT_NOT_FOUND = -1L;
    private static final long RESERVE_ALREADY_ISSUED = -2L;
    private static final long RESERVE_SOLD_OUT = -3L;

    // coupon-rollback-once.lua 반환 코드
    private static final long ROLLBACK_ALREADY_DONE = -1L;

    /**
     * 재고 확인 → 중복 확인 → 재고 차감 → 유저셋 추가를 Lua 스크립트로 원자적으로 처리한다.
     * 실패 시 Redis 상태를 전혀 변경하지 않으므로 별도의 보상 처리가 필요 없다.
     */
    public void reserve(Long eventId, Long userId) {
        Long result = redisTemplate.execute(
                couponReserveScript,
                List.of(getRemainingStockKey(eventId), getUserKey(eventId)),
                String.valueOf(userId)
        );

        if (result == null) {
            throw new IllegalStateException("쿠폰 선점 스크립트 결과가 없습니다. eventId=" + eventId);
        }

        if (result == RESERVE_SUCCESS) {
            return;
        }

        if (result == RESERVE_EVENT_NOT_FOUND) {
            throw new BaseException(BaseResponseStatus.COUPON_EVENT_NOT_FOUND);
        }

        if (result == RESERVE_ALREADY_ISSUED) {
            throw new BaseException(BaseResponseStatus.COUPON_ALREADY_ISSUED);
        }

        if (result == RESERVE_SOLD_OUT) {
            throw new BaseException(BaseResponseStatus.COUPON_SOLD_OUT);
        }

        throw new IllegalStateException("알 수 없는 쿠폰 선점 결과. eventId=" + eventId + ", result=" + result);
    }

    public void confirmIssue(Long eventId) {
        redisTemplate.opsForValue()
                .increment(getIssuedCountKey(eventId));
    }

    /**
     * 유저셋 제거 + 재고 복구를 Lua 스크립트로 원자적으로 처리한다.
     * 유저셋에 해당 유저가 있을 때만 재고를 복구하므로 중복 호출돼도 재고가 과복구되지 않는다(멱등).
     */
    public void cancelReservation(Long eventId, Long userId) {
        Long result = redisTemplate.execute(
                couponCancelScript,
                List.of(getRemainingStockKey(eventId), getUserKey(eventId)),
                String.valueOf(userId)
        );

        if (result == null || result == 0L) {
            log.warn("취소할 선점 내역 없음, 재고 복구 스킵. eventId={}, userId={}", eventId, userId);
        }
    }

    /**
     * 롤백 마커 설정(SET NX EX)과 선점 취소를 하나의 Lua 스크립트로 처리한다.
     */
    public void rollbackIfNotAlready(Long eventId, Long userId) {
        Long result = redisTemplate.execute(
                couponRollbackOnceScript,
                List.of(
                        getRemainingStockKey(eventId),
                        getUserKey(eventId),
                        getRollbackMarkerKey(eventId, userId)
                ),
                String.valueOf(userId),
                String.valueOf(ROLLBACK_MARKER_TTL_SECONDS)
        );

        if (result != null && result == ROLLBACK_ALREADY_DONE) {
            log.warn("이미 롤백 처리된 요청, 스킵. eventId={}, userId={}", eventId, userId);
        } else if (result == null || result == 0L) {
            log.warn("롤백할 선점 내역 없음, 재고 복구 스킵. eventId={}, userId={}", eventId, userId);
        }
    }

    public Long getRemainingStock(Long eventId) {
        String value = redisTemplate.opsForValue()
                .get(getRemainingStockKey(eventId));

        if (value == null) {
            return 0L;
        }

        return Long.parseLong(value);
    }

    public Long getIssuedCount(Long eventId) {
        String value = redisTemplate.opsForValue()
                .get(getIssuedCountKey(eventId));

        if (value == null) {
            return 0L;
        }

        return Long.parseLong(value);
    }

    public Long getReservedUserCount(Long eventId) {
        Long size = redisTemplate.opsForSet()
                .size(getUserKey(eventId));

        if (size == null) {
            return 0L;
        }

        return size;
    }

    public void initializeStock(Long eventId, int totalQuantity, LocalDateTime endAt) {
        String key = getRemainingStockKey(eventId);

        redisTemplate.opsForValue()
                .set(key, String.valueOf(totalQuantity));

        Duration ttl = Duration.between(
                LocalDateTime.now(),
                endAt.plusDays(1)
        );

        if (!ttl.isNegative() && !ttl.isZero()) {
            redisTemplate.expire(key, ttl);
        }
    }

    public void clear(Long eventId) {
        redisTemplate.delete(getIssueInfoKey(eventId));
        redisTemplate.delete(getRemainingStockKey(eventId));
        redisTemplate.delete(getUserKey(eventId));
        redisTemplate.delete(getIssuedCountKey(eventId));
    }

    private String getIssueInfoKey(Long eventId) {
        return "coupon:" + eventId + ":issue-info";
    }

    private String getUserKey(Long eventId) {
        return "coupon:" + eventId + ":users";
    }

    private String getIssuedCountKey(Long eventId) {
        return "coupon:" + eventId + ":issued-count";
    }

    private String getRemainingStockKey(Long eventId) {
        return "coupon:" + eventId + ":remaining-stock";
    }

    private String getReservedCountKey(Long eventId) {
        return "coupon:" + eventId + ":reserved-count";
    }

    private String getRollbackMarkerKey(Long eventId, Long userId) {
        return "coupon:" + eventId + ":rollback:" + userId;
    }
}
