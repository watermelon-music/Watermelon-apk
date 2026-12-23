package com.watermelon.data.cloud

import com.watermelon.data.BuildConfig
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Thrown when the user isn't signed in (or the session can't be refreshed). */
class CloudSignedOutException : IllegalStateException("Sign in to sync")

/**
 * Talks to Watermelon's Cloudflare backend (watermelon-cloud). Every request carries the user's
 * Supabase login token; the Worker checks it and only ever touches that user's own rows.
 */
@Singleton
class CloudClient @Inject constructor(
    private val supabase: SupabaseClient,
    base: OkHttpClient
) {
    private val http = base.newBuilder().callTimeout(30, TimeUnit.SECONDS).build()
    private val root = BuildConfig.CLOUD_API_URL.trimEnd('/')
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    suspend fun get(path: String): JsonElement = call(path, null)
    suspend fun post(path: String, body: JsonElement): JsonElement = call(path, body)

    private suspend fun call(path: String, body: JsonElement?): JsonElement = withContext(Dispatchers.IO) {
        var token = supabase.auth.currentSessionOrNull()?.accessToken ?: throw CloudSignedOutException()
        repeat(2) { attempt ->
            val req = Request.Builder().url(root + path)
                .header("Authorization", "Bearer $token")
                .apply {
                    if (body != null) post(json.encodeToString(JsonElement.serializer(), body).toRequestBody(JSON))
                }
                .build()
            http.newCall(req).execute().use { res ->
                val text = res.body?.string().orEmpty()
                when {
                    res.isSuccessful -> return@withContext json.parseToJsonElement(text.ifBlank { "{}" })
                    res.code == 401 && attempt == 0 -> {
                        // Token expired: refresh once and retry.
                        runCatching { supabase.auth.refreshCurrentSession() }
                        token = supabase.auth.currentSessionOrNull()?.accessToken ?: throw CloudSignedOutException()
                    }
                    res.code == 401 -> throw CloudSignedOutException()
                    else -> throw IOException("Cloud ${res.code}: ${text.take(200)}")
                }
            }
        }
        throw CloudSignedOutException()
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
