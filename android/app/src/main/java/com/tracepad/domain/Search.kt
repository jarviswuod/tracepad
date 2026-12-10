package com.tracepad.domain

import java.time.Instant

// Local search over the current text of a note. The same rules as web/src/domain/search.ts.
// Nothing here talks to a server.
// Title, body and checklist item text match as a case-insensitive substring.
// previousVersions is never read: only the current title, body and checklist items count.
// Which notes can match depends on the page:
//   home: not trashed; archived notes only when includeArchived is set
//   archive: archived notes only, and never trashed
//   trash: trashed notes only
//   label: that label only; not trashed; archived notes only when includeArchived is set
// When page is null, a labelId selects the label page. Otherwise the search is home.

/** [checklistItems] holds the text of each item; search reads nothing else from an item. */
data class SearchText(
    val title: String?,
    val body: String?,
    val checklistItems: List<String>?,
)

data class SearchableNote(
    val id: String,
    val isArchived: Boolean,
    val trashedAt: Instant?,
    val labelIds: List<String>,
    val title: String?,
    val body: String?,
    /** The text of each checklist item. */
    val checklistItems: List<String>?,
    /** Earlier versions. Search ignores them. */
    val previousVersions: List<SearchText> = emptyList(),
)

enum class SearchPage(val value: String) {
    HOME("home"),
    ARCHIVE("archive"),
    TRASH("trash"),
    LABEL("label"),
}

data class SearchOptions(
    val query: String,
    val includeArchived: Boolean,
    /** Set on a label page. Null on home covers labeled and unlabeled notes. */
    val labelId: String?,
    /**
     * The page being searched. Null keeps the original rule:
     * the label in labelId when that is set, and home otherwise.
     */
    val page: SearchPage? = null,
)

data class SearchMatch(
    val id: String,
    /** True when the note is archived, so the card is marked "Archived". */
    val archived: Boolean,
)

private fun includesText(value: String?, needle: String): Boolean {
    if (value.isNullOrEmpty()) return false
    return value.lowercase().contains(needle)
}

private fun textMatches(note: SearchableNote, needle: String): Boolean {
    if (includesText(note.title, needle) || includesText(note.body, needle)) return true
    val items = note.checklistItems ?: return false
    return items.any { includesText(it, needle) }
}

/** Trash is a flag (web/src/domain/trash.ts `isTrashed`). */
private fun isTrashed(note: SearchableNote): Boolean = note.trashedAt != null

private fun searchPage(options: SearchOptions): SearchPage =
    options.page ?: if (options.labelId != null) SearchPage.LABEL else SearchPage.HOME

private fun onPage(note: SearchableNote, options: SearchOptions): Boolean = when (searchPage(options)) {
    SearchPage.TRASH -> isTrashed(note)
    SearchPage.ARCHIVE -> note.isArchived && !isTrashed(note)
    SearchPage.LABEL ->
        if (isTrashed(note) || options.labelId == null || options.labelId !in note.labelIds) {
            false
        } else {
            !note.isArchived || options.includeArchived
        }
    SearchPage.HOME -> !isTrashed(note) && (!note.isArchived || options.includeArchived)
}

/** Notes whose current text contains the query, in the order they were given. */
fun searchNotes(notes: List<SearchableNote>, options: SearchOptions): List<SearchMatch> {
    val needle = options.query.trim().lowercase()
    if (needle == "") return emptyList()

    val matches = mutableListOf<SearchMatch>()
    for (note in notes) {
        if (!onPage(note, options)) continue
        if (!textMatches(note, needle)) continue
        matches.add(SearchMatch(id = note.id, archived = note.isArchived))
    }
    return matches
}
