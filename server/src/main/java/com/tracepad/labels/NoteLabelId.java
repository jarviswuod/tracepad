package com.tracepad.labels;

import java.io.Serializable;
import java.util.UUID;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Key of {@link NoteLabel}. */
@Getter
@NoArgsConstructor
@EqualsAndHashCode
public class NoteLabelId implements Serializable {
    private UUID noteId;
    private UUID labelId;

    public NoteLabelId(UUID noteId, UUID labelId) {
        this.noteId = noteId;
        this.labelId = labelId;
    }
}
