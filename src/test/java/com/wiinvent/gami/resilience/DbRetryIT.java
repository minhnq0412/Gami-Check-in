package com.wiinvent.gami.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.wiinvent.gami.common.BusinessException;
import com.wiinvent.gami.common.ErrorCode;
import com.wiinvent.gami.support.IntegrationTest;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;

class DbRetryIT extends IntegrationTest {

    @Autowired
    DbRetry dbRetry;

    @Test
    void retriesTransientFailuresUntilSuccess() {
        AtomicInteger calls = new AtomicInteger();
        String result = dbRetry.execute(() -> {
            if (calls.incrementAndGet() < 3) {
                throw new CannotAcquireLockException("deadlock detected");
            }
            return "ok";
        });
        assertThat(result).isEqualTo("ok");
        assertThat(calls).hasValue(3);
    }

    @Test
    void givesUpAfterMaxAttempts() {
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> dbRetry.execute(() -> {
            calls.incrementAndGet();
            throw new CannotAcquireLockException("lock timeout");
        })).isInstanceOf(CannotAcquireLockException.class);
        assertThat(calls).hasValue(3);
    }

    @Test
    void doesNotRetryBusinessOrConstraintErrors() {
        AtomicInteger calls = new AtomicInteger();
        assertThatThrownBy(() -> dbRetry.execute(() -> {
            calls.incrementAndGet();
            throw new BusinessException(ErrorCode.INSUFFICIENT_POINTS);
        })).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> dbRetry.execute(() -> {
            calls.incrementAndGet();
            throw new DataIntegrityViolationException("duplicate key");
        })).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(calls).hasValue(2);
    }
}
