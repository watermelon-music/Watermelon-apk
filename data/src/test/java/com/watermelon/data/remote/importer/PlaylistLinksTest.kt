package com.watermelon.data.remote.importer

import com.watermelon.domain.importer.PlaylistLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistLinksTest {

    @Test
    fun `spotify playlist album and track links`() {
        assertEquals("playlist" to "37i9dQZF1DXcBWIGoYBM5M",
            PlaylistLinks.spotifyTarget("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc123"))
        assertEquals("album" to "4aawyAB9vmqN3uQ7FjRGTy",
            PlaylistLinks.spotifyTarget("https://open.spotify.com/intl-en/album/4aawyAB9vmqN3uQ7FjRGTy"))
        assertEquals("track" to "190jyVPHYjAqEaOGmMzdyk",
            PlaylistLinks.spotifyTarget("spotify:track:190jyVPHYjAqEaOGmMzdyk"))
        assertTrue(PlaylistLinks.isSpotifyShortLink("https://spotify.link/AbC123xyz"))
    }

    @Test
    fun `youtube and youtube music playlist links`() {
        assertEquals("PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG",
            PlaylistLinks.youTubePlaylistId("https://www.youtube.com/playlist?list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG"))
        assertEquals("OLAK5uy_abc-123",
            PlaylistLinks.youTubePlaylistId("https://music.youtube.com/playlist?list=OLAK5uy_abc-123&si=x"))
        assertEquals("PLabc",
            PlaylistLinks.youTubePlaylistId("https://youtube.com/watch?v=dQw4w9WgXcQ&list=PLabc&index=2"))
        assertNull(PlaylistLinks.youTubePlaylistId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun `finds the link inside shared text`() {
        val shared = "Listen to Top Hits on Spotify: https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=1"
        assertEquals("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M", PlaylistLinks.findSupportedLink(shared))
        assertNull(PlaylistLinks.findSupportedLink("check out https://example.com/playlist?list=PLabc"))
        assertNull(PlaylistLinks.findSupportedLink("just a video https://youtu.be/dQw4w9WgXcQ"))
    }
}
