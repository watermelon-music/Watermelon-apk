package com.watermelon.domain.importer

/**
 * Asks image servers for a sharper copy of artwork/artist photos.
 *  - Google/YouTube photo servers (ggpht, googleusercontent) resize on request: =s176 / =w120-h120 → [px].
 *  - YouTube video thumbnails only come in fixed sizes: default/mq/hq → sddefault (640px, always exists).
 * Anything else is returned unchanged.
 */
object ArtworkUrls {
    private val sizeSuffix = Regex("""=(?:s\d+|w\d+-h\d+)([^/?#]*)$""")
    private val ytThumb = Regex("""(i\d?\.ytimg\.com/vi(?:_webp)?/[^/]+/)(default|mqdefault|hqdefault)(\.(?:jpg|webp))""")

    fun hiRes(url: String?, px: Int): String? {
        if (url.isNullOrBlank()) return url
        val size = px.coerceIn(120, 4096)
        return when {
            ("ggpht.com" in url || "googleusercontent.com" in url) && sizeSuffix.containsMatchIn(url) ->
                url.replace(sizeSuffix) { m ->
                    val rest = m.groupValues[1]
                    if (m.value.startsWith("=w")) "=w$size-h$size$rest" else "=s$size$rest"
                }
            ("ggpht.com" in url || "googleusercontent.com" in url) && !url.contains("=") -> "$url=s$size"
            ytThumb.containsMatchIn(url) -> url.replace(ytThumb) { m -> "${m.groupValues[1]}sddefault${m.groupValues[3]}" }
            else -> url
        }
    }
}
