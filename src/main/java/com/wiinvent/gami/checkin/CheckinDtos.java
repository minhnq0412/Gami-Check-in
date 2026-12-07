package com.wiinvent.gami.checkin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

public final class CheckinDtos {

    private CheckinDtos() {
    }

    public enum TodayStatus {
        /** In a window and not checked in today: show the "Điểm danh" button. */
        AVAILABLE,
        /** Already checked in today: show the disabled "Đã điểm danh" button. */
        CHECKED_IN,
        /** Outside every window and not checked in: show the window label. */
        OUT_OF_WINDOW,
        /** All reward slots of this month are used. */
        MONTHLY_LIMIT_REACHED
    }

    public enum SlotStatus {
        CHECKED, NEXT, LOCKED
    }

    public record RewardSlotStatus(int dayIndex, String label, int points, SlotStatus status, LocalDate checkedInDate) {
    }

    public record CalendarDay(LocalDate date, boolean checkedIn) {
    }

    public record CheckinStatusResponse(
            String month,
            LocalDate today,
            OffsetDateTime serverTime,
            TodayStatus todayStatus,
            boolean canCheckIn,
            int checkedInDays,
            int maxDaysPerMonth,
            Integer nextRewardPoints,
            List<String> windows,
            String windowLabel,
            List<RewardSlotStatus> rewards,
            List<CalendarDay> calendar) {
    }

    public record CheckinResponse(
            LocalDate date,
            int dayIndex,
            int pointsAwarded,
            long lotusPoint,
            int checkedInDays,
            int maxDaysPerMonth) {
    }

    public record UpdateRewardsRequest(@NotEmpty List<@Valid RewardItem> rewards) {
    }

    public record RewardItem(@Min(1) int dayIndex, @Min(1) int points) {
    }
}
