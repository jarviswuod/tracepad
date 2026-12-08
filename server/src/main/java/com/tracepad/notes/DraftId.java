package com.tracepad.notes;

import java.io.Serializable;
import java.util.UUID;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Key of {@link Draft}: the note and the device that is typing. */
@Getter
@NoArgsConstructor
@EqualsAndHashCode
public class DraftId implements Serializable {
    private UUID noteId;
    private UUID deviceId;

    public DraftId(UUID noteId, UUID deviceId) {
        this.noteId = noteId;
        this.deviceId = deviceId;
    }
}
