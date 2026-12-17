package com.tracepad.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.Instant

// Twin of web/src/domain/search.test.ts. Each test name is the web test's name.

private val trashed: Instant = Instant.parse("2026-11-24T12:00:00.000Z")

private fun note(
    id: String = "note",
    isArchived: Boolean = false,
    trashedAt: Instant? = null,
    labelIds: List<String> = emptyList(),
    title: String? = null,
    body: String? = null,
    checklistItems: List<String>? = null,
    previousVersions: List<SearchText> = emptyList(),
) = SearchableNote(id, isArchived, trashedAt, labelIds, title, body, checklistItems, previousVersions)

private fun search(
    notes: List<SearchableNote>,
    query: String = "apple",
    includeArchived: Boolean = false,
    labelId: String? = null,
    page: SearchPage? = null,
) = searchNotes(notes, SearchOptions(query, includeArchived, labelId, page))

private fun List<SearchMatch>.ids() = map { it.id }

class SearchNotesTest {
    @Test
    fun `matches title, body and checklist items without caring about case`() {
        val notes = listOf(
            note(id = "title", title = "APPLE pie"),
            note(id = "body", body = "a green Apple"),
            note(id = "item", title = "Shopping", checklistItems = listOf("Bread", "apple sauce")),
            note(id = "other", title = "Berries", body = "Pears", checklistItems = listOf("Milk")),
        )
        assertEquals(listOf("title", "body", "item"), search(notes).ids())
        assertEquals(listOf("title", "body", "item"), search(notes, query = "  ApPlE  ").ids())
        assertEquals(listOf("other"), search(notes, query = "milk").ids())
    }

    @Test
    fun `ignores older versions and matches only the current text`() {
        val current = note(
            id = "edited",
            title = "Shopping",
            body = null,
            checklistItems = listOf("Milk"),
            previousVersions = listOf(
                SearchText("secret title", "secret body", listOf("secret item")),
                SearchText(null, "apple", null),
            ),
        )
        assertEquals(emptyList<SearchMatch>(), search(listOf(current), query = "secret"))
        assertEquals(emptyList<SearchMatch>(), search(listOf(current), query = "apple"))
        assertEquals(listOf(SearchMatch("edited", false)), search(listOf(current), query = "milk"))
    }

    @Test
    fun `leaves archived notes out unless the switch is on, and marks those it includes`() {
        val notes = listOf(note(id = "open", title = "Apple"), note(id = "filed", title = "apple", isArchived = true))
        assertEquals(listOf(SearchMatch("open", false)), search(notes))
        assertEquals(
            listOf(SearchMatch("open", false), SearchMatch("filed", true)),
            search(notes, includeArchived = true),
        )
    }

    @Test
    fun `never includes a trashed note`() {
        val notes = listOf(
            note(id = "bin", title = "Apple", trashedAt = trashed),
            note(id = "filed-bin", title = "Apple", isArchived = true, trashedAt = trashed, labelIds = listOf("work")),
            note(id = "open", title = "Apple"),
        )
        assertEquals(emptyList<SearchMatch>(), search(notes, includeArchived = true, labelId = "work"))
        assertEquals(listOf(SearchMatch("open", false)), search(notes, includeArchived = true))
    }

    @Test
    fun `stays inside one label, and covers labeled and unlabeled notes when no label is open`() {
        val notes = listOf(
            note(id = "work", title = "Apple", labelIds = listOf("work")),
            note(id = "both", title = "Apple", labelIds = listOf("home", "work")),
            note(id = "home", title = "Apple", labelIds = listOf("home"), isArchived = true),
            note(id = "plain", title = "Apple"),
        )
        assertEquals(listOf("work", "both"), search(notes, labelId = "work").ids())
        assertEquals(listOf(SearchMatch("both", false)), search(notes, labelId = "home"))
        assertEquals(
            listOf(SearchMatch("both", false), SearchMatch("home", true)),
            search(notes, labelId = "home", includeArchived = true),
        )
        assertEquals(listOf("work", "both", "plain"), search(notes).ids())
    }

    @Test
    fun `finds one word only among that page's notes`() {
        val notes = listOf(
            note(id = "open", title = "Apple"),
            note(id = "filed", title = "apple", isArchived = true),
            note(id = "bin", title = "APPLE", trashedAt = trashed),
            note(id = "filed-bin", title = "Apple", isArchived = true, trashedAt = trashed, labelIds = listOf("work")),
            note(id = "work", title = "Apple", labelIds = listOf("work")),
            note(id = "work-filed", title = "Apple", labelIds = listOf("work"), isArchived = true),
            note(id = "home-label", title = "Apple", labelIds = listOf("home")),
            note(id = "pear", title = "Pear"),
            note(
                id = "old-filed",
                title = "Pear",
                isArchived = true,
                previousVersions = listOf(SearchText("Apple", null, null)),
            ),
            note(id = "bin-item", title = "Shopping", trashedAt = trashed, checklistItems = listOf("apple sauce")),
        )
        assertEquals(listOf("open", "work", "home-label"), search(notes, page = SearchPage.HOME).ids())
        assertEquals(
            listOf("open", "filed", "work", "work-filed", "home-label"),
            search(notes, page = SearchPage.HOME, includeArchived = true).ids(),
        )
        assertEquals(listOf("filed", "work-filed"), search(notes, page = SearchPage.ARCHIVE).ids())
        assertEquals(listOf("filed", "work-filed"), search(notes, page = SearchPage.ARCHIVE, query = "APPLE").ids())
        assertFalse(search(notes, page = SearchPage.ARCHIVE, query = "apple").any { it.id == "old-filed" })
        assertEquals(listOf("bin", "filed-bin", "bin-item"), search(notes, page = SearchPage.TRASH).ids())
        assertEquals(listOf("work"), search(notes, page = SearchPage.LABEL, labelId = "work").ids())
        assertEquals(
            listOf("work", "work-filed"),
            search(notes, page = SearchPage.LABEL, labelId = "work", includeArchived = true).ids(),
        )
        assertEquals(listOf("home-label"), search(notes, page = SearchPage.LABEL, labelId = "home").ids())
        assertEquals(
            listOf("home-label"),
            search(notes, page = SearchPage.LABEL, labelId = "home", includeArchived = true).ids(),
        )
    }

    @Test
    fun `matches nothing for an empty query`() {
        val notes = listOf(note(id = "open", title = "Apple"))
        assertEquals(emptyList<SearchMatch>(), search(notes, query = ""))
        assertEquals(emptyList<SearchMatch>(), search(notes, query = "   "))
    }
}
