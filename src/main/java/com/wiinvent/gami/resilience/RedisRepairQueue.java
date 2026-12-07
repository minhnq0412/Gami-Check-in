package com.wiinvent.gami.resilience;

import java.time.Duration;
import java.util.Iterator;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Redis writes that must eventually happen for correctness (deleting a stale cache entry, dropping a bitmap
 * that missed an update) are queued here when Redis rejects them, and retried with exponential backoff and
 * jitter until they succeed or grow too old to matter (the key's own TTL has passed by then).
 * The queue is in memory: an instance crash loses it, and the keys' TTLs bound the staleness in that case.
 */
@Slf4j
@Component
public class RedisRepairQueue {

    private static final int MAX_QUEUE = 100_000;
    private static final long BASE_BACKOFF_MS = 500;
    private static final long MAX_BACKOFF_MS = 30_000;
    private static final Duration MAX_AGE = Duration.ofHours(2);

    private final ConcurrentLinkedQueue<Task> tasks = new ConcurrentLinkedQueue<>();
    private final AtomicInteger size = new AtomicInteger();

    public void submit(String description, Runnable redisAction) {
        if (size.incrementAndGet() > MAX_QUEUE) {
            size.decrementAndGet();
            log.error("Redis repair queue full, dropping: {}", description);
            return;
        }
        long now = System.currentTimeMillis();
        tasks.add(new Task(description, redisAction, now, now + BASE_BACKOFF_MS));
    }

    public int pending() {
        return size.get();
    }

    @Scheduled(fixedDelay = 1000)
    public void drain() {
        long now = System.currentTimeMillis();
        Iterator<Task> it = tasks.iterator();
        while (it.hasNext()) {
            Task task = it.next();
            if (task.nextAttemptAt > now) {
                continue;
            }
            try {
                task.action.run();
                remove(it);
            } catch (Exception e) {
                task.attempts++;
                if (now - task.createdAt > MAX_AGE.toMillis()) {
                    log.error("Giving up Redis repair after {} attempts: {}", task.attempts, task.description);
                    remove(it);
                } else {
                    long backoff = Math.min(MAX_BACKOFF_MS, BASE_BACKOFF_MS << Math.min(task.attempts, 10));
                    task.nextAttemptAt = now + backoff / 2 + ThreadLocalRandom.current().nextLong(backoff / 2 + 1);
                }
            }
        }
    }

    private void remove(Iterator<Task> it) {
        it.remove();
        size.decrementAndGet();
    }

    private static final class Task {
        final String description;
        final Runnable action;
        final long createdAt;
        volatile long nextAttemptAt;
        volatile int attempts;

        Task(String description, Runnable action, long createdAt, long nextAttemptAt) {
            this.description = description;
            this.action = action;
            this.createdAt = createdAt;
            this.nextAttemptAt = nextAttemptAt;
        }
    }
}
