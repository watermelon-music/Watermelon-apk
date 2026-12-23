package com.watermelon.data.repository

import com.watermelon.domain.importer.Usernames
import com.watermelon.domain.model.FriendRequest
import com.watermelon.domain.repository.FriendRequestRepository
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FriendRequestRepositoryImpl @Inject constructor(
    private val client: SupabaseClient,
    private val notifier: com.watermelon.data.inbox.FriendNotifier,
    private val cloud: com.watermelon.data.cloud.CloudClient,
    private val cloudFlags: com.watermelon.data.cloud.CloudFlags
) : FriendRequestRepository {

    private suspend fun onCloud() = cloudFlags.socialOnCloud()
    private fun <T> rows(serializer: kotlinx.serialization.KSerializer<T>, el: kotlinx.serialization.json.JsonElement?) =
        cloud.json.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(serializer), el ?: kotlinx.serialization.json.JsonArray(emptyList()))


    private val _incoming = MutableStateFlow<List<FriendRequest>>(emptyList())
    override val incoming: StateFlow<List<FriendRequest>> = _incoming.asStateFlow()

    private val _outgoing = MutableStateFlow<List<FriendRequest>>(emptyList())
    override val outgoing: StateFlow<List<FriendRequest>> = _outgoing.asStateFlow()

    private val _notices = MutableStateFlow<List<com.watermelon.domain.model.Notice>>(emptyList())
    override val notices: StateFlow<List<com.watermelon.domain.model.Notice>> = _notices.asStateFlow()

    override suspend fun clearNotices(ids: List<String>) {
        if (ids.isEmpty()) return
        _notices.value = _notices.value.filterNot { it.id in ids }
        withContext(Dispatchers.IO) {
            runCatching {
                if (onCloud()) cloud.post("/v1/notices/clear", buildJsonObject {
                    put("ids", kotlinx.serialization.json.JsonArray(ids.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                }) else client.postgrest.rpc("clear_notices", buildJsonObject {
                    put("p_ids", kotlinx.serialization.json.JsonArray(ids.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                })
            }.onFailure { Timber.w(it, "Clear notices failed") }
        }
    }

    override suspend fun refresh(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (client.auth.currentUserOrNull() == null) {
                _incoming.value = emptyList(); _outgoing.value = emptyList(); _notices.value = emptyList(); return@runCatching
            }
            if (onCloud()) {
                val box = cloud.get("/v1/inbox").jsonObject
                _notices.value = rows(NoticeRow.serializer(), box["notices"]).mapNotNull { it.toDomain() }
                _incoming.value = rows(RequestRow.serializer(), box["incoming"]).mapNotNull { it.toDomain(true) }
                _outgoing.value = rows(RequestRow.serializer(), box["outgoing"]).mapNotNull { it.toDomain(false) }
                return@runCatching
            }
            // Separate from requests, so one missing migration doesn't hide the other.
            runCatching {
                _notices.value = client.postgrest.rpc("my_notices").decodeList<NoticeRow>().mapNotNull { it.toDomain() }
            }.onFailure { Timber.w(it, "Notices refresh failed") }
            runCatching { _incoming.value = load(incoming = true) }.onFailure { Timber.w(it, "Incoming refresh failed") }
            _outgoing.value = load(incoming = false)
        }.onFailure { Timber.w(it, "Friend requests refresh failed") }
            .also { runCatching { notifier.showNew(_notices.value, _incoming.value) } }
    }

    private suspend fun load(incoming: Boolean): List<FriendRequest> =
        client.postgrest.rpc("my_friend_requests", buildJsonObject { put("p_incoming", incoming) })
            .decodeList<RequestRow>()
            .mapNotNull { it.toDomain(incoming) }

    override suspend fun sendBlend(username: String): Result<Unit> = send(username) { name ->
        if (onCloud()) cloud.post("/v1/requests/blend", buildJsonObject { put("username", name) })
        else client.postgrest.rpc("send_blend_request", buildJsonObject { put("p_username", name) })
    }

    override suspend fun sendCollab(playlistId: String, username: String): Result<Unit> = send(username) { name ->
        if (onCloud()) cloud.post("/v1/requests/collab", buildJsonObject { put("playlist_id", playlistId); put("username", name) })
        else client.postgrest.rpc("send_collab_request", buildJsonObject {
            put("p_playlist", playlistId)
            put("p_username", name)
        })
    }

    private suspend fun send(username: String, call: suspend (String) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        val name = Usernames.clean(username)
        runCatching {
            if (!Usernames.looksLikeUsername(name)) throw IllegalStateException("Type your friend's username")
            try {
                call(name)
            } catch (e: Exception) {
                if (isMissingFunction(e.message.orEmpty())) throw com.watermelon.domain.model.RequestsUnavailableException()
                throw IllegalStateException(friendly(e.message.orEmpty(), name))
            }
            refresh()
            Unit
        }.onFailure { Timber.w(it, "Send request failed") }
    }

    override suspend fun respond(request: FriendRequest, accept: Boolean): Result<FriendRequest> = withContext(Dispatchers.IO) {
        runCatching {
            try {
                if (onCloud()) cloud.post("/v1/requests/${request.id}/respond", buildJsonObject { put("accept", accept) })
                else client.postgrest.rpc("respond_friend_request", buildJsonObject {
                    put("p_id", request.id)
                    put("p_accept", accept)
                })
            } catch (e: Exception) {
                throw IllegalStateException(friendly(e.message.orEmpty(), request.otherUsername ?: request.otherName))
            }
            _incoming.value = _incoming.value.filterNot { it.id == request.id }
            request
        }.onFailure { Timber.w(it, "Respond to request failed") }
    }

    override suspend fun cancel(request: FriendRequest): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (onCloud()) cloud.delete("/v1/requests/${request.id}")
            else client.postgrest.rpc("cancel_friend_request", buildJsonObject { put("p_id", request.id) })
            _outgoing.value = _outgoing.value.filterNot { it.id == request.id }
            Unit
        }
    }

    private fun isMissingFunction(msg: String) =
        "PGRST202" in msg || "Could not find the function" in msg || "does not exist" in msg

    private fun friendly(msg: String, name: String): String = when {
        "No Watermelon user" in msg -> "No Watermelon user called @$name"
        "That's you" in msg || "That''s you" in msg -> "That's you: type a friend's username"
        "already sent you" in msg -> "@$name already sent you a Blend request: accept it from the bell"
        "Already a collaborator" in msg -> "@$name is already in this playlist"
        "Only the owner" in msg -> "Only the owner can add people"
        "Already answered" in msg -> "You already answered this request"
        "no longer exists" in msg -> "This playlist no longer exists"
        "Request not found" in msg -> "This request was cancelled"
        "function" in msg || "friend_request" in msg || "PGRST" in msg -> "Requests aren't available yet. Please try again later."
        else -> "Something went wrong. Try again."
    }

    @Serializable
    private data class NoticeRow(
        val id: String,
        val kind: String,
        val from_name: String? = null,
        val from_avatar: String? = null,
        val playlist_name: String? = null
    ) {
        fun toDomain(): com.watermelon.domain.model.Notice? {
            val k = when (kind) {
                "blend_deleted" -> com.watermelon.domain.model.Notice.Kind.BLEND_DELETED
                "collab_left" -> com.watermelon.domain.model.Notice.Kind.COLLAB_LEFT
                "collab_deleted" -> com.watermelon.domain.model.Notice.Kind.COLLAB_DELETED
                else -> return null
            }
            return com.watermelon.domain.model.Notice(id, k, from_name ?: "Someone", from_avatar, playlist_name)
        }
    }

    @Serializable
    private data class RequestRow(
        val id: String,
        val kind: String,
        val other_user: String,
        val other_name: String? = null,
        val other_username: String? = null,
        val other_avatar: String? = null,
        val playlist_id: String? = null,
        val playlist_name: String? = null
    ) {
        fun toDomain(incoming: Boolean): FriendRequest? {
            val type = when (kind) {
                "blend" -> FriendRequest.Kind.BLEND
                "collab" -> FriendRequest.Kind.COLLAB
                else -> return null
            }
            return FriendRequest(
            id = id,
            kind = type,
            otherUserId = other_user,
            otherName = other_name?.takeIf { it.isNotBlank() } ?: other_username?.let { "@$it" } ?: "A friend",
            otherUsername = other_username,
            otherAvatar = other_avatar,
            playlistId = playlist_id,
            playlistName = playlist_name,
            incoming = incoming
            )
        }
    }
}
