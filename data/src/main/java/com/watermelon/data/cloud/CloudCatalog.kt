package com.watermelon.data.cloud

import com.watermelon.data.remote.supabase.model.ArtistRow
import com.watermelon.data.remote.supabase.model.ArtistSongRow
import com.watermelon.data.remote.supabase.model.BroadcastRow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/** Things that are the same for everyone: announcements, the owner's switches, the artist list. */
@Singleton
class CloudCatalog @Inject constructor(private val cloud: CloudClient) {
    private val mutex = Mutex()
    private var saved: Pair<Long, Artists>? = null

    suspend fun config(): Config = cloud.json.decodeFromJsonElement(Config.serializer(), cloud.getPublic("/v1/public/config"))

    /** Several screens ask for the artists at once: one download serves them all for 10 minutes. */
    suspend fun artists(): Artists = mutex.withLock {
        saved?.takeIf { System.currentTimeMillis() - it.first < TEN_MINUTES }?.second
            ?: cloud.json.decodeFromJsonElement(Artists.serializer(), cloud.getPublic("/v1/public/artists"))
                .also { saved = System.currentTimeMillis() to it }
    }

    @Serializable
    data class Artists(val artists: List<ArtistRow> = emptyList(), val songs: List<ArtistSongRow> = emptyList())

    @Serializable
    data class Config(val broadcasts: List<BroadcastRow> = emptyList(), val remote_config: Switches? = null)

    @Serializable
    data class Switches(
        val maintenance_mode: Boolean = false,
        val disable_youtube: Boolean = false,
        val disable_audius: Boolean = false,
        val disable_jamendo: Boolean = false,
        val free_max_playlists: Int = 3
    )

    private companion object {
        const val TEN_MINUTES = 10 * 60 * 1000L
    }
}
