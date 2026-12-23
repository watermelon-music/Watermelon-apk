package com.watermelon.data.repository

import android.content.Context
import com.watermelon.data.local.dao.PlayHistoryDao
import com.watermelon.data.local.dao.UserActionDao
import com.watermelon.domain.blend.BlendMixer
import com.watermelon.domain.model.BlendInfo
import com.watermelon.domain.model.BlendTasteSong
import com.watermelon.domain.model.Playlist
import com.watermelon.domain.model.PlaylistSource
import com.watermelon.domain.model.Song
import com.watermelon.domain.repository.AuthRepository
import com.watermelon.domain.repository.BlendRepository
import com.watermelon.domain.repository.PlaylistRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class BlendRow(
    val id: String,
    val user_a: String,
    val user_b: String,
    val playlist_a: String? = null,
    val playlist_b: String? = null,
    val refreshed_a: String? = null,
    val refreshed_b: String? = null,
    val deleted_at: String? = null
) {
    fun partnerOf(me: String) = if (user_a == me) user_b else user_a
    fun myPlaylist(me: String) = if (user_a == me) playlist_a else playlist_b
    fun myRefreshed(me: String) = if (user_a == me) refreshed_a else refreshed_b
    fun mySide(me: String) = if (user_a == me) "a" else "b"
}

@Serializable
private data class NewBlendRow(val user_a: String, val user_b: String)

@Serializable
private data class TasteSongRow(
    val song_id: String,
    val title: String,
    val artist: String,
    val cover_url: String? = null,
    val audio_url: String? = null,
    val weight: Int = 1
)

@Serializable
private data class TasteRow(val user_id: String, val songs: List<TasteSongRow>, val updated_at: String)

@Serializable
private data class BlendProfileRow(
    val id: String,
    val username: String? = null,
    val display_name: String? = null,
    val avatar_url: String? = null
) {
    val name get() = display_name?.takeIf { it.isNotBlank() } ?: username?.takeIf { it.isNotBlank() } ?: "Friend"
}

/**
 * Device-first Blends (see supabase_blend_v2.sql). Each phone publishes its owner's top songs
 * only once they're in a Blend, builds the mix itself with [BlendMixer], keeps its own copy of
 * the playlist and rebuilds it every [BlendInfo.REFRESH_DAYS] days. The server only holds the
 * Blend row (members, copies, refresh dates, deletion tombstone) and the shared tastes.
 */
@Singleton
class BlendRepositoryImpl @Inject constructor(
    @ApplicationContext context: Context,
    private val client: SupabaseClient,
    private val authRepository: AuthRepository,
    private val playlistRepository: PlaylistRepository,
    private val userActionDao: UserActionDao,
    private val playHistoryDao: PlayHistoryDao,
    private val accountGuard: com.watermelon.data.session.AccountDataGuard,
    private val cloud: com.watermelon.data.cloud.CloudClient,
    private val cloudFlags: com.watermelon.data.cloud.CloudFlags
) : BlendRepository {

    private suspend fun onCloud() = cloudFlags.socialOnCloud()
    private fun ser() = cloud.json


    private companion object {
        const val HISTORY_DAYS = 90L
        const val TASTE_REPUBLISH_HOURS = 24L
        const val KEY_TASTE_AT = "taste_published_at"
        fun keyWithPartner(blendId: String) = "with_partner_$blendId"
    }

    private val prefs = context.getSharedPreferences("blends", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    override suspend fun create(partnerId: String): Result<Playlist> = withContext(Dispatchers.IO + cloudFlags.pinned()) {
        mutex.withLock {
            runCatching {
                val me = authRepository.getCurrentUserId() ?: throw IllegalStateException("Sign in to create a Blend")
                if (partnerId == me) throw IllegalArgumentException("You can't Blend with yourself — share the link with a friend")
                val partner = profile(partnerId) ?: throw IllegalStateException("No Watermelon user found for that Blend link")
                // Checked before anything is saved, so a failure doesn't leave a half-made Blend.
                if (myTaste().isEmpty()) throw IllegalStateException("Not enough listening yet — play and like a few songs, then try again")
                val blend = try {
                    activeBlendWith(me, partnerId) ?: insertBlend(me, partnerId)
                } catch (e: Exception) {
                    // supabase_blend_v2.sql not run yet: keep the server-made Blend working.
                    if (e is IllegalStateException || onCloud()) throw e
                    Timber.w(e, "Blend v2 tables unavailable; using the server Blend")
                    return@runCatching playlistRepository.createBlend(partnerId).getOrThrow()
                }
                val mine = publishTaste(me)

                blend.myPlaylist(me)?.let { existing ->
                    playlistRepository.getPlaylistById(existing).getOrNull()?.let { return@runCatching it }
                }

                val theirs = taste(partnerId)
                val playlist = if (theirs.isEmpty() && !onCloud()) {
                    // The friend hasn't shared their taste yet (they haven't opened this version).
                    // The server can still read both people's listening for this first mix;
                    // their phone takes over on their next sync.
                    playlistRepository.createBlend(partnerId).getOrNull()
                        ?.also { prefs.edit().putBoolean(keyWithPartner(blend.id), true).apply() }
                        ?: buildCopy(blend, me, mine, theirs, partner)
                } else {
                    buildCopy(blend, me, mine, theirs, partner)
                }
                setMyCopy(blend, me, playlist.id)
                playlist
            }.onFailure { Timber.w(it, "Blend create failed") }
        }
    }

    override suspend fun sync(force: Boolean): Result<Unit> = withContext(Dispatchers.IO + cloudFlags.pinned()) {
        mutex.withLock {
            runCatching {
                val me = authRepository.getCurrentUserId() ?: return@runCatching
                accountGuard.ensureOwner(me) // taste must come from this account's listening only
                val blends = myBlends(me)
                Timber.i("Blend sync: ${blends.size} blends, " + blends.joinToString { b ->
                    "${b.id.take(8)} deleted=${b.deleted_at != null} myCopy=${b.myPlaylist(me) != null}"
                })
                if (blends.none { it.deleted_at == null }) {
                    // Not in any Blend: stop sharing this user's taste.
                    if (blends.isNotEmpty()) runCatching {
                        if (onCloud()) cloud.delete("/v1/taste")
                        else client.postgrest.from("blend_taste").delete { filter { eq("user_id", me) } }
                    }
                    blends.forEach { removeDeleted(it, me) }
                    return@runCatching
                }
                val mine = publishTaste(me, force = force)
                var owned = playlistRepository.getUserPlaylists().first().map { it.id }.toSet()
                // The server may have made this user's copy since the playlists were last loaded.
                if (blends.any { it.deleted_at == null && it.myPlaylist(me)?.let { id -> id !in owned } == true }) {
                    runCatching { playlistRepository.refresh() }
                    owned = playlistRepository.getUserPlaylists().first().map { it.id }.toSet()
                }

                for (blend in blends) {
                    if (blend.deleted_at != null) {
                        removeDeleted(blend, me)
                        continue
                    }
                    val partnerId = blend.partnerOf(me)
                    val theirs = taste(partnerId)
                    val copy = blend.myPlaylist(me)?.takeIf { it in owned }
                    if (copy == null) {
                        // The friend started this Blend: make this user's own copy.
                        if (mine.isEmpty() && theirs.isEmpty()) continue
                        val partner = profile(partnerId) ?: continue
                        // The friend's app hasn't shared their taste: the server can still read both.
                        val playlist = (if (theirs.isEmpty() && !onCloud()) playlistRepository.createBlend(partnerId).getOrNull() else null)
                            ?: runCatching { buildCopy(blend, me, mine, theirs, partner) }.getOrNull() ?: continue
                        setMyCopy(blend, me, playlist.id)
                        continue
                    }
                    val refreshed = blend.myRefreshed(me)?.let(::parseTime)
                    val stale = refreshed == null ||
                        System.currentTimeMillis() - refreshed > TimeUnit.DAYS.toMillis(BlendInfo.REFRESH_DAYS.toLong())
                    val friendJoined = theirs.isNotEmpty() && !prefs.getBoolean(keyWithPartner(blend.id), false)
                    if (force || stale || friendJoined) {
                        val songs = BlendMixer.mix(mine, theirs)
                        if (songs.isEmpty()) continue
                        playlistRepository.replaceSongs(copy, songs.map { it.toSong() }).getOrThrow()
                        prefs.edit().putBoolean(keyWithPartner(blend.id), theirs.isNotEmpty()).apply()
                        setMyCopy(blend, me, copy)
                        Timber.i("Blend ${blend.id} refreshed: ${songs.size} songs")
                    }
                }
            }.onFailure { Timber.w(it, "Blend sync failed") }
        }
    }

    override suspend fun infoForPlaylist(playlistId: String): BlendInfo? = withContext(Dispatchers.IO + cloudFlags.pinned()) {
        runCatching {
            val me = authRepository.getCurrentUserId() ?: return@runCatching null
            val myProfile = profile(me)
            val blend = myBlends(me).firstOrNull { it.deleted_at == null && it.myPlaylist(me) == playlistId }
            if (blend != null) {
                val partner = profile(blend.partnerOf(me))
                return@runCatching BlendInfo(
                    blendId = blend.id,
                    playlistId = playlistId,
                    myName = myProfile?.name ?: "You",
                    myAvatarUrl = myProfile?.avatar_url,
                    partnerId = blend.partnerOf(me),
                    partnerName = partner?.name ?: "Friend",
                    partnerAvatarUrl = partner?.avatar_url,
                    lastRefreshedAt = blend.myRefreshed(me)?.let(::parseTime),
                    includesPartner = prefs.getBoolean(keyWithPartner(blend.id), false)
                )
            }
            // A Blend made by an older version on the server: only the friend's name is known.
            val playlist = playlistRepository.getPlaylistById(playlistId).getOrNull() ?: return@runCatching null
            if (playlist.source != PlaylistSource.BLEND) return@runCatching null
            val partnerName = playlist.description?.removePrefix("Blend with ")?.trim().orEmpty().ifBlank { "Friend" }
            val partner = profileByName(partnerName)
            BlendInfo(
                blendId = "",
                playlistId = playlistId,
                myName = myProfile?.name ?: "You",
                myAvatarUrl = myProfile?.avatar_url,
                partnerId = partner?.id.orEmpty(),
                partnerName = partnerName,
                partnerAvatarUrl = partner?.avatar_url,
                lastRefreshedAt = null,
                includesPartner = true
            )
        }.onFailure { Timber.w(it, "Blend info failed") }.getOrNull()
    }

    override suspend fun delete(playlistId: String): Result<Unit> = withContext(Dispatchers.IO + cloudFlags.pinned()) {
        mutex.withLock {
            runCatching {
                val me = authRepository.getCurrentUserId()
                // If the list can't be loaded, stop here: deleting only this copy would leave the
                // Blend alive, and the next sync would bring it back.
                val blend = me?.let { id ->
                    runCatching { myBlends(id) }.getOrElse { e ->
                        // supabase_blend_v2.sql not run: there is no Blend row, only the playlist.
                        if ("blends" in e.message.orEmpty() && ("does not exist" in e.message.orEmpty() || "schema cache" in e.message.orEmpty())) emptyList()
                        else throw IllegalStateException("Couldn't delete the Blend. Check your connection and try again.", e)
                    }
                }
                    ?.firstOrNull { it.deleted_at == null && it.myPlaylist(me) == playlistId }
                if (blend != null && me != null && onCloud()) {
                    // Cloudflare tells the friend, sets the tombstone and removes this copy in one step.
                    cloud.post("/v1/blends/${blend.id}/delete", kotlinx.serialization.json.buildJsonObject {})
                    prefs.edit().remove(keyWithPartner(blend.id)).apply()
                } else if (blend != null && me != null) {
                    // Tell the friend (bell notice), before the tombstone hides the Blend.
                    runCatching {
                        client.postgrest.rpc("notify_playlist_exit", kotlinx.serialization.json.buildJsonObject {
                            put("p_playlist", kotlinx.serialization.json.JsonPrimitive(playlistId))
                        })
                    }.onFailure { Timber.w(it, "Blend notice failed") }
                    // Tombstone first, so the friend's phone removes its copy too.
                    client.postgrest.from("blends").update({
                        set("deleted_at", Instant.now().toString())
                        set("playlist_${blend.mySide(me)}", null as String?)
                    }) { filter { eq("id", blend.id) } }
                    prefs.edit().remove(keyWithPartner(blend.id)).apply()
                }
                playlistRepository.deletePlaylist(playlistId).getOrThrow()
            }.onFailure { Timber.w(it, "Blend delete failed") }
        }
    }

    // ── Helpers ──────────────────────────────────────────────────────────

    private suspend fun buildCopy(
        blend: BlendRow,
        me: String,
        mine: List<BlendTasteSong>,
        theirs: List<BlendTasteSong>,
        partner: BlendProfileRow
    ): Playlist {
        val songs = BlendMixer.mix(mine, theirs)
        if (songs.isEmpty()) throw IllegalStateException("Not enough listening yet — play and like a few songs, then try again")
        val myName = profile(me)?.name ?: "You"
        val playlist = playlistRepository.createPlaylist(
            name = "$myName + ${partner.name}",
            description = "Blend with ${partner.name}",
            coverUrl = songs.first().coverUrl,
            source = PlaylistSource.BLEND,
            sourceUrl = "blend:${blend.id}"
        ).getOrThrow()
        playlistRepository.addSongsToPlaylist(playlist.id, songs.map { it.toSong() }).onFailure {
            playlistRepository.deletePlaylist(playlist.id)
            throw it
        }
        prefs.edit().putBoolean(keyWithPartner(blend.id), theirs.isNotEmpty()).apply()
        return playlistRepository.getPlaylistById(playlist.id).getOrDefault(playlist)
    }

    override suspend fun inviteLink(): String? = authRepository.getCurrentUserId()?.let {
        com.watermelon.data.BuildConfig.WATERMELON_API_URL.trimEnd('/') + "/blend/$it"
    }

    private suspend fun removeDeleted(blend: BlendRow, me: String) {
        if (blend.deleted_at == null) return
        val copy = blend.myPlaylist(me) ?: return
        playlistRepository.deletePlaylist(copy)
        runCatching {
            if (onCloud()) cloud.patch("/v1/blends/${blend.id}/my-copy", kotlinx.serialization.json.buildJsonObject {
                put("playlist_id", kotlinx.serialization.json.JsonNull)
            })
            else client.postgrest.from("blends").update({
                set("playlist_${blend.mySide(me)}", null as String?)
            }) { filter { eq("id", blend.id) } }
        }
        prefs.edit().remove(keyWithPartner(blend.id)).apply()
        Timber.i("Blend ${blend.id} was deleted by the friend; removed this copy")
    }

    private suspend fun setMyCopy(blend: BlendRow, me: String, playlistId: String) {
        val side = blend.mySide(me)
        if (onCloud()) {
            cloud.patch("/v1/blends/${blend.id}/my-copy", kotlinx.serialization.json.buildJsonObject {
                put("playlist_id", kotlinx.serialization.json.JsonPrimitive(playlistId))
            })
            return
        }
        client.postgrest.from("blends").update({
            set("playlist_$side", playlistId)
            set("refreshed_$side", Instant.now().toString())
        }) { filter { eq("id", blend.id) } }
    }

    private suspend fun myBlends(me: String): List<BlendRow> {
        if (onCloud()) return ser().decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(BlendRow.serializer()), cloud.get("/v1/blends"))
        val asA = client.postgrest.from("blends").select { filter { eq("user_a", me) } }.decodeList<BlendRow>()
        val asB = client.postgrest.from("blends").select { filter { eq("user_b", me) } }.decodeList<BlendRow>()
        return (asA + asB).distinctBy { it.id }
    }

    private suspend fun activeBlendWith(me: String, partnerId: String): BlendRow? =
        myBlends(me).firstOrNull { it.deleted_at == null && it.partnerOf(me) == partnerId }

    private suspend fun insertBlend(me: String, partnerId: String): BlendRow {
        if (onCloud()) return ser().decodeFromJsonElement(BlendRow.serializer(), cloud.post("/v1/blends", kotlinx.serialization.json.buildJsonObject {
            put("partner_id", kotlinx.serialization.json.JsonPrimitive(partnerId))
        }))
        client.postgrest.from("blends").insert(NewBlendRow(user_a = me, user_b = partnerId))
        return activeBlendWith(me, partnerId) ?: throw IllegalStateException("Couldn't save the Blend. Please try again.")
    }

    /** This user's taste, from the phone's likes and plays. */
    private suspend fun myTaste(): List<BlendTasteSong> {
        val favorites = userActionDao.getFavorites().first().map {
            BlendTasteSong(it.songId, it.songTitle, it.songArtist, it.songCoverUrl, it.audioUrl, 0)
        }
        val now = System.currentTimeMillis()
        val plays = playHistoryDao.getBetween(now - TimeUnit.DAYS.toMillis(HISTORY_DAYS), now).map {
            BlendTasteSong(it.songId, it.songTitle, it.songArtist, it.songCoverUrl, it.audioUrl, 0)
        }
        return BlendMixer.taste(favorites, plays)
    }

    /** Shares this user's taste (at most once a day unless forced) and returns it. */
    private suspend fun publishTaste(me: String, force: Boolean = true): List<BlendTasteSong> {
        val taste = myTaste()
        val now = System.currentTimeMillis()
        val lastPublished = prefs.getLong(KEY_TASTE_AT, 0L)
        if (taste.isNotEmpty() && (force || now - lastPublished > TimeUnit.HOURS.toMillis(TASTE_REPUBLISH_HOURS))) {
            val songs = taste.map { TasteSongRow(it.songId, it.title, it.artist, it.coverUrl, it.audioUrl, it.weight) }
            if (onCloud()) cloud.put("/v1/taste", kotlinx.serialization.json.buildJsonObject {
                put("songs", ser().encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(TasteSongRow.serializer()), songs))
            })
            else client.postgrest.from("blend_taste").upsert(
                TasteRow(
                    user_id = me,
                    songs = taste.map { TasteSongRow(it.songId, it.title, it.artist, it.coverUrl, it.audioUrl, it.weight) },
                    updated_at = Instant.now().toString()
                )
            )
            prefs.edit().putLong(KEY_TASTE_AT, now).apply()
        }
        return taste
    }

    private suspend fun taste(userId: String): List<BlendTasteSong> =
        runCatching {
            if (onCloud()) return@runCatching ser().decodeFromJsonElement(
                kotlinx.serialization.builtins.ListSerializer(TasteSongRow.serializer()),
                cloud.get("/v1/taste/$userId").jsonObject["songs"] ?: kotlinx.serialization.json.JsonArray(emptyList())
            ).map { BlendTasteSong(it.song_id, it.title, it.artist, it.cover_url, it.audio_url, it.weight) }
            client.postgrest.from("blend_taste").select { filter { eq("user_id", userId) } }
                .decodeSingleOrNull<TasteRow>()?.songs.orEmpty()
                .map { BlendTasteSong(it.song_id, it.title, it.artist, it.cover_url, it.audio_url, it.weight) }
        }.getOrDefault(emptyList())

    /** A friend's public name and photo (profiles are private; see supabase_people_lookup.sql). */
    private suspend fun profile(userId: String): BlendProfileRow? =
        (if (onCloud()) runCatching {
            ser().decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(BlendProfileRow.serializer()), cloud.post("/v1/people",
                kotlinx.serialization.json.buildJsonObject { put("ids", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(userId)))) }
            )).firstOrNull()
        }.getOrNull() else null) ?: runCatching {
            client.postgrest.rpc("public_profiles", kotlinx.serialization.json.buildJsonObject {
                put("p_ids", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(userId))))
            }).decodeList<BlendProfileRow>().firstOrNull()
        }.getOrNull() ?: runCatching {
            client.postgrest.from("profiles").select { filter { eq("id", userId) } }.decodeSingleOrNull<BlendProfileRow>()
        }.getOrNull()

    override suspend fun userIdForUsername(username: String): String? = withContext(Dispatchers.IO) {
        val name = com.watermelon.domain.importer.Usernames.clean(username)
        runCatching {
            if (onCloud()) return@runCatching try {
                cloud.get("/v1/people/by-username/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20"))
                    .jsonObject["id"]?.jsonPrimitive?.contentOrNull
            } catch (e: com.watermelon.data.cloud.CloudHttpException) {
                if (e.code == 404) null else throw e
            }
            client.postgrest.rpc("find_user_by_username", kotlinx.serialization.json.buildJsonObject {
                put("p_username", kotlinx.serialization.json.JsonPrimitive(name))
            }).decodeList<BlendProfileRow>().firstOrNull()?.id
        }.onFailure { Timber.w(it, "Username lookup failed") }.getOrNull()
    }

    private suspend fun profileByName(name: String): BlendProfileRow? =
        runCatching {
            val byDisplay = client.postgrest.from("profiles").select { filter { eq("display_name", name) }; limit(2) }
                .decodeList<BlendProfileRow>()
            val matches = byDisplay.ifEmpty {
                client.postgrest.from("profiles").select { filter { eq("username", name) }; limit(2) }.decodeList()
            }
            matches.singleOrNull() // only when the name points at exactly one person
        }.getOrNull()

    private fun parseTime(value: String): Long? =
        runCatching { OffsetDateTime.parse(value).toInstant().toEpochMilli() }.getOrNull()

    private fun BlendTasteSong.toSong() = Song(
        id = songId,
        title = title,
        artistId = artist,
        artistName = artist,
        albumId = null,
        albumName = null,
        durationMs = 0L,
        coverUrl = coverUrl,
        audioUrl = audioUrl,
        genre = "",
        releaseDate = ""
    )
}
