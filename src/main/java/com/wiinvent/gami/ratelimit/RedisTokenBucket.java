package com.wiinvent.gami.ratelimit;

import com.wiinvent.gami.resilience.RedisGuard;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RScript;
import org.redisson.api.RedissonClient;
import org.redisson.client.RedisException;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Component;

/**
 * Cluster-wide token bucket in one Lua script, so read-refill-consume is atomic across instances.
 * Time comes from the Redis server clock, so instances with skewed clocks still agree.
 * Falls back to {@link LocalTokenBucket} while the Redis circuit breaker is open.
 */
@Slf4j
@Component
public class RedisTokenBucket {

    static final String SCRIPT = """
            local capacity = tonumber(ARGV[1])
            local rate = tonumber(ARGV[2])
            local t = redis.call('TIME')
            local now = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
            local state = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
            local tokens = tonumber(state[1])
            local ts = tonumber(state[2])
            if tokens == nil then
              tokens = capacity
              ts = now
            end
            tokens = math.min(capacity, tokens + math.max(0, now - ts) * rate)
            local allowed = 0
            local retry_after = 0
            if tokens >= 1 then
              tokens = tokens - 1
              allowed = 1
            else
              retry_after = math.ceil((1 - tokens) / rate)
            end
            redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'ts', tostring(now))
            redis.call('PEXPIRE', KEYS[1], math.ceil(capacity / rate) + 1000)
            return {allowed, math.floor(tokens), retry_after}
            """;

    private final RedissonClient redisson;
    private final RedisGuard redisGuard;
    private final LocalTokenBucket local;
    private volatile String sha;

    public RedisTokenBucket(RedissonClient redisson, RedisGuard redisGuard, LocalTokenBucket local) {
        this.redisson = redisson;
        this.redisGuard = redisGuard;
        this.local = local;
    }

    public Decision tryConsume(String key, RateLimitProperties.Policy policy) {
        return redisGuard.call(() -> consumeInRedis(key, policy), e -> local.tryConsume(key, policy));
    }

    private Decision consumeInRedis(String key, RateLimitProperties.Policy policy) {
        List<Object> keys = List.of(key);
        String capacity = String.valueOf(policy.capacity());
        String rate = String.valueOf(policy.tokensPerMs());
        List<Long> result;
        try {
            result = script().evalSha(RScript.Mode.READ_WRITE, sha(), RScript.ReturnType.MULTI, keys, capacity, rate);
        } catch (RedisException e) {
            if (e.getMessage() == null || !e.getMessage().contains("NOSCRIPT")) {
                throw e;
            }
            // Script cache flushed (restart, failover): load again and retry once.
            sha = null;
            result = script().evalSha(RScript.Mode.READ_WRITE, sha(), RScript.ReturnType.MULTI, keys, capacity, rate);
        }
        return new Decision(result.get(0) == 1L, policy.capacity(), result.get(1), result.get(2));
    }

    private RScript script() {
        return redisson.getScript(StringCodec.INSTANCE);
    }

    private String sha() {
        String current = sha;
        if (current == null) {
            current = script().scriptLoad(SCRIPT);
            sha = current;
        }
        return current;
    }
}
