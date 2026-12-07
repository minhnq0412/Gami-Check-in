package com.wiinvent.gami.outbox;

import com.wiinvent.gami.config.OutboxProperties;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.BatchOptions;
import org.redisson.api.RBatch;
import org.redisson.api.RStreamAsync;
import org.redisson.api.RedissonClient;
import org.redisson.api.stream.StreamAddArgs;
import org.redisson.client.codec.StringCodec;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes committed outbox rows to a Redis Stream. Delivery is at-least-once: a crash between XADD and
 * the status update republishes the row, so consumers deduplicate by event id.
 */
@Slf4j
@Component
public class OutboxRelay {

    private final OutboxRepository repository;
    private final OutboxProperties props;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final RedissonClient redisson;

    public OutboxRelay(OutboxRepository repository, OutboxProperties props, TransactionTemplate tx, Clock clock,
                       RedissonClient redisson) {
        this.repository = repository;
        this.props = props;
        this.tx = tx;
        this.clock = clock;
        this.redisson = redisson;
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval}")
    public void relay() {
        int published;
        do {
            published = relayBatch();
        } while (published == props.batchSize());
    }

    int relayBatch() {
        Integer count = tx.execute(status -> {
            Instant now = clock.instant();
            List<OutboxEvent> batch = repository.lockNextBatch(now, props.batchSize());
            if (batch.isEmpty()) {
                return 0;
            }
            try {
                publishPipelined(batch);
                repository.markPublished(batch.stream().map(OutboxEvent::getId).toList(), now);
            } catch (Exception e) {
                // Part of the pipeline may have reached the stream; the whole batch is retried and consumers
                // drop the duplicates by event id.
                batch.forEach(event -> recordFailure(event, now, e));
            }
            return batch.size();
        });
        return count == null ? 0 : count;
    }

    /** All XADDs of a batch in one pipelined round trip instead of one round trip per event. */
    private void publishPipelined(List<OutboxEvent> batch) {
        RBatch pipeline = redisson.createBatch(BatchOptions.defaults());
        RStreamAsync<String, String> stream = pipeline.getStream(props.stream(), StringCodec.INSTANCE);
        for (OutboxEvent event : batch) {
            stream.addAsync(StreamAddArgs.entries(Map.of(
                    "eventId", String.valueOf(event.getId()),
                    "eventType", event.getEventType(),
                    "aggregateType", event.getAggregateType(),
                    "aggregateId", event.getAggregateId(),
                    "payload", event.getPayload(),
                    "occurredAt", event.getCreatedAt().toString())));
        }
        pipeline.execute();
    }

    private void recordFailure(OutboxEvent event, Instant now, Exception e) {
        int attempts = event.getAttempts() + 1;
        event.setAttempts(attempts);
        event.setLastError(truncate(e.getMessage()));
        if (attempts >= props.maxAttempts()) {
            event.setStatus(OutboxStatus.FAILED);
            log.error("Outbox event {} moved to FAILED after {} attempts", event.getId(), attempts, e);
        } else {
            event.setNextAttemptAt(now.plus(backoff(attempts)));
            log.warn("Outbox event {} publish failed (attempt {}): {}", event.getId(), attempts, e.getMessage());
        }
    }

    /** Exponential backoff with "equal jitter": half fixed, half random, so failed rows do not retry in lockstep. */
    private Duration backoff(int attempts) {
        long exp = props.baseBackoff().toMillis() * (1L << Math.min(attempts - 1, 10));
        long capped = Math.min(exp, Duration.ofMinutes(30).toMillis());
        return Duration.ofMillis(capped / 2 + ThreadLocalRandom.current().nextLong(capped / 2 + 1));
    }

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Ho_Chi_Minh")
    public void purgePublished() {
        Integer deleted = tx.execute(s -> repository.deletePublishedBefore(clock.instant().minus(props.retention())));
        log.info("Purged {} published outbox events", deleted);
    }

    private static String truncate(String message) {
        if (message == null) {
            return null;
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }
}
