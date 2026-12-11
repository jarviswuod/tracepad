package com.tracepad.ui.auth

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.CommitResult
import com.tracepad.data.remote.AuthStatus
import com.tracepad.domain.ChangeOp
import com.tracepad.domain.EntityType
import com.tracepad.domain.TextContent
import com.tracepad.sync.LAPTOP
import com.tracepad.sync.PHONE
import com.tracepad.sync.SyncHarness
import com.tracepad.sync.SyncStatus
import com.tracepad.sync.USER_ID
import com.tracepad.data.local.PulledChange
import com.tracepad.data.local.parseTime
import com.tracepad.ui.TracepadTheme
import com.tracepad.ui.editor.EditorScreen
import com.tracepad.ui.editor.otherDraftTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthAndSyncScreensTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val dir = TemporaryFolder()

    private lateinit var h: SyncHarness

    @Before
    fun start() {
        h = SyncHarness(dir.root)
    }

    @After
    fun stop() = h.close()

    @Test
    fun aBadEmailIsShownOnTheFormAndNothingIsSent() {
        compose.setContent {
            TracepadTheme { LoginScreen(h.auth, expired = false, onDone = {}, onRegister = {}, onBack = {}) }
        }
        compose.onNodeWithTag(AUTH_EMAIL_TAG).performTextInput("not-an-email")
        compose.onNodeWithTag(AUTH_PASSWORD_TAG).performTextInput("password1")
        compose.onNodeWithTag(AUTH_SUBMIT_TAG).performClick()
        compose.onNodeWithText("Enter a valid email address.").assertExists()
        assertEquals(0, h.server.requestCount)
    }

    @Test
    fun registeringOfflineIsDisabledAndSaysWhy() {
        compose.setContent {
            TracepadTheme { RegisterScreen(h.auth, online = false, onDone = {}, onLogin = {}, onBack = {}) }
        }
        compose.onNodeWithTag(AUTH_SUBMIT_TAG).assertIsNotEnabled()
        compose.onNodeWithText(REGISTER_OFFLINE_TEXT).assertExists()
    }

    @Test
    fun aTakenEmailOffersToLogIn() {
        h.server.enqueue(com.tracepad.sync.problem(409, "email_in_use", "That email already has an account."))
        compose.setContent {
            TracepadTheme { RegisterScreen(h.auth, online = true, onDone = {}, onLogin = {}, onBack = {}) }
        }
        compose.onNodeWithTag(AUTH_EMAIL_TAG).performTextInput("sam@example.com")
        compose.onNodeWithTag(AUTH_PASSWORD_TAG).performTextInput("password1")
        compose.onNodeWithTag(AUTH_SUBMIT_TAG).performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Log in?")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("That email already has an account.").assertExists()
    }

    @Test
    fun loggingOutWithUnsentChangesWarnsFirst() {
        var loggedOut = false
        var synced = false
        compose.setContent {
            TracepadTheme {
                AccountSheet(
                    status = AuthStatus.SIGNED_IN,
                    email = "sam@example.com",
                    sync = SyncStatus.Waiting(3),
                    countUnsynced = { 3 },
                    onLogin = {},
                    onRegister = {},
                    onSyncNow = { synced = true },
                    onLogout = { loggedOut = true },
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("3 waiting").assertExists()
        compose.onNodeWithText("Log out").performClick()
        compose.onNodeWithText("3 changes haven't synced").assertExists()
        compose.onNodeWithText("Sync first").performClick()
        compose.waitForIdle()
        assertEquals(true, synced)
        assertFalse(loggedOut)
        compose.onNodeWithText("3 changes haven't synced").assertDoesNotExist()
    }

    @Test
    fun theOpenNoteShowsTheLaptopsDraftReadOnly() {
        val noteId = "00000000-0000-4000-8000-0000000000a1"
        runBlocking {
            val cut = h.repository.commit(noteId, PHONE, null, TextContent(null, null), TextContent("Shared", "mine"))
            check(cut is CommitResult.Cut)
            val draft = """{"note_id":"$noteId","device_id":"$LAPTOP","base_version_id":null,"kind":"text",
                "title":"Shared","body":"typing on the laptop","checklist_items":null,"updated_at":"${java.time.Instant.now()}"}"""
            h.store.applyPulled(
                listOf(
                    PulledChange(1, EntityType.DRAFT, noteId, ChangeOp.CREATE, Json.parseToJsonElement(draft).jsonObject,
                        parseTime("2025-03-03T11:00:00Z")!!, LAPTOP, "Laptop"),
                ),
                since = 0, bookmark = 1, userId = USER_ID, openNoteId = noteId,
            )
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        compose.setContent {
            TracepadTheme {
                EditorScreen(
                    repository = h.repository, appScope = scope, deviceId = PHONE, noteId = noteId,
                    draftDebounceMs = 1_000, onLeft = {}, onHistory = {}, onTrash = {}, onArchive = {},
                )
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasTestTag(otherDraftTag(LAPTOP))).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Laptop is editing").assertExists()
        compose.onNodeWithText("typing on the laptop").assertExists()
        // This device's own text is untouched.
        compose.onNodeWithText("mine").assertExists()
    }
}
