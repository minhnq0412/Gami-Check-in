package com.wiinvent.gami.config;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.cache")
public record CacheProperties(
        String invalidationTopic,
        double xfetchBeta,
        Duration lockWait,
        Duration lockLease,
        Duration delayedDoubleDelete,
        Map<String, Spec> specs) {

    public record Spec(Duration l1Ttl, long l1MaxSize, Duration l2Ttl, Duration nullTtl) {
    }

    public Spec spec(String cacheName) {
        Spec spec = specs.get(cacheName);
        if (spec == null) {
            throw new IllegalArgumentException("No cache spec configured for " + cacheName);
        }
        return spec;
    }
}
