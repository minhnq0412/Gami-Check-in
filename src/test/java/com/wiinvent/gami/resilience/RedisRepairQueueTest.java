package com.wiinvent.gami.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RedisRepairQueueTest {

    @Test
    void retriesWithBackoffUntilTheActionSucceeds() throws Exception {
        RedisRepairQueue queue = new RedisRepairQueue();
        AtomicInteger attempts = new AtomicInteger();
        queue.submit("delete cache:key", () -> {
            if (attempts.incrementAndGet() < 3) {
                throw new IllegalStateException("redis down");
            }
        });

        long deadline = System.currentTimeMillis() + 10_000;
        while (queue.pending() > 0 && System.currentTimeMillis() < deadline) {
            queue.drain();
            Thread.sleep(50);
        }
        assertThat(queue.pending()).isZero();
        assertThat(attempts).hasValue(3);
    }
}
