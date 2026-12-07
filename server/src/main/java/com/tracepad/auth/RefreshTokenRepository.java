package com.tracepad.auth;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface RefreshTokenRepository extends JpaRepository<RefreshToken, UUID> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /**
     * Revokes the token if it is still live and returns how many rows changed
     * (0 or 1). One statement, so two requests with the same token cannot both
     * get 1.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update RefreshToken t set t.revokedAt = :now
            where t.tokenHash = :tokenHash and t.revokedAt is null and t.expiresAt > :now
            """)
    int revokeLive(@Param("tokenHash") String tokenHash, @Param("now") OffsetDateTime now);

    /** Revokes the token if it is still not revoked. An unknown token changes nothing. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.tokenHash = :tokenHash and t.revokedAt is null")
    int revoke(@Param("tokenHash") String tokenHash, @Param("now") OffsetDateTime now);

    /**
     * Revokes every live token for this device. Called before a new one is saved,
     * so a second login replaces the session instead of leaving the old token usable.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.deviceId = :deviceId and t.revokedAt is null")
    int revokeLiveForDevice(@Param("deviceId") UUID deviceId, @Param("now") OffsetDateTime now);

    /** Revokes every live token of the user: password reset and account delete. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update RefreshToken t set t.revokedAt = :now where t.userId = :userId and t.revokedAt is null")
    int revokeAllForUser(@Param("userId") UUID userId, @Param("now") OffsetDateTime now);
}
