package com.watermelon.domain.blend

import com.watermelon.domain.importer.MusicFilter
import com.watermelon.domain.model.BlendTasteSong

/**
 * Builds a Blend from two people's tastes, on the phone:
 *  1. songs both like, strongest combined weight first;
 *  2. then each person's own favourites, alternating A, B, A, B… so both are heard equally;
 *  3. only music (no podcasts, trailers, vlogs…), no song twice — including the same song
 *     uploaded under another id ("Song (Official Video)" vs "Song").
 */
object BlendMixer {
    const val BLEND_SIZE = 50

    fun mix(a: List<BlendTasteSong>, b: List<BlendTasteSong>, size: Int = BLEND_SIZE): List<BlendTasteSong> {
        val cleanA = a.filter { MusicFilter.isMusic(it.title) }
        val cleanB = b.filter { MusicFilter.isMusic(it.title) }
        val bByKey = cleanB.associateBy { key(it) }
        val bIds = cleanB.map { it.songId }.toSet()

        val shared = cleanA
            .mapNotNull { s -> (bByKey[key(s)] ?: cleanB.firstOrNull { it.songId == s.songId })?.let { s to it } }
            .sortedByDescending { (x, y) -> x.weight + y.weight }
            .map { it.first }
        val sharedKeys = shared.map { key(it) }.toSet()
        val sharedIds = shared.map { it.songId }.toSet()

        fun own(list: List<BlendTasteSong>) = list
            .filter { it.songId !in sharedIds && key(it) !in sharedKeys }
            .sortedByDescending { it.weight }

        val onlyA = own(cleanA).filter { it.songId !in bIds }
        val onlyB = own(cleanB)

        val out = mutableListOf<BlendTasteSong>()
        val seenIds = mutableSetOf<String>()
        val seenKeys = mutableSetOf<String>()
        fun add(s: BlendTasteSong) {
            if (out.size < size && seenIds.add(s.songId) && seenKeys.add(key(s))) out += s
        }
        shared.forEach(::add)
        var i = 0
        while (out.size < size && (i < onlyA.size || i < onlyB.size)) {
            onlyA.getOrNull(i)?.let(::add)
            onlyB.getOrNull(i)?.let(::add)
            i++
        }
        return out
    }

    /** "Tum Hi Ho (Lyrics) | Aashiqui 2" by "Arijit Singh" -> "tum hi ho|arijit singh" */
    fun key(s: BlendTasteSong): String {
        val title = s.title.lowercase()
            .substringBefore('|')
            .replace(Regex("[(\\[][^)\\]]*[)\\]]"), "")
            .split(" - ", " – ").let { parts -> if (parts.size > 1 && parts[0].trim() == s.artist.lowercase().trim()) parts[1] else parts[0] }
            .replace(Regex("\\s+(ft|feat)\\.?\\s.*$"), "")
            .replace(Regex("[^\\p{L}\\p{N} ]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        val artist = s.artist.lowercase().split(',', '&').first().trim()
        return "$title|$artist"
    }

    /**
     * A person's taste from what's on their phone: favourites count most, then how often a
     * song was played. Music only, at most [limit] songs.
     */
    fun taste(
        favorites: List<BlendTasteSong>,
        plays: List<BlendTasteSong>,
        limit: Int = 60
    ): List<BlendTasteSong> {
        val byId = linkedMapOf<String, BlendTasteSong>()
        favorites.forEach { byId[it.songId] = it.copy(weight = 5) }
        plays.groupBy { it.songId }.forEach { (id, list) ->
            val count = list.size
            val existing = byId[id]
            byId[id] = existing?.copy(weight = existing.weight + count) ?: list.first().copy(weight = count)
        }
        return byId.values
            .filter { MusicFilter.isMusic(it.title) }
            .sortedByDescending { it.weight }
            .take(limit)
    }
}
