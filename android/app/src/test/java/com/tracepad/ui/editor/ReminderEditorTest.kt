package com.tracepad.ui.editor

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.CommitResult
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.TracepadDatabase
import com.tracepad.domain.PAST_TIME_MESSAGE
import com.tracepad.domain.TextContent
import com.tracepad.ui.TracepadTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowAlarmManager
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/** The bell in the editor: set, change and remove a reminder, the past-time refusal, and the exact-alarm ask. */
@RunWith(AndroidJUnit4::class)
class ReminderEditorTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var db: TracepadDatabase
    private lateinit var repo: NoteRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val device = "11111111-1111-4111-8111-111111111111"

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TracepadDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = NoteRepository(db)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @After
    fun close() {
        scope.cancel()
        db.close()
        ShadowAlarmManager.reset()
    }

    private fun note(noteId: String, title: String) = runBlocking {
        val result = repo.commit(noteId, device, null, TextContent(null, null), TextContent(title, null))
        (result as CommitResult.Cut).versionId
    }

    private fun showEditor(noteId: String) {
        compose.setContent {
            TracepadTheme {
                EditorScreen(
                    repository = repo, appScope = scope, deviceId = device, noteId = noteId,
                    draftDebounceMs = 1_000, onLeft = {}, onHistory = {}, onTrash = {}, onArchive = {},
                )
            }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(EDITOR_TOP_BAR_TAG)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun waitFor(condition: suspend () -> Boolean) = compose.waitUntil(5_000) { runBlocking { condition() } }

    @Test
    fun theControllerRefusesAPastTimeAndWritesNothing() {
        note("n1", "Dentist")
        val editor = EditorController(repo, scope, "n1", device, runBlocking { repo.openNote("n1", device) })
        val now = Instant.now()

        assertEquals(PAST_TIME_MESSAGE, editor.setReminder(now, now))
        assertEquals(PAST_TIME_MESSAGE, editor.setReminder(now.minusSeconds(60), now))
        compose.waitForIdle()
        assertNull(runBlocking { db.reminderDao().get("n1") })
    }

    @Test
    fun aNewNoteGetsItsFirstVersionBeforeTheReminder() {
        // No screen here, so the controller's writes run off the main thread.
        val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val editor = EditorController(repo, io, "fresh", device, runBlocking { repo.openNote("fresh", device) })
        editor.updateTitle("Call the bank")
        val fireAt = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MINUTES)

        assertNull(editor.setReminder(fireAt))
        val until = System.currentTimeMillis() + 5_000
        while (runBlocking { db.reminderDao().get("fresh") } == null) {
            check(System.currentTimeMillis() < until) { "no reminder was written" }
            Thread.sleep(20)
        }
        io.cancel()

        assertEquals(1, runBlocking { db.noteDao().getVersions("fresh").size })
        assertEquals(fireAt, runBlocking { db.reminderDao().get("fresh")!!.fireAt })
    }

    @Test
    fun theBellSetsAReminderThreeHoursAheadAndCutsNoVersion() {
        note("n1", "Dentist")
        showEditor("n1")
        val before = Instant.now()

        compose.onNodeWithContentDescription("Remind me").performClick()
        compose.onNodeWithTag(EDITOR_REMINDER_SHEET_TAG).assertExists()
        compose.onNodeWithTag(REMINDER_REMOVE_TAG).assertDoesNotExist()
        compose.onNodeWithTag(REMINDER_SAVE_TAG).performClick()
        waitFor { db.reminderDao().get("n1") != null }

        val stored = runBlocking { db.reminderDao().get("n1")!! }
        val lead = Duration.between(before, stored.fireAt)
        assertTrue("about three hours ahead: $lead", lead > Duration.ofMinutes(178) && lead <= Duration.ofHours(3))
        assertEquals("no seconds", stored.fireAt.truncatedTo(ChronoUnit.MINUTES), stored.fireAt)
        assertEquals(1, runBlocking { db.noteDao().getVersions("n1").size })
        compose.onNodeWithContentDescription("Change reminder").assertExists()
        compose.onNodeWithTag(EXACT_ALARM_DIALOG_TAG).assertDoesNotExist()
    }

    @Test
    fun anExistingReminderCanBeRemoved() {
        note("n1", "Dentist")
        runBlocking { repo.setReminder("n1", Instant.now().plus(Duration.ofHours(5)), device) }
        showEditor("n1")
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Change reminder")).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithContentDescription("Change reminder").performClick()
        compose.onNodeWithText("Remove reminder").performClick()
        waitFor { db.reminderDao().get("n1") == null }

        compose.onNodeWithContentDescription("Remind me").assertExists()
    }

    @Test
    fun withoutExactAlarmsSavingExplainsThatRemindersMayBeLate() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        note("n1", "Dentist")
        showEditor("n1")

        compose.onNodeWithContentDescription("Remind me").performClick()
        compose.onNodeWithTag(REMINDER_SAVE_TAG).performClick()
        waitFor { db.reminderDao().get("n1") != null }

        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag(EXACT_ALARM_DIALOG_TAG)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Allow exact alarms").assertExists()
        compose.onNodeWithText("Without it, a reminder may arrive a few minutes late.", substring = true).assertExists()
        compose.onNodeWithText("Not now").performClick()
        compose.onNodeWithTag(EXACT_ALARM_DIALOG_TAG).assertDoesNotExist()
        assertNotNull("the reminder is kept", runBlocking { db.reminderDao().get("n1") })
    }
}
