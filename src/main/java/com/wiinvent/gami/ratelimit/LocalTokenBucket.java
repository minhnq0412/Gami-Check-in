package com.wiinvent.gami.ratelimit;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.stereotype.Component;

/**
 * Per-instance token bucket used only while Redis is unavailable. Limits then apply per instance rather than
 * cluster-wide, which is looser but keeps abusive clients in check instead of failing fully open.
 */
@Component
public class LocalTokenBucket {

    private final Cache<String, Bucket> buckets = Caffeine.newBuilder()
            .maximumSize(200_000)
            .expireAfterAccess(Duration.ofMinutes(15))
            .build();

    public Decision tryConsume(String key, RateLimitProperties.Policy policy) {
        Bucket bucket = buckets.get(key, k -> new Bucket(policy.capacity()));
        return bucket.tryConsume(policy, System.currentTimeMillis());
    }

    private static final class Bucket {
        // ReentrantLock rather than synchronized: does not pin virtual threads.
        private final ReentrantLock lock = new ReentrantLock();
        private double tokens;
        private long updatedAt;

        Bucket(long capacity) {
            this.tokens = capacity;
            this.updatedAt = System.currentTimeMillis();
        }

        Decision tryConsume(RateLimitProperties.Policy policy, long now) {
            lock.lock();
            try {
                double rate = policy.tokensPerMs();
                tokens = Math.min(policy.capacity(), tokens + Math.max(0, now - updatedAt) * rate);
                updatedAt = now;
                if (tokens >= 1) {
                    tokens -= 1;
                    return new Decision(true, policy.capacity(), (long) tokens, 0);
                }
                return new Decision(false, policy.capacity(), 0, (long) Math.ceil((1 - tokens) / rate));
            } finally {
                lock.unlock();
            }
        }
    }
}
