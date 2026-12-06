package com.tracepad.auth;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class DeviceRepository {

    private final JdbcTemplate jdbc;

    DeviceRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Creates the device, or refreshes its name, platform and last_seen_at when it
     * already
     * belongs to this user. Returns false when another user owns the id.
     */
    boolean register(UUID id, UUID userId, String name, String platform, OffsetDateTime now) {
        return jdbc.update("""
                INSERT INTO devices (id, user_id, name, platform, created_at, last_seen_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (id) DO UPDATE
                  SET name = EXCLUDED.name, platform = EXCLUDED.platform, last_seen_at = EXCLUDED.last_seen_at
                  WHERE devices.user_id = EXCLUDED.user_id
                """, id, userId, name, platform, now, now) == 1;
    }

    void touch(UUID id, OffsetDateTime now) {
        jdbc.update("UPDATE devices SET last_seen_at = ? WHERE id = ?", now, id);
    }
}
