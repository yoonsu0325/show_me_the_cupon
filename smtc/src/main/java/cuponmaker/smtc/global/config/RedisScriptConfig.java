package cuponmaker.smtc.global.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * 쿠폰 선점/취소용 Lua 스크립트.
 * RedisTemplate 이 EVALSHA 로 실행하고, 캐시에 없으면 EVAL 로 자동 폴백한다.
 */
@Configuration
public class RedisScriptConfig {

    @Bean
    public RedisScript<Long> couponReserveScript() {
        return RedisScript.of(new ClassPathResource("scripts/coupon-reserve.lua"), Long.class);
    }

    @Bean
    public RedisScript<Long> couponCancelScript() {
        return RedisScript.of(new ClassPathResource("scripts/coupon-cancel.lua"), Long.class);
    }

    @Bean
    public RedisScript<Long> couponRollbackOnceScript() {
        return RedisScript.of(new ClassPathResource("scripts/coupon-rollback-once.lua"), Long.class);
    }
}
