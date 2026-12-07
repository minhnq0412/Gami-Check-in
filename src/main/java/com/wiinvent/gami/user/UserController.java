package com.wiinvent.gami.user;

import com.wiinvent.gami.security.AuthUser;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/users")
@RequiredArgsConstructor
public class UserController {

    private final UserProfileService profileService;

    @Operation(summary = "Profile của người dùng đang đăng nhập")
    @GetMapping("/me")
    public UserProfileResponse me(@AuthenticationPrincipal AuthUser user) {
        return profileService.getProfile(user.id());
    }
}
