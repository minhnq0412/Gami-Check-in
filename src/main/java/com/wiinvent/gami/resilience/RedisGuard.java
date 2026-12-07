package com.wiinvent.gami.resilience;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.redisson.client.RedisException;
import org.springframework.stereotype.Component;

/**
 * Circuit breaker around Redis. While Redis is failing, calls go straight to the fallback instead of each one
 * waiting out connect/response timeouts and retries, which would otherwise pile up request threads.
 * Only Redis errors trip the breaker; business exceptions thrown inside the action pass through unchanged.
 */
@Slf4j
@Component
public class RedisGuard {

    private final CircuitBreaker breaker;

    public RedisGuard(CircuitBreakerRegistry registry) {
        this.breaker = registry.circuitBreaker("redis");
        breaker.getEventPublisher().onStateTransition(e ->
                log.warn("Redis circuit breaker {}", e.getStateTransition()));
    }

    public <T> T call(Supplier<T> action, Function<RuntimeException, T> fallback) {
        try {
            return breaker.executeSupplier(action);
        } catch (CallNotPermittedException | RedisException e) {
            return fallback.apply(e);
        }
    }

    public void run(Runnable action, java.util.function.Consumer<RuntimeException> fallback) {
        call(() -> {
            action.run();
            return null;
        }, e -> {
            fallback.accept(e);
            return null;
        });
    }

    public boolean isOpen() {
        return breaker.getState() == CircuitBreaker.State.OPEN;
    }
}
