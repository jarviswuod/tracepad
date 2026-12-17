package com.tracepad.reminders;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The {@code reminders} table. One per note. */
@Entity
@Table(name = "reminders")
@Getter
@Setter
@NoArgsConstructor
public class Reminder {
    @Id
    @Column(name = "note_id")
    private UUID noteId;
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;
    @Column(name = "fire_at", nullable = false)
    private OffsetDateTime fireAt;
    @JdbcTypeCode(SqlTypes.INTERVAL_SECOND)
    @Column(name = "repeat_interval")
    private Duration repeatInterval;
    @Column(name = "last_fired_at")
    private OffsetDateTime lastFiredAt;
    @Column(name = "dismissed_at")
    private OffsetDateTime dismissedAt;
    /** The backup push already went out for this fire_at. */
    @Column(name = "push_sent_at")
    private OffsetDateTime pushSentAt;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    public Reminder(UUID noteId, UUID userId) {
        this.noteId = noteId;
        this.userId = userId;
    }
}
