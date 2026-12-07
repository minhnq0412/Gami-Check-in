package com.wiinvent.gami.config;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.security")
public record SecurityProperties(
        Jwt jwt,
        LoginProtection loginProtection,
        List<String> corsAllowedOrigins,
        BootstrapAdmin bootstrapAdmin,
        boolean revocationCheckFailOpen) {

    public record Jwt(String secret, String issuer, Duration accessTokenTtl, Duration refreshTokenTtl) {
    }

    public record LoginProtection(int maxFailures, Duration lockDuration) {
    }

    public record BootstrapAdmin(String username, String password) {
    }
}
