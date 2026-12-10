package com.tracepad

import com.tracepad.data.local.NoteRepository
import com.tracepad.ui.editor.DRAFT_DEBOUNCE_MS
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async

/**
 * What the screens share. [appScope] lives as long as the process, so a version cut on leaving a note,
 * or a trash, finishes even after its screen is gone.
 */
class AppContainer(
    val repository: NoteRepository,
    val appScope: CoroutineScope,
    val draftDebounceMs: Long = DRAFT_DEBOUNCE_MS,
) {
    /**
     * Startup cleanup runs once per process, before the board shows: expired trash goes, then leftover
     * drafts become versions. Rotating the screen does not run it again, so an open note's draft stays a draft.
     */
    private val startup = appScope.async(start = CoroutineStart.LAZY) {
        repository.startupLocalCleanup()
        repository.deviceId()
    }

    /** Waits for startup and returns this device's id. */
    suspend fun awaitStartup(): String = startup.await()
}
