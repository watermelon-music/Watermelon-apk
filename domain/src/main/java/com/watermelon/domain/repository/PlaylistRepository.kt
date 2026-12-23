package com.watermelon.domain.repository

import com.watermelon.domain.model.CommunityPlaylist
import com.watermelon.domain.model.Playlist
import com.watermelon.domain.model.Song
import kotlinx.coroutines.flow.Flow

interface PlaylistRepository {
    fun getUserPlaylists(): Flow<List<Playlist>>
    /** False until the list was loaded once (or couldn't be): an empty list isn't an answer yet. */
    val playlistsReady: kotlinx.coroutines.flow.StateFlow<Boolean>
    suspend fun refresh(): Result<Unit>
    suspend fun createPlaylist(
        name: String,
        description: String?,
        coverUrl: String?,
        source: com.watermelon.domain.model.PlaylistSource = com.watermelon.domain.model.PlaylistSource.CREATED,
        sourceUrl: String? = null
    ): Result<Playlist>
    /** Mixes the signed-in user's taste with [partnerId]'s into a new playlist (server side). */
    suspend fun createBlend(partnerId: String): Result<Playlist>
    /** Copies a friend's playlist from its QR code / link into this user's library (server side). */
    suspend fun copySharedPlaylist(playlistId: String, shareCode: String?): Result<Playlist>
    suspend fun addSongToPlaylist(playlistId: String, song: Song): Result<Unit>
    /** Adds many songs in one request (skipping ones already present); returns how many were added. */
    suspend fun addSongsToPlaylist(playlistId: String, songs: List<Song>): Result<Int>
    /**
     * Imports a YouTube / YouTube Music / Spotify playlist, album or track link as a new playlist.
     * Items that aren't songs are left out; the second value is how many.
     */
    suspend fun importFromLink(link: String): Result<Pair<Playlist, Int>>
    /** Removes songs that aren't music (see MusicFilter) from a playlist; returns how many. */
    suspend fun removeNonMusic(playlistId: String): Result<Int>
    /** New playlist (kept on this phone only) from picked audio files; returns it and a summary. */
    suspend fun importFromPhoneFiles(uris: List<String>): Result<Pair<Playlist, String>>
    /** New playlist (kept on this phone only) from an .m3u/.m3u8/.pls file; returns it and a summary. */
    suspend fun importPhonePlaylistFile(uri: String): Result<Pair<Playlist, String>>
    /** Whether the app may look up songs among the phone's music (to match playlist-file entries). */
    fun hasPhoneMusicPermission(): Boolean
    /** Owner: adds a friend by their profile username (turns the playlist collaborative). */
    suspend fun addCollaboratorByUsername(playlistId: String, username: String): Result<Unit>
    /** Forgets this account's playlists on the phone (logout / account switch). */
    suspend fun clearLocalData()
    /** The link to share [playlistId] using its share [code]. */
    fun shareLink(playlistId: String, code: String): String

    /** Turns collaboration on (creating an invite code) or off (removing all collaborators). */
    suspend fun setCollaborative(playlistId: String, enabled: Boolean): Result<Playlist>
    /** The link friends open to join [playlist] as collaborators, or null if it isn't collaborative. */
    fun collabInviteLink(playlist: Playlist): String?
    /** Joins the collaborative playlist in an invite [link]; returns it. */
    suspend fun joinCollaborative(link: String): Result<Playlist>
    /** Owner and collaborators of [playlistId]. */
    suspend fun getMembers(playlistId: String): Result<List<com.watermelon.domain.model.PlaylistMember>>
    suspend fun removeSongFromPlaylist(playlistId: String, songId: String): Result<Unit>
    /** Replaces every song in [playlistId] with [songs], in order (used to refresh Blends). */
    suspend fun replaceSongs(playlistId: String, songs: List<Song>): Result<Int>
    suspend fun deletePlaylist(playlistId: String): Result<Unit>
    suspend fun sharePlaylist(playlistId: String): Result<String>
    suspend fun editPlaylist(playlistId: String, name: String, description: String?): Result<Unit>
    suspend fun getPlaylistById(playlistId: String): Result<Playlist>
    suspend fun getCommunityPlaylists(): Result<List<CommunityPlaylist>>
    suspend fun likeCommunityPlaylist(playlistId: String): Result<Boolean>
    suspend fun saveCommunityPlaylist(playlist: CommunityPlaylist): Result<Playlist>
    suspend fun searchPlaylists(query: String): Result<List<CommunityPlaylist>>
    suspend fun fetchPlaylistSongs(playlistUrl: String): Result<List<Song>>
}
