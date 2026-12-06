package com.tracepad.user;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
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
}
