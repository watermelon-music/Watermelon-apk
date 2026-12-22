package com.watermelon.data.remote.importer

import com.watermelon.domain.importer.PlaylistLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CollabLinksTest {
    private val id = "3f2b6c1e-9a4d-4b7e-8c21-0d5e6f7a8b9c"

    @Test
    fun `invite link gives playlist and code`() {
        val text = "Add songs with me on Watermelon 🍉\nhttps://watermelon-api-oxx2.onrender.com/playlist/$id?collab=AbC23xYz9kLm"
        assertEquals(id to "AbC23xYz9kLm", PlaylistLinks.collabInvite(text))
    }

    @Test
    fun `invite link with the code in c is read by old and new apps`() {
        val link = "https://watermelon-api-oxx2.onrender.com/playlist/$id?c=AbC23xYz9kLm&collab=1"
        assertEquals(id to "AbC23xYz9kLm", PlaylistLinks.collabInvite(link))
        // Released apps only know ?c=: they still get the code and send it to the server.
        assertEquals(id to "AbC23xYz9kLm", PlaylistLinks.sharedPlaylist(link))
    }

    @Test
    fun `ordinary share links are not invites`() {
        assertNull(PlaylistLinks.collabInvite("https://watermelon-api-oxx2.onrender.com/playlist/$id?c=ab12cd"))
        assertNull(PlaylistLinks.collabInvite("https://watermelon-api-oxx2.onrender.com/playlist/$id"))
    }
}
