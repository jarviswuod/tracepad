package com.tracepad.sync;

import java.time.OffsetDateTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The {@code sync_state} table: how far one device has synced. */
@Entity
@Table(name = "sync_state")
@Getter
@Setter
@NoArgsConstructor
public class SyncState {
    @Id
    @Column(name = "device_id")
    private UUID deviceId;
    @Column(name = "user_id", nullable = false)
    private UUID userId;
    @Column(name = "last_pulled_seq", nullable = false)
    private long lastPulledSeq;
    @Column(name = "last_push_at")
    private OffsetDateTime lastPushAt;
    @Column(name = "last_pull_at")
    private OffsetDateTime lastPullAt;

    public SyncState(UUID deviceId, UUID userId) {
        this.deviceId = deviceId;
        this.userId = userId;
    }
}
