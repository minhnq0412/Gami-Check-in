package com.wiinvent.gami.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.wiinvent.gami.support.IntegrationTest;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.redisson.api.stream.StreamAddArgs;
import org.redisson.client.codec.StringCodec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
        "app.outbox.consumer-reclaim-idle=100ms",
        "app.outbox.consumer-max-deliveries=2"
})
class DeadLetterIT extends IntegrationTest {

    @Autowired
    PointEventConsumer consumer;

    @Autowired
    RedissonClient redisson;

    @Test
    void poisonMessageIsRetriedThenMovedToDeadLetterStream() throws Exception {
        String eventId = "poison-" + UUID.randomUUID();
        redisson.<String, String>getStream("stream:point-events", StringCodec.INSTANCE)
                .add(StreamAddArgs.entries(Map.of(
                        "eventId", eventId,
                        "eventType", "CHECKIN_COMPLETED",
                        "payload", "{not json")));
        var dlq = redisson.<String, String>getStream("stream:point-events:dlq", StringCodec.INSTANCE);

        long deadline = System.currentTimeMillis() + 15_000;
        boolean found = false;
        while (!found && System.currentTimeMillis() < deadline) {
            consumer.poll();
            Thread.sleep(150);
            consumer.reclaim();
            found = dlq.range(org.redisson.api.StreamMessageId.MIN, org.redisson.api.StreamMessageId.MAX)
                    .values().stream().anyMatch(m -> eventId.equals(m.get("eventId")));
        }
        assertThat(found).isTrue();

        assertThat(consumer.deadLetterSize()).isPositive();
    }
}
