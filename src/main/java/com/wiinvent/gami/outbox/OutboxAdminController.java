package com.wiinvent.gami.outbox;

import io.swagger.v3.oas.annotations.Operation;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/outbox")
@RequiredArgsConstructor
public class OutboxAdminController {

    private final OutboxRepository repository;
    private final PointEventConsumer consumer;
    private final Clock clock;

    @Operation(summary = "[ADMIN] Số event outbox theo trạng thái và độ dài dead-letter stream")
    @GetMapping("/stats")
    @Transactional(readOnly = true)
    public Map<String, Object> stats() {
        Map<String, Object> stats = new LinkedHashMap<>();
        for (Object[] row : repository.countByStatus()) {
            stats.put(String.valueOf(row[0]), ((Number) row[1]).longValue());
        }
        stats.put("DEAD_LETTER", consumer.deadLetterSize());
        return stats;
    }

    @Operation(summary = "[ADMIN] Đưa các event FAILED về PENDING để relay thử lại")
    @PostMapping("/retry-failed")
    @Transactional
    public Map<String, Integer> retryFailed() {
        return Map.of("requeued", repository.requeueFailed(clock.instant()));
    }
}
