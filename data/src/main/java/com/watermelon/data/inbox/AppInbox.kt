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

    fun setUpdate(notice: UpdateNotice?) { _update.value = notice }

    fun requestOpenUpdate() { _openUpdate.tryEmit(Unit) }

    fun dismissMessage(id: String) {
        val next = (_dismissed.value + id).toList().takeLast(200).toSet()
        prefs.edit().putStringSet(KEY_DISMISSED, next).apply()
        _dismissed.value = next
    }

    private companion object { const val KEY_DISMISSED = "dismissed_messages" }
}
