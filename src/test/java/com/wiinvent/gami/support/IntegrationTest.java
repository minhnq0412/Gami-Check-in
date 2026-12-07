package com.wiinvent.gami.support;

import com.wiinvent.gami.user.User;
import com.wiinvent.gami.user.UserRepository;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;

@SpringBootTest
@Import(IntegrationTest.ClockConfig.class)
public abstract class IntegrationTest {

    protected static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        REDIS.start();
    }

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("app.redis.address", () -> "redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
    }

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected UserRepository userRepository;

    @BeforeEach
    void resetClock() {
        clock.set(LocalDateTime.of(2026, 12, 1, 9, 30));
    }

    protected User newUser() {
        User user = new User();
        user.setUsername("u" + UUID.randomUUID().toString().replace("-", "").substring(0, 20));
        user.setPasswordHash("{noop}unused");
        user.setFullName("Test User");
        return userRepository.saveAndFlush(user);
    }

    protected long balanceOf(long userId) {
        return userRepository.findById(userId).orElseThrow().getLotusPoint();
    }

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Instant.now(), ZoneId.of("Asia/Ho_Chi_Minh"));
        }
    }
}
