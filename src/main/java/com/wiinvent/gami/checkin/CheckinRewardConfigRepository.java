package com.wiinvent.gami.checkin;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CheckinRewardConfigRepository extends JpaRepository<CheckinRewardConfig, Short> {

    List<CheckinRewardConfig> findAllByOrderByDayIndexAsc();
}
