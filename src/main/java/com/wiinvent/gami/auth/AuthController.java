package com.wiinvent.gami.auth;

import com.wiinvent.gami.auth.AuthDtos.LoginRequest;
import com.wiinvent.gami.auth.AuthDtos.LogoutRequest;
import com.wiinvent.gami.auth.AuthDtos.RefreshRequest;
import com.wiinvent.gami.auth.AuthDtos.RegisterRequest;
import com.wiinvent.gami.auth.AuthDtos.TokenResponse;
import com.wiinvent.gami.ratelimit.RateLimit;
import com.wiinvent.gami.ratelimit.RateLimit.KeyType;
import com.wiinvent.gami.security.AuthUser;
import com.wiinvent.gami.user.UserProfileResponse;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @Operation(summary = "Tạo người dùng (đăng ký)")
    @PostMapping("/register")
    @RateLimit(policy = "register", key = KeyType.IP)
    @ResponseStatus(HttpStatus.CREATED)
    public UserProfileResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
    }

    @Operation(summary = "Đăng nhập, nhận access token và refresh token")
    @PostMapping("/login")
    @RateLimit(policy = "login", key = KeyType.IP)
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @Operation(summary = "Đổi refresh token lấy cặp token mới (rotation)")
    @PostMapping("/refresh")
    @RateLimit(policy = "refresh", key = KeyType.IP)
    public TokenResponse refresh(@Valid @RequestBody RefreshRequest request) {
        return authService.refresh(request.refreshToken());
    }

    @Operation(summary = "Đăng xuất: thu hồi access token hiện tại và refresh token")
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AuthUser user,
                                       @Valid @RequestBody(required = false) LogoutRequest request) {
        authService.logout(user, request == null ? null : request.refreshToken());
        return ResponseEntity.noContent().build();
    }
}
