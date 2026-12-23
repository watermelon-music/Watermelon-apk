package com.watermelon.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import coil.decode.SvgDecoder
import coil.Coil
import coil.ImageLoader
import coil.intercept.Interceptor
import coil.request.ImageResult
import coil.request.SuccessResult
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.ktx.analytics
import com.google.firebase.crashlytics.ktx.crashlytics
import com.google.firebase.ktx.Firebase
import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.ktx.remoteConfig
import com.google.firebase.remoteconfig.ktx.remoteConfigSettings
import com.watermelon.app.config.KillSwitchConfig
import com.watermelon.data.work.DailyMixWorker
import com.watermelon.domain.repository.DailyMixRepository
import com.yausername.youtubedl_android.YoutubeDL
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class WatermelonApplication : Application() {

    @Inject
    lateinit var dailyMixRepository: DailyMixRepository

    @Inject
    lateinit var accountDataGuard: com.watermelon.data.session.AccountDataGuard

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        @Volatile
        var ytDlpReady: Boolean = false
            private set
    }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        // Before anything syncs: keep each account's likes, history and mixes separate.
        accountDataGuard.start()
        Coil.setImageLoader {
            ImageLoader.Builder(this@WatermelonApplication)
                .crossfade(true)
                .components {
                    add(SvgDecoder.Factory())
                    add(YoutubeThumbnailInterceptor())
                }
                .memoryCache {
                    coil.memory.MemoryCache.Builder(this@WatermelonApplication)
                        .maxSizePercent(0.25)
                        .build()
                }
                .diskCache {
                    coil.disk.DiskCache.Builder()
                        .directory(cacheDir.resolve("image_cache"))
                        .maxSizeBytes(128L * 1024 * 1024)
                        .build()
                }
                .build()
        }
        // Firebase init
        FirebaseApp.initializeApp(this)
        Firebase.crashlytics.setCrashlyticsCollectionEnabled(true)
        Firebase.analytics.setAnalyticsCollectionEnabled(true)
        initRemoteConfig()

        initDailyMix()
        com.watermelon.app.updater.UpdateCheckWorker.schedule(this)

        // YoutubeDL init off main thread — prevents ANR at startup.
        Thread {
            runCatching {
                YoutubeDL.getInstance().init(this@WatermelonApplication)
                ytDlpReady = true
                Timber.i("YoutubeDL initialized in background")
                updateYtDlpIfDue()
            }.onFailure { Timber.e(it, "YoutubeDL init failed") }
        }.start()
    }

    /**
     * Daily mix triggers: a WorkManager job each morning, every app start, and each
     * phone unlock while the app is alive. refreshIfDue() does real work once a day.
     */
    private fun initDailyMix() {
        DailyMixWorker.schedule(this)
        com.watermelon.data.work.BlendSyncWorker.schedule(this)
        com.watermelon.data.work.FriendCheckWorker.schedule(this)
        appScope.launch {
            delay(3_000) // let startup and the first screen finish first
            dailyMixRepository.refreshIfDue()
        }
        runCatching {
            registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    appScope.launch { dailyMixRepository.refreshIfDue() }
                }
            }, IntentFilter(Intent.ACTION_USER_PRESENT))
        }.onFailure { Timber.w(it, "Unlock receiver not registered") }
    }

    /**
     * The yt-dlp bundled in the APK goes stale as YouTube changes, so refresh it at most
     * once a day. Runs on the yt-dlp init thread; failures only mean we keep the old copy.
     */
    private fun updateYtDlpIfDue() {
        val prefs = getSharedPreferences("ytdlp_update", MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (now - prefs.getLong("last_check", 0L) < 24 * 60 * 60 * 1000L) return
        runCatching {
            val status = YoutubeDL.getInstance().updateYoutubeDL(this, YoutubeDL.UpdateChannel.STABLE)
            prefs.edit().putLong("last_check", now).apply()
            Timber.i("yt-dlp update: $status (version ${YoutubeDL.getInstance().version(this)})")
        }.onFailure { Timber.w(it, "yt-dlp update failed") }
    }

    private fun initRemoteConfig() {
        val remoteConfig = Firebase.remoteConfig
        val configSettings = remoteConfigSettings {
            minimumFetchIntervalInSeconds = 300
        }
        remoteConfig.setConfigSettingsAsync(configSettings)
        remoteConfig.setDefaultsAsync(
            mapOf(
                "disable_youtube" to false,
                "disable_audius" to false,
                "disable_jamendo" to false,
                "force_update" to false,
                "free_max_playlists" to 3L
            )
        ).addOnCompleteListener {
            Timber.d("RemoteConfig defaults set")
        }
        CoroutineScope(Dispatchers.IO).launch {
            runCatching {
                remoteConfig.fetch().addOnCompleteListener { fetchTask ->
                    if (fetchTask.isSuccessful) {
                        remoteConfig.activate().addOnCompleteListener { actTask ->
                            if (actTask.isSuccessful) {
                                KillSwitchConfig.update(
                                    disableYouTube = remoteConfig.getBoolean("disable_youtube"),
                                    disableAudius = remoteConfig.getBoolean("disable_audius"),
                                    disableJamendo = remoteConfig.getBoolean("disable_jamendo"),
                                    forceUpdate = remoteConfig.getBoolean("force_update"),
                                    freeMaxPlaylists = remoteConfig.getLong("free_max_playlists").toInt()
                                )
                                Timber.i("Remote config activated")
                            }
                        }
                    }
                }
            }.onFailure { Timber.e(it, "RemoteConfig fetch failed") }
        }
    }
}

class YoutubeThumbnailInterceptor : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val request = chain.request
        val data = request.data
        if (data is String && data.contains("i.ytimg.com/vi/")) {
            val viIndex = data.indexOf("/vi/")
            if (viIndex != -1) {
                val afterVi = data.substring(viIndex + 4)
                val firstSlash = afterVi.indexOf('/')
                if (firstSlash != -1) {
                    val videoId = afterVi.substring(0, firstSlash)
                    val maxResUrl = "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg"
                    
                    val maxResRequest = request.newBuilder()
                        .data(maxResUrl)
                        .build()
                    val result = chain.proceed(maxResRequest)
                    if (result is SuccessResult) {
                        return result
                    }
                    
                    val fallbackUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
                    val fallbackRequest = request.newBuilder()
                        .data(fallbackUrl)
                        .build()
                    return chain.proceed(fallbackRequest)
                }
            }
        }
        return chain.proceed(request)
    }
}
