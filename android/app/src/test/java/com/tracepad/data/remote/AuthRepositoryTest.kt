package com.tracepad.data.remote

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.data.local.CommitResult
import com.tracepad.domain.TextContent
import com.tracepad.sync.PHONE
import com.tracepad.sync.SyncHarness
import com.tracepad.sync.USER_ID
import com.tracepad.sync.authResponse
import com.tracepad.sync.json
import com.tracepad.sync.problem
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthRepositoryTest {
    @get:Rule
    val dir = TemporaryFolder()

    private lateinit var h: SyncHarness

    @Before
    fun start() {
        h = SyncHarness(dir.root)
    }

    @After
    fun stop() = h.close()

    private suspend inline fun expectApiError(block: () -> Unit): ApiError {
        try {
            block()
        } catch (error: ApiError) {
            return error
        }
        fail("expected an ApiError")
        throw AssertionError()
    }

    @Test
    fun registerSendsThisDeviceAndKeepsTheTokensEncrypted() = runBlocking {
        h.server.enqueue(authResponse("access-1", "refresh-secret-1", code = 201))
        h.auth.register("  sam@example.com ", "password1")

        val sent = Json.parseToJsonElement(h.take().body.readUtf8()).jsonObject
        assertEquals("sam@example.com", sent.getValue("email").jsonPrimitive.content)
        assertEquals(PHONE, sent.getValue("device_id").jsonPrimitive.content)
        assertEquals("Pixel 7", sent.getValue("device_name").jsonPrimitive.content)
        assertEquals("android", sent.getValue("platform").jsonPrimitive.content)

        assertEquals(AuthStatus.SIGNED_IN, h.auth.status.value)
        assertEquals("sam@example.com", h.auth.email.value)
        assertEquals(USER_ID, h.store.signedInUserId())
        val stored = h.tokenStore.read()!!
        assertEquals("refresh-secret-1", stored.refreshToken)
        assertEquals("access-1", stored.accessToken)
        // DataStore holds only ciphertext.
        val onDisk = h.tokenFile.readBytes().decodeToString()
        assertFalse(onDisk.contains("refresh-secret-1"))
        assertFalse(onDisk.contains("access-1"))
        assertFalse(onDisk.contains("sam@example.com"))
    }

    @Test
    fun aDuplicateEmailAndAWrongPasswordComeBackAsTheServerSaidThem() = runBlocking {
        h.server.enqueue(problem(409, "email_in_use", "That email already has an account."))
        val taken = expectApiError { h.auth.register("sam@example.com", "password1") }
        assertEquals("email_in_use", taken.code)
        assertEquals(AuthStatus.GUEST, h.auth.status.value)

        h.server.enqueue(problem(401, "invalid_credentials", "Email or password is wrong."))
        val wrong = expectApiError { h.auth.login("sam@example.com", "nope") }
        assertEquals(401, wrong.status)
        assertEquals("Email or password is wrong.", wrong.message)

        h.server.enqueue(problem(429, "too_many_attempts", "Too many tries.").addHeader("Retry-After", "120"))
        val locked = expectApiError { h.auth.login("sam@example.com", "nope") }
        assertEquals(120, locked.retryAfter)
        assertNull(h.store.signedInUserId())
    }

    @Test
    fun offlineLoginIsANetworkErrorAndNothingChanges() = runBlocking {
        h.server.shutdown()
        try {
            h.auth.login("sam@example.com", "password1")
            fail("expected a NetworkError")
        } catch (_: NetworkError) {
        }
        assertEquals(AuthStatus.GUEST, h.auth.status.value)
    }

    @Test
    fun aSecondAccountOnThisDeviceIsRefusedAndItsLoginUndone() = runBlocking {
        h.login()
        h.server.enqueue(
            json("""{"access_token":"other","expires_in":900,"user":{"id":"99999999-0000-4000-8000-000000000002","email":"x@example.com"}}""")
                .addHeader("Set-Cookie", "refresh_token=other-refresh; Path=/auth; Max-Age=100"),
        )
        h.server.enqueue(json("", 204))
        val error = expectApiError { h.auth.login("x@example.com", "password1") }
        assertEquals("other_account", error.code)
        h.take()
        val undo = h.take()
        assertEquals("/auth/logout", undo.requestUrl!!.encodedPath)
        assertEquals("refresh_token=other-refresh", undo.getHeader("Cookie"))
        assertEquals("refresh-1", h.tokens.current.refreshToken)
        assertEquals(USER_ID, h.store.signedInUserId())
    }

    @Test
    fun loggingOutRevokesTheTokenAndWipesTheDeviceButKeepsItsId() = runBlocking {
        h.login()
        val cut = h.repository.commit("00000000-0000-4000-8000-0000000000a1", PHONE, null,
            TextContent(null, null), TextContent("Unsent", null))
        assertTrue(cut is CommitResult.Cut)
        assertEquals(2, h.store.countPending())

        h.server.enqueue(json("", 204).addHeader("Set-Cookie", "refresh_token=; Path=/auth; Max-Age=0"))
        h.auth.logout()
        val request = h.take()
        assertEquals("/auth/logout", request.requestUrl!!.encodedPath)
        assertEquals("refresh_token=refresh-1", request.getHeader("Cookie"))

        assertEquals(AuthStatus.GUEST, h.auth.status.value)
        assertNull(h.tokenStore.read())
        assertTrue(h.db.noteDao().getAllNotes().isEmpty())
        assertEquals(0, h.store.countPending())
        val state = h.store.localState()
        assertEquals(PHONE, state.deviceId)
        assertNull(state.userId)
        assertEquals(0L, state.bookmark)
    }

    @Test
    fun loggingOutOfflineStillWipesTheDevice() = runBlocking {
        h.login()
        h.server.shutdown()
        h.auth.logout()
        assertEquals(AuthStatus.GUEST, h.auth.status.value)
        assertNull(h.store.signedInUserId())
    }

    @Test
    fun aRestartRestoresTheLoginFromTheStore() = runBlocking {
        h.login(access = "access-1", refresh = "refresh-1")
        val tokens = SessionTokens()
        val again = AuthRepository(h.apis.auth, tokens, h.tokenStore, h.store, h.repository::deviceId, "Pixel 7")
        again.restore()
        assertEquals(AuthStatus.SIGNED_IN, again.status.value)
        assertEquals("refresh-1", tokens.current.refreshToken)
        assertEquals("sam@example.com", again.email.value)
    }

    @Test
    fun aSetCookieThatClearsTheTokenReadsAsCleared() {
        val url = "http://localhost/auth/logout"
        val response = retrofit2.Response.success(
            Unit,
            okhttp3.Response.Builder()
                .request(okhttp3.Request.Builder().url(url).build())
                .protocol(okhttp3.Protocol.HTTP_1_1).code(204).message("No Content")
                .addHeader("Set-Cookie", "refresh_token=; Path=/auth; Max-Age=0").build(),
        )
        assertEquals(RefreshCookie.Cleared, refreshCookieOf(response, System.currentTimeMillis()))
    }
}
