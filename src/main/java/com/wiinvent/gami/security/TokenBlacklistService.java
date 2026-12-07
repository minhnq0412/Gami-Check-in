package com.wiinvent.gami.security;

import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.stereotype.Service;

/** Revoked access-token ids, kept in Redis only until the token would have expired anyway. */
@Service
@RequiredArgsConstructor
public class TokenBlacklistService {

    private final RedissonClient redisson;
    private final Clock clock;

    public void revoke(AuthUser user) {
        Duration remaining = Duration.between(clock.instant(), user.tokenExpiresAt());
        if (!remaining.isNegative() && !remaining.isZero()) {
            redisson.getBucket(key(user.tokenId()), StringCodec.INSTANCE).set("1", remaining);
        }
    }

    public boolean isRevoked(String tokenId) {
        return redisson.getBucket(key(tokenId), StringCodec.INSTANCE).isExists();
    }

    private static String key(String tokenId) {
        return "jwt:revoked:" + tokenId;
    }
}
