package com.tracepad.domain

import java.time.Duration
import java.time.Instant

// Trash is a flag. The same rules as web/src/domain/trash.ts.
// A trashed note is removed after 30 days, on the device at the next open or by the server's daily job.

const val TRASH_RETENTION_DAYS = 30

private val RETENTION: Duration = Duration.ofDays(TRASH_RETENTION_DAYS.toLong())
private val DAY: Duration = Duration.ofDays(1)

/** True when [trashedAt] is more than 30 days before [now]. Exactly 30 days is still in the trash. */
fun isTrashExpired(trashedAt: Instant, now: Instant): Boolean = Duration.between(trashedAt, now) > RETENTION

/** A note trashed at this moment has 30 days left. The count drops after each full day, and stops at 0. */
fun daysLeftInTrash(trashedAt: Instant, now: Instant): Int {
    val elapsed = Duration.between(trashedAt, now)
    if (elapsed.isNegative || elapsed.isZero) return TRASH_RETENTION_DAYS
    val fullDays = elapsed.dividedBy(DAY).toInt()
    return maxOf(0, TRASH_RETENTION_DAYS - fullDays)
}
