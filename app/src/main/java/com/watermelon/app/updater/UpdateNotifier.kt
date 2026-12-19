package com.watermelon.app.updater

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.watermelon.app.MainActivity
import com.watermelon.app.R

/**
 * The "new version" system notification, used both by the in-app check and by
 * [UpdateCheckWorker] when the app is closed. Posts at most once per version.
 */
object UpdateNotifier {
    private const val CHANNEL_ID = "watermelon_updates_v2"
    private const val NOTIFICATION_ID = 999
    private const val PREFS = "watermelon_prefs"
    private const val KEY_LAST_NOTIFIED = "last_notified_version"

    /** Extra set on the tap intent so MainActivity opens the update pop-up. */
    const val EXTRA_SHOW_UPDATE = "watermelon.show_update"

    fun notifyOnce(context: Context, info: AppUpdater.UpdateInfo) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_LAST_NOTIFIED, "") == info.version) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        post(context, info)
        prefs.edit().putString(KEY_LAST_NOTIFIED, info.version).apply()
    }

    private fun post(context: Context, info: AppUpdater.UpdateInfo) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val sound = Uri.parse("android.resource://${context.packageName}/${R.raw.watermelon_tone}")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "App Updates", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "New Watermelon versions"
                    enableVibration(true)
                    setSound(
                        sound,
                        AudioAttributes.Builder()
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                            .build()
                    )
                }
            )
        }

        val open = PendingIntent.getActivity(
            context, NOTIFICATION_ID,
            Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_SHOW_UPDATE, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notes = releaseNotes(info.changelog, max = 5)
        val text = if (notes.isEmpty()) "Tap to update to the latest version." else notes.joinToString("\n") { "• $it" }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_watermelon)
            .setColor(0xFFEF4444.toInt())
            .setLargeIcon(BitmapFactory.decodeResource(context.resources, com.watermelon.core.designsystem.R.drawable.app_logo))
            .setContentTitle("Watermelon ${info.version} is here 🍉")
            .setContentText(notes.firstOrNull() ?: "Tap to update")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setSound(sound)
            .setContentIntent(open)
            .addAction(0, "Update now", open)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }
}
