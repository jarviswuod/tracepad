package com.tracepad.sync

import androidx.work.NetworkType
import com.tracepad.domain.DraftPresence
import com.tracepad.domain.draftHeading
import com.tracepad.domain.draftPresence
import com.tracepad.ui.auth.emailError
import com.tracepad.ui.auth.existingPasswordError
import com.tracepad.ui.auth.loginErrorText
import com.tracepad.ui.auth.newPasswordError
import com.tracepad.ui.auth.unsyncedMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** The small rules behind the sync icon, the draft heading, the forms and the WorkManager request. */
class SyncRulesTest {
    @Test
    fun theSyncIconPutsSyncingFirstThenOfflineThenUnreachableThenWaiting() {
        assertEquals(SyncStatus.Syncing, syncStatus(SyncState(syncing = true, online = false, waiting = 3)))
        assertEquals(SyncStatus.Offline, syncStatus(SyncState(online = false, unreachable = true)))
        assertEquals(SyncStatus.Unreachable, syncStatus(SyncState(unreachable = true, waiting = 3)))
        assertEquals(SyncStatus.Waiting(3), syncStatus(SyncState(waiting = 3)))
        assertEquals(SyncStatus.Synced, syncStatus(SyncState()))
        assertEquals("3 waiting", syncLabel(SyncStatus.Waiting(3)))
        assertEquals("Can't reach server", syncLabel(SyncStatus.Unreachable))
    }

    @Test
    fun anotherDevicesDraftIsEditingForAMinuteThenUnsaved() {
        val at = Instant.parse("2025-03-03T12:00:00Z")
        assertEquals(DraftPresence.EDITING, draftPresence(at, at.plusSeconds(60)))
        assertEquals(DraftPresence.UNSAVED, draftPresence(at, at.plusSeconds(61)))
        assertEquals("Laptop is editing", draftHeading(DraftPresence.EDITING, "Laptop"))
        assertEquals("Unsaved draft from Laptop", draftHeading(DraftPresence.UNSAVED, "Laptop"))
        assertEquals("Another device is editing", draftHeading(DraftPresence.EDITING, null))
    }

    @Test
    fun theFormsCheckBeforeAnythingIsSent() {
        assertEquals("Enter an email address.", emailError("  "))
        assertEquals("Enter a valid email address.", emailError("sam@example"))
        assertNull(emailError(" sam@example.com "))
        assertEquals("Password must be at least 8 characters.", newPasswordError("short"))
        assertEquals("Enter a password.", newPasswordError("        "))
        assertEquals("Password must be at most 72 bytes.", newPasswordError("é".repeat(37)))
        assertNull(newPasswordError("password1"))
        assertEquals("Enter your password.", existingPasswordError(""))
        assertEquals("Email or password is wrong.", loginErrorText(401, "x"))
        assertEquals("Too many tries. Try again in a few minutes.", loginErrorText(429, "x"))
        assertEquals("1 change hasn't synced", unsyncedMessage(1))
        assertEquals("3 changes haven't synced", unsyncedMessage(3))
    }

    @Test
    fun syncWorkWaitsForANetworkAndForItsBackoff() {
        val now = syncWorkRequest()
        assertEquals(NetworkType.CONNECTED, now.workSpec.constraints.requiredNetworkType)
        assertEquals(0L, now.workSpec.initialDelay)
        val retry = syncWorkRequest(failures = 3, delayMs = backoffDelayMs(3))
        assertEquals(4_000L, retry.workSpec.initialDelay)
        assertEquals(3, retry.workSpec.input.getInt(KEY_FAILURES, 0))
        assertEquals(NetworkType.CONNECTED, retry.workSpec.constraints.requiredNetworkType)
    }
}
