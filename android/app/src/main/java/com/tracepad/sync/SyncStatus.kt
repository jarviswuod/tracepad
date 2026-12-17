package com.tracepad.sync

// What the sync icon shows. The same rules as web/src/sync/status.ts.

sealed interface SyncStatus {
    data object Synced : SyncStatus

    data object Syncing : SyncStatus

    data object Offline : SyncStatus

    data class Waiting(val count: Int) : SyncStatus

    data object Unreachable : SyncStatus
}

data class SyncState(
    val syncing: Boolean = false,
    val online: Boolean = true,
    /** The last attempt could not reach the server. Cleared by the next success. */
    val unreachable: Boolean = false,
    /** Outbox rows the server has not accepted yet. */
    val waiting: Int = 0,
)

fun syncStatus(state: SyncState): SyncStatus = when {
    state.syncing -> SyncStatus.Syncing
    !state.online -> SyncStatus.Offline
    state.unreachable -> SyncStatus.Unreachable
    state.waiting > 0 -> SyncStatus.Waiting(state.waiting)
    else -> SyncStatus.Synced
}

fun syncLabel(status: SyncStatus): String = when (status) {
    SyncStatus.Synced -> "Synced"
    SyncStatus.Syncing -> "Syncing"
    SyncStatus.Offline -> "Offline"
    is SyncStatus.Waiting -> "${status.count} waiting"
    SyncStatus.Unreachable -> "Can't reach server"
}
