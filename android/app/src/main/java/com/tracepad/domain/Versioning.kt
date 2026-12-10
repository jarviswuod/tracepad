package com.tracepad.domain

// When a version is cut. The same rules as web/src/domain/versioning.ts.
// A brand-new note with no title and no body (or only empty checklist items) is thrown away.
// Text that matches the version you opened is not a new state, including when
// an edit is typed and then changed back. Null and "" are the same empty field.
// The first version has no parent. An edit's parent is the version that was opened.
// Turning text into a checklist, or back, is a new state. So is adding, removing,
// rewording, or reordering items. A tick is not part of this comparison.

data class NoteText(
    val title: String?,
    val body: String?,
)

sealed interface NoteContent {
    val kind: NoteKind
    val title: String?
}

data class TextContent(
    override val title: String?,
    val body: String?,
) : NoteContent {
    override val kind: NoteKind get() = NoteKind.TEXT
}

data class ChecklistContent(
    override val title: String?,
    val items: List<ChecklistItem>,
) : NoteContent {
    override val kind: NoteKind get() = NoteKind.CHECKLIST
}

sealed interface VersionDecision {
    data object Discard : VersionDecision

    data object Unchanged : VersionDecision

    data class Cut(val parentVersionId: String?) : VersionDecision
}

/** Empty fields are stored as null. A field of only "" is empty; spaces are text. */
fun normalizeField(value: String?): String? = if (value.isNullOrEmpty()) null else value

fun normalizeNoteText(text: NoteText): NoteText =
    NoteText(title = normalizeField(text.title), body = normalizeField(text.body))

/**
 * Lines of a text body. A trailing newline is the end of the last line, not an extra item.
 * A blank line between lines is kept.
 */
fun textLines(body: String?): List<String> {
    if (body.isNullOrEmpty()) return emptyList()
    val lines = body.split("\n").toMutableList()
    if (lines.last() == "") lines.removeAt(lines.lastIndex)
    return lines
}

/** Each line becomes an item, in order. The caller supplies a new id per line. */
fun textToChecklistItems(body: String?, makeId: () -> String): List<ChecklistItem> =
    textLines(body).mapIndexed { position, text ->
        ChecklistItem(id = makeId(), text = text, position = position.toDouble())
    }

/** Stable order: position, then id. Positions are rewritten 0, 1, 2, … so only the order matters. */
fun normalizeChecklistItems(items: List<ChecklistItem>): List<ChecklistItem> =
    items
        .sortedWith { a, b ->
            when {
                a.position < b.position -> -1
                a.position > b.position -> 1
                else -> a.id.compareTo(b.id)
            }
        }
        .mapIndexed { position, item -> ChecklistItem(id = item.id, text = item.text, position = position.toDouble()) }

/** Items become lines, in position order. No items is an empty body. */
fun checklistItemsToBody(items: List<ChecklistItem>): String? {
    val ordered = normalizeChecklistItems(items)
    if (ordered.isEmpty()) return null
    val body = ordered.joinToString("\n") { it.text }
    return if (body == "") null else body
}

/** Same items, in the same order, with the same words. Position gaps do not count. */
fun sameChecklistItems(a: List<ChecklistItem>, b: List<ChecklistItem>): Boolean {
    val left = normalizeChecklistItems(a)
    val right = normalizeChecklistItems(b)
    if (left.size != right.size) return false
    return left.indices.all { left[it].id == right[it].id && left[it].text == right[it].text }
}

fun isEmptyNote(text: NoteText): Boolean {
    val normalized = normalizeNoteText(text)
    return normalized.title == null && normalized.body == null
}

/** A checklist is empty when the title is empty and every item's text is empty. */
fun isEmptyContent(content: NoteContent): Boolean = when (content) {
    is TextContent -> isEmptyNote(NoteText(title = content.title, body = content.body))
    is ChecklistContent ->
        normalizeField(content.title) == null && content.items.all { normalizeField(it.text) == null }
}

fun isUnchangedText(opened: NoteText, next: NoteText): Boolean =
    isUnchangedContent(TextContent(opened.title, opened.body), TextContent(next.title, next.body))

fun isUnchangedContent(opened: NoteContent, next: NoteContent): Boolean {
    if (opened.kind != next.kind) return false
    if (normalizeField(opened.title) != normalizeField(next.title)) return false
    if (opened is TextContent && next is TextContent) {
        return normalizeField(opened.body) == normalizeField(next.body)
    }
    if (opened is ChecklistContent && next is ChecklistContent) {
        return sameChecklistItems(opened.items, next.items)
    }
    return false
}

/**
 * openedVersionId is null only when the note has no version yet.
 * Discard applies only then: emptying an existing note is an edit, so it is kept.
 */
fun decideVersionCut(openedVersionId: String?, opened: NoteText, next: NoteText): VersionDecision =
    decideContentCut(
        openedVersionId = openedVersionId,
        opened = TextContent(opened.title, opened.body),
        next = TextContent(next.title, next.body),
    )

fun decideContentCut(openedVersionId: String?, opened: NoteContent, next: NoteContent): VersionDecision {
    if (openedVersionId == null && isEmptyContent(next)) return VersionDecision.Discard
    if (isUnchangedContent(opened, next)) return VersionDecision.Unchanged
    return VersionDecision.Cut(parentVersionId = openedVersionId)
}

/**
 * Unticked items stay in position order. Ticked items follow them, still in position order.
 * Ticking does not change the stored positions.
 */
fun checklistDisplayOrder(items: List<ChecklistItem>, ticked: Set<String>): List<ChecklistItem> {
    val (done, open) = normalizeChecklistItems(items).partition { it.id in ticked }
    return open + done
}

/** The words a card or a history row shows. Checklist items are lines, in position order. */
fun displayedBody(kind: NoteKind, body: String?, checklistItems: List<ChecklistItem>?): String? =
    if (kind == NoteKind.CHECKLIST) checklistItemsToBody(checklistItems.orEmpty()) else body
