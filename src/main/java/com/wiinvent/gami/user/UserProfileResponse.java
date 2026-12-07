package com.wiinvent.gami.user;

import java.time.Instant;

public record UserProfileResponse(
        Long id,
        String username,
        String fullName,
        String avatarUrl,
        long lotusPoint,
        String role,
        Instant createdAt) {

    public static UserProfileResponse from(User user) {
        return new UserProfileResponse(user.getId(), user.getUsername(), user.getFullName(), user.getAvatarUrl(),
                user.getLotusPoint(), user.getRole().name(), user.getCreatedAt());
    }
}
