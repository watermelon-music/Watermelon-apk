package com.watermelon.data.repository

import android.content.Context
import com.watermelon.data.BuildConfig
import com.watermelon.data.remote.supabase.model.ProfileRow
import com.watermelon.domain.model.RemoteConfig
import com.watermelon.domain.model.SubscriptionPlan
import com.watermelon.domain.model.User
import com.watermelon.domain.repository.AuthRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.SessionStatus
import io.github.jan.supabase.gotrue.auth
import timber.log.Timber
import io.github.jan.supabase.storage.storage
import io.github.jan.supabase.gotrue.providers.builtin.Email
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepositoryImpl @Inject constructor(
    private val client: SupabaseClient,
    @ApplicationContext private val context: Context,
    private val httpClient: OkHttpClient,
    // Provider: the guard reaches repositories that themselves use AuthRepository.
    private val accountGuard: javax.inject.Provider<com.watermelon.data.session.AccountDataGuard>,
    private val listening: javax.inject.Provider<com.watermelon.data.listening.ListeningRepository>,
    private val librarySync: javax.inject.Provider<com.watermelon.data.cloud.LibrarySync>,
    private val cloudFlags: com.watermelon.data.cloud.CloudFlags,
    private val cloudProfile: com.watermelon.data.cloud.CloudProfile,
    private val cloudCatalog: com.watermelon.data.cloud.CloudCatalog
) : AuthRepository {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * Password of a sign-up still waiting for its email confirmation, so the app can sign in by
     * itself afterwards. Only in memory: it is never written to the phone.
     */
    @Volatile private var signUpPassword: String? = null

    init {
        // Earlier versions stored the password on the phone.
        if (prefs.contains(KEY_PASSWORD)) prefs.edit().remove(KEY_PASSWORD).apply()
    }

    override val isPremium: Flow<Boolean>
        get() = getCurrentUser().map { user -> user?.plan != null && user.plan != SubscriptionPlan.FREE }


    private val refreshTrigger = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(replay = 1).apply {
        tryEmit(Unit)
    }

    private val KEY_PLAN = "key_plan"
    private val KEY_USER_ID = "key_user_id"
    private val KEY_USERNAME = "key_username"
    private val KEY_DISPLAY_NAME = "key_display_name"
    private val KEY_AVATAR_URL = "key_avatar_url"

    override suspend fun signUp(username: String, email: String, password: String): Result<Unit> = runCatching {
        client.auth.signUpWith(Email, redirectUrl = authPage("confirmed")) {
            this.email = email
            this.password = password
            this.data = buildJsonObject {
                put("username", username)
                put("display_name", username)
            }
        }
        val session = client.auth.currentSessionOrNull()
        val hasSession = session != null
        val verified = session?.user?.emailConfirmedAt != null
        // If the user re-created an account in the same process after a
        // previous delete, the old deleted session may still be cached.
        if (!hasSession) {
            kotlin.runCatching { client.auth.signOut() }
        }
        signUpPassword = password.takeIf { !hasSession }
        prefs.edit()
            .putBoolean(KEY_LOGGED_IN, hasSession)
            .putBoolean(KEY_EMAIL_VERIFIED, verified)
            .putString(KEY_EMAIL, email)
            .apply()
        Unit
    }

    override suspend fun signIn(email: String, password: String): Result<Unit> = runCatching {
        client.auth.signInWith(Email) {
            this.email = email
            this.password = password
        }
        val session = client.auth.currentSessionOrNull()
        val hasSession = session != null
        val verified = session?.user?.emailConfirmedAt != null

        val userId = session?.user?.id
        if (userId != null && isProfileBanned(userId)) {
            endSession()
            throw IllegalStateException("Account has been banned.")
        }

        prefs.edit()
            .putBoolean(KEY_LOGGED_IN, hasSession)
            .putBoolean(KEY_EMAIL_VERIFIED, verified)
            .putString(KEY_EMAIL, email)
            .apply()
        Unit
    }

    /**
     * Ends the login on this phone, also when the server can't be reached. It doesn't wipe the
     * account's likes and plays: that happens on a real sign-out or deletion, or when another
     * account signs in (see AccountDataGuard).
     */
    private suspend fun endSession() {
        runCatching { client.auth.signOut() }.onFailure {
            Timber.w(it, "Server sign-out failed; ending the login on this phone")
            runCatching { client.auth.clearSession() }
        }
        signUpPassword = null
        prefs.edit().clear().apply()
    }

    private fun isNetworkError(e: Throwable?): Boolean {
        val msg = e?.message?.lowercase() ?: ""
        return e is java.io.IOException || NETWORK_HINTS.any { it in msg }
    }

    override suspend fun signOut(): Result<Unit> = runCatching {
        // Signing out wipes this account's plays and likes from the phone, and uploads only run
        // every few hours: send what's left while the login still works. Offline, don't wait long.
        kotlinx.coroutines.withTimeoutOrNull(SIGN_OUT_UPLOAD_MS) {
            listening.get().upload().onFailure { Timber.w(it, "Upload before sign-out failed") }
            librarySync.get().sync()
        } ?: Timber.w("Upload before sign-out timed out")
        // All or nothing, even if the screen that asked for it closes half-way.
        withContext(kotlinx.coroutines.NonCancellable) {
            endSession()
            // The next person to sign in on this phone must not see this account's mixes or likes.
            accountGuard.get().ensureOwner(null)
        }
        Unit
    }

    /** Page on the Watermelon server that people land on from Supabase emails. */
    private fun authPage(name: String) = "${BuildConfig.WATERMELON_API_URL.trimEnd('/')}/auth/$name"

    override suspend fun resetPassword(email: String): Result<Unit> = runCatching {
        client.auth.resetPasswordForEmail(email, redirectUrl = authPage("reset-password"))
    }

    override suspend fun resendVerificationEmail(email: String): Result<Unit> = runCatching {
        val json = "{\"type\":\"signup\",\"email\":\"$email\"}"
        val jsonBody = json.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
        val request = Request.Builder()
            .url("${BuildConfig.SUPABASE_URL}/auth/v1/resend?redirect_to=" +
                java.net.URLEncoder.encode(authPage("confirmed"), "UTF-8"))
            .addHeader("apikey", BuildConfig.SUPABASE_KEY)
            .post(jsonBody)
            .build()
        val response = withContext(Dispatchers.IO) {
            httpClient.newCall(request).execute()
        }
        if (!response.isSuccessful) {
            throw IllegalStateException("Resend failed: ${response.code}")
        }
        Unit
    }

    override suspend fun isEmailVerified(): Boolean {
        if (prefs.getBoolean(KEY_EMAIL_VERIFIED, false)) {
            return true
        }
        val fresh = runCatching { client.auth.refreshCurrentSession() }
        val user = client.auth.currentUserOrNull()
        if (user != null) {
            // Session exists. Make sure it isn't a ghost from a deleted account.
            if (fresh.isFailure && !isNetworkError(fresh.exceptionOrNull())) {
                // Auth-level failure (user deleted, token revoked): the login is over.
                endSession()
                return false
            }
            val verified = user.emailConfirmedAt != null
            prefs.edit().putBoolean(KEY_EMAIL_VERIFIED, verified).apply()
            return verified
        }
        // No live session — most likely the signup didn't create one because
        // email confirmation is required. Sign in with the password they just chose, if the app
        // is still the same process; otherwise they type it on the login screen.
        return runCatching {
            val email = prefs.getString(KEY_EMAIL, null) ?: return false
            val password = signUpPassword ?: return false
            client.auth.signInWith(Email) {
                this.email = email
                this.password = password
            }
            val newSession = client.auth.currentSessionOrNull()
            val hasSession = newSession != null
            val verified = newSession?.user?.emailConfirmedAt != null
            prefs.edit()
                .putBoolean(KEY_LOGGED_IN, hasSession)
                .putBoolean(KEY_EMAIL_VERIFIED, verified)
                .apply()
            if (verified) signUpPassword = null
            verified
        }.onFailure { timber.log.Timber.e(it, "Auto sign-in after verification failed") }
            .getOrDefault(false)
    }

    override suspend fun updateDisplayName(name: String): Result<Unit> = runCatching {
        saveProfileField("display_name", name)
    }

    override suspend fun updateUsername(name: String): Result<Unit> = runCatching {
        saveProfileField("username", name)
    }

    override suspend fun updateAvatar(url: String): Result<Unit> = runCatching {
        saveProfileField("avatar_url", url)
    }

    /** Saves one profile field where the profile lives. */
    private suspend fun saveProfileField(field: String, value: String) {
        val uid = getCurrentUserId() ?: throw IllegalStateException("Not logged in")
        if (cloudFlags.profileOnCloud()) {
            try {
                cloudProfile.set(field, value)
            } catch (e: com.watermelon.data.cloud.CloudHttpException) {
                throw IllegalStateException(e.message, e) // the reason, e.g. "That username is already taken"
            }
            copyToSupabase(uid, field, value)
        } else {
            updateSupabaseProfile(uid, field, value)
        }
        refreshTrigger.emit(Unit)
    }

    /** Friends on older versions still read names and photos from Supabase. */
    private suspend fun copyToSupabase(uid: String, field: String, value: String) {
        if (!cloudFlags.supabaseWrites()) return
        runCatching { updateSupabaseProfile(uid, field, value) }.onFailure { Timber.w(it, "Supabase copy of $field failed") }
    }

    private suspend fun updateSupabaseProfile(uid: String, field: String, value: String) {
        client.postgrest.from("profiles").update({ set(field, value) }) { filter { eq("id", uid) } }
    }

    override suspend fun uploadAvatar(jpeg: ByteArray): Result<String> = runCatching {
        val uid = getCurrentUserId() ?: throw IllegalStateException("Sign in first")
        if (cloudFlags.profileOnCloud()) {
            val url = try {
                cloudProfile.uploadPhoto(jpeg)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Timber.w(e, "Photo upload failed")
                throw IllegalStateException(
                    (e as? com.watermelon.data.cloud.CloudHttpException)?.message ?: "Couldn't upload the photo. Check your connection and try again."
                )
            }
            copyToSupabase(uid, "avatar_url", url)
            refreshTrigger.emit(Unit)
            return@runCatching url
        }
        val path = "$uid/avatar.jpg"
        val bucket = client.storage.from("avatars")
        try {
            withContext(Dispatchers.IO) { bucket.upload(path, jpeg, upsert = true) }
        } catch (e: Exception) {
            Timber.w(e, "Avatar upload failed")
            val m = e.message.orEmpty()
            throw IllegalStateException(
                when {
                    "Bucket not found" in m || "not found" in m.lowercase() -> "Photo uploads aren't set up yet. Please try again later."
                    "row-level security" in m || "Unauthorized" in m || "403" in m -> "Couldn't save your photo (permission). Sign out and in, then try again."
                    "too large" in m.lowercase() || "413" in m -> "That photo is too big. Pick a smaller one."
                    else -> "Couldn't upload the photo. Check your connection and try again."
                }
            )
        }
        // The file name stays the same, so add a version to make every app fetch the new picture.
        val url = bucket.publicUrl(path) + "?v=" + System.currentTimeMillis()
        updateAvatar(url).getOrThrow()
        url
    }

    override suspend fun deleteAccount(): Result<Unit> = runCatching {
        withContext(kotlinx.coroutines.NonCancellable) {
            var code = try {
                requestDeletion()
            } catch (e: java.io.IOException) {
                Timber.w(e, "Account deletion: server not reached")
                throw IllegalStateException("Couldn't reach the server, so your account was not confirmed as deleted. Check your connection and try again.")
            }
            if (code == 401) {
                // Old token, or the account is already gone: a fresh token tells which.
                val fresh = runCatching { client.auth.refreshCurrentSession() }
                if (fresh.isSuccess) code = requestDeletion()
                else if (!isNetworkError(fresh.exceptionOrNull())) {
                    endSession()
                    throw IllegalStateException("Your login has expired. Sign in again to delete your account.")
                }
            }
            check(code in 200..299) { "Your account wasn't deleted (error $code). Please try again." }
            // Confirmed deleted: end the login (a stale one breaks later sign-ins) and wipe the phone.
            endSession()
            accountGuard.get().ensureOwner(null)
        }
        Unit
    }

    /** Asks the server to delete the signed-in account; returns the HTTP status. */
    private suspend fun requestDeletion(): Int {
        val token = getCurrentAccessToken() ?: throw IllegalStateException("Sign in again to delete your account.")
        val request = Request.Builder()
            .url("${BuildConfig.WATERMELON_API_URL.removeSuffix("/")}/auth/delete-user")
            .addHeader("Authorization", "Bearer $token")
            .delete()
            .build()
        return withContext(Dispatchers.IO) { httpClient.newCall(request).execute().use { it.code } }
    }

    override fun isAuthenticated(): Flow<Boolean> {
        return client.auth.sessionStatus
            .filter { status ->
                status is SessionStatus.Authenticated || status is SessionStatus.NotAuthenticated
            }
            .map { status ->
                val authed = status is SessionStatus.Authenticated
                if (authed) {
                    val user = (status as SessionStatus.Authenticated).session.user
                    prefs.edit().putBoolean(KEY_LOGGED_IN, true).apply {
                        // Without user details the session says nothing about the email.
                        if (user != null) putBoolean(KEY_EMAIL_VERIFIED, user.emailConfirmedAt != null)
                    }.apply()
                } else {
                    prefs.edit()
                        .putBoolean(KEY_LOGGED_IN, false)
                        .putBoolean(KEY_EMAIL_VERIFIED, false)
                        .apply()
                }
                authed
            }
    }

    override fun getCurrentUser(): Flow<User?> {
        return kotlinx.coroutines.flow.combine(
            client.auth.sessionStatus,
            refreshTrigger
        ) { status, _ ->
            when (status) {
                is SessionStatus.Authenticated -> {
                    val supaUser = status.session.user ?: return@combine null

                    val profile = fetchProfile(supaUser.id).getOrElse {
                        // Not known right now (offline): the last known profile, never made-up values.
                        Timber.w(it, "Profile unavailable; using the saved one")
                        return@combine savedUser(supaUser.id, supaUser.email)
                    }

                    if (profile?.is_banned == true) {
                        endSession()
                        return@combine null
                    }

                    val plan = runCatching {
                        SubscriptionPlan.valueOf(profile?.plan ?: "FREE")
                    }.getOrDefault(SubscriptionPlan.FREE)

                    prefs.edit()
                        .putString(KEY_PLAN, plan.name)
                        .putString(KEY_USER_ID, supaUser.id)
                        .putString(KEY_USERNAME, profile?.username)
                        .putString(KEY_DISPLAY_NAME, profile?.display_name ?: profile?.username)
                        .putString(KEY_AVATAR_URL, profile?.avatar_url)
                        .apply()

                    return@combine User(
                        id = supaUser.id,
                        email = supaUser.email ?: "",
                        username = profile?.username,
                        displayName = profile?.display_name ?: profile?.username,
                        avatarUrl = profile?.avatar_url,
                        plan = plan,
                        planExpiresAt = profile?.plan_expires_at
                    )
                }
                else -> null
            }
        }
    }

    /** The profile row: success(null) = there is none; failure = it couldn't be loaded. */
    private suspend fun fetchProfile(userId: String): Result<ProfileRow?> = try {
        Result.success(
            if (cloudFlags.profileOnCloud()) cloudProfile.get().let {
                ProfileRow(
                    id = it.id, username = it.username, display_name = it.display_name, plan = it.plan, avatar_url = it.avatar_url,
                    is_banned = it.is_banned, plan_expires_at = it.plan_expires_at
                )
            } else client.postgrest.from("profiles")
                .select { filter { eq("id", userId) } }
                .decodeSingleOrNull<ProfileRow>()
        )
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    /** The profile as last loaded for this account; names stay null if it never was. */
    private fun savedUser(userId: String, email: String?): User {
        val mine = prefs.getString(KEY_USER_ID, null) == userId
        // Earlier versions saved "User" when the profile couldn't be loaded.
        fun saved(key: String) = prefs.getString(key, null)?.takeIf { mine && it != "User" }
        return User(
            id = userId,
            email = email ?: "",
            username = saved(KEY_USERNAME),
            displayName = saved(KEY_DISPLAY_NAME),
            avatarUrl = saved(KEY_AVATAR_URL),
            plan = runCatching { SubscriptionPlan.valueOf(saved(KEY_PLAN) ?: "FREE") }.getOrDefault(SubscriptionPlan.FREE),
            planExpiresAt = null
        )
    }

    private suspend fun isProfileBanned(userId: String): Boolean =
        fetchProfile(userId).getOrNull()?.is_banned == true

    override suspend fun getCurrentUserId(): String? {
        return client.auth.currentUserOrNull()?.id
    }

    override suspend fun getCurrentUserEmail(): String? {
        return client.auth.currentUserOrNull()?.email
            ?: prefs.getString(KEY_EMAIL, null)
    }

    override suspend fun refreshUser(): User? {
        val supaUser = client.auth.currentUserOrNull() ?: return null
        val profile = fetchProfile(supaUser.id).getOrElse {
            Timber.w(it, "Profile refresh failed")
            return savedUser(supaUser.id, supaUser.email)
        }
        if (profile?.is_banned == true) {
            endSession()
            return null
        }
        val user = User(
            id = supaUser.id,
            email = supaUser.email ?: "",
            username = profile?.username
                ?: supaUser.email?.substringBefore("@")
                ?: "User",
            displayName = profile?.display_name
                ?: supaUser.email?.substringBefore("@")
                ?: "User",
            avatarUrl = profile?.avatar_url
                ?: "https://api.dicebear.com/10.x/toon-head/svg?seed=${profile?.username ?: supaUser.email ?: supaUser.id}",
            plan = runCatching {
                SubscriptionPlan.valueOf(profile?.plan ?: "FREE")
            }.getOrDefault(SubscriptionPlan.FREE),
            planExpiresAt = profile?.plan_expires_at
        )

        refreshTrigger.emit(Unit)
        return user
    }

    override suspend fun getCurrentAccessToken(): String? {
        return client.auth.currentSessionOrNull()?.accessToken
    }

    override suspend fun fetchLatestActiveBroadcasts(limit: Int): List<com.watermelon.domain.model.Broadcast> = runCatching {
        if (cloudFlags.profileOnCloud()) {
            return@runCatching cloudCatalog.config().broadcasts.take(limit).map {
                com.watermelon.domain.model.Broadcast(id = it.id.toLong(), message = it.message, sender = it.sender, active = it.active, createdAt = it.created_at.orEmpty())
            }
        }
        val rows = client.postgrest.from("broadcasts")
            .select {
                filter { eq("active", true) }
                order("created_at", io.github.jan.supabase.postgrest.query.Order.DESCENDING)
                limit(limit.toLong())
            }
            .decodeList<BroadcastRow>()

        rows.map { row ->
            com.watermelon.domain.model.Broadcast(
                id = row.id,
                message = row.message,
                sender = row.sender,
                active = row.active,
                createdAt = row.created_at
            )
        }
    }.onFailure { timber.log.Timber.e(it, "fetchLatestActiveBroadcasts failed") }.getOrDefault(emptyList())

    override suspend fun checkRemoteConfig(): RemoteConfig? = runCatching {
        if (cloudFlags.profileOnCloud()) {
            return@runCatching cloudCatalog.config().remote_config?.let {
                RemoteConfig(
                    maintenanceMode = it.maintenance_mode, disableYouTube = it.disable_youtube, disableAudius = it.disable_audius,
                    disableJamendo = it.disable_jamendo, freeMaxPlaylists = it.free_max_playlists
                )
            }
        }
        val row = client.postgrest.from("remote_config")
            .select {
                limit(1)
            }
            .decodeSingleOrNull<RemoteConfigRow>()
        if (row == null) return@runCatching null
        RemoteConfig(
            maintenanceMode = row.maintenance_mode,
            disableYouTube = row.disable_youtube,
            disableAudius = row.disable_audius,
            disableJamendo = row.disable_jamendo,
            freeMaxPlaylists = row.free_max_playlists
        )
    }.onFailure { timber.log.Timber.e(it, "checkRemoteConfig failed") }.getOrNull()

    override fun getGoogleAvatarUrlSync(): String? {
        val supaUser = client.auth.currentUserOrNull() ?: return null
        val googleAvatar = supaUser.userMetadata?.get("avatar_url")?.jsonPrimitive?.contentOrNull
            ?: supaUser.userMetadata?.get("picture")?.jsonPrimitive?.contentOrNull
        return googleAvatar?.takeIf { it.isNotBlank() }
    }

    companion object {
        const val SIGN_OUT_UPLOAD_MS = 15_000L
        private val NETWORK_HINTS = listOf("unable to resolve", "timeout", "connection", "unreachable", "ssl", "handshake", "network")
        private const val PREFS_NAME = "watermelon_auth"
        private const val KEY_LOGGED_IN = "is_logged_in"
        private const val KEY_EMAIL_VERIFIED = "auth_email_verified"
        private const val KEY_EMAIL = "auth_email"
        private const val KEY_PASSWORD = "auth_password_temp"
        private const val KEY_PLAN = "auth_plan"
        private const val KEY_DISPLAY_NAME = "auth_display_name"
        private const val KEY_USERNAME = "auth_username"
        private const val KEY_AVATAR_URL = "auth_avatar_url"
    }
}

@Serializable
private data class BroadcastRow(
    val id: Long,
    val message: String,
    val sender: String,
    val active: Boolean,
    val created_at: String
)

@Serializable
private data class RemoteConfigRow(
    val id: Int,
    val maintenance_mode: Boolean = false,
    val disable_youtube: Boolean = false,
    val disable_audius: Boolean = false,
    val disable_jamendo: Boolean = false,
    val free_max_playlists: Int = 3
)
