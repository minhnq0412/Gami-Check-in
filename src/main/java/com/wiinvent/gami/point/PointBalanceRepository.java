package com.wiinvent.gami.point;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Balance changes as single atomic statements. The row lock taken by UPDATE serialises concurrent changes to
 * one user's balance without a read-modify-write race, and RETURNING gives the new balance in the same trip.
 */
@Repository
@RequiredArgsConstructor
public class PointBalanceRepository {

    private final JdbcClient jdbc;

    public long credit(long userId, long amount) {
        return jdbc.sql("""
                        UPDATE users SET lotus_point = lotus_point + :amount, updated_at = now()
                        WHERE id = :userId
                        RETURNING lotus_point
                        """)
                .param("amount", amount)
                .param("userId", userId)
                .query(Long.class)
                .single();
    }

    /** Empty when the balance is insufficient; the guard lives in the WHERE clause, not in Java. */
    public Optional<Long> debitIfSufficient(long userId, long amount) {
        return jdbc.sql("""
                        UPDATE users SET lotus_point = lotus_point - :amount, updated_at = now()
                        WHERE id = :userId AND lotus_point >= :amount
                        RETURNING lotus_point
                        """)
                .param("amount", amount)
                .param("userId", userId)
                .query(Long.class)
                .optional();
    }
}
