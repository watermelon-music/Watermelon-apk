package com.watermelon.data.cloud

import android.content.Context
import android.os.Build
import com.watermelon.data.local.dao.DownloadDao
import com.watermelon.data.local.dao.RadioStationDao
import com.watermelon.data.local.dao.UserActionDao
import com.watermelon.data.local.entity.RadioStationEntity
import com.watermelon.data.local.entity.UserActionEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps the user's own library in step with Cloudflare: liked songs, radio favourites, the
 * downloads list and this phone. The phone sends everything it has plus what was removed; the
 * reply (the merged library) fills in what another phone added.
 */
@Singleton
class LibrarySync @Inject constructor(
    @ApplicationContext context: Context,
    private val cloud: CloudClient,
    private val userActionDao: UserActionDao,
    private val radioDao: RadioStationDao,
    private val downloadDao: DownloadDao,
    private val authRepository: com.watermelon.domain.repository.AuthRepository,
    private val cloudFlags: CloudFlags
) {
    private val prefs = context.getSharedPreferences("library_sync", Context.MODE_PRIVATE)
    private val appVersion = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var pending: Job? = null

    private val deviceId: String
        get() = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }

    fun favoriteRemoved(songId: String) = remember("removed_fav", songId)
    fun radioRemoved(stationUuid: String) = remember("removed_radio", stationUuid)

    /** Liked (again): an unlike that hasn't been sent yet must not delete it in the cloud. */
    fun favoriteAdded(songId: String) = forget("removed_fav", songId)
    fun radioAdded(stationUuid: String) = forget("removed_radio", stationUuid)

    @Synchronized
    private fun remember(key: String, id: String) {
        prefs.edit().putStringSet(key, prefs.getStringSet(key, emptySet()).orEmpty() + id).apply()
        soon()
    }

    @Synchronized
    private fun forget(key: String, id: String) {
        prefs.edit().putStringSet(key, prefs.getStringSet(key, emptySet()).orEmpty() - id).apply()
        soon()
    }

    /** Sync a few seconds after a change (several quick likes become one request). */
    fun soon() {
        pending?.cancel()
        pending = scope.launch { delay(5_000); sync() }
    }

    suspend fun sync(): Result<Unit> = mutex.withLock {
        runCatching {
            val removedFav = prefs.getStringSet("removed_fav", emptySet()).orEmpty()
            val removedRadio = prefs.getStringSet("removed_radio", emptySet()).orEmpty()
            val favs = userActionDao.getFavorites().first()
            val radios = radioDao.getFavoriteStations().first()
            val downloads = downloadDao.getAll().first()
            val profileThere = cloudFlags.profileOnCloud()
            val body = buildJsonObject {
                put("favorites", buildJsonArray {
                    favs.forEach { f ->
                        add(buildJsonObject {
                            put("song_id", f.songId); put("title", f.songTitle); put("artist", f.songArtist)
                            f.songCoverUrl?.let { put("cover_url", it) }; f.audioUrl?.let { put("audio_url", it) }
                            put("created_at", Instant.ofEpochMilli(f.timestamp).toString())
                        })
                    }
                })
                put("removed_favorites", JsonArray(removedFav.map(::JsonPrimitive)))
                put("radio_favorites", buildJsonArray {
                    radios.forEach { r ->
                        add(buildJsonObject {
                            put("station_uuid", r.stationUuid); r.name?.let { put("name", it) }; r.url?.let { put("url", it) }
                            r.favicon?.let { put("favicon", it) }; r.country?.let { put("country", it) }; r.tags?.let { put("tags", it) }
                        })
                    }
                })
                put("removed_radio", JsonArray(removedRadio.map(::JsonPrimitive)))
                put("downloads", buildJsonArray {
                    downloads.forEach { d ->
                        add(buildJsonObject {
                            put("song_id", d.songId); put("title", d.title); put("artist", d.artist)
                            d.coverUrl?.let { put("cover_url", it) }; put("size_bytes", d.fileSize)
                            put("created_at", Instant.ofEpochMilli(d.downloadedAt).toString())
                        })
                    }
                })
                // Name, username and photo, so friends can find this user on Cloudflare. Fields the
                // app doesn't know (profile couldn't be loaded) are null and left out, never guessed.
                // Once the profile itself lives there, there is nothing to copy.
                if (!profileThere) runCatching { authRepository.getCurrentUser().first() }.getOrNull()?.let { u ->
                    put("profile", buildJsonObject {
                        u.username?.let { put("username", it) }; u.displayName?.let { put("display_name", it) }
                        u.avatarUrl?.let { put("avatar_url", it) }
                    })
                }
                put("device", buildJsonObject { put("device_id", deviceId); put("model", "${Build.MANUFACTURER} ${Build.MODEL}"); put("app_version", appVersion) })
            }
            val reply = cloud.json.decodeFromJsonElement(Reply.serializer(), cloud.post("/v1/library/sync", body))
            // Removals reached the cloud: forget them (only the ones we sent).
            prefs.edit()
                .putStringSet("removed_fav", prefs.getStringSet("removed_fav", emptySet()).orEmpty() - removedFav)
                .putStringSet("removed_radio", prefs.getStringSet("removed_radio", emptySet()).orEmpty() - removedRadio)
                .apply()
            // Add what another phone liked (never remove local ones here).
            val haveFav = userActionDao.getFavorites().first().map { it.songId }.toSet()
            reply.favorites.filter { it.song_id !in haveFav && it.song_id !in prefs.getStringSet("removed_fav", emptySet()).orEmpty() }.forEach { f ->
                userActionDao.insert(UserActionEntity(
                    songId = f.song_id, songTitle = f.title, songArtist = f.artist.orEmpty(), songCoverUrl = f.cover_url,
                    audioUrl = f.audio_url, actionType = "favorite", syncedToServer = true
                ))
            }
            val haveRadio = radioDao.getFavoriteStations().first().map { it.stationUuid }.toSet()
            reply.radio_favorites.filter { it.station_uuid !in haveRadio && it.station_uuid !in prefs.getStringSet("removed_radio", emptySet()).orEmpty() }.forEach { r ->
                radioDao.insertStation(RadioStationEntity(
                    stationUuid = r.station_uuid, name = r.name, url = r.url, favicon = r.favicon, country = r.country,
                    countrycode = null, language = null, tags = r.tags, actionType = "favorite"
                ))
            }
            Timber.i("Cloud library: ${favs.size} likes, ${radios.size} radio, ${downloads.size} downloads sent")
        }.onFailure { if (it !is CloudSignedOutException) Timber.w(it, "Cloud library sync failed") }
    }

    @Serializable
    private data class Reply(val favorites: List<Fav> = emptyList(), val radio_favorites: List<Radio> = emptyList())
    @Serializable
    private data class Fav(val song_id: String, val title: String = "", val artist: String? = null, val cover_url: String? = null, val audio_url: String? = null)
    @Serializable
    private data class Radio(val station_uuid: String, val name: String? = null, val url: String? = null, val favicon: String? = null, val country: String? = null, val tags: String? = null)
}
