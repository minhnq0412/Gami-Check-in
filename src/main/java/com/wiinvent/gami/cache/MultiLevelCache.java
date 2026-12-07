package com.wiinvent.gami.cache;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.wiinvent.gami.config.CacheProperties;
import com.wiinvent.gami.resilience.RedisGuard;
import com.wiinvent.gami.resilience.RedisRepairQueue;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBucket;
import org.redisson.api.RLock;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Component;

/**
 * Two-level read-through cache: L1 Caffeine per instance, L2 Redis shared by all instances.
 *
 * <p>Stampede protection, from the cheapest layer outward:
 * <ol>
 *   <li>L1 single-flight: Caffeine {@link AsyncCache} hands every concurrent caller of a key the same future.</li>
 *   <li>L2 distributed single-flight: on an L2 miss only the holder of a per-key Redisson lock hits the
 *       database; the others wait and re-read L2 (double-checked).</li>
 *   <li>Probabilistic early recomputation (XFetch): hot keys are refreshed in the background shortly before
 *       they expire, so they never expire under load.</li>
 *   <li>TTL jitter, so keys written together do not expire together.</li>
 *   <li>Null caching with a short TTL against penetration by non-existent keys.</li>
 * </ol>
 * Invalidation deletes L2, drops local L1 and broadcasts on a Redis topic so other instances drop their L1.
 * Redis calls go through a circuit breaker: while it is open the cache reads the source directly, and
 * deletes that could not reach Redis are retried in the background so L2 cannot stay stale after recovery.
 */
@Slf4j
@Component
public class MultiLevelCache {

    private static final Object NULL = new Object();

    private final RedissonClient redisson;
    private final ObjectMapper mapper;
    private final CacheProperties props;
    private final String instanceId = UUID.randomUUID().toString();
    private final Map<String, AsyncCache<String, Object>> l1Caches = new ConcurrentHashMap<>();
    private final ExecutorService loaderExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("cache-double-delete").factory());
    private final RedisGuard redisGuard;
    private final RedisRepairQueue repairQueue;
    private RTopic topic;

    public MultiLevelCache(RedissonClient redisson, ObjectMapper mapper, CacheProperties props,
                           RedisGuard redisGuard, RedisRepairQueue repairQueue) {
        this.redisson = redisson;
        this.mapper = mapper;
        this.props = props;
        this.redisGuard = redisGuard;
        this.repairQueue = repairQueue;
    }

    @PostConstruct
    void subscribe() {
        topic = redisson.getTopic(props.invalidationTopic(), StringCodec.INSTANCE);
        topic.addListener(String.class, (channel, raw) -> {
            try {
                InvalidationMessage msg = mapper.readValue(raw, InvalidationMessage.class);
                if (!instanceId.equals(msg.origin())) {
                    invalidateLocal(msg.cacheName(), msg.key());
                }
            } catch (Exception e) {
                log.warn("Ignoring malformed cache invalidation message: {}", e.getMessage());
            }
        });
    }

    @PreDestroy
    void shutdown() {
        loaderExecutor.shutdown();
        scheduler.shutdown();
    }

    public <T> T get(String cacheName, String key, Class<T> type, Supplier<T> loader) {
        return get(cacheName, key, mapper.constructType(type), loader);
    }

    @SuppressWarnings("unchecked")
    public <T> T get(String cacheName, String key, JavaType type, Supplier<T> loader) {
        CompletableFuture<Object> future = l1(cacheName).get(key, (k, executor) ->
                CompletableFuture.supplyAsync(() -> readThroughL2(cacheName, k, type, loader), loaderExecutor));
        try {
            Object value = future.join();
            return value == NULL ? null : (T) value;
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException re) {
                throw re;
            }
            throw e;
        }
    }

    public void evict(String cacheName, String key) {
        String l2Key = l2Key(cacheName, key);
        deleteL2(l2Key);
        invalidateLocal(cacheName, key);
        publish(new InvalidationMessage(cacheName, key, instanceId));
        // A reader that loaded the old row before our commit may write it back after the first delete.
        scheduler.schedule(() -> {
            deleteL2(l2Key);
            invalidateLocal(cacheName, key);
            publish(new InvalidationMessage(cacheName, key, instanceId));
        }, props.delayedDoubleDelete().toMillis(), TimeUnit.MILLISECONDS);
    }

    private Object readThroughL2(String cacheName, String key, JavaType type, Supplier<?> loader) {
        CacheProperties.Spec spec = props.spec(cacheName);
        String l2Key = l2Key(cacheName, key);
        RBucket<String> bucket = redisson.getBucket(l2Key, StringCodec.INSTANCE);
        return redisGuard.call(() -> {
            Envelope hit = parse(bucket.get());
            if (hit != null) {
                if (hit.shouldRefreshEarly(System.currentTimeMillis(), props.xfetchBeta())) {
                    loaderExecutor.execute(() -> refreshEarly(l2Key, bucket, loader, spec));
                }
                return decode(hit, type);
            }
            return loadWithDistributedLock(l2Key, bucket, type, loader, spec);
        }, e -> {
            // L1 single-flight still protects the database from this instance's concurrent callers.
            log.warn("L2 cache unavailable for {}, reading source: {}", l2Key, e.getMessage());
            return wrap(loader.get());
        });
    }

    private Object loadWithDistributedLock(String l2Key, RBucket<String> bucket, JavaType type,
                                           Supplier<?> loader, CacheProperties.Spec spec) {
        RLock lock = redisson.getLock("lock:" + l2Key);
        boolean locked = false;
        try {
            locked = lock.tryLock(props.lockWait().toMillis(), props.lockLease().toMillis(), TimeUnit.MILLISECONDS);
            Envelope hit = parse(bucket.get());
            if (hit != null) {
                return decode(hit, type);
            }
            if (!locked) {
                log.debug("Cache lock wait timed out for {}, loading without lock", l2Key);
            }
            return store(bucket, loader, spec);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return wrap(loader.get());
        } finally {
            if (locked && lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    private void refreshEarly(String l2Key, RBucket<String> bucket, Supplier<?> loader, CacheProperties.Spec spec) {
        RLock lock = redisson.getLock("lock:" + l2Key);
        try {
            if (lock.tryLock(0, props.lockLease().toMillis(), TimeUnit.MILLISECONDS)) {
                try {
                    store(bucket, loader, spec);
                } finally {
                    lock.unlock();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Early refresh failed for {}: {}", l2Key, e.getMessage());
        }
    }

    private Object store(RBucket<String> bucket, Supplier<?> loader, CacheProperties.Spec spec) {
        long start = System.currentTimeMillis();
        Object value = loader.get();
        long now = System.currentTimeMillis();
        long ttlMs = value == null ? spec.nullTtl().toMillis() : jitter(spec.l2Ttl().toMillis());
        Envelope envelope = new Envelope(value == null ? null : mapper.valueToTree(value),
                value == null, Math.max(1, now - start), now + ttlMs);
        try {
            bucket.set(mapper.writeValueAsString(envelope), java.time.Duration.ofMillis(ttlMs));
        } catch (Exception e) {
            log.warn("Could not write L2 cache entry: {}", e.getMessage());
        }
        return wrap(value);
    }

    private static long jitter(long ttlMs) {
        return ttlMs + ThreadLocalRandom.current().nextLong(Math.max(1, ttlMs / 10));
    }

    private Envelope parse(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return mapper.readValue(raw, Envelope.class);
        } catch (Exception e) {
            log.warn("Discarding unreadable cache entry: {}", e.getMessage());
            return null;
        }
    }

    private Object decode(Envelope envelope, JavaType type) {
        if (envelope.nil()) {
            return NULL;
        }
        return mapper.convertValue(envelope.value(), type);
    }

    private static Object wrap(Object value) {
        return value == null ? NULL : value;
    }

    private AsyncCache<String, Object> l1(String cacheName) {
        return l1Caches.computeIfAbsent(cacheName, name -> {
            CacheProperties.Spec spec = props.spec(name);
            return Caffeine.newBuilder()
                    .maximumSize(spec.l1MaxSize())
                    .expireAfterWrite(spec.l1Ttl())
                    .recordStats()
                    .buildAsync();
        });
    }

    private void invalidateLocal(String cacheName, String key) {
        AsyncCache<String, Object> cache = l1Caches.get(cacheName);
        if (cache == null) {
            return;
        }
        if (key == null) {
            cache.synchronous().invalidateAll();
        } else {
            cache.synchronous().invalidate(key);
        }
    }

    private void deleteL2(String l2Key) {
        Runnable delete = () -> redisson.getBucket(l2Key, StringCodec.INSTANCE).delete();
        redisGuard.run(delete, e -> {
            // A missed delete would serve stale data from L2 for up to its TTL once Redis is back.
            log.warn("Could not delete L2 cache key {}, queued for retry: {}", l2Key, e.getMessage());
            repairQueue.submit("delete " + l2Key, delete);
        });
    }

    private void publish(InvalidationMessage message) {
        try {
            String payload = mapper.writeValueAsString(message);
            redisGuard.run(() -> topic.publish(payload),
                    // Other instances then drop the entry when their short L1 TTL ends.
                    e -> log.warn("Could not publish cache invalidation: {}", e.getMessage()));
        } catch (Exception e) {
            log.warn("Could not serialize cache invalidation: {}", e.getMessage());
        }
    }

    private static String l2Key(String cacheName, String key) {
        return "cache:" + cacheName + ":" + key;
    }

    record Envelope(JsonNode value, boolean nil, long delta, long expireAt) {

        // XFetch (Vattani et al.): recompute early with probability growing as expiry approaches,
        // scaled by how long the value took to compute.
        boolean shouldRefreshEarly(long nowMs, double beta) {
            double r = ThreadLocalRandom.current().nextDouble();
            return nowMs - delta * beta * Math.log(r) >= expireAt;
        }
    }

    public record InvalidationMessage(String cacheName, String key, String origin) {
    }
}
