package com.watermelon.data.cloud

import android.content.Context
import com.watermelon.domain.repository.AuthRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * App-wide switches kept on the Cloudflare Worker (/v1/flags): `true` for everyone, or a list of
 * user ids (to try it on a few accounts first).
 *  - `cloud_social`: playlists, collaborators, Blend and requests use Cloudflare instead of Supabase.
 *  - `cloud_profile`: so do the profile, XP, badges, photo, leaderboard, announcements and artists.
 *  - `supabase_writes`: likes, plays and profile changes are also saved to Supabase, for people on
 *    older versions. False once everyone has updated; Supabase then only does the login.
 * Read at most every 10 minutes; the last answer is kept so the app works offline.
 */
@Singleton
class CloudFlags @Inject constructor(
    @ApplicationContext context: Context,
    private val cloud: CloudClient,
    // Provider: AuthRepository itself asks where the profile lives.
    private val authRepository: Provider<AuthRepository>
) {
    private val prefs = context.getSharedPreferences("cloud_flags", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    /** Who the saved answers are for, and until when they count as fresh. */
    @Volatile private var checked: Pair<String?, Long> = null to 0L

    /**
     * Add to a coroutine's context to keep one answer for a whole operation: a Blend that starts
     * on Cloudflare must not finish on Supabase because the switch changed in between.
     */
    suspend fun pinned(): CoroutineContext = Pinned(socialOnCloud())

    private class Pinned(val on: Boolean) : AbstractCoroutineContextElement(Pinned) {
        companion object Key : CoroutineContext.Key<Pinned>
    }

    suspend fun socialOnCloud(): Boolean = currentCoroutineContext()[Pinned]?.on ?: read(SOCIAL)
    suspend fun profileOnCloud(): Boolean = read(PROFILE)
    suspend fun supabaseWrites(): Boolean = read(SUPABASE_WRITES)

    /** Never asked yet and offline: true, so nothing is saved in the old place by mistake. */
    private suspend fun read(name: String): Boolean {
        val me = authRepository.get().getCurrentUserId()
        if (!fresh(me)) mutex.withLock { if (!fresh(me)) refresh(me) }
        return prefs.getBoolean(key(name, me), true)
    }

    private fun fresh(me: String?) = checked.let { (who, until) -> who == me && System.currentTimeMillis() < until }

    private suspend fun refresh(me: String?) {
        try {
            val flags = cloud.getPublic("/v1/flags").jsonObject
            val edit = prefs.edit()
            for (name in listOf(SOCIAL, PROFILE, SUPABASE_WRITES)) {
                when (val value = flags[name]) {
                    is JsonArray -> edit.putBoolean(key(name, me), me != null && value.any { (it as? JsonPrimitive)?.contentOrNull == me })
                    is JsonPrimitive -> edit.putBoolean(key(name, me), value.booleanOrNull == true)
                    // A server that doesn't know the switch yet doesn't have the feature either.
                    else -> edit.putBoolean(key(name, me), name == SUPABASE_WRITES)
                }
            }
            edit.apply()
            checked = me to System.currentTimeMillis() + TEN_MINUTES
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Cloud flags unavailable; using the last answer")
            checked = me to System.currentTimeMillis() + RETRY_MS
        }
    }

    private fun key(name: String, me: String?) = "$name:${me.orEmpty()}"

    private companion object {
        const val SOCIAL = "cloud_social"
        const val PROFILE = "cloud_profile"
        const val SUPABASE_WRITES = "supabase_writes"
        const val TEN_MINUTES = 10 * 60 * 1000L
        const val RETRY_MS = 30_000L
    }
}
