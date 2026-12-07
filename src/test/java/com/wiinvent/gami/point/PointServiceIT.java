package com.wiinvent.gami.point;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wiinvent.gami.checkin.CheckinService;
import com.wiinvent.gami.common.BusinessException;
import com.wiinvent.gami.common.ErrorCode;
import com.wiinvent.gami.point.PointDtos.DeductRequest;
import com.wiinvent.gami.support.IntegrationTest;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PointServiceIT extends IntegrationTest {

    @Autowired
    PointService pointService;

    @Autowired
    CheckinService checkinService;

    private long userWith53Points() {
        long userId = newUser().getId();
        for (int day = 1; day <= 7; day++) {
            clock.set(LocalDateTime.of(2026, 12, day, 9, 0));
            checkinService.checkIn(userId);
        }
        return userId;
    }

    @Test
    void deductIsIdempotentPerKey() {
        long userId = userWith53Points();
        var first = pointService.deduct(userId, "redeem-0001", new DeductRequest(20, "Đổi voucher"));
        var replay = pointService.deduct(userId, "redeem-0001", new DeductRequest(20, "Đổi voucher"));

        assertThat(first.replayed()).isFalse();
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.transaction().id()).isEqualTo(first.transaction().id());
        assertThat(balanceOf(userId)).isEqualTo(33);

        assertThatThrownBy(() -> pointService.deduct(userId, "redeem-0001", new DeductRequest(5, "khác")))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    void concurrentDeductsNeverOverdraw() throws Exception {
        long userId = userWith53Points();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                results.add(executor.submit(() -> {
                    start.await();
                    try {
                        pointService.deduct(userId, UUID.randomUUID().toString(), new DeductRequest(10, "x"));
                        return true;
                    } catch (BusinessException e) {
                        assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INSUFFICIENT_POINTS);
                        return false;
                    }
                }));
            }
            start.countDown();
            long ok = 0;
            for (Future<Boolean> f : results) {
                ok += f.get() ? 1 : 0;
            }
            assertThat(ok).isEqualTo(5);
        }
        assertThat(balanceOf(userId)).isEqualTo(3);
    }

    @Test
    void historyIsPaginatedNewestFirst() {
        long userId = userWith53Points();
        pointService.deduct(userId, "redeem-0002", new DeductRequest(3, "x"));

        var page0 = pointService.history(userId, null, 0, 3);
        assertThat(page0.totalElements()).isEqualTo(8);
        assertThat(page0.totalPages()).isEqualTo(3);
        assertThat(page0.hasNext()).isTrue();
        assertThat(page0.content().getFirst().type()).isEqualTo("DEDUCT");

        var lastPage = pointService.history(userId, null, 2, 3);
        assertThat(lastPage.content()).hasSize(2);
        assertThat(lastPage.last()).isTrue();

        var checkinsOnly = pointService.history(userId, PointTransactionType.CHECKIN, 0, 20);
        assertThat(checkinsOnly.totalElements()).isEqualTo(7);
        assertThat(checkinsOnly.content().getFirst().amount()).isEqualTo(21);
    }
}
