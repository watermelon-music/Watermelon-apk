package com.watermelon.data.remote.importer

import com.watermelon.domain.importer.ArtworkUrls
import org.junit.Assert.assertEquals
import org.junit.Test

class ArtworkUrlsTest {
    @Test
    fun `channel photo gets the requested size`() {
        assertEquals("https://yt3.ggpht.com/abc=s2160-c-k-c0x00ffffff-no-rj",
            ArtworkUrls.hiRes("https://yt3.ggpht.com/abc=s176-c-k-c0x00ffffff-no-rj", 2160))
    }

    @Test
    fun `music cover width and height are both raised`() {
        assertEquals("https://lh3.googleusercontent.com/x=w1080-h1080-l90-rj",
            ArtworkUrls.hiRes("https://lh3.googleusercontent.com/x=w120-h120-l90-rj", 1080))
    }

    @Test
    fun `video thumbnail uses the largest size that always exists`() {
        assertEquals("https://i.ytimg.com/vi/ID123/sddefault.jpg", ArtworkUrls.hiRes("https://i.ytimg.com/vi/ID123/hqdefault.jpg", 2160))
        assertEquals("https://example.com/a.png", ArtworkUrls.hiRes("https://example.com/a.png", 2160))
    }
}
