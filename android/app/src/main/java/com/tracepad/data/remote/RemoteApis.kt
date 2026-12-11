package com.tracepad.data.remote

import com.tracepad.data.remote.api.AuthApi
import com.tracepad.data.remote.api.SyncApi
import com.tracepad.data.remote.infrastructure.ApiClient
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * The Retrofit services generated from contract/openapi.yaml, on one OkHttp client that carries the login.
 * The client has no logging interceptor: tokens, cookies and bodies are never logged.
 */
class RemoteApis(baseUrl: String, tokens: SessionTokens) {
    private val client = ApiClient(
        baseUrl = baseUrl,
        okHttpClientBuilder = OkHttpClient.Builder()
            .addInterceptor(SessionInterceptor(tokens))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS),
    )

    val auth: AuthApi = client.createService(AuthApi::class.java)
    val sync: SyncApi = client.createService(SyncApi::class.java)
}
