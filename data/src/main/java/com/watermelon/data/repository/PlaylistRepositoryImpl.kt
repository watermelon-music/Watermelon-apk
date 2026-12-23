package com.watermelon.data.repository

import android.content.Context
import com.watermelon.data.BuildConfig
import com.watermelon.data.local.dao.PlaylistCacheDao
import com.watermelon.data.local.entity.CachedPlaylistEntity
import com.watermelon.data.local.entity.CachedPlaylistSongEntity
import com.watermelon.data.remote.supabase.model.FollowingFeedRow
import com.watermelon.data.remote.supabase.model.PlaylistRow
import com.watermelon.data.remote.supabase.model.PlaylistSongRow
import com.watermelon.domain.model.CommunityPlaylist
import com.watermelon.domain.model.Playlist
import com.watermelon.domain.model.PlaylistSong
import com.watermelon.domain.model.PlaylistSource
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import com.watermelon.domain.model.Song
import com.watermelon.domain.repository.PlaylistRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.gotrue.SessionStatus
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaylistRepositoryImpl @Inject constructor(
    private val client: SupabaseClient,
    @ApplicationContext private val context: Context,
    private val activityLog: com.watermelon.data.listening.ActivityLog,
    private val playlistCacheDao: PlaylistCacheDao,
    private val authRepository: com.watermelon.domain.repository.AuthRepository,
    private val cloud: com.watermelon.data.cloud.CloudClient,
    private val cloudFlags: com.watermelon.data.cloud.CloudFlags,
    private val initializer: com.watermelon.data.remote.youtube.NewPipeInitializer,
    private val linkImporter: com.watermelon.data.remote.importer.PlaylistLinkImporter,
    private val httpClient: okhttp3.OkHttpClient,
    private val phonePlaylists: com.watermelon.data.local.phone.DevicePlaylistStore,
    private val phoneImporter: com.watermelon.data.local.phone.PhoneImporter
) : PlaylistRepository {

    private fun isPhone(id: String) = com.watermelon.data.local.phone.DevicePlaylistStore.isDeviceId(id)

    // ── Cloudflare (used instead of Supabase once the cloud_social switch is on) ──
    private suspend fun onCloud() = cloudFlags.socialOnCloud()
    private fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")

    private fun kotlinx.serialization.json.JsonElement.toCloudPlaylist(): Playlist {
        val o = jsonObject
        val row = cloud.json.decodeFromJsonElement(PlaylistRow.serializer(), o)
        val songs = cloud.json.decodeFromJsonElement(
            kotlinx.serialization.builtins.ListSerializer(PlaylistSongRow.serializer()),
            o["songs"] ?: kotlinx.serialization.json.JsonArray(emptyList())
        )
        val shared = (o["shared_with_me"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
        return row.toDomain(songs).copy(isSharedWithMe = shared, collabCode = if (shared) null else row.collab_code)
    }

    private fun cloudSongs(songs: List<Song>) = kotlinx.serialization.json.buildJsonArray {
        songs.distinctBy { it.id }.forEach { song ->
            add(buildJsonObject {
                put("song_id", song.id); put("title", song.title); put("artist", song.artistName)
                put("cover_url", song.coverUrl); put("audio_url", song.audioUrl)
            })
        }
    }

    /** Adds [songs] on Cloudflare (skips ones already there); [replace] first clears the playlist. */
    private suspend fun cloudAddSongs(playlistId: String, songs: List<Song>, replace: Boolean): Int {
        var added = 0
        val chunks = songs.distinctBy { it.id }.chunked(500).ifEmpty { listOf(emptyList()) }
        chunks.forEachIndexed { i, chunk ->
            val body = buildJsonObject { put("songs", cloudSongs(chunk)) }
            val path = "/v1/playlists/${enc(playlistId)}/songs"
            val reply = if (replace && i == 0) cloud.put(path, body) else cloud.post(path, body)
            added += reply.jsonObject["added"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
        }
        return added
    }

    private fun dropLocal(playlistId: String) {
        val updated = _playlists.value.filter { it.id != playlistId }
        _playlists.value = updated
        saveLocalCache(updated)
    }

    /** Set once a insert fails because the `source` column migration hasn't been run yet. */
    @Volatile
    private var sourceColumnMissing = false

    private val prefs = context.getSharedPreferences("watermelon_playlists", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val _playlists = MutableStateFlow(loadLocalCache())
    private val _playlistsReady = MutableStateFlow(_playlists.value.isNotEmpty())
    override val playlistsReady: kotlinx.coroutines.flow.StateFlow<Boolean> = _playlistsReady
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        scope.launch {
            if (_playlists.value.isEmpty()) {
                val cached = playlistCacheDao.getAll()
                _playlists.value = cached.map { it.toDomain() }
            }
        }
        scope.launch {
            // Immediate refresh if already logged in, then listen to session changes
            if (isLoggedIn()) {
                kotlin.runCatching { refreshPlaylists() }.onFailure { Timber.e(it, "Playlist init refresh failed") }
            }
            client.auth.sessionStatus.collect { status ->
                if (status is SessionStatus.Authenticated) {
                    kotlin.runCatching { refreshPlaylists() }.onFailure { Timber.e(it, "Playlist session refresh failed") }
                } else if (status !is SessionStatus.LoadingFromStorage) {
                    _playlistsReady.value = true
                }
            }
        }
    }

    /** Cloud playlists plus the ones kept only on this phone (imported from its files). */
    private val allPlaylists: kotlinx.coroutines.flow.StateFlow<List<Playlist>> =
        kotlinx.coroutines.flow.combine(_playlists, phonePlaylists.playlists) { cloud, phone -> cloud + phone }
            .stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, _playlists.value + phonePlaylists.playlists.value)

    override fun getUserPlaylists(): Flow<List<Playlist>> = allPlaylists

    override suspend fun importFromPhoneFiles(uris: List<String>): Result<Pair<Playlist, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val result = phoneImporter.fromAudioFiles(uris.map(android.net.Uri::parse))
            if (result.songs.isEmpty()) throw IllegalStateException("Those files couldn't be read as audio")
            val playlist = phonePlaylists.create(result.name, "Imported from your phone", result.songs)
            playlist to buildString {
                append("Added ${result.songs.size} songs from your phone")
                if (result.missing > 0) append(" · ${result.missing} couldn't be read")
            }
        }.onFailure { Timber.w(it, "Phone file import failed") }
    }

    override suspend fun importPhonePlaylistFile(uri: String): Result<Pair<Playlist, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val result = phoneImporter.fromPlaylistFile(android.net.Uri.parse(uri))
            val playlist = phonePlaylists.create(result.name, "Imported from your phone", result.songs)
            playlist to buildString {
                append("Imported ${result.songs.size} songs")
                val parts = listOfNotNull(
                    result.onPhone.takeIf { it > 0 }?.let { "$it from your phone" },
                    result.online.takeIf { it > 0 }?.let { "$it matched online" },
                    result.missing.takeIf { it > 0 }?.let { "$it not found" }
                )
                if (parts.isNotEmpty()) append(" · " + parts.joinToString(" · "))
            }
        }.onFailure { Timber.w(it, "Phone playlist file import failed") }
    }

    override fun hasPhoneMusicPermission(): Boolean = phoneImporter.hasMusicPermission()

    override suspend fun clearLocalData() = withContext(Dispatchers.IO) {
        _playlists.value = emptyList()
        prefs.edit().remove("playlist_cache").apply()
        runCatching { playlistCacheDao.clearSongs(); playlistCacheDao.clearPlaylists() }
        phonePlaylists.clear()
    }

    override fun shareLink(playlistId: String, code: String): String =
        com.watermelon.data.BuildConfig.WATERMELON_API_URL.trimEnd('/') + "/playlist/$playlistId?c=$code"

    override suspend fun refresh(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching { refreshPlaylists() }
    }

    override suspend fun createPlaylist(
        name: String,
        description: String?,
        coverUrl: String?,
        source: PlaylistSource,
        sourceUrl: String?
    ): Result<Playlist> = withContext(Dispatchers.IO) {
        activityLog.record(com.watermelon.data.listening.ActivityLog.Kind.PLAYLIST_CREATE, source.name)
        runCatching {
            val userId = getUserId() ?: throw IllegalStateException("Not authenticated. Please sign in to create playlists.")
            val newId = java.util.UUID.randomUUID().toString()
            val newShareCode = generateShareCode()
            if (onCloud()) {
                val made = cloud.post("/v1/playlists", buildJsonObject {
                    put("id", newId); put("name", name); put("description", description); put("cover_url", coverUrl)
                    put("share_code", newShareCode); put("source", source.key); put("source_url", sourceUrl)
                }).toCloudPlaylist()
                refreshPlaylists()
                return@runCatching _playlists.value.firstOrNull { it.id == newId } ?: made
            }
            val payload = mapOf(
                "id" to newId,
                "user_id" to userId,
                "name" to name,
                "description" to description,
                "cover_url" to coverUrl,
                "share_code" to newShareCode
            )
            val withSource = payload + mapOf("source" to source.key, "source_url" to sourceUrl)
            if (sourceColumnMissing) {
                client.postgrest.from("playlists").insert(payload)
            } else {
                runCatching { client.postgrest.from("playlists").insert(withSource) }.onFailure { e ->
                    // A source added after the database's allowed list (supabase_playlist_jiosaavn.sql
                    // not run yet): save it as "created"; the description still marks it as imported.
                    if (e.message?.contains("playlists_source_check") == true) {
                        client.postgrest.from("playlists").insert(payload + mapOf("source" to "created", "source_url" to sourceUrl))
                        return@onFailure
                    }
                    // Before supabase_playlist_source.sql is run the column doesn't exist;
                    // save without it (the description still identifies imports/blends).
                    if (e.message?.contains("source") != true) throw e
                    sourceColumnMissing = true
                    client.postgrest.from("playlists").insert(payload)
                }
            }
            refreshPlaylists()
            _playlists.value.firstOrNull { it.id == newId }
                ?: Playlist(
                    id = newId,
                    name = name,
                    description = description,
                    coverUrl = coverUrl,
                    ownerId = userId,
                    songs = emptyList(),
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                    shareCode = newShareCode,
                    isPublic = false,
                    source = source
                )
        }.onFailure { Timber.e(it, "createPlaylist failed for user=${getUserId()}") }
    }

    override suspend fun createBlend(partnerId: String): Result<Playlist> = withContext(Dispatchers.IO) {
        runCatching {
            val playlistId = postToApi("/api/blend", mapOf("partnerId" to partnerId), "Sign in to create a Blend")
            refreshPlaylists()
            getPlaylistById(playlistId).getOrThrow()
        }.onFailure { Timber.e(it, "createBlend failed") }
    }

    override suspend fun copySharedPlaylist(playlistId: String, shareCode: String?): Result<Playlist> = withContext(Dispatchers.IO) {
        runCatching {
            if (onCloud()) {
                val copy = cloud.post("/v1/playlists/copy", buildJsonObject {
                    put("playlist_id", playlistId); put("share_code", shareCode.orEmpty())
                }).toCloudPlaylist()
                refreshPlaylists()
                return@runCatching copy
            }
            val newId = postToApi(
                "/api/playlists/copy",
                mapOf("playlistId" to playlistId, "shareCode" to shareCode.orEmpty()),
                "Sign in to add playlists"
            )
            refreshPlaylists()
            getPlaylistById(newId).getOrThrow()
        }.onFailure { Timber.e(it, "copySharedPlaylist failed") }
    }

    /** POSTs [body] to the Watermelon API as the signed-in user; returns the `playlistId` it answers with. */
    private fun postToApi(path: String, body: Map<String, String>, signInMessage: String): String {
        val token = client.auth.currentSessionOrNull()?.accessToken ?: throw IllegalStateException(signInMessage)
        val request = okhttp3.Request.Builder()
            .url(BuildConfig.WATERMELON_API_URL.removeSuffix("/") + path)
            .header("Authorization", "Bearer $token")
            .post(json.encodeToString(body).toRequestBody("application/json".toMediaType()))
            .build()
        return httpClient.newCall(request).execute().use { response ->
            val parsed = runCatching { json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject }.getOrNull()
            if (!response.isSuccessful) {
                throw IllegalStateException(
                    parsed?.get("error")?.jsonPrimitive?.contentOrNull ?: "Request failed (HTTP ${response.code})"
                )
            }
            parsed?.get("playlistId")?.jsonPrimitive?.contentOrNull ?: throw IllegalStateException("Empty response from server")
        }
    }

    override suspend fun addSongToPlaylist(playlistId: String, song: Song): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (isPhone(playlistId)) return@withContext runCatching { phonePlaylists.addSongs(playlistId, listOf(song)); Unit }
            if (onCloud()) return@withContext runCatching {
                if (cloudAddSongs(playlistId, listOf(song), replace = false) > 0) refreshPlaylists()
                Unit
            }.onFailure { Timber.e(it, "addSongToPlaylist (cloud) failed") }
            runCatching {
                // Get position from remote count (don't depend on local cache)
                val existingCount = runCatching {
                    client.postgrest.from("playlist_songs")
                        .select { filter { eq("playlist_id", playlistId) } }
                        .decodeList<PlaylistSongRow>()
                        .size
                }.getOrDefault(0)

                // Check for duplicate via remote (more reliable than local cache check)
                val isDuplicate = runCatching {
                    client.postgrest.from("playlist_songs")
                        .select {
                            filter {
                                eq("playlist_id", playlistId)
                                eq("song_id", song.id)
                            }
                        }
                        .decodeList<PlaylistSongRow>()
                        .isNotEmpty()
                }.getOrDefault(false)

                if (isDuplicate) {
                    return@withContext Result.success(Unit) // Silently succeed since it's already there
                }

                val row = PlaylistSongRow(
                    id = java.util.UUID.randomUUID().toString(),
                    playlist_id = playlistId,
                    song_id = song.id,
                    title = song.title,
                    artist = song.artistName,
                    cover_url = song.coverUrl,
                    audio_url = song.audioUrl,
                    position = existingCount
                )
                runCatching {
                    client.postgrest.from("playlist_songs").insert(row)
                }.onFailure { e ->
                    val msg = e.message ?: ""
                    if (msg.contains("duplicate key") || msg.contains("unique constraint")) {
                        Timber.w("Song already in playlist (duplicate insert swallowed)")
                    } else {
                        throw e
                    }
                }
                refreshPlaylists()
            }
        }

    override suspend fun addSongsToPlaylist(playlistId: String, songs: List<Song>): Result<Int> =
        withContext(Dispatchers.IO) {
            if (isPhone(playlistId)) return@withContext runCatching { phonePlaylists.addSongs(playlistId, songs) }
            if (onCloud()) return@withContext runCatching {
                cloudAddSongs(playlistId, songs, replace = false).also { if (it > 0) refreshPlaylists() }
            }.onFailure { Timber.e(it, "addSongsToPlaylist (cloud) failed") }
            runCatching {
                // One read + one insert per 200 songs, instead of 3 requests and a full refresh per song.
                val existing = runCatching {
                    client.postgrest.from("playlist_songs")
                        .select { filter { eq("playlist_id", playlistId) } }
                        .decodeList<PlaylistSongRow>()
                }.getOrDefault(emptyList())
                val existingIds = existing.map { it.song_id }.toSet()
                // Every row must carry the same keys for a bulk insert, so build them explicitly:
                // the default Json config drops nulls and defaults (e.g. position = 0).
                val rows = songs.distinctBy { it.id }
                    .filter { it.id !in existingIds }
                    .mapIndexed { i, song ->
                        buildJsonObject {
                            put("id", java.util.UUID.randomUUID().toString())
                            put("playlist_id", playlistId)
                            put("song_id", song.id)
                            put("title", song.title)
                            put("artist", song.artistName)
                            put("cover_url", song.coverUrl)
                            put("audio_url", song.audioUrl)
                            put("position", existing.size + i)
                        }
                    }
                rows.chunked(200).forEach { chunk ->
                    client.postgrest.from("playlist_songs").insert(chunk)
                }
                if (rows.isNotEmpty()) refreshPlaylists()
                rows.size
            }.onFailure { Timber.e(it, "addSongsToPlaylist failed") }
        }

    override suspend fun replaceSongs(playlistId: String, songs: List<Song>): Result<Int> =
        withContext(Dispatchers.IO) {
            if (isPhone(playlistId)) return@withContext runCatching { phonePlaylists.replaceSongs(playlistId, songs); songs.size }
            if (onCloud()) return@withContext runCatching {
                cloudAddSongs(playlistId, songs, replace = true).also { refreshPlaylists() }
            }.onFailure { Timber.e(it, "replaceSongs (cloud) failed for playlistId=$playlistId") }
            runCatching {
                client.postgrest.from("playlist_songs").delete { filter { eq("playlist_id", playlistId) } }
                addSongsToPlaylist(playlistId, songs).getOrThrow()
                    .also { if (it == 0) refreshPlaylists() }
            }.onFailure { Timber.e(it, "replaceSongs failed for playlistId=$playlistId") }
        }

    override suspend fun removeSongFromPlaylist(playlistId: String, songId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (isPhone(playlistId)) return@withContext runCatching { phonePlaylists.removeSong(playlistId, songId); Unit }
            if (onCloud()) return@withContext runCatching {
                cloud.delete("/v1/playlists/${enc(playlistId)}/songs/${enc(songId)}")
                refreshPlaylists()
            }
            runCatching {
                client.postgrest.from("playlist_songs").delete {
                    filter {
                        eq("playlist_id", playlistId)
                        eq("song_id", songId)
                    }
                }
                refreshPlaylists()
            }
        }

    /** The copy from before the move: without this, old share links would still open it. Never blocks. */
    private suspend fun dropOldCopy(playlistId: String) {
        val me = getUserId() ?: return
        if (!cloudFlags.supabaseWrites()) return
        runCatching {
            client.postgrest.from("playlist_collaborators").delete { filter { eq("playlist_id", playlistId); eq("user_id", me) } }
            client.postgrest.from("playlists").delete { filter { eq("id", playlistId); eq("user_id", me) } }
        }.onFailure { Timber.w(it, "Old copy of $playlistId not deleted") }
    }

    override suspend fun deletePlaylist(playlistId: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (isPhone(playlistId)) return@withContext runCatching { phonePlaylists.delete(playlistId); Unit }
            // Cloudflare deletes (owner) or leaves (collaborator) and tells the others in one step.
            if (onCloud()) return@withContext runCatching {
                cloud.delete("/v1/playlists/${enc(playlistId)}")
                dropOldCopy(playlistId)
                dropLocal(playlistId)
                playlistCacheDao.deleteSongsForPlaylist(playlistId)
                playlistCacheDao.deletePlaylist(playlistId)
                Unit
            }.onFailure { Timber.e(it, "deletePlaylist (cloud) failed for playlistId=$playlistId") }
            // Tell the owner / collaborators first (supabase_notices.sql). Never blocks the delete.
            runCatching {
                client.postgrest.rpc("notify_playlist_exit", buildJsonObject { put("p_playlist", playlistId) })
            }.onFailure { Timber.w(it, "notify_playlist_exit failed") }
            // A friend's collaborative playlist: leave it instead of deleting it.
            if (_playlists.value.firstOrNull { it.id == playlistId }?.isSharedWithMe == true) {
                return@withContext runCatching {
                    val me = getUserId() ?: throw IllegalStateException("Sign in first")
                    client.postgrest.from("playlist_collaborators").delete {
                        filter { eq("playlist_id", playlistId); eq("user_id", me) }
                    }
                    val updated = _playlists.value.filter { it.id != playlistId }
                    _playlists.value = updated
                    saveLocalCache(updated)
                    playlistCacheDao.deleteSongsForPlaylist(playlistId)
                    playlistCacheDao.deletePlaylist(playlistId)
                    Unit
                }.onFailure { Timber.e(it, "Leaving playlist $playlistId failed") }
            }
            runCatching {
                client.postgrest.from("playlist_songs").delete {
                    filter { eq("playlist_id", playlistId) }
                }
                client.postgrest.from("playlists").delete {
                    filter { eq("id", playlistId) }
                }
                val updated = _playlists.value.filter { it.id != playlistId }
                _playlists.value = updated
                saveLocalCache(updated)
                playlistCacheDao.deleteSongsForPlaylist(playlistId)
                playlistCacheDao.deletePlaylist(playlistId)
            }.onFailure { Timber.e(it, "deletePlaylist failed for playlistId=$playlistId") }
        }

    override suspend fun sharePlaylist(playlistId: String): Result<String> = withContext(Dispatchers.IO + cloudFlags.pinned()) {
        if (isPhone(playlistId)) {
            return@withContext Result.failure(IllegalStateException("Playlists from your phone stay on your phone, so they can't be shared"))
        }
        runCatching {
            val playlist = _playlists.value.firstOrNull { it.id == playlistId }
                ?: throw IllegalStateException("Playlist not found")
            val code = if (onCloud()) {
                cloud.post("/v1/playlists/${enc(playlistId)}/share", buildJsonObject {})
                    .jsonObject["share_code"]?.jsonPrimitive?.contentOrNull ?: throw IllegalStateException("Couldn't share. Try again.")
            } else playlist.shareCode ?: generateShareCode()
            if (onCloud()) {
                // Saved by the Worker above.
            } else if (playlist.shareCode == null) {
                client.postgrest.from("playlists").update({
                    set("share_code", code)
                    set("share_count", playlist.shareCount + 1)
                }) {
                    filter { eq("id", playlistId) }
                }
            } else {
                client.postgrest.from("playlists").update({
                    set("share_count", playlist.shareCount + 1)
                }) {
                    filter { eq("id", playlistId) }
                }
            }
            val updated = _playlists.value.map {
                if (it.id == playlistId) it.copy(shareCode = code, shareCount = it.shareCount + 1) else it
            }
            _playlists.value = updated
            saveLocalCache(updated)
            code
        }
    }

    override suspend fun editPlaylist(playlistId: String, name: String, description: String?): Result<Unit> = withContext(Dispatchers.IO) {
        if (isPhone(playlistId)) return@withContext runCatching { phonePlaylists.rename(playlistId, name, description); Unit }
        runCatching {
            if (onCloud()) {
                cloud.patch("/v1/playlists/${enc(playlistId)}", buildJsonObject { put("name", name); put("description", description) })
            } else client.postgrest.from("playlists").update({
                set("name", name)
                set("description", description)
            }) {
                filter { eq("id", playlistId) }
            }
            val updated = _playlists.value.map {
                if (it.id == playlistId) it.copy(name = name, description = description) else it
            }
            _playlists.value = updated
            saveLocalCache(updated)
        }
    }

    override suspend fun getPlaylistById(playlistId: String): Result<Playlist> = withContext(Dispatchers.IO) {
        if (isPhone(playlistId)) {
            return@withContext phonePlaylists.get(playlistId)?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("Playlist not found"))
        }
        runCatching {
            _playlists.value.firstOrNull { it.id == playlistId }?.let { return@runCatching it }
            if (onCloud()) return@runCatching cloud.get("/v1/playlists/${enc(playlistId)}").toCloudPlaylist()

            val playlistRow = client.postgrest.from("playlists")
                .select { filter { eq("id", playlistId) } }
                .decodeList<PlaylistRow>()
                .firstOrNull() ?: throw IllegalStateException("Playlist not found")
            val songRows = client.postgrest.from("playlist_songs")
                .select {
                    filter { eq("playlist_id", playlistId) }
                    order("position", Order.ASCENDING)
                }
                .decodeList<PlaylistSongRow>()
            playlistRow.toDomain(songRows)
        }.onFailure { Timber.e(it, "getPlaylistById failed for playlistId=$playlistId") }
    }

    private fun generateShareCode(): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        return (1..8).map { chars.random() }.joinToString("")
    }

    private suspend fun fetchRemotePlaylists(): List<Playlist> {
        val userId = getUserId() ?: return emptyList()
        // One request for every playlist (mine + ones I collaborate on) with their songs.
        if (onCloud()) return cloud.get("/v1/playlists").jsonArray.map { it.toCloudPlaylist() }
        val rows = client.postgrest.from("playlists")
            .select {
                filter { eq("user_id", userId) }
                order("created_at", Order.DESCENDING)
            }
            .decodeList<PlaylistRow>()
        fun songsOf(id: String) = suspend {
            client.postgrest.from("playlist_songs")
                .select {
                    filter { eq("playlist_id", id) }
                    order("position", Order.ASCENDING)
                }
                .decodeList<PlaylistSongRow>()
        }
        val own = rows.map { row -> row.toDomain(songsOf(row.id)()) }
        // Friends' playlists this user collaborates on (empty until the collaboration migration runs).
        val shared = runCatching {
            client.postgrest.from("playlist_collaborators")
                .select { filter { eq("user_id", userId) } }
                .decodeList<com.watermelon.data.remote.supabase.model.PlaylistCollaboratorRow>()
                .mapNotNull { c ->
                    client.postgrest.from("playlists").select { filter { eq("id", c.playlist_id) } }
                        .decodeList<PlaylistRow>().firstOrNull()
                }
                .filter { it.is_collaborative && it.user_id != userId }
                .map { row -> row.toDomain(songsOf(row.id)()).copy(isSharedWithMe = true, collabCode = null) }
        }.getOrDefault(emptyList())
        return own + shared
    }

    override suspend fun setCollaborative(playlistId: String, enabled: Boolean): Result<Playlist> = withContext(Dispatchers.IO + cloudFlags.pinned()) {
        runCatching {
            if (isPhone(playlistId)) throw IllegalStateException("Playlists from your phone can't be collaborative")
            val playlist = _playlists.value.firstOrNull { it.id == playlistId } ?: throw IllegalStateException("Playlist not found")
            if (playlist.isSharedWithMe) throw IllegalStateException("Only the owner can change this")
            val code = if (onCloud()) {
                cloud.post("/v1/playlists/${enc(playlistId)}/collaborative", buildJsonObject { put("enabled", enabled) })
                    .jsonObject["collab_code"]?.jsonPrimitive?.contentOrNull
                    .also { if (enabled && it == null) throw IllegalStateException("Couldn't save that change. Try again.") }
            } else if (enabled) playlist.collabCode ?: generateCollabCode() else null
            if (!onCloud()) try {
                // Ask for the updated row back: a blocked update returns nothing instead of failing,
                // and an invite link with a code the server never saved would say "private".
                val saved = client.postgrest.from("playlists").update({
                    set("is_collaborative", enabled)
                    set("collab_code", code)
                }) {
                    select()
                    filter { eq("id", playlistId) }
                }.decodeList<PlaylistRow>()
                val row = saved.firstOrNull() ?: throw IllegalStateException("Couldn't save that change. Try again.")
                if (row.is_collaborative != enabled || (enabled && row.collab_code != code)) {
                    throw IllegalStateException("Couldn't save that change. Try again.")
                }
            } catch (e: Exception) {
                if ((e.message ?: "").contains("is_collaborative") || (e.message ?: "").contains("collab_code")) {
                    throw IllegalStateException("Collaborative playlists aren't available yet. Please try again later.")
                }
                throw e
            }
            if (!enabled && !onCloud()) {
                runCatching { client.postgrest.from("playlist_collaborators").delete { filter { eq("playlist_id", playlistId) } } }
            }
            val updatedPlaylist = playlist.copy(isCollaborative = enabled, collabCode = code)
            val updated = _playlists.value.map { if (it.id == playlistId) updatedPlaylist else it }
            _playlists.value = updated
            saveLocalCache(updated)
            updatedPlaylist
        }.onFailure { Timber.w(it, "setCollaborative failed") }
    }

    override fun collabInviteLink(playlist: Playlist): String? {
        val code = playlist.collabCode?.takeIf { playlist.isCollaborative } ?: return null
        return com.watermelon.data.BuildConfig.WATERMELON_API_URL.trimEnd('/') + "/playlist/${playlist.id}?c=$code&collab=1"
    }

    override suspend fun joinCollaborative(link: String): Result<Playlist> = withContext(Dispatchers.IO) {
        runCatching {
            val (playlistId, code) = com.watermelon.domain.importer.PlaylistLinks.collabInvite(link)
                ?: throw IllegalStateException("That isn't a playlist invite link")
            getUserId() ?: throw IllegalStateException("Sign in to join this playlist")
            try {
                if (onCloud()) cloud.post("/v1/playlists/join", buildJsonObject { put("playlist_id", playlistId); put("code", code) })
                else client.postgrest.rpc(
                    "join_collaborative_playlist",
                    buildJsonObject {
                        put("p_playlist", playlistId)
                        put("p_code", code)
                    }
                )
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                throw IllegalStateException(
                    when {
                        "no longer valid" in msg -> "This invite link is no longer valid"
                        "join_collaborative_playlist" in msg -> "Collaborative playlists aren't available yet. Please try again later."
                        else -> "Couldn't join the playlist. Try again."
                    }
                )
            }
            refreshPlaylists()
            _playlists.value.firstOrNull { it.id == playlistId }
                ?: throw IllegalStateException("Joined, but the playlist couldn't be loaded yet. Pull to refresh.")
        }.onFailure { Timber.w(it, "joinCollaborative failed") }
    }

    override suspend fun getMembers(playlistId: String): Result<List<com.watermelon.domain.model.PlaylistMember>> = withContext(Dispatchers.IO) {
        runCatching {
            val playlist = _playlists.value.firstOrNull { it.id == playlistId } ?: getPlaylistById(playlistId).getOrThrow()
            if (onCloud()) {
                val reply = cloud.get("/v1/playlists/${enc(playlistId)}/members").jsonObject
                val owner = reply["owner_id"]?.jsonPrimitive?.contentOrNull ?: playlist.ownerId
                val people = cloud.json.decodeFromJsonElement(
                    kotlinx.serialization.builtins.ListSerializer(MemberProfileRow.serializer()),
                    reply["people"] ?: kotlinx.serialization.json.JsonArray(emptyList())
                ).associateBy { it.id }
                val ids = listOf(owner) + reply["collaborators"]?.jsonArray.orEmpty()
                    .mapNotNull { it.jsonObject["user_id"]?.jsonPrimitive?.contentOrNull }.filter { it != owner }
                return@runCatching ids.distinct().map { id ->
                    val profile = people[id]
                    com.watermelon.domain.model.PlaylistMember(
                        userId = id,
                        name = profile?.display_name?.takeIf { it.isNotBlank() } ?: profile?.username ?: "Watermelon user",
                        avatarUrl = profile?.avatar_url,
                        isOwner = id == owner
                    )
                }
            }
            val collaboratorIds = client.postgrest.from("playlist_collaborators")
                .select { filter { eq("playlist_id", playlistId) } }
                .decodeList<com.watermelon.data.remote.supabase.model.PlaylistCollaboratorRow>()
                .map { it.user_id }
            val ids = (listOf(playlist.ownerId) + collaboratorIds).distinct()
            // Profiles are private: friends' names and photos come from public_profiles
            // (supabase_people_lookup.sql); older databases fall back to a direct read.
            val profiles = runCatching {
                client.postgrest.rpc("public_profiles", buildJsonObject {
                    put("p_ids", kotlinx.serialization.json.JsonArray(ids.map { kotlinx.serialization.json.JsonPrimitive(it) }))
                }).decodeList<MemberProfileRow>().associateBy { it.id }
            }.getOrNull().orEmpty()
            ids.map { id ->
                val profile = profiles[id] ?: runCatching {
                    client.postgrest.from("profiles").select { filter { eq("id", id) } }
                        .decodeSingleOrNull<MemberProfileRow>()
                }.getOrNull()
                com.watermelon.domain.model.PlaylistMember(
                    userId = id,
                    name = profile?.display_name?.takeIf { it.isNotBlank() } ?: profile?.username ?: "Watermelon user",
                    avatarUrl = profile?.avatar_url,
                    isOwner = id == playlist.ownerId
                )
            }
        }.onFailure { Timber.w(it, "getMembers failed") }
    }

    override suspend fun addCollaboratorByUsername(playlistId: String, username: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (isPhone(playlistId)) throw IllegalStateException("Playlists from your phone can't be shared")
            val name = com.watermelon.domain.importer.Usernames.clean(username)
            if (!com.watermelon.domain.importer.Usernames.looksLikeUsername(name)) {
                throw IllegalStateException("Type your friend's username")
            }
            try {
                // Sends an invite; they're added once they accept it (supabase_requests.sql).
                // Until that migration runs, add them directly as before.
                if (onCloud()) cloud.post("/v1/requests/collab", buildJsonObject { put("playlist_id", playlistId); put("username", name) })
                else try {
                    client.postgrest.rpc("send_collab_request", buildJsonObject {
                        put("p_playlist", playlistId)
                        put("p_username", name)
                    })
                } catch (e: Exception) {
                    val m = e.message.orEmpty()
                    if ("PGRST202" !in m && "Could not find the function" !in m) throw e
                    client.postgrest.rpc("add_playlist_collaborator", buildJsonObject {
                        put("p_playlist", playlistId)
                        put("p_username", name)
                    })
                }
            } catch (e: Exception) {
                val msg = e.message.orEmpty()
                throw IllegalStateException(
                    when {
                        "No Watermelon user" in msg -> "No Watermelon user called @$name"
                        "That's you" in msg || "That''s you" in msg -> "That's you — add a friend's username"
                        "Only the owner" in msg -> "Only the owner can add people"
                        "Already a collaborator" in msg -> "@$name is already in this playlist"
                        "send_collab_request" in msg || "function" in msg -> "Invites by username aren't available yet. Please try again later."
                        else -> "Couldn't add @$name. Try again."
                    }
                )
            }
            refreshPlaylists() // the server turned collaboration on if it was off
            Unit
        }.onFailure { Timber.w(it, "addCollaboratorByUsername failed") }
    }

    private fun generateCollabCode(): String {
        val chars = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"
        val random = java.security.SecureRandom()
        return (1..12).map { chars[random.nextInt(chars.length)] }.joinToString("")
    }

    private suspend fun refreshPlaylists() {
        val fetched = runCatching { fetchRemotePlaylists() }
        // Loaded, or failed for now: either way there is nothing more to wait for.
        if (fetched.isFailure) _playlistsReady.value = true
        fetched.getOrNull()?.let { remote ->
            _playlists.value = remote
            _playlistsReady.value = true
            saveLocalCache(remote)
            remote.forEach { playlist ->
                playlistCacheDao.deleteSongsForPlaylist(playlist.id)
                playlistCacheDao.insertPlaylist(playlist.toEntity())
                playlistCacheDao.insertSongs(playlist.songs.map { it.toEntity(playlist.id) })
            }
        }
    }

    private suspend fun isLoggedIn(): Boolean = authRepository.getCurrentUserId() != null

    private suspend fun getUserId(): String? = authRepository.getCurrentUserId()

    private fun loadLocalCache(): List<Playlist> {
        val raw = prefs.getString("playlist_cache", null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<Playlist>>(raw) }.getOrDefault(emptyList())
    }

    private fun saveLocalCache(list: List<Playlist>) {
        prefs.edit().putString("playlist_cache", json.encodeToString(list)).apply()
    }

    private fun PlaylistRow.toDomain(songRows: List<PlaylistSongRow>): Playlist {
        return Playlist(
            id = id,
            name = name,
            description = description,
            coverUrl = cover_url,
            ownerId = user_id,
            songs = songRows.map {
                PlaylistSong(
                    songId = it.song_id,
                    position = it.position,
                    title = it.title ?: "",
                    artist = it.artist ?: "",
                    coverUrl = it.cover_url,
                    audioUrl = it.audio_url
                )
            },
            createdAt = kotlin.runCatching {
                java.time.Instant.parse(created_at ?: "")
            }.getOrDefault(java.time.Instant.now()).toEpochMilli(),
            updatedAt = kotlin.runCatching {
                java.time.Instant.parse(updated_at ?: "")
            }.getOrDefault(java.time.Instant.now()).toEpochMilli(),
            shareCode = share_code,
            isPublic = is_public,
            shareCount = share_count,
            saveCount = save_count,
            copyCount = copy_count,
            source = PlaylistSource.resolve(source, description),
            isCollaborative = is_collaborative,
            collabCode = collab_code
        )
    }

    private fun Playlist.toEntity(): CachedPlaylistEntity = CachedPlaylistEntity(
        id = id,
        name = name,
        description = description,
        coverUrl = coverUrl,
        ownerId = ownerId,
        shareCode = shareCode,
        isPublic = isPublic,
        shareCount = shareCount,
        saveCount = saveCount,
        copyCount = copyCount,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    private fun PlaylistSong.toEntity(playlistId: String): CachedPlaylistSongEntity = CachedPlaylistSongEntity(
        playlistId = playlistId,
        songId = songId,
        position = position,
        title = title,
        artist = artist,
        coverUrl = coverUrl,
        audioUrl = audioUrl
    )

    private fun CachedPlaylistEntity.toDomain(): Playlist = Playlist(
        id = id,
        name = name,
        description = description,
        coverUrl = coverUrl,
        ownerId = ownerId,
        songs = emptyList(),
        createdAt = createdAt,
        updatedAt = updatedAt,
        shareCode = shareCode,
        isPublic = isPublic,
        shareCount = shareCount,
        saveCount = saveCount,
        copyCount = copyCount,
        source = PlaylistSource.resolve(null, description)
    )

    override suspend fun getCommunityPlaylists(): Result<List<CommunityPlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            if (onCloud()) {
                return@runCatching cloud.json.decodeFromJsonElement(
                    kotlinx.serialization.builtins.ListSerializer(CommunityRow.serializer()), cloud.get("/v1/community")
                ).map { it.toCommunityPlaylist() }
            }
            // Use the following_feed view which includes creator info and is pre-joined
            val rows = client.postgrest.from("following_feed")
                .select {
                    order("play_count", Order.DESCENDING)
                    limit(30)
                }
                .decodeList<FollowingFeedRow>()
            rows.map { it.toCommunityPlaylist() }
        }.recoverCatching {
            // Fallback to playlists table if following_feed view fails
            if (onCloud()) throw it
            Timber.w(it, "following_feed query failed, falling back to playlists table")
            client.postgrest.from("playlists")
                .select {
                    filter { eq("is_public", true) }
                    order("like_count", Order.DESCENDING)
                    limit(30)
                }
                .decodeList<PlaylistRow>()
                .map { it.toCommunityPlaylist() }
        }.onFailure { Timber.e(it, "getCommunityPlaylists failed") }
    }

    override suspend fun likeCommunityPlaylist(playlistId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val userId = getUserId() ?: throw IllegalStateException("Not authenticated")
            if (onCloud()) {
                cloud.post("/v1/playlists/$playlistId/like", buildJsonObject { })
                return@runCatching true
            }
            val base = BuildConfig.WATERMELON_API_URL.removeSuffix("/")
            val url = java.net.URL("$base/api/community/playlists/$playlistId/like")
            val conn = url.openConnection() as java.net.HttpURLConnection
            conn.requestMethod = "POST"
            conn.setRequestProperty("x-user-id", userId)
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true
            conn.connect()
            val code = conn.responseCode
            conn.disconnect()
            if (code in 200..299) {
                kotlin.runCatching { refreshPlaylists() }
                true
            } else throw IllegalStateException("Like failed: HTTP $code")
        }.onFailure { Timber.e(it, "likeCommunityPlaylist failed") }
    }

    override suspend fun saveCommunityPlaylist(playlist: CommunityPlaylist): Result<Playlist> = withContext(Dispatchers.IO) {
        runCatching {
            val newPlaylist = createPlaylist(
                name = playlist.name,
                description = playlist.description,
                coverUrl = playlist.coverUrl
            ).getOrThrow()
            refreshPlaylists()

            if (playlist.id.startsWith("ytpl_")) {
                val url = playlist.id.removePrefix("ytpl_")
                val songs = fetchPlaylistSongs(url)
                songs.onSuccess { songList ->
                    if (songList.isEmpty()) {
                        Timber.w("fetchPlaylistSongs returned empty for $url")
                    }
                }.onFailure { e ->
                    Timber.e(e, "fetchPlaylistSongs failed for $url")
                }
                addSongsToPlaylist(newPlaylist.id, songs.getOrNull().orEmpty())
            } else if (onCloud()) {
                addSongsToPlaylist(newPlaylist.id, getPlaylistById(playlist.id).getOrThrow().songs.map {
                    Song(
                        id = it.songId, title = it.title, artistId = it.artist, artistName = it.artist, albumId = null, albumName = null,
                        durationMs = 0L, coverUrl = it.coverUrl, audioUrl = it.audioUrl, genre = "", releaseDate = ""
                    )
                })
            } else if (!playlist.id.startsWith("demo_")) {
                val songs = runCatching {
                    client.postgrest.from("playlist_songs")
                        .select {
                            filter { eq("playlist_id", playlist.id) }
                            order("position", Order.ASCENDING)
                        }
                        .decodeList<PlaylistSongRow>()
                }.getOrNull() ?: emptyList()
                val copied = songs.map { songRow ->
                    Song(
                        id = songRow.song_id,
                        title = songRow.title,
                        artistId = songRow.artist ?: "",
                        artistName = songRow.artist ?: "",
                        albumId = null,
                        albumName = null,
                        durationMs = 0L,
                        coverUrl = songRow.cover_url,
                        audioUrl = songRow.audio_url,
                        genre = "",
                        releaseDate = ""
                    )
                }
                addSongsToPlaylist(newPlaylist.id, copied)
            }
            refreshPlaylists()
            getPlaylistById(newPlaylist.id).getOrThrow()
        }.onFailure { Timber.e(it, "saveCommunityPlaylist failed") }
    }

    override suspend fun fetchPlaylistSongs(playlistUrl: String): Result<List<Song>> = withContext(Dispatchers.IO) {
        runCatching {
            val fullUrl = when {
                playlistUrl.startsWith("http") -> playlistUrl
                playlistUrl.startsWith("/") -> "https://www.youtube.com$playlistUrl"
                else -> "https://www.youtube.com/$playlistUrl"
            }
            linkImporter.fetchYouTubeSongs(fullUrl)
        }.onFailure { Timber.e(it, "fetchPlaylistSongs failed") }
    }

    override suspend fun importFromLink(link: String): Result<Pair<Playlist, Int>> = withContext(Dispatchers.IO) {
        runCatching {
            val imported = linkImporter.import(link).getOrThrow()
            val playlist = createPlaylist(
                imported.name, imported.description, imported.coverUrl, imported.source, imported.sourceUrl
            ).getOrThrow()
            if (imported.songs.isEmpty()) {
                deletePlaylist(playlist.id)
                throw IllegalStateException("No songs found: everything in this playlist is videos, podcasts or clips, not music.")
            }
            addSongsToPlaylist(playlist.id, imported.songs).onFailure {
                deletePlaylist(playlist.id) // don't leave an empty playlist behind
                throw IllegalStateException("Couldn't save the imported songs. Please try again.", it)
            }
            getPlaylistById(playlist.id).getOrThrow() to imported.skippedNonMusic
        }.onFailure { Timber.e(it, "importFromLink failed") }
    }

    override suspend fun removeNonMusic(playlistId: String): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val playlist = getPlaylistById(playlistId).getOrThrow()
            // Playlist songs don't store a duration, so this goes by title only.
            val nonMusic = playlist.songs.filter { !com.watermelon.domain.importer.MusicFilter.isMusic(it.title) }
            var removed = 0
            nonMusic.forEach { song ->
                if (removeSongFromPlaylist(playlistId, song.songId).isSuccess) removed++
            }
            removed
        }.onFailure { Timber.e(it, "removeNonMusic failed") }
    }

    private fun isMusicPlaylist(name: String?, uploader: String?): Boolean {
        val text = (name ?: "") + " " + (uploader ?: "")
        val lower = text.lowercase()
        val blocked = listOf(
            "xxx",
            "porn",
            "sex",
            "nude",
            "naked",
            "adult",
            "erotic",
            "stripper",
            "blowjob",
            "anal",
            "milf",
            "onlyfans",
            "camgirl",
            "webcam",
            "sexual",
            "fetish",
            "twerk",
            "nipple",
            "orgasm",
            "masturbation",
            "cum",
            "dick",
            "pussy",
            "cock",
            "penis",
            "vagina",
            "slut",
            "whore",
            "bitch",
            "bikini",
            "lingerie",
            "uncensored",
            "leaked",
            "nsfw",
            "hentai",
            "jav",
            "porntube",
            "redtube",
            "xvideos",
            "pornhub",
            "brazzers",
            "only fans",
            "fans only",
            "sex tape",
            "sex video",
            "hot girl",
            "sexy girl",
            "sexy dance",
            "topless",
            "bottomless",
            "breaking news",
            "live news",
            "news update",
            "press conference",
            "live stream",
            "breaking",
            "headline",
            "ticker",
            "debate",
            "election",
            "politics",
            "political",
            "government",
            "minister",
            "prime minister",
            "president",
            "parliament",
            "senate",
            "congress",
            "republican",
            "democrat",
            "cricket",
            "ipl",
            "world cup",
            "match highlights",
            "india vs",
            "pakistan vs",
            "football",
            "soccer",
            "nba",
            "nfl",
            "basketball",
            "tennis",
            "wrestling",
            "ufc",
            "mma",
            "boxing",
            "goal",
            "score",
            "tournament",
            "fixture",
            "man of the match",
            "live commentary",
            "sports news",
            "full movie",
            "hd movie",
            "movie trailer",
            "full film",
            "cinema",
            "netflix",
            "movie review",
            "trailer reaction",
            "scene",
            "clip",
            "tv show",
            "web series",
            "episode",
            "season",
            "sitcom",
            "drama",
            "anime episode",
            "cartoon episode",
            "gameplay",
            "walkthrough",
            "playthrough",
            "gaming",
            "speedrun",
            "gta",
            "fortnite",
            "minecraft",
            "call of duty",
            "cod",
            "pubg",
            "free fire",
            "valorant",
            "among us",
            "roblox",
            "boss fight",
            "no commentary",
            "indie game",
            "mobile game",
            "android gameplay",
            "ios gameplay",
            "game music video",
            "gmv",
            "vlog",
            "unboxing",
            "tutorial",
            "how to",
            "diy",
            "makeup tutorial",
            "cooking",
            "recipe",
            "fitness",
            "workout",
            "gym",
            "yoga",
            "meditation",
            "prank",
            "challenge",
            "reaction",
            "review",
            "asmr",
            "mukbang",
            "q and a",
            "bhajan",
            "kirtan",
            "aarti",
            "puja",
            "prayer",
            "sermon",
            "preach",
            "quran",
            "bible",
            "gospel",
            "worship",
            "devotional",
            "hymn",
            "chanting",
            "mantra",
            "podcast",
            "audiobook",
            "full audiobook",
            "audio book",
            "talk show",
            "interview",
            "speech",
            "lecture",
            "ted talk",
            "motivational",
            "comedy special",
            "standup",
            "whatsapp status",
            "tiktok",
            "shorts compilation",
            "reels compilation",
            "compilation",
            "funny moments",
            "fail compilation",
            "try not to laugh",
            "meme"
        )
        return !blocked.any { lower.contains(it) }
    }

    override suspend fun searchPlaylists(query: String): Result<List<CommunityPlaylist>> = withContext(Dispatchers.IO) {
        runCatching {
            initializer.ensureInitialized()
            val youtube = org.schabi.newpipe.extractor.ServiceList.YouTube
            val queryHandler = youtube.getSearchQHFactory().fromQuery(
                query, listOf("playlists"), ""
            )
            val extractor = youtube.getSearchExtractor(queryHandler)
            extractor.fetchPage()
            extractor.initialPage.items
                .filterIsInstance<org.schabi.newpipe.extractor.playlist.PlaylistInfoItem>()
                .filter { isMusicPlaylist(it.name, it.uploaderName) }
                .take(15)
                .map { item ->
                    val rawThumbnail = item.thumbnails?.firstOrNull()?.url ?: ""
                    val thumbnailUrl = if (rawThumbnail.contains("googleusercontent.com")) rawThumbnail.replace(Regex("=s\\d+(-c)?"), "=s720$1") else rawThumbnail
                    CommunityPlaylist(
                        id = "ytpl_${item.url}",
                        name = item.name,
                        description = null,
                        coverUrl = thumbnailUrl,
                        ownerId = item.uploaderUrl ?: "",
                        creatorDisplayName = item.uploaderName ?: "YouTube",
                        tags = emptyList(),
                        likeCount = 0,
                        songCount = item.streamCount.takeIf { it > 0 }?.toInt() ?: 0,
                        isPublic = true,
                        createdAt = System.currentTimeMillis(),
                        updatedAt = System.currentTimeMillis()
                    )
                }
        }.onFailure { Timber.e(it, "searchPlaylists failed") }
    }

    private fun PlaylistRow.toCommunityPlaylist(): CommunityPlaylist = CommunityPlaylist(
        id = id,
        name = name,
        description = description,
        coverUrl = cover_url,
        ownerId = user_id,
        creatorDisplayName = creator_display_name ?: "",
        tags = tags ?: emptyList(),
        likeCount = like_count,
        songCount = 0,
        isPublic = is_public,
        createdAt = kotlin.runCatching { java.time.Instant.parse(created_at ?: "").toEpochMilli() }.getOrDefault(System.currentTimeMillis()),
        updatedAt = kotlin.runCatching { java.time.Instant.parse(updated_at ?: "").toEpochMilli() }.getOrDefault(System.currentTimeMillis())
    )

    private fun FollowingFeedRow.toCommunityPlaylist(): CommunityPlaylist = CommunityPlaylist(
        id = id,
        name = title,
        description = description,
        coverUrl = image_url,
        ownerId = creator_id,
        creatorDisplayName = creator_display_name ?: creator_username ?: "",
        tags = tags,
        likeCount = like_count.toLong(),
        songCount = song_count,
        isPublic = true,
        createdAt = kotlin.runCatching { java.time.Instant.parse(created_at ?: "").toEpochMilli() }.getOrDefault(System.currentTimeMillis()),
        updatedAt = kotlin.runCatching { java.time.Instant.parse(updated_at ?: "").toEpochMilli() }.getOrDefault(System.currentTimeMillis())
    )
}

@kotlinx.serialization.Serializable
private data class CommunityRow(
    val id: String,
    val user_id: String,
    val name: String,
    val description: String? = null,
    val cover_url: String? = null,
    val tags: List<String> = emptyList(),
    val like_count: Long = 0,
    val song_count: Int = 0,
    val creator_name: String? = null,
    val creator_username: String? = null,
    val created_at: String? = null,
    val updated_at: String? = null
) {
    fun toCommunityPlaylist() = CommunityPlaylist(
        id = id, name = name, description = description, coverUrl = cover_url, ownerId = user_id,
        creatorDisplayName = creator_name ?: creator_username ?: "", tags = tags, likeCount = like_count, songCount = song_count, isPublic = true,
        createdAt = millis(created_at), updatedAt = millis(updated_at)
    )

    private fun millis(t: String?) =
        t?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: System.currentTimeMillis()
}

@kotlinx.serialization.Serializable
private data class MemberProfileRow(
    val id: String,
    val username: String? = null,
    val display_name: String? = null,
    val avatar_url: String? = null
)
