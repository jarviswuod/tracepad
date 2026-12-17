package com.tracepad.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Every 30 seconds while the app is open. */
const val SYNC_INTERVAL_MS = 30_000L

/** While a note is open, sync this often, so another device's draft shows as it is typed. */
const val OPEN_NOTE_SYNC_MS = 5_000L

/** The note open in the editor. Only the editor sets it. Closing it lets sync apply the rows it held back. */
class OpenNote(private val onClosed: () -> Unit = {}) {
    @Volatile
    var id: String? = null
        private set

    fun open(noteId: String) {
        id = noteId
    }

    fun close(noteId: String) {
        if (id != noteId) return
        id = null
        onClosed()
    }
}

fun isOnline(context: Context): Boolean {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return true
    val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

/**
 * Sync triggers while the app is on screen: a run on open, every 30 seconds (5 with a note open), and right
 * away when the network comes back. Runs until cancelled; the activity runs it while started.
 */
suspend fun runForegroundSync(context: Context, engine: SyncEngine, scheduler: SyncScheduler, openNote: OpenNote): Nothing =
    coroutineScope {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                engine.setOnline(true)
                scheduler.request(SyncTrigger.ONLINE)
            }

            override fun onLost(network: Network) {
                engine.setOnline(isOnline(context))
            }
        }
        engine.setOnline(isOnline(context))
        connectivity?.registerDefaultNetworkCallback(callback)
        try {
            scheduler.request(SyncTrigger.OPEN)
            launch {
                var sinceInterval = 0L
                while (true) {
                    delay(OPEN_NOTE_SYNC_MS)
                    sinceInterval += OPEN_NOTE_SYNC_MS
                    if (sinceInterval >= SYNC_INTERVAL_MS || openNote.id != null) {
                        sinceInterval = 0
                        scheduler.request(SyncTrigger.INTERVAL)
                    }
                }
            }
            awaitCancellation()
        } finally {
            connectivity?.unregisterNetworkCallback(callback)
        }
    }
