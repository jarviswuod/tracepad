package com.tracepad.domain

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// One reminder per note, the same rules as web/src/domain/reminders.ts. A time that is not strictly after
// now is refused. Trashed notes pause the reminder; archived notes still fire.
// Repeating reminders are version 2 (section 20): a firing does not schedule the next one.

const val PAST_TIME_MESSAGE = "Pick a future time."

/** A new reminder opens three hours ahead, as on the web. */
private val DEFAULT_LEAD: Duration = Duration.ofHours(3)

/** Form check. Now and any earlier time are refused. */
fun refusalForFireAt(fireAt: Instant, now: Instant): String? = if (fireAt > now) null else PAST_TIME_MESSAGE

/** A missing note is paused too: there is nothing to open. */
fun reminderIsPaused(noteExists: Boolean, trashedAt: Instant?): Boolean = !noteExists || trashedAt != null

/** True once this fire time has been delivered. A later fire time has not. */
fun reminderHasFired(fireAt: Instant, lastFiredAt: Instant?): Boolean = lastFiredAt != null && lastFiredAt >= fireAt

/** What the device does with one reminder. */
enum class ReminderAction {
    /** Future, not paused, not delivered: an alarm waits for it. */
    ARM,

    /** Due, not paused, not delivered. With no alarm on the way (phone off, note was trashed), it shows as late. */
    DUE,

    /** Paused or already delivered: no alarm and no notice. */
    QUIET,
}

fun reminderAction(fireAt: Instant, lastFiredAt: Instant?, paused: Boolean, now: Instant): ReminderAction = when {
    paused || reminderHasFired(fireAt, lastFiredAt) -> ReminderAction.QUIET
    fireAt > now -> ReminderAction.ARM
    else -> ReminderAction.DUE
}

/** Three hours after [now] on the wall clock of [zone], seconds at zero. Crossing midnight moves to the next day. */
fun defaultReminderTime(now: Instant, zone: ZoneId): Instant =
    now.atZone(zone).plus(DEFAULT_LEAD).truncatedTo(ChronoUnit.MINUTES).toInstant()

/** The saved time when the note has a reminder, cut to the minute; otherwise the three-hour default. */
fun reminderFieldTime(fireAt: Instant?, now: Instant, zone: ZoneId): Instant =
    fireAt?.atZone(zone)?.truncatedTo(ChronoUnit.MINUTES)?.toInstant() ?: defaultReminderTime(now, zone)
