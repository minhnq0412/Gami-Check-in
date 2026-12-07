package com.wiinvent.gami.checkin;

import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.BitSet;
import java.util.List;
import com.wiinvent.gami.resilience.DbRetry;
import com.wiinvent.gami.resilience.RedisGuard;
import com.wiinvent.gami.resilience.RedisRepairQueue;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RBitSet;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * One Redis bitmap per user per month: bit N set means checked in on day N of the month (4 bytes per user-month).
 * Bit 0 is a marker meaning "built", so a month with no check-ins is still distinguishable from a missing key
 * and does not trigger a database rebuild on every read. The database stays the source of truth: a missing or
 * evicted key is rebuilt from checkin_record. While the Redis circuit breaker is open, reads go to the database.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CheckinCalendarStore {

    private static final int BUILT_MARKER = 0;
    private static final Duration KEY_TTL = Duration.ofDays(62);

    private final RedissonClient redisson;
    private final CheckinRecordRepository records;
    private final RedisGuard redisGuard;
    private final RedisRepairQueue repairQueue;
    private final DbRetry dbRetry;

    public MonthCalendar load(long userId, YearMonth month) {
        return redisGuard.call(() -> {
            RBitSet bits = bitmap(userId, month);
            BitSet snapshot = bits.asBitSet();
            if (snapshot.get(BUILT_MARKER)) {
                return new MonthCalendar(month, snapshot);
            }
            BitSet rebuilt = fromDatabase(userId, month);
            for (int day = rebuilt.nextSetBit(1); day >= 0; day = rebuilt.nextSetBit(day + 1)) {
                bits.set(day);
            }
            // Marker last, so a concurrent reader never sees a "built" bitmap that is missing days.
            bits.set(BUILT_MARKER);
            bits.expire(KEY_TTL);
            return new MonthCalendar(month, rebuilt);
        }, e -> {
            log.warn("Check-in bitmap unavailable, reading database: {}", e.getMessage());
            return new MonthCalendar(month, fromDatabase(userId, month));
        });
    }

    public void markCheckedIn(long userId, LocalDate date) {
        YearMonth month = YearMonth.from(date);
        redisGuard.run(() -> {
            // Set the bit even if the bitmap is not built yet: a rebuild only ever adds bits, so whichever of
            // the two runs first, the result contains this day.
            RBitSet bits = bitmap(userId, month);
            bits.set(date.getDayOfMonth());
            bits.expire(KEY_TTL);
        }, e -> {
            // Until the bitmap is dropped it would show today as not checked in. Dropping it (with retry)
            // makes the next read rebuild from the database, which already has today's row.
            log.warn("Could not mark check-in in Redis, queuing bitmap drop: {}", e.getMessage());
            repairQueue.submit("drop bitmap " + month + ":" + userId, () -> bitmap(userId, month).delete());
        });
    }

    private BitSet fromDatabase(long userId, YearMonth month) {
        BitSet bits = new BitSet(32);
        bits.set(BUILT_MARKER);
        List<LocalDate> dates = dbRetry.execute(() -> records.findDatesInMonth(userId, monthKey(month)));
        dates.forEach(d -> bits.set(d.getDayOfMonth()));
        return bits;
    }

    private RBitSet bitmap(long userId, YearMonth month) {
        return redisson.getBitSet("checkin:" + month + ":" + userId);
    }

    static int monthKey(YearMonth month) {
        return month.getYear() * 100 + month.getMonthValue();
    }

    public record MonthCalendar(YearMonth month, BitSet bits) {

        public boolean isCheckedIn(int dayOfMonth) {
            return bits.get(dayOfMonth);
        }

        public int count() {
            return bits.cardinality() - 1;
        }

        /** Check-in dates in ascending order; the k-th date is the one that earned reward slot k. */
        public List<LocalDate> dates() {
            return bits.stream().filter(d -> d != BUILT_MARKER).mapToObj(month::atDay).toList();
        }
    }
}
