package com.tracepad.user;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

    public record UserRow(UUID id, String email, String passwordHash) {
    }

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Inserts a user. Returns false when an active account already has this email
     * (the unique index decides).
     */
    public boolean insert(UUID id, String email, String passwordHash, OffsetDateTime now) {
        return jdbc.update("""
                INSERT INTO users (id, email, password_hash, created_at) VALUES (?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, id, email, passwordHash, now) == 1;
    }

    /** An active (not deleted) account with a password, by email, ignoring case. */
    public Optional<UserRow> findActiveByEmail(String email) {
        return jdbc.query("""
                SELECT id, email, password_hash FROM users
                WHERE lower(email) = lower(?) AND deleted_at IS NULL AND password_hash IS NOT NULL
                """, (rs, i) -> new UserRow(rs.getObject("id", UUID.class), rs.getString("email"),
                rs.getString("password_hash")), email).stream().findFirst();
    }

    public Optional<UserRow> findActiveById(UUID id) {
        return jdbc.query("""
                SELECT id, email, password_hash FROM users WHERE id = ? AND deleted_at IS NULL
                """, (rs, i) -> new UserRow(rs.getObject("id", UUID.class), rs.getString("email"),
                rs.getString("password_hash")), id).stream().findFirst();
    }
}
