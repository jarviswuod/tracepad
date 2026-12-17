package com.tracepad.data.remote

import com.tracepad.data.remote.api.SyncApi
import com.tracepad.data.remote.infrastructure.ApiClient
import com.tracepad.data.remote.infrastructure.Serializer
import com.tracepad.data.remote.model.Error as Problem
import com.tracepad.data.remote.model.PullResponse
import com.tracepad.data.remote.model.PushRequest
import com.tracepad.data.remote.model.PushResponse
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.UUID

/**
 * Plays every exchange in contract/fixtures through the Retrofit API generated from
 * contract/openapi.yaml: the request the app sends and the response it reads back.
 */
class ContractFixturesTest {
    private val json = Serializer.kotlinxSerializationJson
    private val fixtures = File("../../contract/fixtures")
    private lateinit var server: MockWebServer
    private lateinit var api: SyncApi

    @Before
    fun start() {
        server = MockWebServer()
        server.start()
        api = ApiClient(baseUrl = server.url("/").toString()).createService(SyncApi::class.java)
    }

    @After
    fun stop() = server.shutdown()

    @Test
    fun everyFixtureExchangeMatchesTheGeneratedApi() = runTest {
        val files = listOf("push.json", "pull.json", "conflict.json")
        var played = 0
        for (name in files) {
            val fixture = json.parseToJsonElement(File(fixtures, name).readText()).jsonObject
            for (exchange in fixture.getValue("exchanges").jsonArray.map { it.jsonObject }) {
                val label = "$name: ${exchange.getValue("name").jsonPrimitive.content}"
                when (val operation = exchange.getValue("operation").jsonPrimitive.content) {
                    "pushSync" -> playPush(label, exchange)
                    "pullSync" -> playPull(label, exchange)
                    else -> throw AssertionError("$label: unknown operation $operation")
                }
                played++
            }
        }
        assertEquals(12, played)
    }

    private suspend fun playPush(label: String, exchange: JsonObject) {
        val requestBody = exchange.getValue("request").jsonObject.getValue("body")
        val request = json.decodeFromJsonElement(PushRequest.serializer(), requestBody)
        enqueue(exchange)

        val response = api.pushSync(request)

        val recorded = server.takeRequest()
        assertEquals(label, "POST", recorded.method)
        assertEquals(label, "/sync/push", recorded.requestUrl!!.encodedPath)
        val sent = json.decodeFromString(PushRequest.serializer(), recorded.body.readUtf8())
        assertEquals(label, request, sent)
        assertEquals(label, requestBody, json.encodeToJsonElement(PushRequest.serializer(), sent).normalized(requestBody))

        checkResponse(label, exchange, response.code(), response.body(), response.errorBody()?.string()) {
            json.decodeFromJsonElement(PushResponse.serializer(), it)
        }
    }

    private suspend fun playPull(label: String, exchange: JsonObject) {
        val query = exchange.getValue("request").jsonObject.getValue("query").jsonObject
        enqueue(exchange)

        val response = api.pullSync(
            deviceId = UUID.fromString(query.getValue("device_id").jsonPrimitive.content),
            since = query.getValue("since").jsonPrimitive.long,
            limit = query["limit"]?.jsonPrimitive?.int,
        )

        val recorded = server.takeRequest()
        assertEquals(label, "GET", recorded.method)
        val url = recorded.requestUrl!!
        assertEquals(label, "/sync/pull", url.encodedPath)
        for ((key, value) in query) {
            assertEquals("$label: query $key", value.jsonPrimitive.content, url.queryParameter(key))
        }

        checkResponse(label, exchange, response.code(), response.body(), response.errorBody()?.string()) {
            json.decodeFromJsonElement(PullResponse.serializer(), it)
        }
    }

    private fun <T> checkResponse(
        label: String,
        exchange: JsonObject,
        code: Int,
        body: T?,
        errorBody: String?,
        decode: (JsonElement) -> T,
    ) {
        val status = exchange.getValue("status").jsonPrimitive.int
        val expected = exchange.getValue("response").jsonObject.getValue("body")
        assertEquals(label, status, code)
        if (status in 200..299) {
            assertEquals(label, decode(expected), body)
        } else {
            val problem = json.decodeFromString(Problem.serializer(), errorBody!!)
            val expectedProblem = json.decodeFromJsonElement(Problem.serializer(), expected)
            assertEquals(label, expectedProblem, problem)
            assertTrue(label, problem.code != null)
        }
    }

    private fun enqueue(exchange: JsonObject) {
        val status = exchange.getValue("status").jsonPrimitive.int
        val body = exchange.getValue("response").jsonObject.getValue("body")
        val type = if (status in 200..299) "application/json" else "application/problem+json"
        server.enqueue(MockResponse().setResponseCode(status).setHeader("Content-Type", type).setBody(body.toString()))
    }
}

/**
 * The generated client writes times in its own ISO 8601 form, which can differ from the
 * fixture's spelling of the same instant. Returns this JSON with each time written as in
 * [reference] when both name the same instant.
 */
private fun JsonElement.normalized(
    reference: JsonElement,
): JsonElement = when {
    this is JsonObject && reference is JsonObject ->
        JsonObject(mapValues { (key, value) -> reference[key]?.let { value.normalized(it) } ?: value })
    this is JsonArray && reference is JsonArray ->
        JsonArray(mapIndexed { i, value -> reference.getOrNull(i)?.let { value.normalized(it) } ?: value })
    this is JsonPrimitive && reference is JsonPrimitive &&
        isString && reference.isString && sameInstant(content, reference.content) -> reference
    else -> this
}

private fun sameInstant(a: String, b: String): Boolean = try {
    OffsetDateTime.parse(a).toInstant() == OffsetDateTime.parse(b).toInstant()
} catch (_: DateTimeParseException) {
    false
}
