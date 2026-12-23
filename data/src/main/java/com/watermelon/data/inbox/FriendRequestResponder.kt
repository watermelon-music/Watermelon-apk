package com.watermelon.data.inbox

import com.watermelon.domain.model.FriendRequest
import com.watermelon.domain.repository.BlendRepository
import com.watermelon.domain.repository.FriendRequestRepository
import com.watermelon.domain.repository.PlaylistRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** Answers a Blend or playlist request, the same way from the bell and from the Library. */
@Singleton
class FriendRequestResponder @Inject constructor(
    private val requests: FriendRequestRepository,
    private val blends: BlendRepository,
    private val playlists: PlaylistRepository
) {
    private val _busyIds = MutableStateFlow<Set<String>>(emptySet())
    /** Requests being answered right now. */
    val busyIds: StateFlow<Set<String>> = _busyIds.asStateFlow()

    /** Returns the message to show, or null if this request is already being answered. */
    suspend fun respond(request: FriendRequest, accept: Boolean): String? {
        var mine = false
        _busyIds.update { busy -> mine = request.id !in busy; busy + request.id }
        if (!mine) return null
        return try {
            answer(request, accept)
        } finally {
            _busyIds.update { it - request.id }
        }
    }

    private suspend fun answer(request: FriendRequest, accept: Boolean): String {
        if (accept && request.kind == FriendRequest.Kind.BLEND) {
            // The Blend first: if it can't be made the request stays, so it can be accepted again.
            // (Making it twice is safe: it returns the one that exists.)
            blends.create(request.otherUserId).onFailure {
                return it.message ?: "Couldn't make the Blend. The request is still here: try again."
            }
        }
        val answered = requests.respond(request, accept)
        return when {
            accept && request.kind == FriendRequest.Kind.BLEND -> "Blend with ${request.otherName} is ready: Library → Blend"
            answered.isFailure -> answered.exceptionOrNull()?.message ?: "Couldn't answer. Try again."
            !accept -> "Request declined"
            else -> {
                playlists.refresh()
                "You joined \"${request.playlistName ?: "the playlist"}\". Find it in your Library."
            }
        }
    }
}
