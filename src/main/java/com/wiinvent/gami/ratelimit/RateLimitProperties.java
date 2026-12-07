package com.wiinvent.gami.ratelimit;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.rate-limit")
public record RateLimitProperties(
        boolean enabled,
        String defaultAuthenticatedPolicy,
        String defaultAnonymousPolicy,
        Map<String, Policy> policies) {

    /** Token bucket: holds up to {@code capacity} tokens, regains {@code refillTokens} every {@code refillPeriod}. */
    public record Policy(long capacity, long refillTokens, Duration refillPeriod) {

        public double tokensPerMs() {
            return (double) refillTokens / refillPeriod.toMillis();
        }
    }

    public Policy policy(String name) {
        Policy policy = policies.get(name);
        if (policy == null) {
            throw new IllegalArgumentException("Unknown rate limit policy " + name);
        }
        return policy;
    }
}
