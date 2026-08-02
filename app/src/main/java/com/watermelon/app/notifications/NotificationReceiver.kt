package com.watermelon.app.notifications

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import com.watermelon.app.MainActivity
import com.watermelon.app.R
import com.watermelon.domain.repository.AuthRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import kotlin.random.Random

@AndroidEntryPoint
class NotificationReceiver : BroadcastReceiver() {

    @Inject
    lateinit var authRepository: AuthRepository

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        Timber.d("NotificationReceiver received action: $action")

        if (action == Intent.ACTION_BOOT_COMPLETED || action == ACTION_INITIALIZE) {
            scheduleNextAlarm(context)
        } else if (action == ACTION_TRIGGER_ENGAGEMENT || action == "com.watermelon.app.TRIGGER_ENGAGEMENT_NOTIFICATION") {
            val pendingResult = goAsync()
            showRandomEngagementNotification(context, pendingResult)
            checkBroadcasts(context)
            scheduleNextAlarm(context)
        }
    }

    private fun showRandomEngagementNotification(context: Context, pendingResult: BroadcastReceiver.PendingResult? = null) {
        // Disabled local engagement notifications. Handled by API server now.
        pendingResult?.finish()
    }

    private fun checkBroadcasts(context: Context) {
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                val broadcasts = authRepository.fetchLatestActiveBroadcasts(6)
                if (broadcasts.isNotEmpty()) {
                    val prefs = context.getSharedPreferences("watermelon_prefs", Context.MODE_PRIVATE)
                    val lastBroadcastId = prefs.getLong("last_broadcast_id", -1)
                    val newBroadcasts = broadcasts.filter { it.id > lastBroadcastId }.sortedBy { it.id }
                    if (newBroadcasts.isNotEmpty()) {
                        newBroadcasts.forEach { broadcast ->
                            showBroadcastNotification(context, broadcast.id.toInt(), broadcast.message, broadcast.sender)
                        }
                        val maxId = newBroadcasts.maxOf { it.id }
                        prefs.edit().putLong("last_broadcast_id", maxId).apply()
                    }
                }
            }.onFailure { Timber.e(it, "Failed to check broadcasts in background") }
        }
    }

    private fun showBroadcastNotification(context: Context, notificationId: Int, message: String, sender: String = "Watermelon") {
        val channelId = "watermelon_broadcasts_v4"
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val soundUri = Uri.parse("android.resource://${context.packageName}/${R.raw.cutted_eat_minecraft}")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "App Announcements"
            val descriptionText = "Important alerts from the developer"
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel(channelId, name, importance).apply {
                description = descriptionText
                enableLights(true)
                enableVibration(true)
                val audioAttributes = AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .build()
                setSound(soundUri, audioAttributes)
            }
            notificationManager.createNotificationChannel(channel)
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("${sender.takeIf { it.isNotBlank() } ?: "Watermelon"} 🍉")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSound(soundUri)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        notificationManager.notify(notificationId, builder.build())
    }

    companion object {
        const val ACTION_TRIGGER_ENGAGEMENT = "com.watermelon.app.TRIGGER_ENGAGEMENT"
        const val ACTION_INITIALIZE = "com.watermelon.app.INITIALIZE_ALARM"

        fun scheduleNextAlarm(context: Context) {
            // ALARM LOOP DISABLED
            // Notifications are now handled dynamically by the API server via FCM
            Timber.d("Local engagement alarms are disabled. Waiting for API Server FCM push.")
        }
    }
}
