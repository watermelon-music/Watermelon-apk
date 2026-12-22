package com.watermelon.domain.repository

import com.watermelon.domain.model.User
import kotlinx.coroutines.flow.Flow

interface AuthRepository {
    suspend fun signUp(username: String, email: String, password: String): Result<Unit>
    suspend fun signIn(email: String, password: String): Result<Unit>
    suspend fun signOut(): Result<Unit>
    suspend fun resetPassword(email: String): Result<Unit>
    suspend fun resendVerificationEmail(email: String): Result<Unit>
    suspend fun isEmailVerified(): Boolean
    suspend fun updateDisplayName(name: String): Result<Unit>
    suspend fun updateUsername(name: String): Result<Unit>
    suspend fun updateAvatar(url: String): Result<Unit>

    /** Uploads a JPEG profile photo to storage, saves it as the avatar and returns its URL. */
    suspend fun uploadAvatar(jpeg: ByteArray): Result<String>
    suspend fun deleteAccount(): Result<Unit>
    suspend fun refreshUser(): User?
    suspend fun updateUserPlan(plan: String): Result<Unit>
    fun isAuthenticated(): Flow<Boolean>
    fun getCurrentUser(): Flow<User?>
    val isPremium: Flow<Boolean>
    suspend fun getCurrentUserId(): String?
    suspend fun getCurrentUserEmail(): String?
    suspend fun getCurrentAccessToken(): String?
    suspend fun fetchLatestActiveBroadcasts(limit: Int = 6): List<com.watermelon.domain.model.Broadcast>
    suspend fun checkRemoteConfig(): com.watermelon.domain.model.RemoteConfig?
    fun getGoogleAvatarUrlSync(): String?
}
