package com.wiinvent.gami.resilience;

import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Retries a whole unit of work (normally one transaction) on transient database failures: deadlock,
 * lock timeout, serialization failure, dropped connection. Each attempt must be a complete transaction,
 * never a statement inside one, because PostgreSQL aborts the transaction on the first error.
 * Policy (attempts, exponential backoff with jitter, retried exception types) is in application.yml.
 */
@Slf4j
@Component
public class DbRetry {

    private final Retry retry;

    public DbRetry(RetryRegistry registry) {
        this.retry = registry.retry("db");
        retry.getEventPublisher().onRetry(e -> log.warn("Retrying database operation, attempt {}: {}",
                e.getNumberOfRetryAttempts(), e.getLastThrowable().toString()));
    }

    public <T> T execute(Supplier<T> work) {
        return retry.executeSupplier(work);
    }

    public void run(Runnable work) {
        execute(() -> {
            work.run();
            return null;
        });
    }
}
