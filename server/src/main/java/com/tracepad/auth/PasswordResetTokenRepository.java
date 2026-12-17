package com.tracepad.auth;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, String> {

    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    /**
     * Uses the token if it is unused and not expired and returns how many rows changed
     * (0 or 1). One statement, so two requests with the same link cannot both get 1.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update PasswordResetToken t set t.usedAt = :now
            where t.tokenHash = :tokenHash and t.usedAt is null and t.expiresAt > :now
            """)
    int use(@Param("tokenHash") String tokenHash, @Param("now") OffsetDateTime now);

    /** Retires every other link still open for this user, so an older email can't undo a reset. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update PasswordResetToken t set t.usedAt = :now where t.userId = :userId and t.usedAt is null")
    int useAllForUser(@Param("userId") UUID userId, @Param("now") OffsetDateTime now);
}
