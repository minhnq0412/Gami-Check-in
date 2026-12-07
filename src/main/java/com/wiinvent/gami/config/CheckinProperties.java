package com.wiinvent.gami.config;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.checkin")
public record CheckinProperties(
        ZoneId zone,
        List<String> windows,
        int maxDaysPerMonth,
        Duration lockWait,
        Duration lockLease) {
}
