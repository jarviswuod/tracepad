package com.tracepad.sync

import com.tracepad.data.local.SyncRepository
import com.tracepad.data.remote.ApiError
import com.tracepad.data.remote.AuthRepository
import com.tracepad.data.remote.NetworkError
import com.tracepad.data.remote.api.SyncApi
import com.tracepad.data.remote.model.PushRequest
import com.tracepad.data.remote.toApiError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

// Push, then pull. The same steps as web/src/sync/engine.ts. When to run, and the wait after a failure,
// belong to SyncScheduler and SyncWorker (WorkManager).

const val PUSH_BATCH_SIZE = 100
const val PULL_PAGE_SIZE = 200
const val BASE_DELAY_MS = 1_000L
const val MAX_DELAY_MS = 5 * 60_000L

/** Milliseconds to wait after the nth failure in a row: 1, 2, 4, 8 seconds and so on, up to 5 minutes. */
fun backoffDelayMs(failures: Int, baseMs: Long = BASE_DELAY_MS, maxMs: Long = MAX_DELAY_MS): Long {
    if (failures <= 0) return 0
    if (failures > 30) return maxMs
    return minOf(maxMs, baseMs shl (failures - 1))
}

/** Why a sync was asked for. Coming online skips any backoff wait. */
enum class SyncTrigger { OPEN, ONLINE, INTERVAL, SAVE, EDITOR_CLOSED, RETRY }

enum class SyncOutcome {
    /** Everything pushed and pulled. */
    DONE,

    /** A failure worth trying again later, after a wait. */
    RETRY,

    /** Nothing to do until the user acts: a guest, or the login was refused ("Please log in again"). */
    STOP,
}

class SyncEngine(
    private val api: SyncApi,
    private val auth: AuthRepository,
    private val store: SyncRepository,
    /** The note open in the editor. Its rows are held back so the text being typed is never replaced. */
    private val openNoteId: () -> String?,
    private val clock: () -> Instant = Instant::now,
) {
    private val _state = MutableStateFlow(SyncState())
    val state: StateFlow<SyncState> = _state.asStateFlow()

    private val lock = Mutex()
    private val again = AtomicBoolean(false)
    private val running = AtomicBoolean(false)

    /** True while a run is going. A request now is folded into it with [requestAgain]. */
    val isRunning: Boolean get() = running.get()

    /** A change came in during a run: the run does one more round before it finishes. */
    fun requestAgain() = again.set(true)

    fun setOnline(online: Boolean) = _state.update { it.copy(online = online) }

    suspend fun refreshWaiting() {
        val waiting = store.countWaiting()
        _state.update { it.copy(waiting = waiting) }
    }

    /** One push-then-pull, repeated while changes come in during it. */
    suspend fun runOnce(): SyncOutcome = lock.withLock {
        running.set(true)
        _state.update { it.copy(syncing = true) }
        try {
            do {
                again.set(false)
                if (!cycle()) return@withLock SyncOutcome.STOP
            } while (again.get())
            _state.update { it.copy(unreachable = false) }
            SyncOutcome.DONE
        } catch (error: CancellationException) {
            throw error
        } catch (error: ApiError) {
            if (error.status == 401 || error.status == 403) {
                // Not a connection problem. The account sheet asks the user to log in again.
                _state.update { it.copy(unreachable = false) }
                SyncOutcome.STOP
            } else {
                _state.update { it.copy(unreachable = error.status >= 500) }
                SyncOutcome.RETRY
            }
        } catch (_: NetworkError) {
            _state.update { it.copy(unreachable = true) }
            SyncOutcome.RETRY
        } catch (_: Exception) {
            // A bad answer or a database error: try again later. Nothing about it is logged.
            _state.update { it.copy(unreachable = false) }
            SyncOutcome.RETRY
        } finally {
            running.set(false)
            _state.update { it.copy(syncing = false) }
            runCatching { refreshWaiting() }
        }
    }

    /** False when there is no account to sync. */
    private suspend fun cycle(): Boolean {
        if (!auth.canSync()) return false
        val local = store.localState()
        val userId = local.userId ?: return false
        push(local.deviceId)
        pull(local.deviceId, userId)
        return true
    }

    private suspend fun push(deviceId: String) {
        val rows = store.listPushableOutbox()
        for (batch in rows.chunked(PUSH_BATCH_SIZE)) {
            val request = PushRequest(UUID.fromString(deviceId), batch.map(::toPushRow))
            val response = auth.authorized { api.pushSync(request) }
            if (!response.isSuccessful) throw response.toApiError()
            val body = response.body() ?: throw ApiError(response.code(), "unknown", "Something went wrong.")
            store.markSent(body.accepted.map { it.id.toString() })
            store.recordRejections(body.rejected.map { it.id.toString() to it.message })
        }
    }

    private suspend fun pull(deviceId: String, userId: String) {
        var since = store.localState().bookmark
        var startedOver = false
        while (true) {
            val from = since
            val response = auth.authorized { api.pullSync(UUID.fromString(deviceId), from, PULL_PAGE_SIZE) }
            if (response.code() == 410 && !startedOver) {
                val error = response.toApiError()
                if (error.code != "bookmark_too_old") throw error
                // Download everything again. Applying keeps anything the device has that is newer.
                startedOver = true
                since = 0
                continue
            }
            if (!response.isSuccessful) throw response.toApiError()
            val body = response.body() ?: throw ApiError(response.code(), "unknown", "Something went wrong.")
            val applied = store.applyPulled(
                changes = body.changes.map(::fromWireChange),
                since = since,
                bookmark = body.bookmark,
                userId = userId,
                openNoteId = openNoteId(),
            )
            // The rows are committed. Only now is the bookmark saved.
            store.saveBookmark(applied.bookmark, clock())
            since = applied.bookmark
            if (applied.deferred || !body.hasMore) break
        }
    }
}
