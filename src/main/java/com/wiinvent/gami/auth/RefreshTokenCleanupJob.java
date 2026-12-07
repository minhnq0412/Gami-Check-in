package com.wiinvent.gami.auth;

import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
public class RefreshTokenCleanupJob {

    private final RefreshTokenRepository repository;
    private final Clock clock;

    @Scheduled(cron = "0 15 3 * * *", zone = "Asia/Ho_Chi_Minh")
    @Transactional
    public void purgeExpired() {
        // Keep a day of grace so reuse detection still sees recently expired families.
        int deleted = repository.deleteExpiredBefore(clock.instant().minus(Duration.ofDays(1)));
        log.info("Purged {} expired refresh tokens", deleted);
    }
}
