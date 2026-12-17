package com.tracepad.domain

import java.time.Instant

// Conflicts. The same rules as web/src/domain/conflicts.ts and server/.../sync/ConflictRules.java.
// Order is server receive order, never a device clock: the edit that reaches the server first
// merges, and an edit that arrives later on a parent that is no longer current is the conflict.
// The server decides which edit conflicts. A device follows the rows it pulls, in seq order.
// Pin, labels, archive, ticks and reminders never conflict: the later change wins.
// Nothing is discarded. A pick only moves the note's current pointer.

/**
 * The parent of a version. Null for a first version and for a version that is not known:
 * Kotlin has no `undefined`, and no rule here tells the two apart.
 */
typealias ParentOf = (versionId: String) -> String?

enum class Arrival(val value: String) {
    /** The parent is the current version, or a version after it: the pointer moves here. */
    FAST_FORWARD("fast-forward"),

    /** The pointer is already at this version or past it. */
    ALREADY_CURRENT("already-current"),

    /** Built on the badged version of an open conflict: the badge moves to this one. */
    EXTENDS_CONFLICT("extends-conflict"),

    /** The parent is no longer the current version. */
    CONFLICT("conflict"),
}

/** A version id and its parent: all [parentsOf] needs from a version. */
data class VersionLink(
    val id: String,
    val parentVersionId: String?,
)

/** A history longer than this is treated as not linked, so a bad loop cannot hang. */
private const val MAX_STEPS = 100_000

/** True when `version` is `ancestor` or was built on it, however many edits later. */
fun descendsFrom(version: String?, ancestor: String?, parentOf: ParentOf): Boolean {
    if (version == null || ancestor == null) return false
    val seen = HashSet<String>()
    var at: String? = version
    while (at != null && seen.size < MAX_STEPS && at !in seen) {
        if (at == ancestor) return true
        seen.add(at)
        at = parentOf(at)
    }
    return false
}

/**
 * What a new version does to the note it belongs to.
 * [openConflictOnParent] is true when the parent is the badged version of an open conflict on this note.
 */
fun arrive(
    versionId: String,
    parentVersionId: String?,
    currentVersionId: String?,
    openConflictOnParent: Boolean,
    parentOf: ParentOf,
): Arrival {
    if (currentVersionId == null) return Arrival.FAST_FORWARD
    if (parentVersionId == null) return Arrival.ALREADY_CURRENT
    if (descendsFrom(currentVersionId, versionId, parentOf)) return Arrival.ALREADY_CURRENT
    if (descendsFrom(parentVersionId, currentVersionId, parentOf)) return Arrival.FAST_FORWARD
    return if (openConflictOnParent) Arrival.EXTENDS_CONFLICT else Arrival.CONFLICT
}

/** A version whose parent is no longer the note's current version is a conflict. */
fun isConflict(
    versionId: String,
    parentVersionId: String?,
    currentVersionId: String?,
    openConflictOnParent: Boolean,
    parentOf: ParentOf,
): Boolean {
    val arrival = arrive(versionId, parentVersionId, currentVersionId, openConflictOnParent, parentOf)
    return arrival == Arrival.CONFLICT || arrival == Arrival.EXTENDS_CONFLICT
}

/** The pointer after a note row that names `incoming`. Only a move forward is taken. */
fun pointerAfterNoteRow(incoming: String?, current: String?, parentOf: ParentOf): String? {
    if (current == null || incoming == null) return current ?: incoming
    return if (descendsFrom(incoming, current, parentOf)) incoming else current
}

/** The pointer after a pick. A note that already moved past the chosen version keeps the newer text. */
fun pointerAfterPick(chosen: String, current: String?, parentOf: ParentOf): String =
    if (current != null && descendsFrom(current, chosen, parentOf)) current else chosen

/** While a conflict is open the merged edit is current, or an edit made after it. */
fun pointerWhileOpen(conflict: Conflict, current: String?, parentOf: ParentOf): String =
    if (current != null && descendsFrom(current, conflict.mergedVersionId, parentOf)) {
        current
    } else {
        conflict.mergedVersionId
    }

/** Where a conflict row leaves the note's pointer. */
fun pointerAfterConflict(conflict: Conflict, current: String?, parentOf: ParentOf): String {
    if (conflict.resolvedAt != null && conflict.chosenVersionId != null) {
        return pointerAfterPick(conflict.chosenVersionId, current, parentOf)
    }
    return pointerWhileOpen(conflict, current, parentOf)
}

/** The conflict the note's badge stands for: the newest one still open. Null when none is. */
fun openConflict(conflicts: List<Conflict>): Conflict? {
    var found: Conflict? = null
    for (conflict in conflicts) {
        if (conflict.resolvedAt != null) continue
        if (found == null || conflict.detectedAt > found.detectedAt) found = conflict
    }
    return found
}

/** A lookup over versions the device holds. */
fun parentsOf(versions: List<VersionLink>): ParentOf {
    val parents = versions.associate { it.id to it.parentVersionId }
    return { versionId -> parents[versionId] }
}

/**
 * An edit that reached the server after the note was trashed. Both happen: the note stays in the trash
 * with the new version, and the trash card asks "Restore?". Both times are the server's, so a wrong
 * device clock can't change the answer.
 */
fun editedAfterTrash(trashedAt: Instant?, serverUpdatedAt: Instant?, currentReceivedAt: Instant?): Boolean {
    if (trashedAt == null || serverUpdatedAt == null || currentReceivedAt == null) return false
    return currentReceivedAt > serverUpdatedAt
}
