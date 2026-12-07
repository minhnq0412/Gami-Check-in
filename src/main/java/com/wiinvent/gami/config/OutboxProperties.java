package com.wiinvent.gami.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.outbox")
public record OutboxProperties(
        String stream,
        int batchSize,
        Duration pollInterval,
        int maxAttempts,
        Duration baseBackoff,
        Duration retention,
        String consumerGroup,
        Duration consumerReclaimIdle,
        int consumerMaxDeliveries,
        String deadLetterStream) {
}
