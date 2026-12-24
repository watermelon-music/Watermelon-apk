package com.watermelon.feature.player

import android.content.Context
import android.os.Build
import android.provider.Settings
import com.watermelon.data.devices.LinkSong
import com.watermelon.data.devices.ThisDevice
import com.watermelon.domain.importer.PlaylistLinks
import com.watermelon.domain.model.RadioStation
import com.watermelon.domain.model.Song
import java.util.UUID

private val VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")

/** The song for another device. Links that only work here (files, expiring stream links) are left out. */
internal fun Song.toLink(): LinkSong {
    val lasting = audioUrl?.takeIf { it.startsWith(PlaylistLinks.YT_SEARCH_PREFIX) || (it.startsWith("http") && "googlevideo" !in it) }
    val url = lasting ?: if (VIDEO_ID.matches(id)) null else PlaylistLinks.YT_SEARCH_PREFIX + "$title $artistName"
    return LinkSong(id, title, artistName, coverUrl?.takeIf { it.startsWith("http") }, durationMs, url)
}

internal fun RadioStation.toLink() =
    LinkSong(stationuuid ?: url.orEmpty(), name.orEmpty().ifBlank { "Radio" }, country.orEmpty(), favicon?.takeIf { it.startsWith("http") }, url = urlResolved?.ifBlank { null } ?: url)

/** A random id kept on this phone (not a hardware id), and the name from its settings. */
internal fun thisDevice(context: Context): ThisDevice {
    val prefs = context.getSharedPreferences("device_link", Context.MODE_PRIVATE)
    val id = prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }
    val name = runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
    return ThisDevice(id, name?.ifBlank { null } ?: Build.MODEL, "phone")
}
