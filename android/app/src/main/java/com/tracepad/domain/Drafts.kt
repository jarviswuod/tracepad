package com.tracepad.domain

import java.time.Duration
import java.time.Instant

// Drafts from other devices. The same rules as web/src/domain/drafts.ts.

/**
 * A draft from another device saved this recently counts as that device still typing.
 * Drafts save every 5 seconds while someone types, so a minute leaves room for slow syncs.
 */
val DRAFT_EDITING_WINDOW: Duration = Duration.ofSeconds(60)

enum class DraftPresence { EDITING, UNSAVED }

/**
 * "Laptop is editing" while the other device's draft is fresh. Once it stops changing, the
 * draft never became a version there: "unsaved draft from Laptop".
 */
fun draftPresence(updatedAt: Instant, now: Instant): DraftPresence =
    if (Duration.between(updatedAt, now) <= DRAFT_EDITING_WINDOW) DraftPresence.EDITING else DraftPresence.UNSAVED

/** The line shown above another device's draft. A device this one has no name for is "Another device". */
fun draftHeading(presence: DraftPresence, deviceName: String?): String {
    val name = deviceName ?: "Another device"
    return if (presence == DraftPresence.EDITING) "$name is editing" else "Unsaved draft from $name"
}
