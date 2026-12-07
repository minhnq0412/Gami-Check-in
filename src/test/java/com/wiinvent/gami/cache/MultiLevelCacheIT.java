package com.wiinvent.gami.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.wiinvent.gami.support.IntegrationTest;
import com.wiinvent.gami.user.UserProfileService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MultiLevelCacheIT extends IntegrationTest {

    @Autowired
    MultiLevelCache cache;

    @Test
    void coldKeyUnderConcurrentLoadHitsSourceOnce() throws Exception {
        String key = UUID.randomUUID().toString();
        AtomicInteger loads = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 200; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    return cache.get(UserProfileService.CACHE, key, String.class, () -> {
                        loads.incrementAndGet();
                        sleep(200);
                        return "value";
                    });
                }));
            }
            start.countDown();
            for (Future<String> f : results) {
                assertThat(f.get()).isEqualTo("value");
            }
        }
        assertThat(loads).hasValue(1);
    }

    @Test
    void nullsAreCachedAndEvictionForcesReload() {
        String key = UUID.randomUUID().toString();
        AtomicInteger loads = new AtomicInteger();
        for (int i = 0; i < 5; i++) {
            assertThat(cache.get(UserProfileService.CACHE, key, String.class, () -> {
                loads.incrementAndGet();
                return null;
            })).isNull();
        }
        assertThat(loads).hasValue(1);

        cache.evict(UserProfileService.CACHE, key);
        cache.get(UserProfileService.CACHE, key, String.class, () -> {
            loads.incrementAndGet();
            return "now-exists";
        });
        assertThat(loads).hasValue(2);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
