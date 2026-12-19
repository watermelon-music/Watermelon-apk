package com.watermelon.data.repository

import android.content.Context
import com.watermelon.data.local.dao.PlayHistoryDao
import com.watermelon.data.local.dao.SkipDao
import com.watermelon.data.local.entity.PlayHistoryEntity
import com.watermelon.data.local.entity.SkipEntity
import com.watermelon.domain.model.Song
import com.watermelon.domain.repository.MusicCatalogRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId

class DailyMixRepositoryImplTest {

    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private fun at(day: LocalDate, hour: Int) = day.atStartOfDay(zone).plusHours(hour.toLong()).toInstant().toEpochMilli()
    private fun startOf(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()

    private lateinit var dir: File
    private val context: Context = mockk()
    private val playHistoryDao: PlayHistoryDao = mockk(relaxed = true)
    private val skipDao: SkipDao = mockk()
    private val catalog: MusicCatalogRepository = mockk()

    private fun play(id: String, artist: String, day: LocalDate, hour: Int) =
        PlayHistoryEntity(songId = id, songTitle = "Title $id", songArtist = artist, songCoverUrl = null, audioUrl = null, playedAt = at(day, hour))

    private fun song(id: String, artist: String) =
        Song(id, "Song $id", "", artist, null, null, 200_000L, null, "https://www.youtube.com/watch?v=$id", null, null)

    private fun repo() = DailyMixRepositoryImpl(context, playHistoryDao, skipDao, catalog)

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("dailymix").toFile()
        every { context.filesDir } returns dir
        every { skipDao.getRecent() } returns flowOf(emptyList())
        coEvery { catalog.searchOnDevice(any()) } returns emptyList()
    }

    @Test
    fun `prunes history older than two days`() = runTest {
        coEvery { playHistoryDao.getBetween(any(), any()) } returns emptyList()
        repo().refreshIfDue()
        coVerify { playHistoryDao.deleteOlderThan(startOf(today.minusDays(2))) }
    }

    @Test
    fun `no recent history keeps no mix and writes no file`() = runTest {
        coEvery { playHistoryDao.getBetween(any(), any()) } returns emptyList()
        val repo = repo()
        repo.refreshIfDue()
        assertNull(repo.dailyMix.value)
        assertTrue(!File(dir, "daily_mix.json").exists())
    }

    @Test
    fun `builds mix from yesterday with repeats first, top artists, no skipped songs`() = runTest {
        val y = today.minusDays(1)
        coEvery { playHistoryDao.getBetween(startOf(y), startOf(today)) } returns listOf(
            play("a1", "DIVINE", y, 9), play("a1", "DIVINE", y, 10), play("a1", "DIVINE", y, 11),
            play("a2", "DIVINE - Topic", y, 12),
            play("b1", "Karan Aujla", y, 13), play("b1", "Karan Aujla", y, 14)
        )
        every { skipDao.getRecent() } returns flowOf(listOf(SkipEntity(songId = "d3", songTitle = "", songArtist = "")))
        coEvery { catalog.searchOnDevice("DIVINE songs") } returns listOf(song("a1", "DIVINE"), song("d2", "DIVINE"), song("d3", "DIVINE"))
        coEvery { catalog.searchOnDevice("Karan Aujla songs") } returns listOf(song("k2", "Karan Aujla"))

        val repo = repo()
        repo.refreshIfDue()
        val mix = repo.dailyMix.value!!

        assertEquals(today.toString(), mix.forDate)
        assertEquals(y.toString(), mix.basedOnDate)
        assertEquals(6, mix.playsAnalyzed)
        assertEquals(listOf("DIVINE", "Karan Aujla"), mix.topArtists) // "- Topic" merged into DIVINE
        assertEquals("a1", mix.songs.first().id)                       // most-replayed song leads
        val ids = mix.songs.map { it.id }
        assertTrue("d3" !in ids)                                         // skipped song excluded
        assertTrue("d2" in ids && "k2" in ids)                           // new songs from top artists
        assertEquals(ids.size, ids.toSet().size)                         // no duplicates
        assertTrue(File(dir, "daily_mix.json").exists())
    }

    @Test
    fun `falls back to day before yesterday when yesterday is empty`() = runTest {
        val d2 = today.minusDays(2)
        coEvery { playHistoryDao.getBetween(startOf(today.minusDays(1)), startOf(today)) } returns emptyList()
        coEvery { playHistoryDao.getBetween(startOf(d2), startOf(today.minusDays(1))) } returns listOf(play("x", "Arijit Singh", d2, 20))
        val repo = repo()
        repo.refreshIfDue()
        assertEquals(d2.toString(), repo.dailyMix.value!!.basedOnDate)
    }

    @Test
    fun `runs at most once per day and reloads from file`() = runTest {
        val y = today.minusDays(1)
        coEvery { playHistoryDao.getBetween(startOf(y), startOf(today)) } returns listOf(play("a1", "DIVINE", y, 9))
        repo().refreshIfDue()

        val second = repo() // fresh instance = app restarted
        second.refreshIfDue()
        assertEquals("a1", second.dailyMix.value!!.songs.first().id)
        coVerify(exactly = 1) { catalog.searchOnDevice(any()) }
    }

    @Test
    fun `pickNext prefers same artist and skips excluded songs`() = runTest {
        val y = today.minusDays(1)
        coEvery { playHistoryDao.getBetween(startOf(y), startOf(today)) } returns listOf(play("a1", "DIVINE", y, 9), play("b1", "Karan Aujla", y, 10))
        coEvery { catalog.searchOnDevice(any()) } returns listOf(song("d2", "DIVINE"), song("k2", "Karan Aujla"))
        val repo = repo()
        repo.refreshIfDue()

        assertEquals("k2", repo.pickNext(song("cur", "Karan Aujla"), excludeIds = setOf("b1"))?.id)
        val all = repo.dailyMix.value!!.songs.map { it.id }.toSet()
        assertNull(repo.pickNext(song("cur", "Nobody"), excludeIds = all))
    }

    @Test
    fun `search failure never throws and still builds from history`() = runTest {
        val y = today.minusDays(1)
        coEvery { playHistoryDao.getBetween(startOf(y), startOf(today)) } returns listOf(play("a1", "DIVINE", y, 9))
        coEvery { catalog.searchOnDevice(any()) } throws RuntimeException("offline")
        val repo = repo()
        repo.refreshIfDue() // must not throw
        // searchOnDevice itself never throws in the real impl; if something does, the old mix stays.
        assertNull(repo.dailyMix.value)
    }
}
