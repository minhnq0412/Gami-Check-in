package com.wiinvent.gami.checkin;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "checkin_reward_config")
@Getter
@Setter
@NoArgsConstructor
public class CheckinRewardConfig {

    @Id
    @Column(name = "day_index")
    private short dayIndex;

    @Column(nullable = false)
    private int points;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", length = 50)
    private String updatedBy;
}
