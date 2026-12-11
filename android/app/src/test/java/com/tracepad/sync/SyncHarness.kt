package com.tracepad.sync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.tracepad.data.local.NoteRepository
import com.tracepad.data.local.SyncRepository
import com.tracepad.data.local.TracepadDatabase
import com.tracepad.data.remote.AuthRepository
import com.tracepad.data.remote.RemoteApis
import com.tracepad.data.remote.SessionTokens
import com.tracepad.data.remote.TokenCipher
import com.tracepad.data.remote.TokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

const val USER_ID = "99999999-0000-4000-8000-000000000001"
const val LAPTOP = "11111111-1111-4111-8111-111111111111"
const val PHONE = "22222222-2222-4222-8222-222222222222"

/**
 * A stand-in for KeystoreTokenCipher: the Android Keystore isn't on the JVM, and Robolectric's class loader
 * fails the JDK's JCE provider check. A keyed XOR stream with a random 12-byte nonce in front, the same layout,
 * so tests can see that only ciphertext reaches DataStore. Not for real use.
 */
class SoftwareCipher : TokenCipher {
    private val key = java.util.Random().nextLong()

    private fun pad(nonce: ByteArray, size: Int): ByteArray {
        val random = java.util.Random(key xor java.nio.ByteBuffer.wrap(nonce, 0, 8).long)
        return ByteArray(size).also(random::nextBytes)
    }

    override fun encrypt(plain: ByteArray): ByteArray {
        val nonce = ByteArray(12).also(java.util.Random()::nextBytes)
        val stream = pad(nonce, plain.size)
        return nonce + ByteArray(plain.size) { (plain[it].toInt() xor stream[it].toInt()).toByte() }
    }

    override fun decrypt(data: ByteArray): ByteArray {
        val nonce = data.copyOfRange(0, 12)
        val body = data.copyOfRange(12, data.size)
        val stream = pad(nonce, body.size)
        return ByteArray(body.size) { (body[it].toInt() xor stream[it].toInt()).toByte() }
    }
}

fun json(body: String, code: Int = 200): MockResponse =
    MockResponse().setResponseCode(code)
        .setHeader("Content-Type", if (code in 200..299) "application/json" else "application/problem+json")
        .setBody(body)

fun problem(code: Int, errorCode: String, detail: String): MockResponse =
    json("""{"type":"about:blank","title":"Error","status":$code,"detail":"$detail","code":"$errorCode"}""", code)

/** A signed-in answer from /auth/login, /auth/register or /auth/refresh, with the refresh cookie. */
fun authResponse(access: String, refresh: String, expiresIn: Int = 900, code: Int = 200): MockResponse =
    json("""{"access_token":"$access","expires_in":$expiresIn,"user":{"id":"$USER_ID","email":"sam@example.com"}}""", code)
        .addHeader("Set-Cookie", "refresh_token=$refresh; Path=/auth; Max-Age=2592000; Secure; HttpOnly; SameSite=Strict")
        .addHeader("Cache-Control", "no-store")

fun emptyPull(bookmark: Long): MockResponse = json("""{"changes":[],"bookmark":$bookmark,"has_more":false}""")

fun emptyPush(): MockResponse = json("""{"accepted":[],"rejected":[],"conflicts":[]}""")

private val fixtureJson = Json { ignoreUnknownKeys = true }

/** One exchange of a contract fixture, by name. */
fun fixtureExchange(file: String, name: String): JsonObject =
    fixtureJson.parseToJsonElement(File("../../contract/fixtures/$file").readText()).jsonObject
        .getValue("exchanges").jsonArray.map { it.jsonObject }
        .first { it.getValue("name").jsonPrimitive.content == name }

fun fixtureResponse(file: String, name: String): MockResponse {
    val exchange = fixtureExchange(file, name)
    val status = exchange.getValue("status").jsonPrimitive.content.toInt()
    return json(exchange.getValue("response").jsonObject.getValue("body").toString(), status)
}

/** The app's data, remote and sync layers on an in-memory database and a mock server. */
class SyncHarness(dir: File, deviceId: String = PHONE) {
    val server = MockWebServer().apply { start() }
    val db: TracepadDatabase = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(), TracepadDatabase::class.java,
    ).allowMainThreadQueries().build()

    var now: Instant = Instant.parse("2025-03-03T12:00:00Z")
    private var ids = 0
    val repository = NoteRepository(db, clock = { now }, newId = {
        // The first id is the device id. Later ids are UUIDs, as the server wants.
        if (ids++ == 0) deviceId else "00000000-0000-4000-8000-%012d".format(ids)
    })

    init {
        // Claimed first, so this device has the id the test asked for.
        kotlinx.coroutines.runBlocking { repository.deviceId() }
    }

    val store = SyncRepository(db, repository::deviceId)
    val tokens = SessionTokens()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val tokenFile = File(dir, "session.preferences_pb")
    val tokenStore = TokenStore(PreferenceDataStoreFactory.create(scope = scope) { tokenFile }, SoftwareCipher())
    val apis = RemoteApis(server.url("/").toString(), tokens)
    var clockMs: Long = now.toEpochMilli()
    val auth = AuthRepository(apis.auth, tokens, tokenStore, store, repository::deviceId, "Pixel 7", clock = { clockMs })
    var openNoteId: String? = null
    val engine = SyncEngine(apis.sync, auth, store, openNoteId = { openNoteId }, clock = { now })

    /** Logs in with the mock server's answer and takes that request off the queue. */
    suspend fun login(access: String = "access-1", refresh: String = "refresh-1") {
        server.enqueue(authResponse(access, refresh))
        auth.login("sam@example.com", "password1")
        server.takeRequest(5, TimeUnit.SECONDS)
    }

    fun take() = server.takeRequest(5, TimeUnit.SECONDS) ?: error("no request reached the server")

    fun close() {
        server.shutdown()
        db.close()
        scope.cancel()
    }
}
