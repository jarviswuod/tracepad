package com.tracepad.notes;

import java.io.Serializable;
import java.util.UUID;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Key of {@link ChecklistTick}. */
@Getter
@NoArgsConstructor
@EqualsAndHashCode
public class TickId implements Serializable {
    private UUID noteId;
    private UUID itemId;

    public TickId(UUID noteId, UUID itemId) {
        this.noteId = noteId;
        this.itemId = itemId;
    }
}
