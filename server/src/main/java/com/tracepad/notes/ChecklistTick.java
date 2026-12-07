package com.tracepad.notes;

import java.time.OffsetDateTime;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** The {@code checklist_ticks} table. Ticks live on the note, so ticking cuts no version. */
@Entity
@Table(name = "checklist_ticks")
@IdClass(TickId.class)
@Getter
@Setter
@NoArgsConstructor
public class ChecklistTick {
    @Id
    @Column(name = "note_id")
    private UUID noteId;
    @Id
    @Column(name = "item_id")
    private UUID itemId;
    @Column(nullable = false)
    private boolean ticked;
    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    public ChecklistTick(UUID noteId, UUID itemId) {
        this.noteId = noteId;
        this.itemId = itemId;
    }
}
