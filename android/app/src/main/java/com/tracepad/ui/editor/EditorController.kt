package com.tracepad.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tracepad.data.local.CommitResult
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.OpenedNote
import com.tracepad.data.local.ReminderEntity
import com.tracepad.data.local.draftContent
import com.tracepad.data.local.versionContent
import com.tracepad.domain.ChecklistContent
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.NoteContent
import com.tracepad.domain.TextContent
import com.tracepad.domain.checklistDisplayOrder
import com.tracepad.domain.checklistItemsToBody
import com.tracepad.domain.isUnchangedContent
import com.tracepad.domain.normalizeChecklistItems
import com.tracepad.domain.refusalForFireAt
import com.tracepad.domain.textToChecklistItems
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.UUID

/** A draft is saved this long after the last keystroke, as on the web. */
const val DRAFT_DEBOUNCE_MS = 5_000L

/** Grey while keystrokes are unsaved. A ring while saved but not synced. Gone once both are done. */
enum class SavingDotState { UNSAVED, PENDING, SAVED }

fun savingDotState(hasUnsavedKeystrokes: Boolean, hasPendingOutbox: Boolean): SavingDotState = when {
    hasUnsavedKeystrokes -> SavingDotState.UNSAVED
    hasPendingOutbox -> SavingDotState.PENDING
    else -> SavingDotState.SAVED
}

/**
 * The open note. The text lives here, in Compose state, and only the editor writes it, so typing
 * never waits on a save or a sync. Saves run in [scope] one after another and read the text as it is
 * when they start. [scope] outlives the screen, so the version cut on leaving is always written.
 *
 * Checklist item edits are text edits: they cut a version on leaving. Turning the note into a checklist,
 * or back, cuts a version right away. Ticks, pin, color, labels and reminders cut none; a note that has never been
 * saved gets its first version before one of them is written, since they belong to a note row.
 * A new note can start as a checklist; its first version is cut the same way as a text note's.
 */
class EditorController(
    private val repository: NoteRepository,
    private val scope: CoroutineScope,
    val noteId: String,
    val deviceId: String,
    opened: OpenedNote,
    private val debounceMs: Long = DRAFT_DEBOUNCE_MS,
    private val newItemId: () -> String = { UUID.randomUUID().toString() },
    startAsChecklist: Boolean = false,
) {
    private var openedVersionId: String? = opened.base?.id

    /**
     * What a new note starts as: empty text, or, from the create menu's "List", a checklist with one empty
     * item. Only in memory: it writes nothing and cuts no version, so an untouched one is still thrown away.
     */
    private val blank: NoteContent =
        if (startAsChecklist) ChecklistContent(null, listOf(ChecklistItem(newItemId(), "", 0.0))) else TextContent(null, null)
    private var openedContent: NoteContent = opened.base?.let(::versionContent) ?: blank
    private val start: NoteContent = opened.draft?.let(::draftContent) ?: openedContent

    /** True for a new note with no draft, which opens with the cursor in its body or first item. */
    val opensBlank: Boolean = opened.base == null && opened.draft == null

    var title by mutableStateOf(start.title.orEmpty())
        private set
    var body by mutableStateOf((start as? TextContent)?.body.orEmpty())
        private set
    var isChecklist by mutableStateOf(start is ChecklistContent)
        private set
    private var checklistItems by mutableStateOf((start as? ChecklistContent)?.items.orEmpty())

    /** Ids of the ticked items. */
    var ticked by mutableStateOf(emptySet<String>())
        private set

    /** The note row: pin, archive and color. Null until the note's first version is written. */
    var note by mutableStateOf(opened.note)
        private set

    /** Labels on this note. */
    var labelIds by mutableStateOf(emptySet<String>())
        private set

    /** The note's one reminder, or null. */
    var reminder by mutableStateOf<ReminderEntity?>(null)
        private set

    var hasUnsavedKeystrokes by mutableStateOf(false)
        private set
    var hasPendingOutbox by mutableStateOf(false)
        private set

    val dotState: SavingDotState get() = savingDotState(hasUnsavedKeystrokes, hasPendingOutbox)

    /** Items in position order. */
    val items: List<ChecklistItem> get() = normalizeChecklistItems(checklistItems)

    /** Unticked items first, then ticked ones, each in position order. */
    val shownItems: List<ChecklistItem> get() = checklistDisplayOrder(checklistItems, ticked)

    private val writes = Mutex()
    private var timer: Job? = null
    private var left = false

    init {
        scope.launch {
            hasPendingOutbox = repository.noteHasPendingOutbox(noteId)
            ticked = repository.listTickedItemIds(noteId)
            labelIds = repository.listActiveLabelIds(noteId)
            reminder = repository.getReminder(noteId)
        }
    }

    fun updateTitle(value: String) {
        if (left || value == title) return
        title = value
        typed()
    }

    fun updateBody(value: String) {
        if (left || isChecklist || value == body) return
        body = value
        typed()
    }

    fun updateItem(itemId: String, text: String) {
        if (left || !isChecklist) return
        val current = checklistItems.firstOrNull { it.id == itemId } ?: return
        if (current.text == text) return
        setItems(checklistItems.map { if (it.id == itemId) it.copy(text = text) else it })
    }

    fun addItem(): String? {
        if (left || !isChecklist) return null
        val position = (checklistItems.maxOfOrNull { it.position } ?: -1.0) + 1
        val item = ChecklistItem(id = newItemId(), text = "", position = position)
        setItems(checklistItems + item)
        return item.id
    }

    /**
     * Enter in an item: the text after [cursor] becomes a new item right after it, in position order.
     * Returns the new item's id, for the focus.
     */
    fun splitItem(itemId: String, cursor: Int): String? {
        if (left || !isChecklist) return null
        val ordered = items.toMutableList()
        val index = ordered.indexOfFirst { it.id == itemId }
        if (index < 0) return null
        val current = ordered[index]
        val at = cursor.coerceIn(0, current.text.length)
        val next = ChecklistItem(id = newItemId(), text = current.text.substring(at), position = 0.0)
        ordered[index] = current.copy(text = current.text.substring(0, at))
        ordered.add(index + 1, next)
        setItems(ordered.mapIndexed { position, item -> item.copy(position = position.toDouble()) })
        return next.id
    }

    fun removeItem(itemId: String) {
        if (left || !isChecklist || checklistItems.none { it.id == itemId }) return
        setItems(checklistItems.filter { it.id != itemId })
    }

    /**
     * Backspace at the start of an empty item: remove it and return the id of the item shown above it, for
     * the focus. A non-empty item, or the first one shown, is left alone and gives null.
     */
    fun removeEmptyItem(itemId: String): String? {
        if (left || !isChecklist) return null
        val shown = shownItems
        val index = shown.indexOfFirst { it.id == itemId }
        if (index <= 0 || shown[index].text.isNotEmpty()) return null
        removeItem(itemId)
        return shown[index - 1].id
    }

    /** Swap the item with its neighbor among the unticked items, or among the ticked ones. */
    fun moveItem(itemId: String, direction: Int) {
        if (left || !isChecklist) return
        val group = items.filter { (it.id in ticked) == (itemId in ticked) }
        val index = group.indexOfFirst { it.id == itemId }
        val neighbor = group.getOrNull(index + direction)
        if (index < 0 || neighbor == null) return
        val stored = checklistItems.associate { it.id to it.position }
        val movingPos = stored.getValue(itemId)
        val neighborPos = stored.getValue(neighbor.id)
        setItems(
            checklistItems.map {
                when (it.id) {
                    itemId -> it.copy(position = neighborPos)
                    neighbor.id -> it.copy(position = movingPos)
                    else -> it
                }
            },
        )
    }

    /** Text to checklist (each line an item) or back (items become lines). A version is cut right away. */
    fun convert(): Job? {
        if (left) return null
        if (isChecklist) {
            body = checklistItemsToBody(checklistItems).orEmpty()
            checklistItems = emptyList()
            isChecklist = false
        } else {
            checklistItems = textToChecklistItems(body, newItemId)
            body = ""
            isChecklist = true
        }
        return saveNow()
    }

    /** Tick or untick. A history entry and no version. */
    fun setTicked(itemId: String, value: Boolean): Job = withNote {
        if (repository.setChecklistTick(noteId, itemId, value, deviceId)) {
            ticked = if (value) ticked + itemId else ticked - itemId
        }
    }

    fun togglePin(): Job = withNote { repository.setPinned(noteId, !(note?.isPinned ?: false), deviceId) }

    fun setColor(color: String?): Job = withNote { repository.setColor(noteId, color) }

    fun setLabel(labelId: String, on: Boolean): Job = withNote {
        if (on) repository.addLabelToNote(noteId, labelId, deviceId) else repository.removeLabelFromNote(noteId, labelId, deviceId)
    }

    /** Make a label and put it on this note. A blank or taken name does nothing. */
    fun createLabel(name: String): Job = withNote {
        repository.createLabel(name)?.let { repository.addLabelToNote(noteId, it.id, deviceId) }
    }

    /**
     * Set or move the reminder. A time that is not after [now] is refused at once with "Pick a future time." and
     * nothing is written. No version is cut; a note never saved gets its first version first.
     */
    fun setReminder(fireAt: Instant, now: Instant = Instant.now()): String? {
        refusalForFireAt(fireAt, now)?.let { return it }
        withNote {
            repository.setReminder(noteId, fireAt, deviceId)
            reminder = repository.getReminder(noteId)
        }
        return null
    }

    fun removeReminder(): Job = withNote {
        repository.removeReminder(noteId, deviceId)
        reminder = repository.getReminder(noteId)
    }

    /** Ctrl+S: a version now. The editor stays open. */
    fun saveNow(): Job {
        cancelTimer()
        return enqueue { commitSnapshot() }
    }

    /** The app is going to the background: save the draft now rather than in a few seconds. */
    fun flushDraft() {
        if (left || timer == null) return
        cancelTimer()
        enqueue { autosave() }
    }

    /** Leave the note: one version if the text changed. Later keystrokes are ignored. */
    fun leave(): Job {
        left = true
        cancelTimer()
        return enqueue { commitSnapshot() }
    }

    private fun setItems(next: List<ChecklistItem>) {
        checklistItems = next
        typed()
    }

    private fun typed() {
        hasUnsavedKeystrokes = true
        cancelTimer()
        timer = scope.launch {
            delay(debounceMs)
            timer = null
            // A new job, so a keystroke during the save cancels only the next wait, never the save.
            enqueue { autosave() }
        }
    }

    private fun cancelTimer() {
        timer?.cancel()
        timer = null
    }

    private fun enqueue(work: suspend () -> Unit): Job = scope.launch { writes.withLock { work() } }

    /**
     * Run a change that belongs to the note row. A note with no version yet is saved first; an empty one
     * is not a note, so nothing happens. The note row and its labels are read again afterwards.
     */
    private fun withNote(change: suspend () -> Unit): Job = enqueue {
        if (openedVersionId == null) {
            cancelTimer()
            commitSnapshot()
        }
        if (openedVersionId == null) return@enqueue
        change()
        refreshNote()
    }

    /** Sync accepted or queued rows: the "not synced yet" ring follows the outbox. */
    fun refreshPending(): Job = scope.launch { hasPendingOutbox = repository.noteHasPendingOutbox(noteId) }

    private suspend fun refreshNote() {
        note = repository.getNote(noteId)
        labelIds = repository.listActiveLabelIds(noteId)
        hasPendingOutbox = repository.noteHasPendingOutbox(noteId)
    }

    private fun snapshot(): NoteContent =
        if (isChecklist) ChecklistContent(title, checklistItems) else TextContent(title, body)

    private suspend fun autosave() {
        val content = snapshot()
        if (isUnchangedContent(openedContent, content)) {
            repository.clearDraft(noteId, deviceId)
        } else {
            repository.saveDraft(noteId, deviceId, openedVersionId, content)
        }
        settle(content)
    }

    private suspend fun commitSnapshot() {
        val content = snapshot()
        val result = repository.commit(noteId, deviceId, openedVersionId, openedContent, content)
        if (result is CommitResult.Cut) {
            openedVersionId = result.versionId
            openedContent = content
            // Read again on every cut, so the More sheet's "Edited" time is the new version's.
            note = repository.getNote(noteId)
        }
        settle(content)
        if (!left && snapshot() != content) typed()
    }

    /** The dot clears only if nothing was typed while saving. */
    private suspend fun settle(saved: NoteContent) {
        hasUnsavedKeystrokes = snapshot() != saved
        hasPendingOutbox = repository.noteHasPendingOutbox(noteId)
    }

    /** True once the note has a version, so history and note actions apply to it. */
    val exists: Boolean get() = note != null

    /** For the archive button, which leaves the note. */
    val isArchived: Boolean get() = note?.isArchived == true
}
