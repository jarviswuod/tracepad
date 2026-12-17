package com.tracepad.ui.editor

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.TracepadDatabase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EditorControllerTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private lateinit var db: TracepadDatabase
    private lateinit var repo: NoteRepository
    private val device = "11111111-1111-4111-8111-111111111111"

    @Before
    fun open() {
        // Room runs on the test dispatcher, so the 5-second timer and the writes share virtual time.
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), TracepadDatabase::class.java)
            .setQueryCoroutineContext(dispatcher)
            .allowMainThreadQueries()
            .build()
        repo = NoteRepository(db)
    }

    @After
    fun close() = db.close()

    private suspend fun editor(noteId: String) =
        EditorController(repo, scope, noteId, device, repo.openNote(noteId, device))

    @Test
    fun savingDotStates() {
        assertEquals(SavingDotState.UNSAVED, savingDotState(hasUnsavedKeystrokes = true, hasPendingOutbox = true))
        assertEquals(SavingDotState.PENDING, savingDotState(hasUnsavedKeystrokes = false, hasPendingOutbox = true))
        assertEquals(SavingDotState.SAVED, savingDotState(hasUnsavedKeystrokes = false, hasPendingOutbox = false))
    }

    @Test
    fun aDraftIsSavedFiveSecondsAfterTheLastKeystrokeAndNoVersionYet() = scope.runTest {
        val editor = editor("n1")
        editor.updateTitle("Gro")
        assertEquals(SavingDotState.UNSAVED, editor.dotState)
        advanceTimeBy(4_000)
        editor.updateTitle("Groceries")
        advanceTimeBy(4_999)
        runCurrent()
        assertNull("still within 5 seconds of the last keystroke", db.noteDao().getDraft("n1", device))
        advanceTimeBy(2)
        advanceUntilIdle()
        assertEquals("Groceries", db.noteDao().getDraft("n1", device)?.title)
        assertTrue(db.noteDao().getVersions("n1").isEmpty())
        assertEquals("saved, not synced yet", SavingDotState.PENDING, editor.dotState)
    }

    @Test
    fun typingDuringASaveKeepsEveryKeystrokeAndTheDotGrey() = scope.runTest {
        val editor = editor("n1")
        val typed = StringBuilder()
        for (letter in "Steady typing while drafts save") {
            typed.append(letter)
            editor.updateBody(typed.toString())
            advanceTimeBy(1_700)
        }
        // Gaps under 5 seconds: the text box is never held up, and every letter landed in order.
        assertEquals("Steady typing while drafts save", editor.body)
        assertEquals(SavingDotState.UNSAVED, editor.dotState)
        advanceUntilIdle()
        assertEquals("Steady typing while drafts save", db.noteDao().getDraft("n1", device)?.body)
    }

    @Test
    fun leavingCutsOneVersionAndRemovesTheDraft() = scope.runTest {
        val editor = editor("n1")
        editor.updateTitle("Title")
        editor.updateBody("Body")
        advanceUntilIdle()
        assertNotNull(db.noteDao().getDraft("n1", device))
        editor.leave()
        editor.updateBody("ignored after leaving")
        advanceUntilIdle()
        val versions = db.noteDao().getVersions("n1")
        assertEquals(1, versions.size)
        assertEquals("Body", versions[0].body)
        assertNull(versions[0].parentVersionId)
        assertNull(db.noteDao().getDraft("n1", device))
    }

    @Test
    fun anEditBuildsOnTheOpenedVersionAndChangingBackCutsNone() = scope.runTest {
        val first = editor("n1")
        first.updateTitle("One")
        first.leave()
        advanceUntilIdle()
        val v1 = db.noteDao().getNote("n1")!!.currentVersionId

        val second = editor("n1")
        assertEquals("One", second.title)
        second.updateTitle("One more")
        second.updateTitle("One")
        second.leave()
        advanceUntilIdle()
        assertEquals(1, db.noteDao().getVersions("n1").size)

        val third = editor("n1")
        third.updateBody("Two")
        third.leave()
        advanceUntilIdle()
        val versions = db.noteDao().getVersions("n1")
        assertEquals(2, versions.size)
        assertEquals(v1, versions.first().parentVersionId)
    }

    @Test
    fun ctrlSCutsAVersionAndStaysOpen() = scope.runTest {
        val editor = editor("n1")
        editor.updateTitle("A")
        editor.saveNow()
        advanceUntilIdle()
        editor.saveNow()
        advanceUntilIdle()
        assertEquals("no change in between, one version", 1, db.noteDao().getVersions("n1").size)
        editor.updateTitle("AB")
        editor.saveNow()
        advanceUntilIdle()
        val versions = db.noteDao().getVersions("n1")
        assertEquals(2, versions.size)
        assertEquals(versions[1].id, versions[0].parentVersionId)
        editor.leave()
        advanceUntilIdle()
        assertEquals(2, db.noteDao().getVersions("n1").size)
    }

    @Test
    fun goingToTheBackgroundSavesTheDraftNow() = scope.runTest {
        val editor = editor("n1")
        editor.updateBody("Words before the phone dies")
        runCurrent()
        editor.flushDraft()
        advanceTimeBy(100)
        runCurrent()
        assertEquals("Words before the phone dies", db.noteDao().getDraft("n1", device)?.body)
    }

    @Test
    fun aReopenedEditorStartsFromItsDraft() = scope.runTest {
        val first = editor("n1")
        first.updateTitle("One")
        first.leave()
        advanceUntilIdle()
        val v1 = db.noteDao().getNote("n1")!!.currentVersionId
        repo.saveDraft("n1", device, v1, com.tracepad.domain.TextContent("One", "draft text"))

        val reopened = editor("n1")
        assertEquals("draft text", reopened.body)
        reopened.leave()
        advanceUntilIdle()
        val versions = db.noteDao().getVersions("n1")
        assertEquals(2, versions.size)
        assertEquals(v1, versions.first().parentVersionId)
    }
}
