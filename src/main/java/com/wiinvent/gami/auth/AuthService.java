package com.wiinvent.gami.auth;

import com.wiinvent.gami.auth.AuthDtos.LoginRequest;
import com.wiinvent.gami.auth.AuthDtos.RegisterRequest;
import com.wiinvent.gami.auth.AuthDtos.TokenResponse;
import com.wiinvent.gami.common.BusinessException;
import com.wiinvent.gami.common.ErrorCode;
import com.wiinvent.gami.config.SecurityProperties;
import com.wiinvent.gami.outbox.OutboxWriter;
import com.wiinvent.gami.resilience.DbRetry;
import com.wiinvent.gami.security.AuthUser;
import com.wiinvent.gami.security.JwtService;
import com.wiinvent.gami.security.LoginProtectionService;
import com.wiinvent.gami.security.TokenBlacklistService;
import com.wiinvent.gami.user.Role;
import com.wiinvent.gami.user.User;
import com.wiinvent.gami.user.UserProfileResponse;
import com.wiinvent.gami.user.UserRepository;
import com.wiinvent.gami.user.UserStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final TokenBlacklistService blacklist;
    private final LoginProtectionService loginProtection;
    private final OutboxWriter outbox;
    private final SecurityProperties props;
    private final TransactionTemplate tx;
    private final DbRetry dbRetry;
    private final Clock clock;

    // Compared against when the username does not exist, so response time does not reveal valid usernames.
    private String dummyHash;

    @Transactional
    public UserProfileResponse register(RegisterRequest req) {
        String username = normalize(req.username());
        if (userRepository.existsByUsername(username)) {
            throw new BusinessException(ErrorCode.USERNAME_TAKEN);
        }
        User user = new User();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(req.password()));
        user.setFullName(req.fullName().trim());
        user.setAvatarUrl(req.avatarUrl());
        user.setRole(Role.USER);
        try {
            userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(ErrorCode.USERNAME_TAKEN);
        }
        outbox.append("USER", user.getId(), "USER_REGISTERED", Map.of("userId", user.getId(), "username", username));
        return UserProfileResponse.from(user);
    }

    public TokenResponse login(LoginRequest req) {
        String username = normalize(req.username());
        loginProtection.checkNotLocked(username);

        Optional<User> found = userRepository.findByUsername(username);
        String hash = found.map(User::getPasswordHash).orElseGet(this::dummyHash);
        boolean matches = passwordEncoder.matches(req.password(), hash);
        if (found.isEmpty() || !matches) {
            loginProtection.recordFailure(username);
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        User user = found.get();
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED);
        }
        loginProtection.reset(username);
        return dbRetry.execute(() -> tx.execute(status -> issueTokens(user.getId(), user.getUsername(),
                user.getRole().name(), UUID.randomUUID())));
    }

    public TokenResponse refresh(String rawRefreshToken) {
        Instant now = clock.instant();
        RefreshToken stored = refreshTokenRepository.findByTokenHash(sha256(rawRefreshToken))
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN));

        if (stored.getRevokedAt() != null) {
            // A rotated token came back: either the client or an attacker holds a stolen copy.
            revokeFamily(stored, now);
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
        if (stored.getExpiresAt().isBefore(now)) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        TokenResponse response = dbRetry.execute(() -> tx.execute(status -> {
            if (refreshTokenRepository.revokeIfActive(stored.getId(), now) == 0) {
                return null;
            }
            User user = userRepository.findById(stored.getUserId())
                    .filter(u -> u.getStatus() == UserStatus.ACTIVE)
                    .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN));
            return issueTokens(user.getId(), user.getUsername(), user.getRole().name(), stored.getFamilyId());
        }));
        if (response == null) {
            revokeFamily(stored, now);
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
        return response;
    }

    public void logout(AuthUser user, String rawRefreshToken) {
        blacklist.revoke(user);
        if (rawRefreshToken != null && !rawRefreshToken.isBlank()) {
            refreshTokenRepository.findByTokenHash(sha256(rawRefreshToken))
                    .filter(t -> t.getUserId() == user.id())
                    .ifPresent(t -> revokeFamily(t, clock.instant()));
        }
    }

    private void revokeFamily(RefreshToken token, Instant now) {
        tx.executeWithoutResult(status -> refreshTokenRepository.revokeFamily(token.getFamilyId(), now));
        log.warn("Revoked refresh token family {} of user {}", token.getFamilyId(), token.getUserId());
    }

    private TokenResponse issueTokens(long userId, String username, String role, UUID familyId) {
        JwtService.IssuedToken access = jwtService.issueAccessToken(userId, username, role);

        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String rawRefresh = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = clock.instant();
        Instant refreshExpiresAt = now.plus(props.jwt().refreshTokenTtl());

        RefreshToken refresh = new RefreshToken();
        refresh.setUserId(userId);
        refresh.setTokenHash(sha256(rawRefresh));
        refresh.setFamilyId(familyId);
        refresh.setExpiresAt(refreshExpiresAt);
        refresh.setCreatedAt(now);
        refreshTokenRepository.save(refresh);

        return new TokenResponse("Bearer", access.token(), access.expiresAt(), rawRefresh, refreshExpiresAt);
    }

    private String dummyHash() {
        if (dummyHash == null) {
            dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
        }
        return dummyHash;
    }

    static String normalize(String username) {
        return username.trim().toLowerCase(Locale.ROOT);
    }

    static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
