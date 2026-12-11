package com.tracepad.sync

import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

const val SYNC_WORK_NAME = "tracepad-sync"
const val KEY_FAILURES = "failures"

/**
 * One sync run as WorkManager work. It waits for a network, so a change made offline uploads when the network
 * comes back, even with the app closed. [failures] is how many runs in a row have failed before this one.
 */
fun syncWorkRequest(failures: Int = 0, delayMs: Long = 0): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<SyncWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
        .setInputData(workDataOf(KEY_FAILURES to failures))
        .addTag(SYNC_WORK_NAME)
        .build()

/**
 * When sync runs. Every run is the one unique work [SYNC_WORK_NAME]:
 * - Coming online replaces whatever is waiting, so a backoff wait is skipped.
 * - Other triggers keep a run that is already waiting, as the web ignores triggers during a backoff wait.
 * - A request during a run makes that run go once more.
 * - After a failure the next run waits 1, 2, 4 ... seconds, up to 5 minutes.
 */
class SyncScheduler(
    private val workManager: () -> WorkManager,
    private val engine: SyncEngine,
    private val signedIn: () -> Boolean,
) {
    fun request(trigger: SyncTrigger) {
        if (!signedIn()) return
        if (engine.isRunning) {
            engine.requestAgain()
            return
        }
        val policy = if (trigger == SyncTrigger.ONLINE) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP
        workManager().enqueueUniqueWork(SYNC_WORK_NAME, policy, syncWorkRequest())
    }

    /** Called by the running worker after a failure. The next run follows it, after the backoff wait. */
    fun retryLater(failures: Int) {
        workManager().enqueueUniqueWork(
            SYNC_WORK_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            syncWorkRequest(failures, backoffDelayMs(failures)),
        )
    }

    /** Log out: nothing more to sync. */
    fun cancel() {
        workManager().cancelUniqueWork(SYNC_WORK_NAME)
    }
}
