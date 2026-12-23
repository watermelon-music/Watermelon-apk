package com.watermelon.data.cloud

import android.content.Context
import com.watermelon.domain.repository.AuthRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.currentCoroutineContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * App-wide switches kept on the Cloudflare Worker (/v1/flags). `cloud_social` says whether
 * playlists, collaborators, Blend and requests use Cloudflare instead of Supabase: `true` for
 * everyone, or a list of user ids (to try it on a few accounts first). Read at most every
 * 10 minutes; the last answer is kept so the app works offline.
 */
@Singleton
class CloudFlags @Inject constructor(
    @ApplicationContext context: Context,
    private val cloud: CloudClient,
    private val authRepository: AuthRepository
) {
    private val prefs = context.getSharedPreferences("cloud_flags", Context.MODE_PRIVATE)
    @Volatile private var checked: Pair<String?, Long> = null to 0L

    /**
     * Add to a coroutine's context to keep one answer for a whole operation: a Blend that starts
     * on Cloudflare must not finish on Supabase because the switch changed in between.
     */
    suspend fun pinned(): CoroutineContext = Pinned(socialOnCloud())

    private class Pinned(val on: Boolean) : AbstractCoroutineContextElement(Pinned) {
        companion object Key : CoroutineContext.Key<Pinned>
    }

    suspend fun socialOnCloud(): Boolean {
        currentCoroutineContext()[Pinned]?.let { return it.on }
        val me = authRepository.getCurrentUserId()
        val (who, at) = checked
        if (who != me || System.currentTimeMillis() - at > TEN_MINUTES) {
            runCatching {
                val value = cloud.getPublic("/v1/flags").jsonObject["cloud_social"]
                val on = when (value) {
                    is JsonPrimitive -> value.booleanOrNull == true
                    is JsonArray -> me != null && value.any { (it as? JsonPrimitive)?.contentOrNull == me }
                    else -> false
                }
                prefs.edit().putBoolean(key(me), on).apply()
                checked = me to System.currentTimeMillis()
            }.onFailure { Timber.w(it, "Cloud flags unavailable; using the last answer") }
        }
        return prefs.getBoolean(key(me), false)
    }

    private fun key(me: String?) = "$KEY_SOCIAL:${me.orEmpty()}"

    private companion object {
        const val KEY_SOCIAL = "cloud_social"
        const val TEN_MINUTES = 10 * 60 * 1000L
    }
}
