package com.tracepad.auth;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeviceRepository extends JpaRepository<Device, UUID> {
    /** True when the device exists and belongs to this user. */
    boolean existsByIdAndUserId(UUID id, UUID userId);


    /**
     * Creates the device, or refreshes its name, platform and last_seen_at when it
     * already belongs to this user. Returns 0 when another user owns the id. One
     * statement, so two requests with the same new device id cannot both insert.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            INSERT INTO devices (id, user_id, name, platform, created_at, last_seen_at)
            VALUES (:id, :userId, :name, :platform, :now, :now)
            ON CONFLICT (id) DO UPDATE
              SET name = EXCLUDED.name, platform = EXCLUDED.platform, last_seen_at = EXCLUDED.last_seen_at
              WHERE devices.user_id = EXCLUDED.user_id
            """)
    int register(@Param("id") UUID id, @Param("userId") UUID userId, @Param("name") String name,
            @Param("platform") String platform, @Param("now") OffsetDateTime now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Device d set d.lastSeenAt = :now where d.id = :id")
    void touch(@Param("id") UUID id, @Param("now") OffsetDateTime now);
}
