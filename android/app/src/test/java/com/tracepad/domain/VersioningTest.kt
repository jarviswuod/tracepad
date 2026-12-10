package com.tracepad.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Twin of web/src/domain/versioning.test.ts. Each test name is the web test's name.

private const val OPENED_ID = "11111111-1111-4111-8111-111111111111"

private val milk = ChecklistItem(id = "11111111-1111-4111-8111-111111111111", text = "Milk", position = 0.0)
private val bread = ChecklistItem(id = "22222222-2222-4222-8222-222222222222", text = "Bread", position = 1.0)
private val eggs = ChecklistItem(id = "33333333-3333-4333-8333-333333333333", text = "Eggs", position = 2.0)

private fun idsFrom(list: List<String>): () -> String {
    var index = 0
    return { list[index++] }
}

private fun cut(parent: String?) = VersionDecision.Cut(parentVersionId = parent)

class EmptyNoteRuleTest {
    @Test
    fun `discards a new note when the title and body are empty`() {
        for (next in listOf(NoteText(null, null), NoteText("", ""), NoteText(null, ""), NoteText("", null))) {
            assertTrue(isEmptyNote(next))
            assertEquals(
                VersionDecision.Discard,
                decideVersionCut(openedVersionId = null, opened = NoteText(null, null), next = next),
            )
        }
    }

    @Test
    fun `keeps a new note that has a title only or a body only`() {
        assertEquals(
            cut(null),
            decideVersionCut(openedVersionId = null, opened = NoteText(null, null), next = NoteText("Shopping", null)),
        )
        assertEquals(
            cut(null),
            decideVersionCut(openedVersionId = null, opened = NoteText("", ""), next = NoteText("", "Milk")),
        )
    }

    @Test
    fun `treats spaces as text, so a new note of spaces is kept`() {
        assertFalse(isEmptyNote(NoteText(" ", "")))
        assertEquals(
            cut(null),
            decideVersionCut(openedVersionId = null, opened = NoteText(null, null), next = NoteText(" ", null)),
        )
    }

    @Test
    fun `cuts a version when an existing note is cleared, and does not discard it`() {
        assertEquals(
            cut(OPENED_ID),
            decideVersionCut(openedVersionId = OPENED_ID, opened = NoteText("Shopping", "Milk"), next = NoteText("", "")),
        )
    }
}

class UnchangedTextRuleTest {
    @Test
    fun `cuts no version when the text matches the opened version`() {
        assertTrue(isUnchangedText(NoteText("Shopping", null), NoteText("Shopping", "")))
        assertEquals(
            VersionDecision.Unchanged,
            decideVersionCut(
                openedVersionId = OPENED_ID,
                opened = NoteText("Shopping", "Milk"),
                next = NoteText("Shopping", "Milk"),
            ),
        )
    }

    @Test
    fun `cuts no version when the text is changed and then changed back`() {
        val opened = NoteText("Shopping", "Milk")
        val edited = NoteText("Shopping", "Milk and bread")
        assertFalse(isUnchangedText(opened, edited))
        assertEquals(
            VersionDecision.Unchanged,
            decideVersionCut(openedVersionId = OPENED_ID, opened = opened, next = opened),
        )
    }

    @Test
    fun `cuts a version when the title or the body differs`() {
        assertEquals(
            cut(OPENED_ID),
            decideVersionCut(
                openedVersionId = OPENED_ID,
                opened = NoteText("Shopping", "Milk"),
                next = NoteText("Shopping", "Milk "),
            ),
        )
    }
}

class ParentLinkTest {
    @Test
    fun `gives the first version no parent`() {
        assertEquals(
            cut(null),
            decideVersionCut(openedVersionId = null, opened = NoteText(null, null), next = NoteText("Shopping", "Milk")),
        )
    }

    @Test
    fun `sets an edit's parent to the version that was opened`() {
        assertEquals(
            cut(OPENED_ID),
            decideVersionCut(
                openedVersionId = OPENED_ID,
                opened = NoteText("Shopping", "Milk"),
                next = NoteText("Shopping", "Bread"),
            ),
        )
    }
}

class TextAndChecklistConversionTest {
    @Test
    fun `turns each line into an item and keeps a blank line in the middle`() {
        assertEquals(
            listOf(ChecklistItem("a", "Milk", 0.0), ChecklistItem("b", "Bread", 1.0)),
            textToChecklistItems("Milk\nBread", idsFrom(listOf("a", "b"))),
        )
        assertEquals(
            listOf(ChecklistItem("a", "Milk", 0.0), ChecklistItem("b", "", 1.0), ChecklistItem("c", "Bread", 2.0)),
            textToChecklistItems("Milk\n\nBread", idsFrom(listOf("a", "b", "c"))),
        )
    }

    @Test
    fun `does not make an extra item from a trailing newline, and an empty body has no items`() {
        assertEquals(listOf(ChecklistItem("a", "Milk", 0.0)), textToChecklistItems("Milk\n", idsFrom(listOf("a", "b"))))
        assertEquals(emptyList<ChecklistItem>(), textToChecklistItems(null, idsFrom(listOf("a"))))
        assertEquals(emptyList<ChecklistItem>(), textToChecklistItems("", idsFrom(listOf("a"))))
        assertEquals(listOf(ChecklistItem("a", "  Milk", 0.0)), textToChecklistItems("  Milk", idsFrom(listOf("a"))))
    }

    @Test
    fun `turns items back into lines in position order`() {
        assertEquals(
            "Milk\nBread",
            checklistItemsToBody(listOf(ChecklistItem("b", "Bread", 1.0), ChecklistItem("a", "Milk", 0.0))),
        )
        assertNull(checklistItemsToBody(emptyList()))
        assertEquals(
            "Milk\nBread",
            checklistItemsToBody(textToChecklistItems("Milk\nBread", idsFrom(listOf("a", "b")))),
        )
    }

    @Test
    fun `cuts a version when text becomes a checklist or a checklist becomes text`() {
        val items = textToChecklistItems("Milk\nBread", idsFrom(listOf("a", "b")))
        assertEquals(
            cut(OPENED_ID),
            decideContentCut(
                openedVersionId = OPENED_ID,
                opened = TextContent("Shopping", "Milk\nBread"),
                next = ChecklistContent("Shopping", items),
            ),
        )
        assertEquals(
            cut(OPENED_ID),
            decideContentCut(
                openedVersionId = OPENED_ID,
                opened = ChecklistContent("Shopping", items),
                next = TextContent("Shopping", "Milk\nBread"),
            ),
        )
    }

    @Test
    fun `discards a new empty checklist and keeps one that has an item`() {
        assertEquals(
            VersionDecision.Discard,
            decideContentCut(
                openedVersionId = null,
                opened = TextContent(null, null),
                next = ChecklistContent(null, emptyList()),
            ),
        )
        assertEquals(
            cut(null),
            decideContentCut(
                openedVersionId = null,
                opened = ChecklistContent(null, emptyList()),
                next = ChecklistContent("Shopping", emptyList()),
            ),
        )
    }
}

class ChecklistItemEditsTest {
    private val opened = ChecklistContent("Shopping", listOf(milk, bread))

    @Test
    fun `cuts a version when an item is added, removed, reworded, or reordered`() {
        for (items in listOf(
            listOf(milk, bread, eggs),
            listOf(milk),
            listOf(milk.copy(text = "Oat milk"), bread),
            listOf(bread.copy(position = 0.0), milk.copy(position = 1.0)),
        )) {
            assertEquals(
                cut(OPENED_ID),
                decideContentCut(openedVersionId = OPENED_ID, opened = opened, next = ChecklistContent("Shopping", items)),
            )
        }
    }

    @Test
    fun `cuts no version when the items match, including after a change is undone`() {
        assertEquals(
            VersionDecision.Unchanged,
            decideContentCut(
                openedVersionId = OPENED_ID,
                opened = opened,
                next = ChecklistContent("Shopping", listOf(milk.copy(position = 5.0), bread.copy(position = 9.0))),
            ),
        )
        val reworded = ChecklistContent("Shopping", listOf(milk.copy(text = "Oat milk"), bread))
        assertEquals(cut(OPENED_ID), decideContentCut(openedVersionId = OPENED_ID, opened = opened, next = reworded))
        assertEquals(VersionDecision.Unchanged, decideContentCut(openedVersionId = OPENED_ID, opened = opened, next = opened))
    }
}

class ChecklistDisplayOrderTest {
    @Test
    fun `moves ticked items to the bottom and leaves stored positions alone`() {
        val items = listOf(milk, bread, eggs)
        assertEquals(listOf("Bread", "Eggs", "Milk"), checklistDisplayOrder(items, setOf(milk.id)).map { it.text })
        assertEquals(listOf(milk.id, bread.id, eggs.id), checklistDisplayOrder(items, emptySet()).map { it.id })
        assertEquals(listOf(0.0, 1.0, 2.0), items.map { it.position })
    }
}
