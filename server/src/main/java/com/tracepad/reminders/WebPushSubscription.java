package com.tracepad.reminders;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.tracepad.common.AssignedId;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/**
 * The {@code web_push_subscriptions} table. Where the backup push goes for one
 * browser.
 */
@Entity
@Table(name = "web_push_subscriptions")
@Getter
public class WebPushSubscription extends AssignedId {

    @Id
    private UUID id;

    @Column(name = "device_id", nullable = false)
    private UUID deviceId;

    @Column(nullable = false)
    private String endpoint;

    @Column(nullable = false)
    private String p256dh;

    @Column(nullable = false)
    private String auth;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    protected WebPushSubscription() {
    }

    WebPushSubscription(UUID id, UUID deviceId, String endpoint, String p256dh, String auth,
            OffsetDateTime createdAt) {
        this.id = id;
        this.deviceId = deviceId;
        this.endpoint = endpoint;
        this.p256dh = p256dh;
        this.auth = auth;
        this.createdAt = createdAt;
    }
}
