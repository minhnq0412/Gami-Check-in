package com.wiinvent.gami.point;

import com.wiinvent.gami.common.BusinessException;
import com.wiinvent.gami.common.ErrorCode;
import com.wiinvent.gami.common.PageResponse;
import com.wiinvent.gami.outbox.OutboxWriter;
import com.wiinvent.gami.point.PointDtos.DeductRequest;
import com.wiinvent.gami.point.PointDtos.DeductResponse;
import com.wiinvent.gami.point.PointDtos.PointTransactionResponse;
import com.wiinvent.gami.resilience.DbRetry;
import com.wiinvent.gami.user.UserProfileService;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
public class PointService {

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final PointTransactionRepository transactions;
    private final PointBalanceRepository balances;
    private final UserProfileService profileService;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;
    private final DbRetry dbRetry;
    private final Clock clock;

    /** Writes a credit inside the caller's transaction and returns the new balance. */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public PointTransaction credit(long userId, long amount, PointTransactionType type, String referenceId,
                                   String description) {
        long balance = balances.credit(userId, amount);
        PointTransaction entry = newEntry(userId, type, amount, balance, referenceId, null, description);
        transactions.save(entry);
        profileService.evictAfterCommit(userId);
        return entry;
    }

    public DeductResponse deduct(long userId, String idempotencyKey, DeductRequest req) {
        var existing = transactions.findByUserIdAndIdempotencyKey(userId, idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), req);
        }
        try {
            PointTransaction entry = dbRetry.execute(() -> tx.execute(status -> {
                long balance = balances.debitIfSufficient(userId, req.amount())
                        .orElseThrow(() -> new BusinessException(ErrorCode.INSUFFICIENT_POINTS));
                PointTransaction debit = newEntry(userId, PointTransactionType.DEDUCT, -req.amount(), balance,
                        null, idempotencyKey, req.reason());
                // Flush now so a concurrent duplicate fails on the unique index and rolls back its debit.
                transactions.saveAndFlush(debit);
                outbox.append("USER", userId, "POINTS_DEDUCTED", Map.of(
                        "userId", userId, "amount", req.amount(), "balanceAfter", balance,
                        "transactionId", debit.getId()));
                profileService.evictAfterCommit(userId);
                return debit;
            }));
            return new DeductResponse(PointTransactionResponse.from(Objects.requireNonNull(entry)), false);
        } catch (DataIntegrityViolationException e) {
            return transactions.findByUserIdAndIdempotencyKey(userId, idempotencyKey)
                    .map(t -> replay(t, req))
                    .orElseThrow(() -> e);
        }
    }

    public PageResponse<PointTransactionResponse> history(long userId, PointTransactionType type, int page, int size) {
        PageRequest pageable = PageRequest.of(page, size, NEWEST_FIRST);
        Page<PointTransaction> result = dbRetry.execute(() -> type == null
                ? transactions.findByUserId(userId, pageable)
                : transactions.findByUserIdAndType(userId, type, pageable));
        return PageResponse.from(result, PointTransactionResponse::from);
    }

    private DeductResponse replay(PointTransaction previous, DeductRequest req) {
        if (previous.getAmount() != -req.amount()) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
        }
        return new DeductResponse(PointTransactionResponse.from(previous), true);
    }

    private PointTransaction newEntry(long userId, PointTransactionType type, long amount, long balanceAfter,
                                      String referenceId, String idempotencyKey, String description) {
        PointTransaction entry = new PointTransaction();
        entry.setUserId(userId);
        entry.setType(type);
        entry.setAmount(amount);
        entry.setBalanceAfter(balanceAfter);
        entry.setReferenceId(referenceId);
        entry.setIdempotencyKey(idempotencyKey);
        entry.setDescription(description);
        entry.setCreatedAt(clock.instant());
        return entry;
    }
}
