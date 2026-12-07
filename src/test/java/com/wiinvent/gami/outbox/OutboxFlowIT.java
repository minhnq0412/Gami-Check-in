package com.wiinvent.gami.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.wiinvent.gami.checkin.CheckinService;
import com.wiinvent.gami.support.IntegrationTest;
import java.time.YearMonth;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class OutboxFlowIT extends IntegrationTest {

    @Autowired
    CheckinService checkinService;

    @Autowired
    OutboxRelay relay;

    @Autowired
    PointEventConsumer consumer;

    @Autowired
    LeaderboardService leaderboard;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    OutboxAdminController adminController;

    @Autowired
    org.redisson.api.RedissonClient redisson;

    @Test
    void checkinEventReachesLeaderboardExactlyOnceEvenIfRepublished() {
        long userId = newUser().getId();
        checkinService.checkIn(userId);

        long eventId = jdbc.sql("""
                        SELECT id FROM outbox_event
                        WHERE event_type = 'CHECKIN_COMPLETED' AND aggregate_id = :id
                        """)
                .param("id", String.valueOf(userId)).query(Long.class).single();

        relay.relay();
        assertThat(status(eventId)).isEqualTo("PUBLISHED");

        // Simulate a crash after XADD but before the status update: the relay publishes the same event again.
        jdbc.sql("UPDATE outbox_event SET status = 'PENDING' WHERE id = :id").param("id", eventId).update();
        relay.relay();

        for (int i = 0; i < 5; i++) {
            consumer.poll();
        }
        var entry = leaderboard.top(YearMonth.of(2026, 12), 100).stream()
                .filter(e -> e.userId() == userId).findFirst().orElseThrow();
        assertThat(entry.points()).isEqualTo(1);
    }

    @Test
    void consumerRecoversWhenRedisLosesTheStreamAndGroup() {
        redisson.getKeys().delete("stream:point-events");

        long userId = newUser().getId();
        checkinService.checkIn(userId);
        relay.relay();

        for (int i = 0; i < 5; i++) {
            consumer.poll();
        }
        var entry = leaderboard.top(YearMonth.of(2026, 12), 1000).stream()
                .filter(e -> e.userId() == userId).findFirst();
        assertThat(entry).isPresent();
        assertThat(entry.get().points()).isEqualTo(1);
    }

    @Test
    void failedEventsCanBeRequeuedByAdmin() {
        long userId = newUser().getId();
        checkinService.checkIn(userId);
        jdbc.sql("UPDATE outbox_event SET status = 'FAILED', attempts = 10 WHERE aggregate_id = :id")
                .param("id", String.valueOf(userId)).update();

        assertThat(adminController.retryFailed().get("requeued")).isPositive();
        relay.relay();
        long notPublished = jdbc.sql("""
                        SELECT count(*) FROM outbox_event WHERE aggregate_id = :id AND status <> 'PUBLISHED'
                        """)
                .param("id", String.valueOf(userId)).query(Long.class).single();
        assertThat(notPublished).isZero();
    }

    private String status(long eventId) {
        return jdbc.sql("SELECT status FROM outbox_event WHERE id = :id").param("id", eventId)
                .query(String.class).single();
    }
}
