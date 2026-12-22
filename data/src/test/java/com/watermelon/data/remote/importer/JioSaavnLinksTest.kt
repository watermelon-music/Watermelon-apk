package com.watermelon.data.remote.importer

import com.watermelon.domain.importer.PlaylistLinks
import com.watermelon.domain.model.PlaylistSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JioSaavnLinksTest {
    @Test
    fun `reads playlist, featured, album and song links`() {
        assertEquals("playlist" to "yZdsHaw6yb3wxP8tCU-flw__",
            PlaylistLinks.jioSaavnTarget("https://www.jiosaavn.com/featured/bollywood-love-songs/yZdsHaw6yb3wxP8tCU-flw__"))
        assertEquals("playlist" to "abc123__",
            PlaylistLinks.jioSaavnTarget("Listen https://www.jiosaavn.com/s/playlist/0f1e2d/my-mix/abc123__ on JioSaavn"))
        assertEquals("album" to "RvGqKSIL2ZY_", PlaylistLinks.jioSaavnTarget("https://www.jiosaavn.com/album/jawan/RvGqKSIL2ZY_"))
        assertEquals("song" to "CSwFdwMHWko", PlaylistLinks.jioSaavnTarget("https://www.jiosaavn.com/song/chaleya-from-jawan/CSwFdwMHWko?referrer=x"))
    }

    @Test
    fun `detects the source and ignores other sites`() {
        assertEquals(PlaylistSource.JIOSAAVN, PlaylistLinks.detectSource("https://www.jiosaavn.com/album/jawan/RvGqKSIL2ZY_"))
        assertNull(PlaylistLinks.jioSaavnTarget("https://example.com/album/jawan/RvGqKSIL2ZY_"))
        assertEquals(PlaylistSource.JIOSAAVN, PlaylistSource.resolve("created", "Imported from JioSaavn · Anirudh"))
    }
}
