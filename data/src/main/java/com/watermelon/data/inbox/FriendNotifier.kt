package com.watermelon.data.inbox

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.watermelon.domain.model.FriendRequest
import com.watermelon.domain.model.Notice
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Shows an Android notification once for each new friend notice (Blend deleted, someone left or
 * deleted a shared playlist) and each new Blend/collab request. Remembers what it already showed.
 */
@Singleton
class FriendNotifier @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs = context.getSharedPreferences("friend_notifier", Context.MODE_PRIVATE)

    fun showNew(notices: List<Notice>, incoming: List<FriendRequest>) {
        // Without permission nothing is shown, so nothing counts as seen either.
        if (!allowed()) return
        val seen = prefs.getStringSet(KEY_SEEN, emptySet()).orEmpty()
        val firstRun = !prefs.contains(KEY_SEEN)
        val all = notices.map { "n:${it.id}" } + incoming.map { "r:${it.id}" }
        val fresh = all.filterNot { it in seen }
        // Remember current ones only (bounded); on the very first run, don't flood with old items.
        prefs.edit().putStringSet(KEY_SEEN, (seen + all).toList().takeLast(200).toSet()).apply()
        if (firstRun || fresh.isEmpty()) return

        ensureChannel()
        notices.filter { "n:${it.id}" in fresh }.forEach { n ->
            post("n:${n.id}".hashCode(), title = when (n.kind) {
                Notice.Kind.BLEND_DELETED -> "Blend deleted"
                Notice.Kind.COLLAB_LEFT -> "Someone left your playlist"
                Notice.Kind.COLLAB_DELETED -> "Shared playlist deleted"
            }, body = n.text)
        }
        incoming.filter { "r:${it.id}" in fresh }.forEach { r ->
            post("r:${r.id}".hashCode(),
                title = if (r.kind == FriendRequest.Kind.BLEND) "New Blend request" else "Collaboration invite",
                body = if (r.kind == FriendRequest.Kind.BLEND) "${r.otherName} wants to make a Blend with you"
                       else "${r.otherName} invited you to \"${r.playlistName ?: "a playlist"}\"")
        }
    }

    private fun allowed(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "Friends", NotificationManager.IMPORTANCE_DEFAULT)
                        .apply { description = "Blend and shared-playlist requests and changes" }
                )
            }
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun post(id: Int, title: String, body: String) {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP } ?: return
        val pi = PendingIntent.getActivity(context, id, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val icon = context.resources.getIdentifier("ic_stat_watermelon", "drawable", context.packageName)
            .takeIf { it != 0 } ?: android.R.drawable.ic_dialog_info
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(icon)
            .setColor(0xFFE8334A.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
    }

    /** Called when another account signs in. */
    fun clear() { prefs.edit().clear().apply() }

    private companion object {
        const val CHANNEL = "watermelon_friends"
        const val KEY_SEEN = "seen"
    }
}
