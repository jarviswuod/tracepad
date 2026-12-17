package com.tracepad.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

// Twin of web/src/domain/conflicts.test.ts. Each test name is the web test's name.

// v1 is the first version. Laptop: v1 -> v2 -> v4. Phone: v1 -> v3 -> v5. Tablet: v1 -> v6.
private val parentOf = parentsOf(
    listOf(
        VersionLink("v1", null),
        VersionLink("v2", "v1"),
        VersionLink("v3", "v1"),
        VersionLink("v4", "v2"),
        VersionLink("v5", "v3"),
        VersionLink("v6", "v1"),
    ),
)

private fun at(text: String): Instant = Instant.parse(text)

private fun conflict(
    id: String = "c1",
    detectedAt: Instant = at("2025-03-03T11:00:01Z"),
    resolvedAt: Instant? = null,
    chosenVersionId: String? = null,
) = Conflict(
    id = id,
    noteId = "n1",
    mergedVersionId = "v2",
    conflictingVersionId = "v3",
    detectedAt = detectedAt,
    resolvedAt = resolvedAt,
    chosenVersionId = chosenVersionId,
)

private fun arriveOn(
    versionId: String,
    parentVersionId: String?,
    currentVersionId: String?,
    openConflictOnParent: Boolean = false,
) = arrive(versionId, parentVersionId, currentVersionId, openConflictOnParent, parentOf)

private fun isConflictOn(versionId: String, parentVersionId: String?, currentVersionId: String?) =
    isConflict(versionId, parentVersionId, currentVersionId, openConflictOnParent = false, parentOf = parentOf)

class DetectionTest {
    @Test
    fun `an edit of the current version moves the pointer`() {
        assertEquals(Arrival.FAST_FORWARD, arriveOn("v2", "v1", "v1"))
        assertFalse(isConflictOn("v2", "v1", "v1"))
    }

    @Test
    fun `a version whose parent is no longer current is a conflict`() {
        assertTrue(isConflictOn("v3", "v1", "v2"))
    }

    @Test
    fun `a third device on the same parent is another conflict`() {
        assertEquals(Arrival.CONFLICT, arriveOn("v6", "v1", "v2"))
    }

    @Test
    fun `more edits on the badged side move the badge`() {
        assertEquals(Arrival.EXTENDS_CONFLICT, arriveOn("v5", "v3", "v2", openConflictOnParent = true))
    }

    @Test
    fun `a version the pointer already passed is not a conflict`() {
        assertEquals(Arrival.ALREADY_CURRENT, arriveOn("v2", "v1", "v4"))
    }

    @Test
    fun `a first version is never a conflict`() {
        assertEquals(Arrival.FAST_FORWARD, arriveOn("v1", null, null))
    }

    @Test
    fun `a loop in the tree ends`() {
        val loop = parentsOf(listOf(VersionLink("a", "b"), VersionLink("b", "a")))
        assertFalse(descendsFrom("a", "v1", loop))
    }
}

class PointerTest {
    @Test
    fun `a note row only moves forward, so a pin with an older pointer keeps the newer text`() {
        assertEquals("v2", pointerAfterNoteRow("v2", "v1", parentOf))
        assertEquals("v2", pointerAfterNoteRow("v1", "v2", parentOf))
        assertEquals("v2", pointerAfterNoteRow("v3", "v2", parentOf))
    }

    @Test
    fun `while a conflict is open the merged edit is current on every device`() {
        // The phone was showing its own edit.
        assertEquals("v2", pointerAfterConflict(conflict(), "v3", parentOf))
        // The laptop kept editing after the merge.
        assertEquals("v4", pointerAfterConflict(conflict(), "v4", parentOf))
    }

    @Test
    fun `a pick moves the pointer, and the later pick wins when picks are applied in receive order`() {
        val first = conflict(resolvedAt = at("2025-03-03T12:00:00Z"), chosenVersionId = "v3")
        val later = conflict(resolvedAt = at("2025-03-03T11:00:00Z"), chosenVersionId = "v2")
        var current = "v2"
        current = pointerAfterConflict(first, current, parentOf)
        assertEquals("v3", current)
        current = pointerAfterConflict(later, current, parentOf)
        assertEquals("v2", current)
    }

    @Test
    fun `picking the merged side keeps an edit made after it`() {
        assertEquals("v4", pointerAfterPick("v2", "v4", parentOf))
    }
}

class BadgeTest {
    @Test
    fun `shows the newest open conflict and ignores resolved ones`() {
        assertNull(openConflict(emptyList()))
        // The web test uses "x" for resolvedAt; any time marks the conflict resolved.
        assertNull(openConflict(listOf(conflict(resolvedAt = at("2025-03-03T12:00:00Z"), chosenVersionId = "v2"))))
        val newer = conflict(id = "c2", detectedAt = at("2025-03-04T00:00:00Z"))
        assertEquals("c2", openConflict(listOf(conflict(), newer))?.id)
    }
}

class EditAfterTrashTest {
    private val trashedAt = at("2025-03-03T10:00:00Z")
    private val serverUpdatedAt = at("2025-03-03T10:00:01Z")

    @Test
    fun `is true when the current version reached the server after the trash did`() {
        assertTrue(editedAfterTrash(trashedAt, serverUpdatedAt, at("2025-03-03T11:00:00Z")))
    }

    @Test
    fun `is false for a version from before the trash, a note out of the trash, or one not yet synced`() {
        assertFalse(editedAfterTrash(trashedAt, serverUpdatedAt, at("2025-03-03T09:00:00Z")))
        assertFalse(editedAfterTrash(null, serverUpdatedAt, at("2025-03-03T11:00:00Z")))
        assertFalse(editedAfterTrash(trashedAt, serverUpdatedAt, null))
        assertFalse(editedAfterTrash(trashedAt, null, at("2025-03-03T11:00:00Z")))
    }
}
