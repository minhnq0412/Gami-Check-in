package com.wiinvent.gami.checkin;

import com.wiinvent.gami.checkin.CheckinCalendarStore.MonthCalendar;
import com.wiinvent.gami.checkin.CheckinDtos.CalendarDay;
import com.wiinvent.gami.checkin.CheckinDtos.CheckinResponse;
import com.wiinvent.gami.checkin.CheckinDtos.CheckinStatusResponse;
import com.wiinvent.gami.checkin.CheckinDtos.RewardSlotStatus;
import com.wiinvent.gami.checkin.CheckinDtos.SlotStatus;
import com.wiinvent.gami.checkin.CheckinDtos.TodayStatus;
import com.wiinvent.gami.common.BusinessException;
import com.wiinvent.gami.common.ErrorCode;
import com.wiinvent.gami.config.CheckinProperties;
import com.wiinvent.gami.outbox.OutboxWriter;
import com.wiinvent.gami.point.PointService;
import com.wiinvent.gami.point.PointTransaction;
import com.wiinvent.gami.point.PointTransactionType;
import com.wiinvent.gami.resilience.DbRetry;
import com.wiinvent.gami.resilience.RedisGuard;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Check-in is guarded in layers, cheapest first:
 * <ol>
 *   <li>Window check in memory.</li>
 *   <li>Redis bitmap read: rejects repeat taps without touching the database or taking a lock.</li>
 *   <li>Per-user Redisson lock, so the bitmap re-check and the write happen one request at a time.</li>
 *   <li>Unique indexes (user, date) and (user, month, slot) in PostgreSQL, which hold even if Redis is lost
 *       or a lock lease expires mid-transaction.</li>
 * </ol>
 * The lock is taken outside the transaction and released after commit, so the next holder always sees
 * committed data.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckinService {

    private final CheckinWindowPolicy windowPolicy;
    private final CheckinCalendarStore calendarStore;
    private final RewardConfigService rewardConfig;
    private final CheckinRecordRepository records;
    private final PointService pointService;
    private final OutboxWriter outbox;
    private final RedissonClient redisson;
    private final TransactionTemplate tx;
    private final DbRetry dbRetry;
    private final RedisGuard redisGuard;
    private final CheckinProperties props;
    private final Clock clock;

    public CheckinStatusResponse status(long userId) {
        ZonedDateTime now = ZonedDateTime.now(clock);
        LocalDate today = now.toLocalDate();
        YearMonth month = YearMonth.from(today);
        MonthCalendar calendar = calendarStore.load(userId, month);
        List<RewardSlot> slots = rewardConfig.slots();

        TodayStatus todayStatus = todayStatus(calendar, today, now);
        List<LocalDate> dates = calendar.dates();
        List<RewardSlotStatus> rewards = new ArrayList<>(slots.size());
        for (RewardSlot slot : slots) {
            int i = slot.dayIndex();
            SlotStatus status = i <= dates.size() ? SlotStatus.CHECKED
                    : i == dates.size() + 1 ? SlotStatus.NEXT : SlotStatus.LOCKED;
            LocalDate checkedOn = i <= dates.size() ? dates.get(i - 1) : null;
            rewards.add(new RewardSlotStatus(i, "Ngày " + i, slot.points(), status, checkedOn));
        }
        Integer nextPoints = slots.stream().filter(s -> s.dayIndex() == dates.size() + 1)
                .map(RewardSlot::points).findFirst().orElse(null);

        List<CalendarDay> days = new ArrayList<>(month.lengthOfMonth());
        for (int d = 1; d <= month.lengthOfMonth(); d++) {
            days.add(new CalendarDay(month.atDay(d), calendar.isCheckedIn(d)));
        }

        return new CheckinStatusResponse(month.toString(), today, now.toOffsetDateTime(), todayStatus,
                todayStatus == TodayStatus.AVAILABLE, calendar.count(), props.maxDaysPerMonth(), nextPoints,
                windowPolicy.windows(), windowPolicy.label(), rewards, days);
    }

    public CheckinResponse checkIn(long userId) {
        ZonedDateTime now = ZonedDateTime.now(clock);
        LocalDate today = now.toLocalDate();
        YearMonth month = YearMonth.from(today);

        assertCanCheckIn(calendarStore.load(userId, month), today, now);

        RLock lock = redisson.getLock("lock:checkin:" + userId);
        boolean locked = acquire(lock);
        try {
            MonthCalendar calendar = calendarStore.load(userId, month);
            assertCanCheckIn(calendar, today, now);
            int dayIndex = calendar.count() + 1;
            int points = rewardConfig.pointsFor(dayIndex);

            // Each retry runs a fresh transaction; the unique indexes make a retry after an ambiguous commit safe.
            PointTransaction credit = Objects.requireNonNull(dbRetry.execute(() -> tx.execute(status -> {
                CheckinRecord record = new CheckinRecord();
                record.setUserId(userId);
                record.setCheckinDate(today);
                record.setCheckinMonth(CheckinCalendarStore.monthKey(month));
                record.setDayIndex((short) dayIndex);
                record.setPoints(points);
                record.setCreatedAt(clock.instant());
                records.saveAndFlush(record);

                PointTransaction entry = pointService.credit(userId, points, PointTransactionType.CHECKIN,
                        "checkin:" + record.getId(), "Điểm danh ngày " + dayIndex + " tháng " + month);
                outbox.append("USER", userId, "CHECKIN_COMPLETED", Map.of(
                        "userId", userId, "date", today.toString(), "month", month.toString(),
                        "dayIndex", dayIndex, "points", points, "balanceAfter", entry.getBalanceAfter()));
                return entry;
            })));

            calendarStore.markCheckedIn(userId, today);
            return new CheckinResponse(today, dayIndex, points, credit.getBalanceAfter(), dayIndex,
                    props.maxDaysPerMonth());
        } catch (DataIntegrityViolationException e) {
            // Reached only when Redis lost state or a lease expired; the database refused the duplicate.
            log.warn("Duplicate check-in for user {} on {} rejected by database", userId, today);
            calendarStore.markCheckedIn(userId, today);
            throw new BusinessException(ErrorCode.ALREADY_CHECKED_IN);
        } finally {
            if (locked) {
                release(lock);
            }
        }
    }

    private TodayStatus todayStatus(MonthCalendar calendar, LocalDate today, ZonedDateTime now) {
        if (calendar.isCheckedIn(today.getDayOfMonth())) {
            return TodayStatus.CHECKED_IN;
        }
        if (calendar.count() >= props.maxDaysPerMonth()) {
            return TodayStatus.MONTHLY_LIMIT_REACHED;
        }
        return windowPolicy.isOpen(now.toLocalTime()) ? TodayStatus.AVAILABLE : TodayStatus.OUT_OF_WINDOW;
    }

    private void assertCanCheckIn(MonthCalendar calendar, LocalDate today, ZonedDateTime now) {
        switch (todayStatus(calendar, today, now)) {
            case CHECKED_IN -> throw new BusinessException(ErrorCode.ALREADY_CHECKED_IN);
            case MONTHLY_LIMIT_REACHED -> throw new BusinessException(ErrorCode.MONTHLY_LIMIT_REACHED);
            case OUT_OF_WINDOW -> throw new BusinessException(ErrorCode.OUT_OF_CHECKIN_WINDOW,
                    ErrorCode.OUT_OF_CHECKIN_WINDOW.getDefaultMessage() + ". " + windowPolicy.label());
            case AVAILABLE -> {
            }
        }
    }

    /** True when locked, false when Redis is unavailable; throws when another request holds the lock. */
    private boolean acquire(RLock lock) {
        Boolean acquired = redisGuard.call(() -> {
            try {
                return lock.tryLock(props.lockWait().toMillis(), props.lockLease().toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BusinessException(ErrorCode.CHECKIN_IN_PROGRESS);
            }
        }, e -> {
            // Without Redis the unique indexes alone still prevent double check-in.
            log.warn("Check-in lock unavailable, relying on database constraints: {}", e.getMessage());
            return null;
        });
        if (acquired == null) {
            return false;
        }
        if (!acquired) {
            throw new BusinessException(ErrorCode.CHECKIN_IN_PROGRESS);
        }
        return true;
    }

    private void release(RLock lock) {
        // If unlock fails the lease expires on its own after lock-lease.
        redisGuard.run(() -> {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }, e -> log.warn("Could not release check-in lock: {}", e.getMessage()));
    }
}
