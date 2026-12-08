package com.tracepad.sync;

import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * When an edit is a conflict, and where a note's current pointer may move. The
 * same
 * rules as web/src/domain/conflicts.ts. Order is server receive order: the edit
 * that
 * reaches the server first merges, and the one that arrives later is the
 * conflict.
 * Nothing here touches the database; {@code parentOf} answers "which version is
 * this
 * one's parent".
 */
final class ConflictRules {
    private ConflictRules() {
    }

    /** What arriving at the server does to one new version. */
    enum Arrival {
        /**
         * The parent is the current version, or a version after it: the pointer moves
         * here.
         */
        FAST_FORWARD,
        /** The pointer is already at this version or past it. Nothing moves. */
        ALREADY_CURRENT,
        /**
         * Built on a badged version that is still open: the badge moves to this one.
         */
        EXTENDS_CONFLICT,
        /** The parent is no longer the current version: a new conflict. */
        CONFLICT
    }

    /**
     * A history longer than this is treated as not linked, so a bad loop can't hang
     * a push.
     */
    private static final int MAX_STEPS = 100_000;

    /**
     * True when {@code version} is {@code ancestor} or was built on it, however
     * many edits later.
     */
    static boolean descendsFrom(UUID version, UUID ancestor, Function<UUID, Optional<UUID>> parentOf) {
        if (version == null || ancestor == null) {
            return false;
        }
        Set<UUID> seen = new HashSet<>();
        UUID at = version;
        while (at != null && seen.size() < MAX_STEPS && seen.add(at)) {
            if (at.equals(ancestor)) {
                return true;
            }
            at = parentOf.apply(at).orElse(null);
        }
        return false;
    }

    /**
     * @param openConflictOnParent true when the parent is the badged version of an
     *                             open conflict on this note
     */
    static Arrival arrive(UUID version, UUID parent, UUID current, boolean openConflictOnParent,
            Function<UUID, Optional<UUID>> parentOf) {
        if (current == null || parent == null) {
            // A note's first version, or a note that has no text yet.
            return current == null ? Arrival.FAST_FORWARD : Arrival.ALREADY_CURRENT;
        }
        if (descendsFrom(current, version, parentOf)) {
            return Arrival.ALREADY_CURRENT;
        }
        if (descendsFrom(parent, current, parentOf)) {
            return Arrival.FAST_FORWARD;
        }
        return openConflictOnParent ? Arrival.EXTENDS_CONFLICT : Arrival.CONFLICT;
    }

    /**
     * The pointer after a note row that names {@code incoming}. Only a move forward
     * from the
     * current version is taken. A row built on an older or a badged version keeps
     * the current one.
     */
    static UUID pointerAfterNoteRow(UUID incoming, UUID current, Function<UUID, Optional<UUID>> parentOf) {
        if (current == null || incoming == null) {
            return current == null ? incoming : current;
        }
        return descendsFrom(incoming, current, parentOf) ? incoming : current;
    }

    /**
     * The pointer after a pick. Picking a version the note has already moved past
     * keeps the
     * newer text, so a pick never rolls back an edit made after it.
     */
    static UUID pointerAfterPick(UUID chosen, UUID current, Function<UUID, Optional<UUID>> parentOf) {
        return descendsFrom(current, chosen, parentOf) ? current : chosen;
    }
}
