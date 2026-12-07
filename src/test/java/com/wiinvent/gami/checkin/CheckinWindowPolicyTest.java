package com.wiinvent.gami.checkin;

import static org.assertj.core.api.Assertions.assertThat;

import com.wiinvent.gami.config.CheckinProperties;
import java.time.Duration;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CheckinWindowPolicyTest {

    private final CheckinWindowPolicy policy = new CheckinWindowPolicy(new CheckinProperties(
            ZoneId.of("Asia/Ho_Chi_Minh"), List.of("09:00-11:00", "19:00-21:00"), 7,
            Duration.ofSeconds(1), Duration.ofSeconds(5)));

    @ParameterizedTest
    @CsvSource({
            "08:59:59, false",
            "09:00:00, true",
            "10:59:59, true",
            "11:00:00, false",
            "15:00:00, false",
            "19:00:00, true",
            "20:59:59, true",
            "21:00:00, false"
    })
    void windowsAreHalfOpen(String time, boolean open) {
        assertThat(policy.isOpen(LocalTime.parse(time))).isEqualTo(open);
    }

    @org.junit.jupiter.api.Test
    void labelMatchesScreenSpec() {
        assertThat(policy.label()).isEqualTo("Khung giờ điểm danh: 9h-11h và 19h-21h");
    }
}
