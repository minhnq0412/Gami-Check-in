package com.wiinvent.gami.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.redis")
public record RedisProperties(
        String address,
        String password,
        int database,
        int connectionPoolSize,
        int connectionMinimumIdleSize,
        Duration connectTimeout,
        Duration timeout,
        int retryAttempts,
        Duration retryInterval) {
}
