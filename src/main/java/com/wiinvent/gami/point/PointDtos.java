package com.wiinvent.gami.point;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public final class PointDtos {

    private PointDtos() {
    }

    public record DeductRequest(
            @Min(1) @Max(1_000_000_000) long amount,
            @NotBlank @Size(max = 255) String reason) {
    }

    public record PointTransactionResponse(
            Long id,
            String type,
            long amount,
            long balanceAfter,
            String referenceId,
            String description,
            Instant createdAt) {

        public static PointTransactionResponse from(PointTransaction t) {
            return new PointTransactionResponse(t.getId(), t.getType().name(), t.getAmount(), t.getBalanceAfter(),
                    t.getReferenceId(), t.getDescription(), t.getCreatedAt());
        }
    }

    public record DeductResponse(PointTransactionResponse transaction, boolean replayed) {
    }
}
