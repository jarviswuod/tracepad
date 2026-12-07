package com.tracepad.user;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Saving a second active account with the same email fails with a
 * DataIntegrityViolationException. The partial unique index in Flyway decides.
 */
public interface UserRepository extends JpaRepository<User, UUID> {

    /** An active (not deleted) account with a password, by email, ignoring case. */
    @Query("""
            select u from User u
            where lower(u.email) = lower(:email) and u.deletedAt is null and u.passwordHash is not null
            """)
    Optional<User> findActiveByEmail(@Param("email") String email);

    Optional<User> findByIdAndDeletedAtIsNull(UUID id);

    /** Sets a new password hash on an active account. Returns how many rows changed (0 or 1). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update User u set u.passwordHash = :hash where u.id = :id and u.deletedAt is null")
    int updatePasswordHash(@Param("id") UUID id, @Param("hash") String hash);

    /** Soft delete: sets deleted_at on an active account. The row stays. Returns 0 or 1. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update User u set u.deletedAt = :now where u.id = :id and u.deletedAt is null")
    int softDelete(@Param("id") UUID id, @Param("now") OffsetDateTime now);
}
