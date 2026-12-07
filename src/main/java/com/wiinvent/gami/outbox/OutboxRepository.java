package com.wiinvent.gami.outbox;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxRepository extends JpaRepository<OutboxEvent, Long> {

    /**
     * SKIP LOCKED lets several instances relay in parallel: each claims a disjoint batch of rows
     * instead of blocking on, or double-publishing, rows another instance already holds.
     */
    @Query(value = """
            SELECT * FROM outbox_event
            WHERE status = 'PENDING' AND next_attempt_at <= :now
            ORDER BY next_attempt_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> lockNextBatch(@Param("now") Instant now, @Param("limit") int limit);

    /** One statement for the whole batch instead of one dirty-checked UPDATE per row. */
    @Modifying
    @Query(value = """
            UPDATE outbox_event SET status = 'PUBLISHED', published_at = :now, last_error = NULL
            WHERE id IN (:ids)
            """, nativeQuery = true)
    int markPublished(@Param("ids") List<Long> ids, @Param("now") Instant now);

    /** Puts events that exhausted their attempts back in the queue, e.g. after fixing the cause. */
    @Modifying
    @Query(value = """
            UPDATE outbox_event SET status = 'PENDING', attempts = 0, next_attempt_at = :now, last_error = NULL
            WHERE status = 'FAILED'
            """, nativeQuery = true)
    int requeueFailed(@Param("now") Instant now);

    @Query(value = "SELECT status, count(*) FROM outbox_event GROUP BY status", nativeQuery = true)
    List<Object[]> countByStatus();

    @Modifying
    @Query("delete from OutboxEvent e where e.status = com.wiinvent.gami.outbox.OutboxStatus.PUBLISHED "
            + "and e.publishedAt < :before")
    int deletePublishedBefore(@Param("before") Instant before);
}
