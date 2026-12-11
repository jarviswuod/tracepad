package com.tracepad.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.BoardView
import com.tracepad.data.local.CommitResult
import com.tracepad.data.local.NoteEntity
import com.tracepad.data.local.NoteVersionEntity
import com.tracepad.data.local.PulledChange
import com.tracepad.data.local.parseTime
import com.tracepad.data.remote.AuthStatus
import com.tracepad.domain.BoardSort
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.EntityType
import com.tracepad.domain.NoteKind
import com.tracepad.domain.OutboxStatus
import com.tracepad.domain.TextContent
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

private const val NOTE = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
private const val V1 = "bbbbbbb1-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
private const val V2 = "bbbbbbb2-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
private const val V3 = "bbbbbbb3-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
private const val CONFLICT = "12121212-1212-4212-8212-121212121212"

@RunWith(AndroidJUnit4::class)
class SyncEngineTest {
    @get:Rule
    val dir = TemporaryFolder()

    private lateinit var h: SyncHarness

    @Before
    fun start() {
        h = SyncHarness(dir.root)
    }

    @After
    fun stop() = h.close()

    private fun body(request: RecordedRequest): JsonObject = Json.parseToJsonElement(request.body.readUtf8()).jsonObject

    private fun pushedIds(request: RecordedRequest): List<String> =
        body(request).getValue("rows").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }

    private fun accept(ids: List<String>, rejected: List<String> = emptyList()): MockResponse {
        val accepted = ids.mapIndexed { i, id -> """{"id":"$id","seq":${i + 1}}""" }.joinToString(",")
        val refused = rejected.joinToString(",") { """{"id":"$it","code":"validation_failed","message":"Bad row"}""" }
        return json("""{"accepted":[$accepted],"rejected":[$refused],"conflicts":[]}""")
    }

    private suspend fun note(noteId: String, title: String): String {
        val cut = h.repository.commit(noteId, PHONE, null, TextContent(null, null), TextContent(title, null))
        h.now = h.now.plusSeconds(1)
        return (cut as CommitResult.Cut).versionId
    }

    private fun change(
        seq: Long,
        type: EntityType,
        op: ChangeOp,
        entityId: String,
        payload: String,
        device: String = LAPTOP,
        name: String = "Laptop",
        received: String = "2025-03-03T11:00:00Z",
    ) = PulledChange(seq, type, entityId, op, Json.parseToJsonElement(payload).jsonObject, parseTime(received)!!, device, name)

    private fun version(id: String, parent: String?, device: String, body: String, at: String) = NoteVersionEntity(
        id, NOTE, parent, device, NoteKind.TEXT, "Groceries", body, null, parseTime(at)!!, parseTime(at),
    )

    @Test
    fun guestNotesJoinTheAccountAndUploadThenTheAccountDownloads() = runBlocking {
        note("00000000-0000-4000-8000-0000000000a1", "Written as a guest")
        assertTrue(h.db.outboxDao().getAllPending().all { it.userId == null })

        h.login()
        // Joined, not replaced: the rows get the user and stay pending until the server accepts them.
        val pending = h.db.outboxDao().getAllPending()
        assertEquals(2, pending.size)
        assertTrue(pending.all { it.userId == USER_ID })
        assertEquals(USER_ID, h.db.noteDao().getAllNotes().single().userId)
        assertEquals(USER_ID, h.store.signedInUserId())

        h.server.enqueue(accept(pending.map { it.id }))
        h.server.enqueue(emptyPull(7))
        assertEquals(SyncOutcome.DONE, h.engine.runOnce())

        val push = h.take()
        assertEquals("/sync/push", push.requestUrl!!.encodedPath)
        assertEquals("Bearer access-1", push.getHeader("Authorization"))
        val sent = body(push)
        assertEquals(PHONE, sent.getValue("device_id").jsonPrimitive.content)
        assertEquals(pending.map { it.id }, sent.getValue("rows").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content })
        val pull = h.take()
        assertEquals("/sync/pull", pull.requestUrl!!.encodedPath)
        assertEquals("0", pull.requestUrl!!.queryParameter("since"))
        assertEquals(PHONE, pull.requestUrl!!.queryParameter("device_id"))

        assertEquals(0, h.db.outboxDao().countPending())
        assertEquals(7L, h.store.localState().bookmark)
        assertEquals(SyncStatus.Synced, syncStatus(h.engine.state.value))
    }

    @Test
    fun aRejectedRowStaysPendingAndIsTheOnlyOneRetried() = runBlocking {
        h.login()
        h.repository.createLabel("Work")
        h.repository.createLabel("Home")
        val (first, second) = h.db.outboxDao().getAllPending().map { it.id }
        h.server.enqueue(accept(listOf(first), rejected = listOf(second)))
        h.server.enqueue(emptyPull(1))
        assertEquals(SyncOutcome.DONE, h.engine.runOnce())
        h.take()
        h.take()

        val left = h.db.outboxDao().getAllPending().single()
        assertEquals(second, left.id)
        assertEquals(1, left.attempts)
        assertEquals("Bad row", left.lastError)
        assertEquals(OutboxStatus.SENT, h.db.outboxDao().get(first)!!.status)

        h.server.enqueue(accept(listOf(second)))
        h.server.enqueue(emptyPull(2))
        h.engine.runOnce()
        assertEquals(listOf(second), pushedIds(h.take()))
        assertEquals(0, h.db.outboxDao().countPending())
    }

    @Test
    fun manyChangesGoInBatchesOfAHundred() = runBlocking {
        h.login()
        repeat(101) { h.repository.createLabel("Label $it") }
        val ids = h.db.outboxDao().getAllPending().map { it.id }
        h.server.enqueue(accept(ids.take(100)))
        h.server.enqueue(accept(ids.drop(100)))
        h.server.enqueue(emptyPull(0))
        assertEquals(SyncOutcome.DONE, h.engine.runOnce())
        assertEquals(100, pushedIds(h.take()).size)
        assertEquals(ids.drop(100), pushedIds(h.take()))
        assertEquals(0, h.db.outboxDao().countPending())
    }

    @Test
    fun aFullDownloadAppliesTheFixturePagesAndSavesTheBookmark() = runBlocking {
        h.login()
        h.server.enqueue(fixtureResponse("pull.json", "full download, first page"))
        h.server.enqueue(fixtureResponse("pull.json", "full download, last page"))
        assertEquals(SyncOutcome.DONE, h.engine.runOnce())
        // Nothing to push, so the first request is the pull.
        assertEquals("0", h.take().requestUrl!!.queryParameter("since"))
        assertEquals("5", h.take().requestUrl!!.queryParameter("since"))

        val note = h.db.noteDao().getNote(NOTE)!!
        assertEquals(V1, note.currentVersionId)
        assertTrue("seq 8 pinned it", note.isPinned)
        assertEquals(USER_ID, note.userId)
        assertEquals("Home", h.db.labelDao().getLabel("cccccccc-cccc-4ccc-8ccc-cccccccccccc")!!.name)
        assertEquals(1, h.repository.listActiveLabelIds(NOTE).size)
        assertEquals(setOf("dddddddd-dddd-4ddd-8ddd-ddddddddddd1"), h.repository.listTickedItemIds(NOTE))
        assertNotNull(h.db.reminderDao().get(NOTE))
        assertEquals(1, h.db.historyDao().getForNote(NOTE).size)
        assertEquals("Laptop", h.db.deviceDao().get(LAPTOP)!!.name)
        assertEquals(9L, h.store.localState().bookmark)
        assertEquals(listOf(NOTE), h.repository.listBoard(BoardView.Notes, BoardSort.EDITED).map { it.note.id })
    }

    @Test
    fun aPullThatDropsMidwayKeepsTheLastCommittedBookmark() = runBlocking {
        h.login()
        h.server.enqueue(fixtureResponse("pull.json", "full download, first page"))
        // The connection drops halfway through the second page.
        h.server.enqueue(
            fixtureResponse("pull.json", "full download, last page")
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        )
        assertEquals(SyncOutcome.RETRY, h.engine.runOnce())
        assertTrue(h.engine.state.value.unreachable)
        assertEquals(SyncStatus.Unreachable, syncStatus(h.engine.state.value))
        // The first page committed and saved its bookmark. The second never arrived, so nothing of it is here.
        assertEquals(5L, h.store.localState().bookmark)
        assertNotNull(h.db.noteDao().getNote(NOTE))
        assertNull(h.db.reminderDao().get(NOTE))
        h.take()
        h.take()

        // The next pull repeats from the saved bookmark.
        h.server.enqueue(fixtureResponse("pull.json", "full download, last page"))
        assertEquals(SyncOutcome.DONE, h.engine.runOnce())
        assertEquals("5", h.take().requestUrl!!.queryParameter("since"))
        assertEquals(9L, h.store.localState().bookmark)
        assertFalse(h.engine.state.value.unreachable)
    }

    @Test
    fun aBookmarkTooOldDownloadsEverythingAgain() = runBlocking {
        h.login()
        h.store.saveBookmark(3, h.now)
        h.server.enqueue(fixtureResponse("pull.json", "bookmark too old"))
        h.server.enqueue(fixtureResponse("pull.json", "full download, first page"))
        h.server.enqueue(fixtureResponse("pull.json", "full download, last page"))
        assertEquals(SyncOutcome.DONE, h.engine.runOnce())
        assertEquals("3", h.take().requestUrl!!.queryParameter("since"))
        assertEquals("0", h.take().requestUrl!!.queryParameter("since"))
        assertEquals("5", h.take().requestUrl!!.queryParameter("since"))
        assertEquals(9L, h.store.localState().bookmark)
    }

    @Test
    fun aServerThatIsDownIsRetriedLaterAndNothingIsLost() = runBlocking {
        h.login()
        h.repository.createLabel("Work")
        h.server.enqueue(problem(503, "unknown", "Down"))
        assertEquals(SyncOutcome.RETRY, h.engine.runOnce())
        assertEquals(SyncStatus.Unreachable, syncStatus(h.engine.state.value))
        assertEquals(1, h.db.outboxDao().countPending())
        // The waits: 1, 2, 4 seconds and so on, never more than 5 minutes.
        assertEquals(listOf(0L, 1_000L, 2_000L, 4_000L, 8_000L), (0..4).map { backoffDelayMs(it) })
        assertEquals(MAX_DELAY_MS, backoffDelayMs(10))
        assertEquals(MAX_DELAY_MS, backoffDelayMs(1_000))
    }

    @Test
    fun anExpiredAccessTokenIsRenewedQuietlyWithTheRefreshCookie() = runBlocking {
        h.login(access = "access-1", refresh = "refresh-1")
        h.clockMs += 20 * 60_000L
        h.server.enqueue(authResponse("access-2", "refresh-2"))
        h.server.enqueue(emptyPull(0))
        assertEquals(SyncOutcome.DONE, h.engine.runOnce())

        val refresh = h.take()
        assertEquals("/auth/refresh", refresh.requestUrl!!.encodedPath)
        assertEquals("refresh_token=refresh-1", refresh.getHeader("Cookie"))
        assertNull(refresh.getHeader("Authorization"))
        assertEquals("Bearer access-2", h.take().getHeader("Authorization"))
        // The new refresh token replaced the old one, in memory and in the store.
        assertEquals("refresh-2", h.tokens.current.refreshToken)
        assertEquals("refresh-2", h.tokenStore.read()!!.refreshToken)
    }

    @Test
    fun a401IsRenewedOnceAndTheRequestRepeated() = runBlocking {
        h.login(access = "access-1", refresh = "refresh-1")
        h.server.enqueue(problem(401, "unauthorized", "Sign in again."))
        h.server.enqueue(authResponse("access-2", "refresh-2"))
        h.server.enqueue(emptyPull(0))
        assertEquals(SyncOutcome.DONE, h.engine.runOnce())
        assertEquals("Bearer access-1", h.take().getHeader("Authorization"))
        assertEquals("/auth/refresh", h.take().requestUrl!!.encodedPath)
        val repeated = h.take()
        assertEquals("/sync/pull", repeated.requestUrl!!.encodedPath)
        assertEquals("Bearer access-2", repeated.getHeader("Authorization"))
    }

    @Test
    fun aRefusedRefreshAsksToLogInAgainAndKeepsTheUnsentChanges() = runBlocking {
        h.login()
        h.repository.createLabel("Work")
        // The account was deleted on another device: the pull says so, and the refresh token is revoked.
        h.server.enqueue(accept(emptyList()))
        h.server.enqueue(fixtureResponse("pull.json", "account deleted elsewhere"))
        h.server.enqueue(problem(401, "invalid_token", "Please log in again."))
        assertEquals(SyncOutcome.STOP, h.engine.runOnce())
        assertEquals(AuthStatus.EXPIRED, h.auth.status.value)
        assertFalse(h.engine.state.value.unreachable)
        assertEquals(1, h.db.outboxDao().countPending())
        assertEquals(USER_ID, h.store.signedInUserId())
        assertNull(h.tokens.current.refreshToken)
        // Until the user logs in again there is nothing to sync.
        val before = h.server.requestCount
        assertEquals(SyncOutcome.STOP, h.engine.runOnce())
        assertEquals(before, h.server.requestCount)
    }

    @Test
    fun aGuestDoesNotSync() = runBlocking {
        note("00000000-0000-4000-8000-0000000000a1", "Guest")
        assertEquals(SyncOutcome.STOP, h.engine.runOnce())
        assertEquals(0, h.server.requestCount)
        assertEquals(2, h.db.outboxDao().countPending())
    }

    @Test
    fun rowsForTheOpenNoteWaitAndTheBookmarkStopsBeforeThem() = runBlocking {
        h.login()
        h.openNoteId = NOTE
        h.server.enqueue(fixtureResponse("pull.json", "full download, first page"))
        assertEquals(SyncOutcome.DONE, h.engine.runOnce())
        h.take()
        // Seq 1 is the open note's version: held back, so nothing of the note was applied and the bookmark stays at 0.
        assertNull(h.db.noteDao().getNote(NOTE))
        assertEquals(0L, h.store.localState().bookmark)
        // The label (seq 3) doesn't belong to the note and is applied.
        assertNotNull(h.db.labelDao().getLabel("cccccccc-cccc-4ccc-8ccc-cccccccccccc"))

        h.openNoteId = null
        h.server.enqueue(fixtureResponse("pull.json", "full download, first page"))
        h.server.enqueue(fixtureResponse("pull.json", "full download, last page"))
        h.engine.runOnce()
        assertEquals("0", h.take().requestUrl!!.queryParameter("since"))
        assertEquals(V1, h.db.noteDao().getNote(NOTE)!!.currentVersionId)
        assertEquals(9L, h.store.localState().bookmark)
    }

    @Test
    fun anotherDevicesDraftShowsReadOnlyEvenOnTheOpenNoteAndGoesWhenItIsDeleted() = runBlocking {
        val noteId = "00000000-0000-4000-8000-0000000000a1"
        note(noteId, "Shared")
        h.openNoteId = noteId
        val draft = """{"note_id":"$noteId","device_id":"$LAPTOP","base_version_id":null,"kind":"text",
            "title":"Shared","body":"typing on the laptop","checklist_items":null,"updated_at":"2025-03-03T11:59:58Z"}"""
        val own = draft.replace(LAPTOP, PHONE).replace("typing on the laptop", "not mine")
        h.store.applyPulled(
            listOf(
                change(1, EntityType.DRAFT, ChangeOp.CREATE, noteId, draft),
                change(2, EntityType.DRAFT, ChangeOp.CREATE, noteId, own, device = PHONE, name = "Pixel 7"),
            ),
            since = 0, bookmark = 2, userId = USER_ID, openNoteId = noteId,
        )
        val shown = h.repository.listOtherDrafts(noteId, PHONE).single()
        assertEquals("Laptop", shown.deviceName)
        assertEquals("typing on the laptop", shown.draft.body)
        // This device's own draft is never replaced by a pull.
        assertNull(h.db.noteDao().getDraft(noteId, PHONE))

        val result = h.store.applyPulled(
            listOf(change(3, EntityType.DRAFT, ChangeOp.DELETE, noteId, "{}")),
            since = 2, bookmark = 3, userId = USER_ID, openNoteId = noteId,
        )
        assertFalse(result.deferred)
        assertTrue(h.repository.listOtherDrafts(noteId, PHONE).isEmpty())
    }

    /** contract/fixtures/conflict.json, from the laptop: its edit V2 merged, the phone's V3 came later. */
    @Test
    fun theLaptopPullsTheConflictKeepsItsEditAndThePickMatchesTheFixture() = runBlocking {
        val laptop = SyncHarness(dir.newFolder(), deviceId = LAPTOP)
        try {
            laptop.db.noteDao().insertVersion(version(V1, null, LAPTOP, "Milk\nEggs", "2025-03-01T08:00:00Z"))
            laptop.db.noteDao().insertVersion(version(V2, V1, LAPTOP, "Milk\nEggs\nBread", "2025-03-03T10:00:00Z"))
            laptop.db.noteDao().upsertNote(
                NoteEntity(NOTE, null, V2, false, false, null, null, null, parseTime("2025-03-01T08:00:00Z")!!,
                    parseTime("2025-03-03T10:00:00Z")!!, parseTime("2025-03-03T11:00:00Z")),
            )
            laptop.login()
            laptop.store.saveBookmark(11, laptop.now)

            laptop.server.enqueue(fixtureResponse("conflict.json", "laptop pulls the conflict"))
            assertEquals(SyncOutcome.DONE, laptop.engine.runOnce())
            assertEquals("11", laptop.take().requestUrl!!.queryParameter("since"))

            // The earlier edit stays current. The later one is kept, behind the badge.
            assertEquals(V2, laptop.db.noteDao().getNote(NOTE)!!.currentVersionId)
            assertNotNull(laptop.db.noteDao().getVersion(V3))
            val card = laptop.repository.listBoard(BoardView.Notes, BoardSort.EDITED).single()
            assertEquals(CONFLICT, card.conflictId)
            val compare = laptop.repository.getOpenConflict(NOTE)!!
            assertEquals(V2, compare.merged.id)
            assertEquals(V3, compare.conflicting.id)
            assertEquals("Phone", laptop.db.deviceDao().get(PHONE)!!.name)

            // Pick the later edit: it becomes current, both stay, and the pushed row is the fixture's.
            assertTrue(laptop.repository.pickConflictVersion(CONFLICT, V3, LAPTOP))
            assertEquals(V3, laptop.db.noteDao().getNote(NOTE)!!.currentVersionId)
            assertNull(laptop.repository.listBoard(BoardView.Notes, BoardSort.EDITED).single().conflictId)
            assertEquals(3, laptop.db.noteDao().getVersions(NOTE).size)
            assertFalse("a second pick is refused", laptop.repository.pickConflictVersion(CONFLICT, V2, LAPTOP))

            val expected = fixtureExchange("conflict.json", "later pick resolves it")
                .getValue("request").jsonObject.getValue("body").jsonObject.getValue("rows").jsonArray.single().jsonObject
            val rowId = laptop.db.outboxDao().getAllPending().single().id
            laptop.server.enqueue(accept(listOf(rowId)))
            laptop.server.enqueue(emptyPull(14))
            assertEquals(SyncOutcome.DONE, laptop.engine.runOnce())
            val sent = body(laptop.take()).getValue("rows").jsonArray.single().jsonObject
            assertEquals(expected.getValue("entity_type"), sent.getValue("entity_type"))
            assertEquals(expected.getValue("entity_id"), sent.getValue("entity_id"))
            assertEquals(expected.getValue("op"), sent.getValue("op"))
            assertEquals(expected.getValue("payload"), sent.getValue("payload"))
            assertEquals(
                parseTime(expected.getValue("client_at").jsonPrimitive.content),
                parseTime(sent.getValue("client_at").jsonPrimitive.content),
            )
        } finally {
            laptop.close()
        }
    }

    /** The same conflict from the phone, whose V3 arrived second: it ends on the merged V2 with the badge. */
    @Test
    fun thePhoneThatCameOnlineLaterShowsTheMergedEditWithTheBadge() = runBlocking {
        h.db.noteDao().insertVersion(version(V1, null, LAPTOP, "Milk\nEggs", "2025-03-01T08:00:00Z"))
        h.db.noteDao().insertVersion(version(V3, V1, PHONE, "Milk\nEggs\nTea", "2025-03-03T10:05:00Z"))
        h.db.noteDao().upsertNote(
            NoteEntity(NOTE, USER_ID, V3, false, false, null, null, null, parseTime("2025-03-01T08:00:00Z")!!,
                parseTime("2025-03-03T10:05:00Z")!!, parseTime("2025-03-01T08:05:01Z")),
        )
        val v2 = """{"id":"$V2","note_id":"$NOTE","parent_version_id":"$V1","device_id":"$LAPTOP","kind":"text",
            "title":"Groceries","body":"Milk\nEggs\nBread","checklist_items":null,"created_at":"2025-03-03T10:00:00Z"}"""
        val noteRow = """{"id":"$NOTE","current_version_id":"$V2","is_pinned":false,"is_archived":false,"color":null,
            "trashed_at":null,"created_at":"2025-03-01T08:00:00Z","updated_at":"2025-03-03T10:00:00Z"}"""
        val conflict = fixtureExchange("conflict.json", "phone comes online later")
            .getValue("response").jsonObject.getValue("body").jsonObject.getValue("conflicts").jsonArray.single().toString()
        h.store.applyPulled(
            listOf(
                change(10, EntityType.VERSION, ChangeOp.CREATE, V2, v2, received = "2025-03-03T11:00:00Z"),
                change(11, EntityType.NOTE, ChangeOp.UPDATE, NOTE, noteRow, received = "2025-03-03T11:00:00Z"),
                change(13, EntityType.CONFLICT, ChangeOp.CREATE, CONFLICT, conflict, device = PHONE, name = "Phone",
                    received = "2025-03-03T11:00:01Z"),
            ),
            since = 9, bookmark = 13, userId = USER_ID, openNoteId = null,
        )
        assertEquals(V2, h.db.noteDao().getNote(NOTE)!!.currentVersionId)
        assertEquals(CONFLICT, h.repository.listBoard(BoardView.Notes, BoardSort.EDITED).single().conflictId)
        assertNotNull(h.db.noteDao().getVersion(V3))
    }

    @Test
    fun anEditOfANoteTrashedElsewhereStaysInTheTrashWithTheBanner() = runBlocking {
        h.db.noteDao().insertVersion(version(V1, null, LAPTOP, "Milk", "2025-03-01T08:00:00Z"))
        h.db.noteDao().insertVersion(version(V2, V1, LAPTOP, "Milk\nTea", "2025-03-03T10:00:00Z").copy(
            receivedAt = parseTime("2025-03-03T11:00:05Z"),
        ))
        h.db.deviceDao().upsert(com.tracepad.data.local.DeviceEntity(LAPTOP, "Laptop"))
        // Trashed on this phone and accepted at 11:00:00; the laptop's edit arrived after it.
        h.db.noteDao().upsertNote(
            NoteEntity(NOTE, USER_ID, V2, false, false, null, parseTime("2025-03-03T10:59:00Z"), null,
                parseTime("2025-03-01T08:00:00Z")!!, parseTime("2025-03-03T10:59:00Z")!!, parseTime("2025-03-03T11:00:00Z")),
        )
        val card = h.repository.listBoard(BoardView.Trash, BoardSort.EDITED).single()
        assertEquals(LAPTOP, card.editedAfterTrashBy)
        assertEquals("Laptop", card.editedAfterTrashByName)
        assertEquals(
            "Edited on Laptop after being trashed.",
            com.tracepad.ui.board.editedAfterTrashText(card.editedAfterTrashBy!!, card.editedAfterTrashByName, PHONE),
        )
    }
}
