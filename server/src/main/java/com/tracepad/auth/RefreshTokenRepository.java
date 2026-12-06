package com.tracepad.auth;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class RefreshTokenRepository {

    record Owner(UUID userId, UUID deviceId) {
    }

    private final JdbcTemplate jdbc;

    RefreshTokenRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void insert(UUID userId, UUID deviceId, String tokenHash, OffsetDateTime expiresAt) {
        jdbc.update("""
                INSERT INTO refresh_tokens (id, user_id, device_id, token_hash, expires_at)
                VALUES (?, ?, ?, ?, ?)
                """, UUID.randomUUID(), userId, deviceId, tokenHash, expiresAt);
    }

    /**
     * Revokes a live token and returns who it belonged to. One statement, so two
     * requests
     * with the same token cannot both succeed.
     */
    Optional<Owner> revokeLive(String tokenHash, OffsetDateTime now) {
        return jdbc.query("""
                UPDATE refresh_tokens SET revoked_at = ?
                WHERE token_hash = ? AND revoked_at IS NULL AND expires_at > ?
                RETURNING user_id, device_id
                """, (rs, i) -> new Owner(rs.getObject("user_id", UUID.class), rs.getObject("device_id", UUID.class)),
                now, tokenHash, now).stream().findFirst();
    }

    /**
     * Revokes the token if it is still live. A second call, or an unknown token,
     * does nothing.
     */
    void revoke(String tokenHash, OffsetDateTime now) {
        jdbc.update("UPDATE refresh_tokens SET revoked_at = ? WHERE token_hash = ? AND revoked_at IS NULL",
                now, tokenHash);
    }
}
