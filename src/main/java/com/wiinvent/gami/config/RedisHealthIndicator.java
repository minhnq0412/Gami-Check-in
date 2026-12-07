package com.wiinvent.gami.config;

import lombok.RequiredArgsConstructor;
import org.redisson.api.RedissonClient;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

@Component("redis")
@RequiredArgsConstructor
public class RedisHealthIndicator implements HealthIndicator {

    private final RedissonClient redisson;

    @Override
    public Health health() {
        try {
            redisson.getBucket("health:ping").isExists();
            return Health.up().build();
        } catch (Exception e) {
            return Health.down(e).build();
        }
    }
}
