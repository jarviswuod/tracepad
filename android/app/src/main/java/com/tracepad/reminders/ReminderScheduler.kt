package com.tracepad.reminders

import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.ReminderWatch
import com.tracepad.domain.ReminderAction
import com.tracepad.domain.reminderAction
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

/** The phone's alarm clock. [SystemAlarms] in the app; a fake in tests. */
interface AlarmScheduler {
    /** False when Alarms & reminders is off, so alarms may arrive a few minutes late. */
    fun canScheduleExact(): Boolean

    /** Arm the note's one alarm, replacing any earlier one. */
    fun schedule(noteId: String, fireAt: Instant, exact: Boolean)

    fun cancel(noteId: String)
}

/** The phone's notifications. [SystemNotifier] in the app; a fake in tests. */
interface ReminderNotifier {
    fun showOnTime(watch: ReminderWatch)

    /** The phone was off (or the note was in the trash) at the fire time. */
    fun showLate(watch: ReminderWatch)
}

/**
 * Keeps one AlarmManager alarm per reminder in step with Room. The local alarm is primary.
 *
 * [sync] runs whenever reminders or notes change: a set, a change, a remove, a trash or restore, a reminder pulled
 * from another device, or log-out. Each future reminder is armed, a changed time drops the old alarm and arms the new
 * one, and paused (trashed), delivered or removed reminders lose theirs. A reminder already due that no alarm here
 * is waiting for is shown as late.
 *
 * [rearmAll] is the boot receiver's: alarms do not survive a restart, so every one is set again from Room.
 * [fire] is the alarm receiver's. Every call checks Room again, so an alarm left over from an older time is ignored.
 * Repeating reminders are version 2: a firing does not arm the next one.
 */
class ReminderScheduler(
    private val repository: NoteRepository,
    private val alarms: AlarmScheduler,
    private val notifier: ReminderNotifier,
    private val clock: () -> Instant = Instant::now,
) {
    private data class Armed(val fireAt: Instant, val exact: Boolean)

    private val lock = Mutex()

    /** Alarms set by this process. Empty after a restart, so the first sync arms every reminder again. */
    private val armed = HashMap<String, Armed>()

    /** Until the first sweep, an alarm from an earlier process may still be set for a quiet reminder. */
    private var swept = false

    suspend fun sync() = lock.withLock { reconcile() }

    /** After a reboot, or once exact alarms are allowed: set every alarm again. */
    suspend fun rearmAll() = lock.withLock {
        armed.clear()
        swept = false
        reconcile()
    }

    /** The alarm for [noteId] at [fireAt] went off. Shows it once, unless it was moved, removed or trashed since. */
    suspend fun fire(noteId: String, fireAt: Instant) = lock.withLock {
        if (armed[noteId]?.fireAt == fireAt) armed.remove(noteId)
        val watch = repository.listReminderWatches().firstOrNull { it.noteId == noteId } ?: return@withLock
        if (watch.fireAt != fireAt || watch.paused) return@withLock
        // A clock moved back can wake an alarm before its time. It waits for the time again.
        if (fireAt > clock()) {
            arm(watch.noteId, watch.fireAt, alarms.canScheduleExact())
            return@withLock
        }
        if (repository.markReminderFired(noteId, fireAt)) notifier.showOnTime(watch)
    }

    private suspend fun reconcile() {
        val now = clock()
        val exact = alarms.canScheduleExact()
        val keep = HashSet<String>()
        for (watch in repository.listReminderWatches()) {
            when (reminderAction(watch.fireAt, watch.lastFiredAt, watch.paused, now)) {
                ReminderAction.ARM -> {
                    keep += watch.noteId
                    val current = armed[watch.noteId]
                    if (current == null || current.fireAt != watch.fireAt || current.exact != exact) {
                        arm(watch.noteId, watch.fireAt, exact)
                    }
                }
                ReminderAction.DUE ->
                    if (armed[watch.noteId]?.fireAt == watch.fireAt) {
                        // Its alarm is on the way; the receiver shows it on time.
                        keep += watch.noteId
                    } else if (repository.markReminderFired(watch.noteId, watch.fireAt)) {
                        notifier.showLate(watch)
                    }
                ReminderAction.QUIET -> if (!swept) alarms.cancel(watch.noteId)
            }
        }
        for (noteId in armed.keys.filter { it !in keep }) {
            alarms.cancel(noteId)
            armed.remove(noteId)
        }
        swept = true
    }

    private fun arm(noteId: String, fireAt: Instant, exact: Boolean) {
        alarms.schedule(noteId, fireAt, exact)
        armed[noteId] = Armed(fireAt, exact)
    }
}
