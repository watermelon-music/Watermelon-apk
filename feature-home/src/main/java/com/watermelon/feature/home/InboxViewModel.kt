package com.watermelon.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.watermelon.data.inbox.AppInbox
import com.watermelon.domain.model.Broadcast
import com.watermelon.domain.model.FriendRequest
import com.watermelon.domain.repository.BlendRepository
import com.watermelon.domain.repository.FriendRequestRepository
import com.watermelon.domain.repository.MusicCatalogRepository
import com.watermelon.domain.repository.PlaylistRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class InboxState(
    val update: AppInbox.UpdateNotice? = null,
    val requests: List<FriendRequest> = emptyList(),
    val messages: List<Broadcast> = emptyList(),
    val notices: List<com.watermelon.domain.model.Notice> = emptyList(),
    val busyIds: Set<String> = emptySet()
) {
    val count: Int get() = (if (update != null) 1 else 0) + requests.size + messages.size + notices.size
}

/** Everything behind the bell: app update, Blend/collaboration requests and admin messages. */
@HiltViewModel
class InboxViewModel @Inject constructor(
    private val inbox: AppInbox,
    private val requests: FriendRequestRepository,
    private val blendRepository: BlendRepository,
    private val playlistRepository: PlaylistRepository,
    catalog: MusicCatalogRepository
) : ViewModel() {

    private val busy = MutableStateFlow<Set<String>>(emptySet())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val broadcasts = MutableStateFlow<List<Broadcast>>(emptyList())

    private data class Hidden(val update: String?, val requests: Set<String>, val messages: Set<String>)

    private val hidden = combine(inbox.hiddenUpdate, inbox.hiddenRequests, inbox.dismissedMessages) { u, r, m -> Hidden(u, r, m) }

    private val busyAndNotices = combine(busy, requests.notices) { b, n -> b to n }

    val state: StateFlow<InboxState> = combine(
        inbox.update, requests.incoming, broadcasts, hidden, busyAndNotices
    ) { update, incoming, all, h, (busyIds, notices) ->
        val dismissed = h.messages
        InboxState(
            update = update?.takeIf { it.version != h.update },
            requests = incoming.filter { it.id !in h.requests },
            // "[REFRESH]" rows are signals for the app, not messages for people.
            messages = all.filter { it.active && !it.message.startsWith("[") && it.id.toString() !in dismissed },
            notices = notices,
            busyIds = busyIds
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), InboxState())

    init {
        viewModelScope.launch {
            catalog.getActiveBroadcasts().catch { emit(emptyList()) }.collect { broadcasts.value = it }
        }
        // New requests show up while the app is open.
        viewModelScope.launch {
            while (true) {
                requests.refresh()
                delay(REFRESH_MS)
            }
        }
    }

    fun refresh() { viewModelScope.launch { requests.refresh() } }

    fun openUpdate() = inbox.requestOpenUpdate()

    fun dismiss(message: Broadcast) = inbox.dismissMessage(message.id.toString())

    fun dismissNotice(notice: com.watermelon.domain.model.Notice) {
        viewModelScope.launch { requests.clearNotices(listOf(notice.id)) }
    }

    fun clearAll() {
        val s = state.value
        if (s.notices.isNotEmpty()) viewModelScope.launch { requests.clearNotices(s.notices.map { it.id }) }
        inbox.clearAll(s.update?.version, s.requests.map { it.id }, s.messages.map { it.id.toString() })
        if (s.requests.isNotEmpty()) _message.value = "Cleared. You can still answer requests in Library → Blend."
    }

    fun respond(request: FriendRequest, accept: Boolean) {
        if (request.id in busy.value) return
        viewModelScope.launch {
            busy.update { it + request.id }
            requests.respond(request, accept)
                .onSuccess {
                    _message.value = when {
                        !accept -> "Request declined"
                        request.kind == FriendRequest.Kind.COLLAB -> {
                            playlistRepository.refresh()
                            "You joined \"${request.playlistName ?: "the playlist"}\". Find it in your Library."
                        }
                        else -> blendRepository.create(request.otherUserId).fold(
                            onSuccess = { "Blend with ${request.otherName} is ready: Library → Blend" },
                            onFailure = { it.message ?: "Accepted, but the Blend couldn't be made. Try again from Library → Blend." }
                        )
                    }
                }
                .onFailure { _message.value = it.message ?: "Couldn't answer. Try again." }
            busy.update { it - request.id }
        }
    }

    fun clearMessage() { _message.value = null }

    private companion object { const val REFRESH_MS = 120_000L }
}
