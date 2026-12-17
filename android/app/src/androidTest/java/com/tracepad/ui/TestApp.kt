package com.tracepad.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.tracepad.AppContainer
import com.tracepad.data.local.CommitResult
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.TracepadDatabase
import com.tracepad.domain.TextContent
import com.tracepad.ui.board.BOARD_TAG
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.time.Instant

/** The real app on an in-memory database. Seed it before [start]. */
class TestApp(draftDebounceMs: Long = 1_000) {
    val db: TracepadDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        TracepadDatabase::class.java,
    ).build()

    /** A clock the seed can move, so seeded notes have distinct times. */
    var now: Instant = Instant.parse("2025-03-01T08:00:00Z")
    private var useRealClock = false
    val repository = NoteRepository(db, clock = { if (useRealClock) Instant.now() else now })
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val container = AppContainer(repository, scope, draftDebounceMs)
    val deviceId: String = runBlocking { repository.deviceId() }

    /** A note with one version, `seconds` after the seed's start. */
    fun note(noteId: String, title: String?, body: String? = null): String = runBlocking {
        now = now.plusSeconds(1)
        (repository.commit(noteId, deviceId, null, TextContent(null, null), TextContent(title, body)) as CommitResult.Cut)
            .versionId
    }

    fun edit(noteId: String, title: String?, body: String?): String = runBlocking {
        now = now.plusSeconds(1)
        val current = repository.getListedNote(noteId)!!.version
        val result = repository.commit(
            noteId, deviceId, current.id, TextContent(current.title, current.body), TextContent(title, body),
        )
        (result as CommitResult.Cut).versionId
    }

    fun start(compose: ComposeContentTestRule) {
        useRealClock = true
        compose.setContent { TracepadApp(container) }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTagCount(BOARD_TAG) > 0
        }
    }

    fun close() {
        scope.cancel()
        db.close()
    }
}

fun ComposeContentTestRule.onAllNodesWithTagCount(tag: String): Int =
    onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.TestTag, tag)).fetchSemanticsNodes().size

/** Card tags from top to bottom, then left to right. */
fun ComposeContentTestRule.cardOrder(): List<String> =
    onAllNodes(SemanticsMatcher("is a note card") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("note-card-") == true
    }).fetchSemanticsNodes()
        .sortedWith(compareBy({ it.positionInRoot.y }, { it.positionInRoot.x }))
        .map { it.config[SemanticsProperties.TestTag].removePrefix("note-card-") }

fun ComposeContentTestRule.waitForTag(tag: String, timeoutMs: Long = 10_000) {
    waitUntil(timeoutMs) { onAllNodesWithTagCount(tag) > 0 }
    onNodeWithTag(tag)
}
