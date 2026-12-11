package com.tracepad.data.remote

import com.tracepad.data.remote.infrastructure.Serializer
import com.tracepad.data.remote.model.Error as Problem
import retrofit2.Response
import java.io.IOException

/**
 * The server answered with an error. [code] is one of the contract's error codes, and [message] is the
 * body's `detail`, the sentence the screens show. [retryAfter] is the Retry-After header in seconds.
 */
class ApiError(
    val status: Int,
    val code: String,
    message: String,
    val retryAfter: Int? = null,
) : Exception(message)

/** The request never got an answer: offline, or the server is down. */
class NetworkError(cause: IOException? = null) : IOException("Can't reach Tracepad right now.", cause)

/** Two accounts on one device are not supported in v1. */
val OTHER_ACCOUNT_MESSAGE = "This device already holds another account. Log out first, then log in."

/** A failed response as an [ApiError]. A body that isn't a problem keeps a generic sentence. */
fun Response<*>.toApiError(): ApiError {
    val text = runCatching { errorBody()?.string() }.getOrNull()
    val problem = text?.let { runCatching { Serializer.kotlinxSerializationJson.decodeFromString(Problem.serializer(), it) }.getOrNull() }
    val retry = headers()["Retry-After"]?.toIntOrNull()?.takeIf { it > 0 }
    return ApiError(code(), problem?.code?.value ?: "unknown", problem?.detail ?: "Something went wrong.", retry)
}

/** Runs one call. A network failure becomes [NetworkError]. */
suspend fun <T> call(block: suspend () -> Response<T>): Response<T> = try {
    block()
} catch (error: IOException) {
    throw if (error is NetworkError) error else NetworkError(error)
}
