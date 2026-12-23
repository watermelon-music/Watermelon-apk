package com.watermelon.data.inbox

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the bell shows besides friend requests: an available app update and admin messages
 * the user hasn't dismissed. MainActivity reports updates here and shows the update dialog
 * when the bell asks for it.
 */
@Singleton
class AppInbox @Inject constructor(@ApplicationContext context: Context) {

    data class UpdateNotice(val version: String, val notes: String)

    private val prefs = context.getSharedPreferences("inbox", Context.MODE_PRIVATE)

    private val _update = MutableStateFlow<UpdateNotice?>(null)
    val update: StateFlow<UpdateNotice?> = _update.asStateFlow()

    private val _openUpdate = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val openUpdate: SharedFlow<Unit> = _openUpdate.asSharedFlow()

    private val _dismissed = MutableStateFlow(prefs.getStringSet(KEY_DISMISSED, emptySet()).orEmpty().toSet())
    val dismissedMessages: StateFlow<Set<String>> = _dismissed.asStateFlow()

    /** Result of the last update check, shown under "Check for updates" in Settings. */
    sealed interface CheckState {
        data object Idle : CheckState
        data object Checking : CheckState
        data object UpToDate : CheckState
        data class Available(val version: String) : CheckState
        data object Failed : CheckState
    }

    private val _checkState = MutableStateFlow<CheckState>(CheckState.Idle)
    val checkState: StateFlow<CheckState> = _checkState.asStateFlow()

    private val _checkRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** MainActivity runs the check (it owns the updater and the update dialog). */
    val checkRequests: SharedFlow<Unit> = _checkRequests.asSharedFlow()

    fun requestCheck() {
        if (_checkState.value == CheckState.Checking) return
        _checkRequests.tryEmit(Unit)
    }

    fun setCheckState(state: CheckState) { _checkState.value = state }

    fun setUpdate(notice: UpdateNotice?) { _update.value = notice }

    fun requestOpenUpdate() { _openUpdate.tryEmit(Unit) }

    private val _homeRefresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** The developer asked every phone to reload Home (a "[REFRESH]" broadcast). */
    val homeRefresh: SharedFlow<Unit> = _homeRefresh.asSharedFlow()

    fun requestHomeRefresh() { _homeRefresh.tryEmit(Unit) }

    private val _hiddenUpdate = MutableStateFlow(prefs.getString(KEY_HIDDEN_UPDATE, null))
    /** Update version the user cleared from the bell (it comes back for the next version). */
    val hiddenUpdate: StateFlow<String?> = _hiddenUpdate.asStateFlow()

    private val _hiddenRequests = MutableStateFlow(prefs.getStringSet(KEY_HIDDEN_REQUESTS, emptySet()).orEmpty().toSet())
    /** Requests cleared from the bell; they can still be answered in Library → Blend. */
    val hiddenRequests: StateFlow<Set<String>> = _hiddenRequests.asStateFlow()

    /** "Clear all" in the bell. */
    fun clearAll(updateVersion: String?, requestIds: Collection<String>, messageIds: Collection<String>) {
        if (updateVersion != null) {
            prefs.edit().putString(KEY_HIDDEN_UPDATE, updateVersion).apply()
            _hiddenUpdate.value = updateVersion
        }
        if (requestIds.isNotEmpty()) {
            val next = (_hiddenRequests.value + requestIds).toList().takeLast(200).toSet()
            prefs.edit().putStringSet(KEY_HIDDEN_REQUESTS, next).apply()
            _hiddenRequests.value = next
        }
        if (messageIds.isNotEmpty()) {
            val next = (_dismissed.value + messageIds).toList().takeLast(200).toSet()
            prefs.edit().putStringSet(KEY_DISMISSED, next).apply()
            _dismissed.value = next
        }
    }

    fun dismissMessage(id: String) {
        val next = (_dismissed.value + id).toList().takeLast(200).toSet()
        prefs.edit().putStringSet(KEY_DISMISSED, next).apply()
        _dismissed.value = next
    }

    private companion object {
        const val KEY_DISMISSED = "dismissed_messages"
        const val KEY_HIDDEN_UPDATE = "hidden_update_version"
        const val KEY_HIDDEN_REQUESTS = "hidden_requests"
    }
}
