package com.wiinvent.gami.checkin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wiinvent.gami.checkin.CheckinDtos.SlotStatus;
import com.wiinvent.gami.checkin.CheckinDtos.TodayStatus;
import com.wiinvent.gami.common.BusinessException;
import com.wiinvent.gami.common.ErrorCode;
import com.wiinvent.gami.support.IntegrationTest;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;

class CheckinServiceIT extends IntegrationTest {

    @Autowired
    CheckinService checkinService;

    @Autowired
    CheckinRecordRepository records;

    @Autowired
    RedissonClient redisson;

    @Test
    void rejectsOutsideWindow() {
        long userId = newUser().getId();
        clock.set(LocalDateTime.of(2026, 12, 1, 11, 0));

        assertThatThrownBy(() -> checkinService.checkIn(userId))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.OUT_OF_CHECKIN_WINDOW);
        assertThat(checkinService.status(userId).todayStatus()).isEqualTo(TodayStatus.OUT_OF_WINDOW);
    }

    @Test
    void secondCheckinSameDayIsRejected() {
        long userId = newUser().getId();
        assertThat(checkinService.checkIn(userId).pointsAwarded()).isEqualTo(1);

        clock.set(LocalDateTime.of(2026, 12, 1, 19, 30));
        assertThatThrownBy(() -> checkinService.checkIn(userId))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ALREADY_CHECKED_IN);
        assertThat(checkinService.status(userId).todayStatus()).isEqualTo(TodayStatus.CHECKED_IN);
    }

    @Test
    void rewardsFollowConfiguredScheduleOnNonConsecutiveDaysAndCapAtSeven() {
        long userId = newUser().getId();
        int[] days = {1, 3, 4, 8, 15, 20, 25};
        int[] expected = {1, 2, 3, 5, 8, 13, 21};
        for (int i = 0; i < days.length; i++) {
            clock.set(LocalDateTime.of(2026, 12, days[i], 19, 15));
            assertThat(checkinService.checkIn(userId).pointsAwarded()).isEqualTo(expected[i]);
        }
        assertThat(balanceOf(userId)).isEqualTo(53);

        clock.set(LocalDateTime.of(2026, 12, 28, 9, 5));
        assertThatThrownBy(() -> checkinService.checkIn(userId))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.MONTHLY_LIMIT_REACHED);

        var status = checkinService.status(userId);
        assertThat(status.checkedInDays()).isEqualTo(7);
        assertThat(status.rewards()).allMatch(r -> r.status() == SlotStatus.CHECKED);
        assertThat(status.rewards().get(3).checkedInDate()).isEqualTo(LocalDate.of(2026, 12, 8));
        assertThat(status.calendar().stream().filter(CheckinDtos.CalendarDay::checkedIn).count()).isEqualTo(7);

        clock.set(LocalDateTime.of(2027, 1, 2, 9, 0));
        var january = checkinService.checkIn(userId);
        assertThat(january.dayIndex()).isEqualTo(1);
        assertThat(january.pointsAwarded()).isEqualTo(1);
        assertThat(balanceOf(userId)).isEqualTo(54);
    }

    @Test
    void concurrentCheckinsCreditExactlyOnce() throws Exception {
        long userId = newUser().getId();
        int threads = 32;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    try {
                        checkinService.checkIn(userId);
                        return true;
                    } catch (BusinessException e) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int successes = 0;
            for (Future<Boolean> f : results) {
                if (f.get()) {
                    successes++;
                }
            }
            assertThat(successes).isEqualTo(1);
        }
        assertThat(balanceOf(userId)).isEqualTo(1);
        assertThat(records.findDatesInMonth(userId, 202612)).hasSize(1);
    }

    @Test
    void bitmapIsRebuiltFromDatabaseWhenRedisLosesIt() {
        long userId = newUser().getId();
        checkinService.checkIn(userId);
        redisson.getKeys().deleteByPattern("checkin:2026-12:" + userId);

        var status = checkinService.status(userId);
        assertThat(status.todayStatus()).isEqualTo(TodayStatus.CHECKED_IN);
        assertThat(status.checkedInDays()).isEqualTo(1);
        assertThatThrownBy(() -> checkinService.checkIn(userId))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ALREADY_CHECKED_IN);
    }
}
