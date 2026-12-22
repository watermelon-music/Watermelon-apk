package com.watermelon.domain.importer

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Recognises playlist/album/track links from YouTube, YouTube Music and Spotify that
 * the app can import on-device.
 */
object PlaylistLinks {

    /**
     * Prefix for a song's audioUrl when only its title/artist are known (e.g. imported from
     * Spotify). The player resolves it to a YouTube video with an on-device search at play time.
     */
    const val YT_SEARCH_PREFIX = "ytsearch:"

    /** A link shared into the app from another app, waiting for the Library import dialog. */
    val pendingImport = MutableStateFlow<String?>(null)

    /** A friend's id from a Blend invite link (watermelon://blend/<id>), waiting for the Blend sheet. */
    val pendingBlend = MutableStateFlow<String?>(null)

    private val uuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")

    /** The friend's user id inside a Blend invite link or a pasted code, else null. */
    fun blendPartnerId(text: String): String? = uuid.find(text)?.value?.lowercase()

    /** A friend's playlist QR/link (…/playlist/<id>?c=<code>), waiting for the Library. */
    val pendingShared = MutableStateFlow<String?>(null)

    private val sharedPlaylist = Regex("(?:watermelon://playlist/|/playlist/)([0-9a-fA-F-]{36})(?:[?&]c=([A-Za-z0-9]{4,16}))?")

    // Invites put the code in ?c= (so older app versions can read it) and mark it with collab=1.
    // The first invites used ?collab=<code>; both are understood.
    private val collabInvite = Regex("/playlist/([0-9a-fA-F-]{36})\\?(?:[^#\\s]*&)?c=([A-Za-z0-9]{6,16})&collab=1")
    private val collabInviteOld = Regex("/playlist/([0-9a-fA-F-]{36})\\?(?:[^#\\s]*&)?collab=([A-Za-z0-9]{6,32})")

    /** (playlistId, inviteCode) from a collaborative-playlist invite link, else null. */
    fun collabInvite(text: String): Pair<String, String>? =
        (collabInvite.find(text) ?: collabInviteOld.find(text))?.let { m -> m.groupValues[1].lowercase() to m.groupValues[2] }

    /** (playlistId, shareCode?) from a Watermelon playlist QR or link, else null. */
    fun sharedPlaylist(text: String): Pair<String, String?>? =
        sharedPlaylist.find(text)?.let { m ->
            m.groupValues[1].lowercase() to m.groupValues[2].takeIf { it.isNotBlank() }
        }

    /** Which import source a pasted link belongs to (live detection in the import sheet). */
    fun detectSource(text: String): com.watermelon.domain.model.PlaylistSource? {
        val link = findSupportedLink(text) ?: return null
        return when {
            spotifyTarget(link) != null || isSpotifyShortLink(link) -> com.watermelon.domain.model.PlaylistSource.SPOTIFY
            jioSaavnTarget(link) != null -> com.watermelon.domain.model.PlaylistSource.JIOSAAVN
            link.contains("music.youtube.com") -> com.watermelon.domain.model.PlaylistSource.YTMUSIC
            else -> com.watermelon.domain.model.PlaylistSource.YOUTUBE
        }
    }

    private val spotifyWeb = Regex("""https?://open\.spotify\.com/(?:intl-[a-z-]+/)?(?:embed/)?(playlist|album|track)/([A-Za-z0-9]+)""")
    private val spotifyUri = Regex("""spotify:(playlist|album|track):([A-Za-z0-9]+)""")
    private val spotifyShort = Regex("""https?://spotify\.link/[A-Za-z0-9]+""")
    private val youTubeList = Regex("""https?://(?:www\.|m\.|music\.)?(?:youtube\.com|youtu\.be)/\S*?[?&]list=([A-Za-z0-9_-]+)""")

    /** Spotify (type, id) for a full Spotify link or URI, else null. Short spotify.link URLs need resolving first. */
    fun spotifyTarget(link: String): Pair<String, String>? =
        (spotifyWeb.find(link) ?: spotifyUri.find(link))?.let { it.groupValues[1] to it.groupValues[2] }

    fun isSpotifyShortLink(link: String): Boolean = spotifyShort.containsMatchIn(link)

    private val jioSaavn = Regex("""https?://(?:www\.)?jiosaavn\.com/(?:s/)?(featured|playlist|album|song)/[^\s?#]+""")

    /**
     * JioSaavn (type, token) for a playlist / featured / album / song link, else null. The token
     * is the link's last path part; "featured" pages are playlists.
     */
    fun jioSaavnTarget(link: String): Pair<String, String>? {
        val m = jioSaavn.find(link) ?: return null
        val type = if (m.groupValues[1] == "album" || m.groupValues[1] == "song") m.groupValues[1] else "playlist"
        val token = m.value.trimEnd('/').substringAfterLast('/')
        return if (token.isBlank()) null else type to token
    }

    /** YouTube playlist id (the `list=` value), else null. */
    fun youTubePlaylistId(link: String): String? = youTubeList.find(link)?.groupValues?.get(1)

    /** First importable link inside arbitrary shared text ("Check this out https://…"), else null. */
    fun findSupportedLink(text: String): String? =
        listOf(spotifyWeb, spotifyShort, youTubeList, spotifyUri, jioSaavn)
            .mapNotNull { it.find(text) }
            .minByOrNull { it.range.first }
            ?.value
}
