package com.wiinvent.gami.outbox;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wiinvent.gami.config.OutboxProperties;
import jakarta.annotation.PostConstruct;
import java.net.InetAddress;
import java.time.Duration;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.PendingEntry;
import org.redisson.api.RStream;
import org.redisson.api.RedissonClient;
import org.redisson.api.StreamMessageId;
import org.redisson.api.stream.StreamAddArgs;
import org.redisson.api.stream.StreamCreateGroupArgs;
import org.redisson.api.stream.StreamReadGroupArgs;
import org.redisson.client.codec.StringCodec;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Example downstream consumer of the outbox stream, in a consumer group so each event goes to one instance.
 *
 * <p>Failure handling:
 * <ul>
 *   <li>A message that fails is not acknowledged and stays in the group's pending list.</li>
 *   <li>{@link #reclaim()} takes over pending messages idle longer than consumer-reclaim-idle, whichever
 *       consumer owned them (XAUTOCLAIM), so messages of a crashed instance are not stranded.</li>
 *   <li>After consumer-max-deliveries attempts a message is copied to the dead-letter stream and acknowledged,
 *       so one poison message cannot block the group or be retried forever.</li>
 *   <li>Processing is idempotent per event id, because both the relay and reclaiming can deliver twice.</li>
 * </ul>
 */
@Slf4j
@Component
public class PointEventConsumer {

    private static final Duration DEDUP_TTL = Duration.ofDays(2);

    private final RedissonClient redisson;
    private final ObjectMapper mapper;
    private final LeaderboardService leaderboard;
    private final OutboxProperties props;
    private final RStream<String, String> stream;
    private final RStream<String, String> deadLetters;
    private final String consumerName;

    public PointEventConsumer(RedissonClient redisson, ObjectMapper mapper, LeaderboardService leaderboard,
                              OutboxProperties props) {
        this.redisson = redisson;
        this.mapper = mapper;
        this.leaderboard = leaderboard;
        this.props = props;
        this.stream = redisson.getStream(props.stream(), StringCodec.INSTANCE);
        this.deadLetters = redisson.getStream(props.deadLetterStream(), StringCodec.INSTANCE);
        this.consumerName = resolveConsumerName();
    }

    @PostConstruct
    void createGroup() {
        createGroup(StreamMessageId.NEWEST);
    }

    private void createGroup(StreamMessageId from) {
        try {
            stream.createGroup(StreamCreateGroupArgs.name(props.consumerGroup()).id(from).makeStream());
        } catch (Exception e) {
            log.debug("Consumer group already exists: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelay = 500)
    public void poll() {
        try {
            Map<StreamMessageId, Map<String, String>> messages = stream.readGroup(props.consumerGroup(),
                    consumerName, StreamReadGroupArgs.neverDelivered().count(100));
            messages.forEach(this::process);
        } catch (Exception e) {
            recreateGroupIfLost(e);
            log.warn("Point event consumer poll failed: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelayString = "${app.outbox.consumer-reclaim-idle}")
    public void reclaim() {
        try {
            var claimed = stream.autoClaim(props.consumerGroup(), consumerName,
                    props.consumerReclaimIdle().toMillis(), TimeUnit.MILLISECONDS, new StreamMessageId(0), 100);
            for (var entry : claimed.getMessages().entrySet()) {
                if (deliveries(entry.getKey()) > props.consumerMaxDeliveries()) {
                    deadLetter(entry.getKey(), entry.getValue());
                } else {
                    process(entry.getKey(), entry.getValue());
                }
            }
        } catch (Exception e) {
            recreateGroupIfLost(e);
            log.warn("Point event reclaim failed: {}", e.getMessage());
        }
    }

    /**
     * The group exists only in Redis. If Redis loses it (flush, restart without persistence), recreate it here
     * instead of failing with NOGROUP until the application restarts. It starts from the beginning of the stream:
     * the stream was lost with the group, so it holds only events the relay published since, and none of those
     * may be skipped because the outbox already marks them PUBLISHED.
     */
    private void recreateGroupIfLost(Exception e) {
        if (e.getMessage() != null && e.getMessage().contains("NOGROUP")) {
            log.warn("Consumer group {} missing in Redis, recreating from the start of the stream",
                    props.consumerGroup());
            createGroup(StreamMessageId.ALL);
        }
    }

    public long deadLetterSize() {
        try {
            return deadLetters.size();
        } catch (Exception e) {
            return -1;
        }
    }

    private void process(StreamMessageId id, Map<String, String> message) {
        try {
            handle(message);
            stream.ack(props.consumerGroup(), id);
        } catch (Exception e) {
            log.warn("Event {} (stream id {}) failed, will be retried: {}", message.get("eventId"), id, e.toString());
        }
    }

    private long deliveries(StreamMessageId id) {
        List<PendingEntry> pending = stream.listPending(props.consumerGroup(), id, id, 1);
        return pending.isEmpty() ? 0 : pending.getFirst().getLastTimeDelivered();
    }

    private void deadLetter(StreamMessageId id, Map<String, String> message) {
        Map<String, String> entry = new HashMap<>(message);
        entry.put("sourceStreamId", id.toString());
        entry.put("consumerGroup", props.consumerGroup());
        deadLetters.add(StreamAddArgs.entries(entry));
        stream.ack(props.consumerGroup(), id);
        log.error("Event {} moved to dead-letter stream {} after {} deliveries",
                message.get("eventId"), props.deadLetterStream(), props.consumerMaxDeliveries());
    }

    private void handle(Map<String, String> message) throws Exception {
        String eventId = message.get("eventId");
        var marker = redisson.<String>getBucket("event:processed:" + props.consumerGroup() + ":" + eventId,
                StringCodec.INSTANCE);
        if (!marker.setIfAbsent("1", DEDUP_TTL)) {
            return;
        }
        try {
            if ("CHECKIN_COMPLETED".equals(message.get("eventType"))) {
                JsonNode payload = mapper.readTree(message.get("payload"));
                leaderboard.addPoints(YearMonth.parse(payload.get("month").asText()),
                        payload.get("userId").asLong(), payload.get("points").asLong());
            }
        } catch (Exception e) {
            marker.delete();
            throw e;
        }
    }

    private static String resolveConsumerName() {
        try {
            return InetAddress.getLocalHost().getHostName() + "-" + ProcessHandle.current().pid();
        } catch (Exception e) {
            return "consumer-" + UUID.randomUUID();
        }
    }
}
