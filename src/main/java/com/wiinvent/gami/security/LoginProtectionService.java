package com.wiinvent.gami.security;

import com.wiinvent.gami.common.BusinessException;
import com.wiinvent.gami.common.ErrorCode;
import com.wiinvent.gami.config.SecurityProperties;
import com.wiinvent.gami.resilience.RedisGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;

/**
 * Temporary lock per username after repeated wrong passwords, shared across instances through Redis.
 * Request-rate limits per IP are handled separately by the "login" rate-limit policy.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginProtectionService {

    private final RedissonClient redisson;
    private final RedisGuard redisGuard;
    private final SecurityProperties props;

    public void checkNotLocked(String username) {
        long failures = redisGuard.call(() -> redisson.getAtomicLong(failureKey(username)).get(), e -> {
            log.warn("Login lockout check unavailable, allowing attempt: {}", e.getMessage());
            return 0L;
        });
        if (failures >= props.loginProtection().maxFailures()) {
            throw new BusinessException(ErrorCode.ACCOUNT_TEMPORARILY_LOCKED);
        }
    }

    public void recordFailure(String username) {
        redisGuard.run(() -> {
            RAtomicLong failures = redisson.getAtomicLong(failureKey(username));
            if (failures.incrementAndGet() == 1) {
                failures.expire(props.loginProtection().lockDuration());
            }
        }, e -> log.warn("Could not record login failure: {}", e.getMessage()));
    }

    public void reset(String username) {
        redisGuard.run(() -> redisson.getAtomicLong(failureKey(username)).delete(),
                e -> log.warn("Could not reset login failures: {}", e.getMessage()));
    }

    private static String failureKey(String username) {
        return "login:fail:" + username;
    }
}
