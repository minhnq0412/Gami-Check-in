package com.wiinvent.gami.checkin;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "checkin_record")
@Getter
@Setter
@NoArgsConstructor
public class CheckinRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "checkin_record_seq")
    @SequenceGenerator(name = "checkin_record_seq", sequenceName = "checkin_record_seq", allocationSize = 50)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "checkin_date", nullable = false)
    private LocalDate checkinDate;

    /** yyyyMM, e.g. 202612. */
    @Column(name = "checkin_month", nullable = false)
    private int checkinMonth;

    @Column(name = "day_index", nullable = false)
    private short dayIndex;

    @Column(nullable = false)
    private int points;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
