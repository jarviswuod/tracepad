package com.tracepad.auth;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lets other packages end every session of a user without seeing the token
 * tables.
 */
@Service
public class SessionRevoker {
    private final RefreshTokenRepository refreshTokens;

    SessionRevoker(RefreshTokenRepository refreshTokens) {
        this.refreshTokens = refreshTokens;
    }

    /** Revokes every live refresh token of the user, on every device. */
    @Transactional
    public void revokeAll(UUID userId, OffsetDateTime now) {
        refreshTokens.revokeAllForUser(userId, now);
    }
}
