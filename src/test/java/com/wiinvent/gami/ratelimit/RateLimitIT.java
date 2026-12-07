package com.wiinvent.gami.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.wiinvent.gami.security.JwtService;
import com.wiinvent.gami.support.IntegrationTest;
import com.wiinvent.gami.user.User;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

@AutoConfigureMockMvc
class RateLimitIT extends IntegrationTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    JwtService jwtService;

    @Autowired
    RedisTokenBucket bucket;

    @Test
    void checkinEndpointReturns429WithRetryAfterOncePolicyIsExhausted() throws Exception {
        User user = newUser();
        String token = jwtService.issueAccessToken(user.getId(), user.getUsername(), "USER").token();

        // Policy "checkin" allows 5 calls per 10s per user, whatever their business outcome.
        for (int i = 0; i < 5; i++) {
            MockHttpServletResponse ok = mvc.perform(post("/api/v1/checkins")
                    .header("Authorization", "Bearer " + token)).andReturn().getResponse();
            assertThat(ok.getStatus()).isNotEqualTo(429);
            assertThat(ok.getHeader("X-RateLimit-Limit")).isNotNull();
        }
        MockHttpServletResponse limited = mvc.perform(post("/api/v1/checkins")
                .header("Authorization", "Bearer " + token)).andReturn().getResponse();

        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(limited.getHeader("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(Long.parseLong(limited.getHeader("Retry-After"))).isBetween(1L, 10L);
        assertThat(limited.getContentAsString()).contains("TOO_MANY_REQUESTS");
    }

    @Test
    void limitsArePerSubject() throws Exception {
        var policy = new RateLimitProperties.Policy(1, 1, Duration.ofMinutes(1));
        String a = "rl:test:" + UUID.randomUUID();
        String b = "rl:test:" + UUID.randomUUID();
        assertThat(bucket.tryConsume(a, policy).allowed()).isTrue();
        assertThat(bucket.tryConsume(a, policy).allowed()).isFalse();
        assertThat(bucket.tryConsume(b, policy).allowed()).isTrue();
    }

    @Test
    void bucketRefillsOverTime() throws Exception {
        var policy = new RateLimitProperties.Policy(2, 2, Duration.ofMillis(400));
        String key = "rl:test:" + UUID.randomUUID();
        assertThat(bucket.tryConsume(key, policy).allowed()).isTrue();
        assertThat(bucket.tryConsume(key, policy).allowed()).isTrue();

        Decision denied = bucket.tryConsume(key, policy);
        assertThat(denied.allowed()).isFalse();
        assertThat(denied.retryAfterMs()).isBetween(1L, 200L);

        Thread.sleep(denied.retryAfterMs() + 50);
        assertThat(bucket.tryConsume(key, policy).allowed()).isTrue();
    }
}
