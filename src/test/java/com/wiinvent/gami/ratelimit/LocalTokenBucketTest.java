package com.wiinvent.gami.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class LocalTokenBucketTest {

    @Test
    void enforcesCapacityPerKey() {
        LocalTokenBucket local = new LocalTokenBucket();
        var policy = new RateLimitProperties.Policy(3, 3, Duration.ofMinutes(1));
        for (int i = 0; i < 3; i++) {
            assertThat(local.tryConsume("k", policy).allowed()).isTrue();
        }
        Decision denied = local.tryConsume("k", policy);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfterMs()).isPositive();
        assertThat(local.tryConsume("other", policy).allowed()).isTrue();
    }
}
