package com.watermelon.data.listening

import android.content.Context
import com.watermelon.data.local.dao.ListeningLogDao
import com.watermelon.data.local.dao.UserActionDao
import com.watermelon.domain.importer.MusicFilter
import com.watermelon.domain.model.Artist
import com.watermelon.domain.model.Song
import com.watermelon.domain.repository.ArtistRepository
import com.watermelon.domain.repository.MusicCatalogRepository
import com.watermelon.domain.repository.TrackInsightsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** An artist for the "Your favourite artists" row. [id] opens their page. */
@Serializable
data class TasteArtist(val id: String, val name: String, val imageUrl: String?)

/** One card in "More like X": a ready-to-play mix. */
@Serializable
data class TasteMix(
    val title: String,
    val kind: String,
    /** Artist names shown under the card. */
    val subtitle: String,
    /** Up to 3 artist photos for the card's collage. */
    val images: List<String>,
    val songs: List<Song>
)

@Serializable
data class MoreLike(val artist: TasteArtist, val mixes: List<TasteMix>)

@Serializable
data class DailyTaste(val date: String, val favourites: List<TasteArtist>, val moreLikes: List<MoreLike> = emptyList())

/**
 * Builds "Your favourite artists" and "More like X" once a day, on the phone, from the user's own
 * listening log, likes and the artist pages they open. Nothing is uploaded.
 */
@Singleton
class ArtistTasteRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val listeningLog: ListeningLogDao,
    private val userActionDao: UserActionDao,
    private val artistRepository: ArtistRepository,
    private val catalog: MusicCatalogRepository,
    private val trackInsights: TrackInsightsRepository,
    private val listening: ListeningRepository
) {
    private val prefs = context.getSharedPreferences("artist_taste", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()

    /** Today's sections: from the phone's cache, or built now (takes a few seconds the first time each day). */
    suspend fun today(): DailyTaste? = withContext(Dispatchers.IO) {
        mutex.withLock { todayRaw() }?.let(::sharp)
    }

    /** Photos as sharp as this phone's screen and connection allow (cache keeps the originals). */
    private fun sharp(t: DailyTaste): DailyTaste {
        val px = ImageSize.targetPx(context)
        fun up(u: String?) = com.watermelon.domain.importer.ArtworkUrls.hiRes(u, px)
        fun upA(a: TasteArtist) = a.copy(imageUrl = up(a.imageUrl))
        return t.copy(
            favourites = t.favourites.map(::upA),
            moreLikes = t.moreLikes.map { m ->
                m.copy(artist = upA(m.artist), mixes = m.mixes.map { mix ->
                    mix.copy(images = mix.images.mapNotNull { up(it) }, songs = mix.songs.map { s -> s.copy(coverUrl = up(s.coverUrl)) })
                })
            }
        )
    }

    private suspend fun todayRaw(): DailyTaste? {
        return run {
            val date = LocalDate.now().toString()
            cachedRaw()?.takeIf { it.date == date && it.favourites.isNotEmpty() && it.moreLikes.isNotEmpty() }?.let { return@run it }
            runCatching { build(date) }.onFailure { Timber.w(it, "Artist taste build failed") }.getOrNull()
                ?.also { prefs.edit().putString(KEY_TODAY, json.encodeToString(it)).apply() }
                ?: cachedRaw()
        }
    }

    /** What was built last (any day), for an instant first paint. */
    fun cached(): DailyTaste? = cachedRaw()?.let(::sharp)

    private fun cachedRaw(): DailyTaste? = prefs.getString(KEY_TODAY, null)?.let { runCatching { json.decodeFromString<DailyTaste>(it) }.getOrNull() }

    /** The user opened [artist]'s page: count it towards their taste. */
    fun recordArtistVisit(artist: Artist) {
        val key = ListeningStats.artistKey(artist.name)
        if (key.isBlank()) return
        val visits = prefs.getStringSet(KEY_VISITS, emptySet()).orEmpty().toMutableList()
        visits.add("${System.currentTimeMillis()}|${artist.name}")
        prefs.edit().putStringSet(KEY_VISITS, visits.takeLast(100).toSet()).apply()
    }

    private suspend fun build(date: String): DailyTaste = coroutineScope {
        val now = System.currentTimeMillis()
        val since = now - 90L * 86_400_000
        val scores = HashMap<String, Double>()
        val names = HashMap<String, String>()
        fun add(rawName: String, points: Double) {
            val display = ListeningStats.displayArtist(rawName)
            val key = display.lowercase()
            if (key.isBlank() || key == "unknown" || key == "various artists") return
            scores[key] = (scores[key] ?: 0.0) + points
            names.putIfAbsent(key, display)
        }
        // Listening: minutes, with the last two weeks counting double.
        ListeningStats.mergePieces(listeningLog.since(since).map { Play(it.songId, it.title, it.artist, it.coverUrl, it.listenedMs, it.playedAt) })
            .filter { it.listenedMs >= ListeningStats.MIN_PLAY_MS }.forEach {
            val recent = now - it.playedAt < 14L * 86_400_000
            add(it.artist, (it.listenedMs / 60_000.0).coerceAtMost(8.0) * (if (recent) 2.0 else 1.0))
        }
        // Likes and artist pages opened.
        runCatching { userActionDao.getFavorites().first() }.getOrDefault(emptyList()).forEach { add(it.songArtist, 3.0) }
        prefs.getStringSet(KEY_VISITS, emptySet()).orEmpty().forEach { v ->
            val (at, name) = v.split("|", limit = 2).let { (it.getOrNull(0)?.toLongOrNull() ?: 0L) to it.getOrNull(1).orEmpty() }
            if (now - at < 60L * 86_400_000) add(name, 4.0)
        }

        val ranked = scores.entries.sortedByDescending { it.value }.take(10).map { names[it.key]!! }
        if (ranked.isEmpty()) return@coroutineScope DailyTaste(date, emptyList())

        // Real artist page + photo for each (cached per artist on the phone).
        val favourites = ranked.map { name ->
            async {
                val artist = withTimeoutOrNull(15_000) { listening.artistChannel(name) }
                val image = listening.artistImage(name) ?: artist?.imageUrl
                artist?.let { TasteArtist(it.id, name, image ?: it.imageUrl) }
            }
        }.awaitAll().filterNotNull()

        // Two "More like" sections a day, for two different favourites (the top 6 rotate).
        val pool = favourites.take(6)
        val day = LocalDate.parse(date).dayOfYear
        val seeds = if (pool.isEmpty()) emptyList() else listOf(pool[day % pool.size], pool[(day + pool.size / 2) % pool.size]).distinctBy { it.id }
        val moreLikes = seeds.map { seed ->
            async { runCatching { buildMoreLike(seed) }.onFailure { e -> Timber.w(e, "More like failed") }.getOrNull() }
        }.awaitAll().filterNotNull()
        DailyTaste(date, favourites, moreLikes)
    }

    private suspend fun buildMoreLike(seed: TasteArtist): MoreLike? = coroutineScope {
        val seedKey = ListeningStats.artistKey(seed.name)
        fun Song.ok() = MusicFilter.isMusic(title, durationMs)
        fun Song.bySeed() = ListeningStats.artistKey(artistName) == seedKey || title.contains(seed.name, ignoreCase = true)

        val own = withTimeoutOrNull(20_000) { catalog.search("${seed.name} songs").firstOrNull() }.orEmpty()
            .filter { it.ok() }.distinctBy { it.id }
        val essentials = (own.filter { it.bySeed() }.ifEmpty { own }).take(20)
        if (essentials.isEmpty()) return@coroutineScope null

        // YouTube's own "Up next" for two of the artist's songs gives related artists.
        val related = essentials.take(2).map { s -> async { withTimeoutOrNull(20_000) { trackInsights.load(s)?.upNext }.orEmpty() } }
            .awaitAll().flatten().filter { it.ok() }.distinctBy { it.id }
        val others = related.filterNot { it.bySeed() }
        val otherArtists = others.map { ListeningStats.displayArtist(it.artistName) }.filter { it.isNotBlank() }.distinct()

        suspend fun photos(names: List<String>): List<String> =
            names.take(3).map { n -> async { listening.artistImage(n) } }.awaitAll().filterNotNull()

        val radioSongs = interleave(essentials.take(6), others).distinctBy { it.id }.take(30)
        val mixes = buildList {
            if (radioSongs.size >= 6) add(
                TasteMix("${seed.name} Radio", "radio", (listOf(seed.name) + otherArtists.take(3)).joinToString(", "),
                    listOfNotNull(seed.imageUrl) + photos(otherArtists.take(2)), radioSongs)
            )
            add(TasteMix("${seed.name} Essentials", "essentials", "The best of ${seed.name}", listOfNotNull(seed.imageUrl), essentials))
            if (others.size >= 6) add(
                TasteMix("Similar vibes", "similar", otherArtists.take(4).joinToString(", "), photos(otherArtists.take(3)), others.take(30))
            )
        }
        MoreLike(seed, mixes)
    }

    private fun <T> interleave(a: List<T>, b: List<T>): List<T> {
        val out = ArrayList<T>(a.size + b.size)
        val ia = a.iterator(); val ib = b.iterator()
        while (ia.hasNext() || ib.hasNext()) {
            if (ia.hasNext()) out += ia.next()
            repeat(2) { if (ib.hasNext()) out += ib.next() }
        }
        return out
    }

    private companion object {
        const val KEY_TODAY = "today"
        const val KEY_VISITS = "artist_visits"
    }
}
