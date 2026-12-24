package com.watermelon.data.cloud

import com.watermelon.data.BuildConfig
import com.watermelon.data.devices.DeviceLink
import com.watermelon.data.devices.ThisDevice
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Thrown when the user isn't signed in (or the session can't be refreshed). */
class CloudSignedOutException : IllegalStateException("Sign in to sync")

/** The Worker said no; [message] is its explanation (e.g. "Only the owner can add people"). */
class CloudHttpException(val code: Int, message: String) : IOException(message)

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
    val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true; coerceInputValues = true }

    /** The live connection between this account's devices ("play on another device"). */
    fun deviceLink(me: ThisDevice) = DeviceLink(http, root, me) { fresh ->
        if (fresh) runCatching { supabase.auth.refreshCurrentSession() }
        supabase.auth.currentSessionOrNull()?.accessToken
    }

    suspend fun get(path: String): JsonElement = call("GET", path, null)
    suspend fun post(path: String, body: JsonElement): JsonElement = call("POST", path, body)
    suspend fun put(path: String, body: JsonElement): JsonElement = call("PUT", path, body)
    suspend fun patch(path: String, body: JsonElement): JsonElement = call("PATCH", path, body)
    suspend fun delete(path: String): JsonElement = call("DELETE", path, null)
    suspend fun putJpeg(path: String, jpeg: ByteArray): JsonElement = send("PUT", path, jpeg.toRequestBody(JPEG))

    /** Public, no login (e.g. /v1/flags). */
    suspend fun getPublic(path: String): JsonElement = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(root + path).build()).execute().use { res ->
            if (!res.isSuccessful) throw IOException("Cloud ${res.code}")
            json.parseToJsonElement(res.body?.string().orEmpty().ifBlank { "{}" })
        }
    }

    private suspend fun call(method: String, path: String, body: JsonElement?): JsonElement =
        send(method, path, body?.let { json.encodeToString(JsonElement.serializer(), it).toRequestBody(JSON) })

    private suspend fun send(method: String, path: String, body: RequestBody?): JsonElement = withContext(Dispatchers.IO) {
        var token = supabase.auth.currentSessionOrNull()?.accessToken ?: throw CloudSignedOutException()
        repeat(2) { attempt ->
            val req = Request.Builder().url(root + path)
                .header("Authorization", "Bearer $token")
                .method(method, body)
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
                    res.code in 400..499 -> throw CloudHttpException(
                        res.code,
                        runCatching { json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                            ?: "Request failed (${res.code})"
                    )
                    else -> throw IOException("Cloud ${res.code}: ${text.take(200)}")
                }
            }
        }
        throw CloudSignedOutException()
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
        val JPEG = "image/jpeg".toMediaType()
    }
}
