package com.tracepad.data.remote

import com.tracepad.data.local.SyncRepository
import com.tracepad.data.remote.api.AuthApi
import com.tracepad.data.remote.model.AuthResponse
import com.tracepad.data.remote.model.LoginRequest
import com.tracepad.data.remote.model.Platform
import com.tracepad.data.remote.model.RegisterRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Cookie
import okhttp3.Interceptor
import retrofit2.Response
import java.util.UUID

// Accounts on the device: the same behavior as web/src/api/auth.ts, http.ts, session.ts and
// features/auth/AuthContext.tsx. The refresh token comes as an httpOnly cookie on /auth; the phone keeps it,
// and the access token, encrypted in DataStore, and sends the cookie back on /auth/refresh and /auth/logout.

/** guest: no account. signedIn: has an account. expired: the refresh token was refused, "Please log in again." */
enum class AuthStatus { GUEST, SIGNED_IN, EXPIRED }

const val REFRESH_COOKIE = "refresh_token"

/** Refresh a little early so a request does not leave with a token about to lapse. */
private const val EXPIRY_MARGIN_MS = 30_000L

/** The login in memory. The OkHttp interceptor reads it on every request. */
class SessionTokens {
    @Volatile
    var current: StoredTokens = StoredTokens()

    /** The access token, or null when there is none or it is about to expire. */
    fun access(nowMs: Long): String? =
        current.accessToken?.takeIf { nowMs < current.accessExpiresAtMs - EXPIRY_MARGIN_MS }
}

/**
 * Adds the access token to every request outside /auth, and the refresh cookie to /auth/refresh and
 * /auth/logout. Nothing is logged.
 */
class SessionInterceptor(private val tokens: SessionTokens) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val request = chain.request()
        val path = request.url.encodedPath
        val builder = request.newBuilder()
        val stored = tokens.current
        when {
            path.endsWith("/auth/refresh") || path.endsWith("/auth/logout") ->
                stored.refreshToken?.let { builder.header("Cookie", "$REFRESH_COOKIE=$it") }
            "/auth/" in path -> Unit
            request.header("Authorization") == null ->
                stored.accessToken?.let { builder.header("Authorization", "Bearer $it") }
        }
        return chain.proceed(builder.build())
    }
}

/** What a response's Set-Cookie said about the refresh token. */
internal sealed interface RefreshCookie {
    data object Absent : RefreshCookie

    data object Cleared : RefreshCookie

    data class Value(val token: String) : RefreshCookie
}

internal fun refreshCookieOf(response: Response<*>, nowMs: Long): RefreshCookie {
    val raw = response.raw()
    for (header in raw.headers("Set-Cookie")) {
        val cookie = Cookie.parse(raw.request.url, header) ?: continue
        if (cookie.name != REFRESH_COOKIE) continue
        return if (cookie.value.isEmpty() || cookie.expiresAt <= nowMs) RefreshCookie.Cleared else RefreshCookie.Value(cookie.value)
    }
    return RefreshCookie.Absent
}

class AuthRepository(
    private val authApi: AuthApi,
    private val tokens: SessionTokens,
    private val store: TokenStore,
    private val sync: SyncRepository,
    private val deviceId: suspend () -> String,
    /** devices.name, for "Phone is editing" on the other devices. */
    private val deviceName: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _status = MutableStateFlow(AuthStatus.GUEST)
    val status: StateFlow<AuthStatus> = _status.asStateFlow()

    private val _email = MutableStateFlow<String?>(null)
    val email: StateFlow<String?> = _email.asStateFlow()

    private val refreshLock = Mutex()
    private val loadLock = Mutex()
    private var loaded = false

    /** Reads the stored login once per process. The device's user decides guest, signed in or expired. */
    suspend fun restore() = loadLock.withLock {
        if (loaded) return@withLock
        val userId = sync.signedInUserId()
        val stored = store.read()
        if (userId == null) {
            // A login whose account never joined this device (a crash in between) is dropped.
            if (stored != null) store.clear()
            tokens.current = StoredTokens()
            _status.value = AuthStatus.GUEST
        } else {
            tokens.current = stored ?: StoredTokens()
            _email.value = stored?.email
            _status.value = if (stored?.refreshToken != null) AuthStatus.SIGNED_IN else AuthStatus.EXPIRED
        }
        loaded = true
    }

    /** True when sync may run: an account with a refresh token. */
    suspend fun canSync(): Boolean {
        restore()
        return _status.value == AuthStatus.SIGNED_IN && tokens.current.refreshToken != null
    }

    suspend fun register(email: String, password: String) {
        restore()
        if (sync.signedInUserId() != null) throw ApiError(0, "other_account", OTHER_ACCOUNT_MESSAGE)
        val request = RegisterRequest(UUID.fromString(deviceId()), deviceName, Platform.ANDROID, email.trim(), password)
        val response = call { authApi.register(request) }
        val account = signedIn(response)
        // First time here: guest notes join the account. Sync then pushes them and pulls the account's.
        sync.joinAccount(account.user.id.toString())
        _status.value = AuthStatus.SIGNED_IN
    }

    suspend fun login(email: String, password: String) {
        restore()
        val existing = sync.signedInUserId()
        val request = LoginRequest(UUID.fromString(deviceId()), deviceName, Platform.ANDROID, email.trim(), password)
        val response = call { authApi.login(request) }
        if (!response.isSuccessful) throw response.toApiError()
        val body = response.body()!!
        val userId = body.user.id.toString()
        if (existing != null && existing != userId) {
            // Two accounts on one device are not supported in v1. Undo this login on the server.
            val cookie = refreshCookieOf(response, clock())
            if (cookie is RefreshCookie.Value) {
                val before = tokens.current
                tokens.current = StoredTokens(refreshToken = cookie.token)
                runCatching { call { authApi.logout() } }
                tokens.current = before
            }
            throw ApiError(0, "other_account", OTHER_ACCOUNT_MESSAGE)
        }
        signedIn(response)
        if (existing == null) sync.joinAccount(userId)
        _status.value = AuthStatus.SIGNED_IN
    }

    /**
     * Revokes this device's refresh token, best effort, and wipes this device. Callers warn about unsynced
     * changes first. Offline, the device still logs out; the server token lapses on its own.
     */
    suspend fun logout() {
        restore()
        if (tokens.current.refreshToken != null) runCatching { call { authApi.logout() } }
        tokens.current = StoredTokens()
        store.clear()
        sync.clearLocalData()
        _email.value = null
        _status.value = AuthStatus.GUEST
    }

    /**
     * A request that needs the access token. A missing or expiring token is renewed first. A 401 renews it
     * once and repeats the request. The user sees none of this.
     */
    suspend fun <T> authorized(block: suspend () -> Response<T>): Response<T> {
        restore()
        var token = tokens.access(clock())
        if (token == null && hasSession() && renew(stale = null)) token = tokens.access(clock())
        val response = call(block)
        if (response.code() != 401 || !hasSession()) return response
        if (!renew(stale = token)) return response
        return call(block)
    }

    private fun hasSession(): Boolean = _status.value == AuthStatus.SIGNED_IN && tokens.current.refreshToken != null

    /**
     * Trades the refresh token for a new access token. One at a time, because the server accepts each refresh
     * token only once; a caller that waited finds the new token and stops. A refused refresh ends the session.
     * A network failure does not: the user stays signed in and the caller sees the failure.
     */
    private suspend fun renew(stale: String?): Boolean = refreshLock.withLock {
        val now = tokens.access(clock())
        if (now != null && now != stale) return@withLock true
        if (!hasSession()) return@withLock false
        val response = try {
            call { authApi.refresh() }
        } catch (_: NetworkError) {
            return@withLock false
        }
        if (response.isSuccessful) {
            signedIn(response)
            true
        } else {
            if (response.code() == 401) expire()
            false
        }
    }

    /** "Please log in again." The notes and unsent changes stay; only the tokens go. */
    private suspend fun expire() {
        tokens.current = StoredTokens(email = tokens.current.email)
        store.write(tokens.current)
        _status.value = AuthStatus.EXPIRED
    }

    /** Keeps the tokens from a successful register, login or refresh. */
    private suspend fun signedIn(response: Response<AuthResponse>): AuthResponse {
        if (!response.isSuccessful) throw response.toApiError()
        val body = response.body() ?: throw ApiError(response.code(), "unknown", "Something went wrong.")
        val now = clock()
        val refresh = when (val cookie = refreshCookieOf(response, now)) {
            is RefreshCookie.Value -> cookie.token
            RefreshCookie.Cleared -> null
            RefreshCookie.Absent -> tokens.current.refreshToken
        }
        val next = StoredTokens(
            refreshToken = refresh,
            accessToken = body.accessToken,
            accessExpiresAtMs = now + body.expiresIn * 1000L,
            email = body.user.email,
        )
        tokens.current = next
        store.write(next)
        _email.value = body.user.email
        return body
    }
}
