package com.wiinvent.gami.checkin;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CheckinRecordRepository extends JpaRepository<CheckinRecord, Long> {

    @Query("select r.checkinDate from CheckinRecord r where r.userId = :userId and r.checkinMonth = :month")
    List<LocalDate> findDatesInMonth(@Param("userId") long userId, @Param("month") int month);
}
