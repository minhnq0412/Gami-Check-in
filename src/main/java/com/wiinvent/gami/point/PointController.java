package com.wiinvent.gami.point;

import com.wiinvent.gami.common.PageResponse;
import com.wiinvent.gami.point.PointDtos.DeductRequest;
import com.wiinvent.gami.point.PointDtos.DeductResponse;
import com.wiinvent.gami.point.PointDtos.PointTransactionResponse;
import com.wiinvent.gami.ratelimit.RateLimit;
import com.wiinvent.gami.security.AuthUser;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1/points")
@RequiredArgsConstructor
public class PointController {

    private final PointService pointService;

    @Operation(summary = "Lịch sử biến động điểm, phân trang, lọc theo loại (CHECKIN, DEDUCT)")
    @GetMapping("/history")
    public PageResponse<PointTransactionResponse> history(
            @AuthenticationPrincipal AuthUser user,
            @RequestParam(required = false) PointTransactionType type,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return pointService.history(user.id(), type, page, size);
    }

    @Operation(summary = "Trừ điểm, bắt buộc header Idempotency-Key để gửi lại an toàn")
    @PostMapping("/deduct")
    @RateLimit(policy = "deduct")
    public ResponseEntity<DeductResponse> deduct(
            @AuthenticationPrincipal AuthUser user,
            @RequestHeader("Idempotency-Key") @Pattern(regexp = "^[A-Za-z0-9_-]{8,64}$") String idempotencyKey,
            @Valid @RequestBody DeductRequest request) {
        DeductResponse response = pointService.deduct(user.id(), idempotencyKey, request);
        return ResponseEntity.status(response.replayed() ? HttpStatus.OK : HttpStatus.CREATED).body(response);
    }
}
