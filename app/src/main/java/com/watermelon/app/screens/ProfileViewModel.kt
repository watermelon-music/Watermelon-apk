package com.watermelon.app.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.domain.model.ProfileStats
import com.watermelon.domain.model.User
import com.watermelon.domain.repository.AuthRepository
import com.watermelon.domain.repository.ProfileStatsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class ProfileViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val profileStatsRepository: ProfileStatsRepository,
) : ViewModel() {

    private val _user = MutableStateFlow<User?>(null)
    val user: StateFlow<User?> = _user.asStateFlow()

    private val _isPremium = MutableStateFlow(false)
    val isPremium: StateFlow<Boolean> = _isPremium.asStateFlow()

    private val _profileStats = MutableStateFlow<ProfileStats?>(null)
    val profileStats: StateFlow<ProfileStats?> = _profileStats.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _editState = MutableStateFlow(EditState())
    val editState: StateFlow<EditState> = _editState.asStateFlow()

    private val _isLoggedOut = MutableStateFlow(false)
    val isLoggedOut: StateFlow<Boolean> = _isLoggedOut.asStateFlow()

    init {
        loadUser()
    }

    /** The user updates by itself; only the statistics have to be asked for. */
    fun refresh() {
        loadProfileStats()
    }

    private fun loadUser() {
        authRepository.getCurrentUser()
            .onEach { user ->
                _user.value = user
                _isPremium.value = user?.plan != null && user.plan != com.watermelon.domain.model.SubscriptionPlan.FREE
                // Pre-populate edit state whenever user data loads
                if (_editState.value.displayName.isBlank()) {
                    _editState.update {
                        it.copy(
                            displayName = user?.displayName ?: "",
                            username = user?.username ?: "",
                            avatarUrl = user?.avatarUrl ?: ""
                        )
                    }
                }
            }
            .catch { e -> Timber.e(e, "getCurrentUser flow error") }
            .launchIn(viewModelScope)
    }

    private fun loadProfileStats() {
        viewModelScope.launch {
            _isLoading.value = true
            val result = runCatching { profileStatsRepository.getProfileStats().getOrThrow() }
            result.onSuccess { _profileStats.value = it }
                .onFailure {
                    Timber.e(it, "Profile stats fetch failed")
                    // Keep the numbers already shown.
                    if (_profileStats.value == null) _profileStats.value = ProfileStats()
                }
            _isLoading.value = false
        }
    }

    fun toggleEdit() {
        val current = _user.value
        _editState.update {
            it.copy(
                isEditing = !it.isEditing,
                displayName = current?.displayName ?: it.displayName,
                username = current?.username ?: it.username,
                avatarUrl = current?.avatarUrl ?: it.avatarUrl
            )
        }
    }

    fun setDisplayName(name: String) {
        _editState.update { it.copy(displayName = name) }
    }

    fun setUsername(name: String) {
        _editState.update { it.copy(username = name) }
    }

    /** Crops [bitmap] to [crop], shrinks it under 50 KB, uploads it and makes it the profile picture. */
    fun uploadPhoto(bitmap: android.graphics.Bitmap, crop: android.graphics.Rect) {
        if (_editState.value.isUploadingPhoto) { bitmap.recycle(); return }
        viewModelScope.launch {
            _editState.update { it.copy(isUploadingPhoto = true, error = null) }
            val jpeg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                try { runCatching { AvatarImage.encode(bitmap, crop) }.getOrNull() } finally { bitmap.recycle() }
            }
            if (jpeg == null) {
                _editState.update { it.copy(isUploadingPhoto = false, error = "Couldn't read that photo. Try another one.") }
                return@launch
            }
            authRepository.uploadAvatar(jpeg)
                .onSuccess { url ->
                    _editState.update { it.copy(avatarUrl = url, isUploadingPhoto = false) }
                    authRepository.refreshUser()?.let { _user.value = it }
                }
                .onFailure { e -> _editState.update { it.copy(isUploadingPhoto = false, error = e.message ?: "Upload failed") } }
        }
    }

    fun saveProfile(onSaved: () -> Unit = {}) {
        if (_editState.value.isSaving) return
        viewModelScope.launch {
            _editState.update { it.copy(isSaving = true, error = null) }
            val state = _editState.value
            var error: String? = null

            // Only what changed: saving a photo must not fail because of an untouched username.
            if (state.displayName.isNotBlank() && state.displayName.trim() != _user.value?.displayName) {
                authRepository.updateDisplayName(state.displayName.trim())
                    .onFailure { error = (it as? IllegalStateException)?.message ?: "Failed to update display name" }
            }
            if (state.username.isNotBlank() && state.username.trim() != _user.value?.username) {
                authRepository.updateUsername(state.username.trim())
                    .onFailure { error = (it as? IllegalStateException)?.message ?: "Failed to update username" }
            }
            if (state.avatarUrl.isNotBlank() && state.avatarUrl != _user.value?.avatarUrl) {
                authRepository.updateAvatar(state.avatarUrl)
                    .onFailure { error = (it as? IllegalStateException)?.message ?: "Failed to update avatar" }
            }

            if (error == null) {
                authRepository.refreshUser()?.let { _user.value = it }
                onSaved()
            }
            _editState.update {
                it.copy(
                    isSaving = false,
                    isEditing = error != null,
                    error = error
                )
            }
        }
    }

    fun updateAvatar(seed: String, style: String = "toon-head") {
        val url = "https://api.dicebear.com/10.x/$style/svg?seed=$seed"
        _editState.update { it.copy(avatarUrl = url) }
    }

    fun setAvatarUrl(url: String) {
        _editState.update { it.copy(avatarUrl = url) }
    }

    /**
     * Fetches the Google profile photo URL from Firebase Auth.
     * Returns the actual Gmail display picture if user signed in with Google.
     */
    fun getGooglePhotoUrl(): String? {
        return authRepository.getGoogleAvatarUrlSync()
    }

    fun clearEditError() {
        _editState.update { it.copy(error = null) }
    }

    fun signOut() {
        viewModelScope.launch {
            authRepository.signOut()
            _isLoggedOut.value = true
        }
    }

    /** Null when nothing is being deleted. */
    data class DeleteState(val isDeleting: Boolean = false, val error: String? = null)

    private val _deleteState = MutableStateFlow(DeleteState())
    val deleteState: StateFlow<DeleteState> = _deleteState.asStateFlow()

    /** Leaves the account only once the server confirmed the deletion. */
    fun deleteAccount() {
        if (_deleteState.value.isDeleting) return
        _deleteState.value = DeleteState(isDeleting = true)
        viewModelScope.launch {
            authRepository.deleteAccount()
                .onSuccess { _isLoggedOut.value = true }
                .onFailure { _deleteState.value = DeleteState(error = it.message?.takeIf(String::isNotBlank) ?: "Couldn't delete the account. Try again.") }
        }
    }

    fun clearDeleteError() { _deleteState.value = DeleteState() }

    fun calculateLevelProgress(xpTotal: Long, level: Int): Float {
        val currentLevelBase = if (level <= 1) 0L else (level.toLong() * level.toLong() * 100L)
        val nextLevelBase = ((level + 1).toLong() * (level + 1).toLong() * 100L)
        val xpIntoLevel = xpTotal - currentLevelBase
        val xpNeeded = nextLevelBase - currentLevelBase
        return if (xpNeeded > 0) (xpIntoLevel.toFloat() / xpNeeded.toFloat()).coerceIn(0f, 1f) else 1f
    }
}

data class EditState(
    val isEditing: Boolean = false,
    val isSaving: Boolean = false,
    val displayName: String = "",
    val username: String = "",
    val avatarUrl: String = "",
    val isUploadingPhoto: Boolean = false,
    val error: String? = null
)