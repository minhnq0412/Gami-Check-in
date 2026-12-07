package com.wiinvent.gami.security;

import java.time.Instant;

/** Principal rebuilt from JWT claims on every request, without touching the database. */
public record AuthUser(long id, String username, String role, String tokenId, Instant tokenExpiresAt) {
}
