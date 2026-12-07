package com.wiinvent.gami.checkin;

import com.wiinvent.gami.checkin.CheckinDtos.UpdateRewardsRequest;
import com.wiinvent.gami.security.AuthUser;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/checkin-rewards")
@RequiredArgsConstructor
public class AdminRewardController {

    private final RewardConfigService rewardConfig;

    @Operation(summary = "[ADMIN] Xem cấu hình điểm thưởng theo ngày")
    @GetMapping
    public List<RewardSlot> list() {
        return rewardConfig.slots();
    }

    @Operation(summary = "[ADMIN] Cập nhật cấu hình điểm thưởng (CMS); cache mọi instance được làm mới")
    @PutMapping
    public List<RewardSlot> update(@AuthenticationPrincipal AuthUser admin,
                                   @Valid @RequestBody UpdateRewardsRequest request) {
        List<RewardSlot> slots = request.rewards().stream()
                .map(r -> new RewardSlot(r.dayIndex(), r.points()))
                .toList();
        return rewardConfig.update(slots, admin.username());
    }
}
