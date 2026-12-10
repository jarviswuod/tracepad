package com.tracepad.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.tracepad.data.local.CommitResult
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.OpenedNote
import com.tracepad.data.local.draftContent
import com.tracepad.data.local.versionContent
import com.tracepad.domain.ChecklistContent
import com.tracepad.domain.ChecklistItem
import com.tracepad.domain.NoteContent
import com.tracepad.domain.TextContent
import com.tracepad.domain.isUnchangedContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
 */
class EditorController(
    private val repository: NoteRepository,
    private val scope: CoroutineScope,
    val noteId: String,
    val deviceId: String,
    opened: OpenedNote,
    private val debounceMs: Long = DRAFT_DEBOUNCE_MS,
) {
    private var openedVersionId: String? = opened.base?.id
    private var openedContent: NoteContent = opened.base?.let(::versionContent) ?: TextContent(null, null)
    private val start: NoteContent = opened.draft?.let(::draftContent) ?: openedContent

    /** Checklist items are kept as they are; editing them comes with checklists. */
    private val checklistItems: List<ChecklistItem>? = (start as? ChecklistContent)?.items

    var title by mutableStateOf(start.title.orEmpty())
        private set
    var body by mutableStateOf((start as? TextContent)?.body.orEmpty())
        private set
    var hasUnsavedKeystrokes by mutableStateOf(false)
        private set
    var hasPendingOutbox by mutableStateOf(false)
        private set

    val dotState: SavingDotState get() = savingDotState(hasUnsavedKeystrokes, hasPendingOutbox)
    val isChecklist: Boolean get() = checklistItems != null
    val items: List<ChecklistItem> get() = checklistItems.orEmpty()

    private val writes = Mutex()
    private var timer: Job? = null
    private var left = false

    init {
        scope.launch { hasPendingOutbox = repository.noteHasPendingOutbox(noteId) }
    }

    fun updateTitle(value: String) {
        if (left || value == title) return
        title = value
        typed()
    }

    fun updateBody(value: String) {
        if (left || value == body) return
        body = value
        typed()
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

    private fun snapshot(): NoteContent = checklistItems?.let { ChecklistContent(title, it) } ?: TextContent(title, body)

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
        }
        settle(content)
        if (!left && snapshot() != content) typed()
    }

    /** The dot clears only if nothing was typed while saving. */
    private suspend fun settle(saved: NoteContent) {
        hasUnsavedKeystrokes = snapshot() != saved
        hasPendingOutbox = repository.noteHasPendingOutbox(noteId)
    }
}
