package com.wiinvent.gami.checkin;

import com.wiinvent.gami.checkin.CheckinDtos.CheckinResponse;
import com.wiinvent.gami.checkin.CheckinDtos.CheckinStatusResponse;
import com.wiinvent.gami.outbox.LeaderboardService;
import com.wiinvent.gami.ratelimit.RateLimit;
import com.wiinvent.gami.security.AuthUser;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Clock;
import java.time.YearMonth;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1/checkins")
@RequiredArgsConstructor
public class CheckinController {

    private final CheckinService checkinService;
    private final LeaderboardService leaderboard;
    private final Clock clock;

    @Operation(summary = "Trạng thái điểm danh tháng hiện tại: 7 mốc thưởng, lịch tháng, trạng thái nút hôm nay")
    @GetMapping("/status")
    public CheckinStatusResponse status(@AuthenticationPrincipal AuthUser user) {
        return checkinService.status(user.id());
    }

    @Operation(summary = "Điểm danh hôm nay")
    @PostMapping
    @RateLimit(policy = "checkin")
    @ResponseStatus(HttpStatus.CREATED)
    public CheckinResponse checkIn(@AuthenticationPrincipal AuthUser user) {
        return checkinService.checkIn(user.id());
    }

    @Operation(summary = "Bảng xếp hạng điểm điểm danh trong tháng (cập nhật bất đồng bộ qua outbox)")
    @GetMapping("/leaderboard")
    public List<LeaderboardService.Entry> leaderboard(
            @RequestParam(required = false) YearMonth month,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int limit) {
        return leaderboard.top(month == null ? YearMonth.now(clock) : month, limit);
    }
}
