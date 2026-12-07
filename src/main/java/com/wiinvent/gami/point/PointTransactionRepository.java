package com.wiinvent.gami.point;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PointTransactionRepository extends JpaRepository<PointTransaction, Long> {

    Page<PointTransaction> findByUserId(long userId, Pageable pageable);

    Page<PointTransaction> findByUserIdAndType(long userId, PointTransactionType type, Pageable pageable);

    Optional<PointTransaction> findByUserIdAndIdempotencyKey(long userId, String idempotencyKey);
}
