package com.wiinvent.gami.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wiinvent.gami.common.BusinessException;
import com.wiinvent.gami.common.ErrorCode;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.redisson.client.RedisException;

class RedisGuardTest {

    private final RedisGuard guard = new RedisGuard(CircuitBreakerRegistry.of(CircuitBreakerConfig.custom()
            .slidingWindowSize(4)
            .minimumNumberOfCalls(4)
            .failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofMinutes(1))
            .recordExceptions(RedisException.class)
            .build()));

    @Test
    void opensAfterFailuresAndStopsCallingRedis() {
        AtomicInteger redisCalls = new AtomicInteger();
        for (int i = 0; i < 4; i++) {
            String value = guard.call(() -> {
                redisCalls.incrementAndGet();
                throw new RedisException("connection refused");
            }, e -> "fallback");
            assertThat(value).isEqualTo("fallback");
        }
        assertThat(guard.isOpen()).isTrue();

        String value = guard.call(() -> {
            redisCalls.incrementAndGet();
            return "redis";
        }, e -> "fallback");
        assertThat(value).isEqualTo("fallback");
        assertThat(redisCalls).hasValue(4);
    }

    @Test
    void businessExceptionsPassThroughAndDoNotTrip() {
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> guard.call(() -> {
                throw new BusinessException(ErrorCode.ALREADY_CHECKED_IN);
            }, e -> "fallback")).isInstanceOf(BusinessException.class);
        }
        assertThat(guard.isOpen()).isFalse();
    }
}
