package com.tracepad.ui.history

import com.tracepad.data.local.HistoryEventEntity
import com.tracepad.data.local.NoteVersionEntity
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.HistoryEventType
import com.tracepad.domain.NoteKind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import com.tracepad.ui.TracepadDarkExtraColors
import com.tracepad.ui.TracepadLightExtraColors
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class HistoryLogicTest {
    private val t0 = Instant.parse("2025-03-01T08:00:00Z")

    private fun version(id: String, seconds: Long, title: String? = null, body: String? = null, device: String = "d1") =
        NoteVersionEntity(
            id = id, noteId = "n1", parentVersionId = null, deviceId = device, kind = NoteKind.TEXT,
            title = title, body = body, checklistItems = null, createdAt = t0.plusSeconds(seconds), receivedAt = null,
        )

    private fun event(id: String, seconds: Long, type: HistoryEventType, device: String? = "d1") =
        HistoryEventEntity(id, "n1", device, type, null, t0.plusSeconds(seconds))

    @Test
    fun timelineMixesVersionsAndEntriesNewestFirst() {
        val entries = mergeTimeline(
            versions = listOf(version("v1", 0), version("v2", 20)),
            events = listOf(event("e1", 10, HistoryEventType.PINNED), event("e2", 20, HistoryEventType.TRASHED)),
        )
        // v2 and e2 share a time; the larger id comes first.
        assertEquals(listOf("v2", "e2", "e1", "v1"), entries.map { it.id })
    }

    @Test
    fun labelsDevicesAndTimes() {
        assertEquals("Pinned", historyEventLabel(HistoryEventType.PINNED))
        assertEquals("Label removed", historyEventLabel(HistoryEventType.LABEL_REMOVED))
        assertEquals("This device", deviceLabel("d1", "d1"))
        assertEquals("Server", deviceLabel(null, "d1"))
        assertEquals("d2", deviceLabel("d2", "d1"))
        assertEquals("1 Mar 2025, 08:00 UTC", formatHistoryTime(t0))
    }

    @Test
    fun previewsJoinTitleAndBody() {
        assertEquals("Groceries: Milk Eggs", versionPreview(version("v", 0, "Groceries", "Milk\nEggs")))
        assertEquals("Empty note", versionPreview(version("v", 0)))
        val long = versionPreview(version("v", 0, body = "x".repeat(100)))
        assertEquals(80, long.length)
        val checklist = version("v", 0, "List").copy(
            kind = NoteKind.CHECKLIST,
            checklistItems = listOf(ChecklistItem("b", "Two", 1.0), ChecklistItem("a", "One", 0.0)),
        )
        assertEquals("List: One Two", versionPreview(checklist))
    }

    @Test
    fun compareMarksAddedAndRemovedWords() {
        val diff = compareText("buy milk and eggs", "buy oat milk and bread")
        assertEquals("buy milk and eggs", diff.older.joinToString("") { it.text })
        assertEquals("buy oat milk and bread", diff.newer.joinToString("") { it.text })
        assertEquals(listOf("eggs"), diff.older.filter { it.mark == DiffMark.REMOVED }.map { it.text })
        assertEquals(listOf("oat", "bread"), diff.newer.filter { it.mark == DiffMark.ADDED }.map { it.text.trim() })
        assertEquals(emptyList<DiffPiece>(), diff.older.filter { it.mark == DiffMark.ADDED })
        assertEquals(emptyList<DiffPiece>(), diff.newer.filter { it.mark == DiffMark.REMOVED })
    }

    @Test
    fun compareHandlesEmptyAndEqualText() {
        assertEquals(SideBySideDiff(emptyList(), listOf(DiffPiece("new text", DiffMark.ADDED))), compareText("", "new text"))
        assertEquals(SideBySideDiff(listOf(DiffPiece("old", DiffMark.REMOVED)), emptyList()), compareText("old", ""))
        val same = compareText("same words", "same words")
        assertEquals(listOf(DiffPiece("same words", DiffMark.SAME)), same.older)
        assertEquals(same.older, same.newer)
    }

    @Test
    fun compareVersionsPutsOlderOnTheLeft() {
        val older = version("v1", 0, "Title", "one")
        val newer = version("v2", 10, "Title", "one two")
        val (left, right) = orderVersions(newer, older)
        assertEquals("v1", left.id)
        assertEquals("v2", right.id)
        val diff = compareVersions(left, right)
        assertEquals(listOf(DiffPiece("Title", DiffMark.SAME)), diff.title.newer)
        assertEquals(listOf(DiffPiece("one", DiffMark.SAME), DiffPiece(" two", DiffMark.ADDED)), diff.body.newer)
    }

    @Test
    fun diffTextColorsAddedGreenAndRemovedRed() {
        val newer = diffText(compareText("a b", "a c b").newer, TracepadLightExtraColors)
        assertEquals("a c b", newer.text)
        val added = newer.spanStyles.single()
        assertEquals(SpanStyle(color = Color(0xFF0B8043), background = Color(0xFFE6F4EA)), added.item)
        assertEquals("c", newer.text.substring(added.start, added.end).trim())
        val older = diffText(compareText("a x b", "a b").older, TracepadLightExtraColors)
        val removed = older.spanStyles.single()
        assertEquals(SpanStyle(color = Color(0xFFC5221F), background = Color(0xFFFCE8E6)), removed.item)
        assertEquals("x", older.text.substring(removed.start, removed.end).trim())
    }
    @Test
    fun diffTextUsesTheDarkShadesInDark() {
        val newer = diffText(compareText("a b", "a c b").newer, TracepadDarkExtraColors)
        assertEquals(
            SpanStyle(color = Color(0xFF81C995), background = Color(0xFF81C995).copy(alpha = 0.16f)),
            newer.spanStyles.single().item,
        )
        val older = diffText(compareText("a x b", "a b").older, TracepadDarkExtraColors)
        assertEquals(
            SpanStyle(color = Color(0xFFF28B82), background = Color(0xFFF28B82).copy(alpha = 0.16f)),
            older.spanStyles.single().item,
        )
    }
}
