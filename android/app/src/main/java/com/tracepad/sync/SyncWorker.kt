package com.tracepad.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.tracepad.TracepadApplication

/**
 * One push-then-pull. A failure queues the next run after a backoff wait instead of WorkManager's own retry,
 * so the wait is capped at 5 minutes as on the web. A refused login or a guest ends here until the user acts.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as TracepadApplication).container
        val sync = container.sync ?: return Result.success()
        container.awaitStartup()
        val failures = inputData.getInt(KEY_FAILURES, 0)
        if (sync.engine.runOnce() == SyncOutcome.RETRY) sync.scheduler.retryLater(failures + 1)
        return Result.success()
    }
}
