package com.wiinvent.gami.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public final class AuthDtos {

    private AuthDtos() {
    }

    public record RegisterRequest(
            @NotBlank
            @Pattern(regexp = "^[a-zA-Z0-9._]{4,50}$",
                    message = "chỉ gồm chữ, số, dấu chấm, gạch dưới; dài 4-50 ký tự")
            String username,

            @NotBlank
            @Size(min = 8, max = 72, message = "dài 8-72 ký tự")
            @Pattern(regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d).*$",
                    message = "phải có chữ thường, chữ hoa và chữ số")
            String password,

            @NotBlank @Size(max = 100)
            String fullName,

            @Size(max = 500)
            @Pattern(regexp = "^https?://.*$", message = "phải là URL http(s)")
            String avatarUrl) {
    }

    public record LoginRequest(
            @NotBlank @Size(max = 50) String username,
            @NotBlank @Size(max = 72) String password) {
    }

    public record RefreshRequest(@NotBlank @Size(max = 200) String refreshToken) {
    }

    public record LogoutRequest(@Size(max = 200) String refreshToken) {
    }

    public record TokenResponse(
            String tokenType,
            String accessToken,
            Instant accessTokenExpiresAt,
            String refreshToken,
            Instant refreshTokenExpiresAt) {
    }
}
