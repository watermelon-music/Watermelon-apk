package com.watermelon.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.watermelon.app.navigation.BottomNavBar
import com.watermelon.app.navigation.navigateToTab
import com.watermelon.app.navigation.WatermelonNavHost
import com.watermelon.app.config.KillSwitchConfig
import com.watermelon.core.designsystem.theme.ThemeManager
import com.watermelon.core.designsystem.theme.WatermelonTheme
import com.watermelon.core.navigation.Routes
import com.watermelon.feature.player.MiniPlayer
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import com.watermelon.core.designsystem.layout.LocalMiniPlayerInset
import com.watermelon.core.designsystem.layout.MiniPlayerFloatingHeight
import com.watermelon.feature.player.PlayerViewModel
import com.watermelon.app.screens.PremiumViewModel
import com.watermelon.app.ads.AdManager
import dagger.hilt.android.AndroidEntryPoint
import timber.log.Timber

import android.os.Build
import android.Manifest
import androidx.activity.result.contract.ActivityResultContracts
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.media.RingtoneManager
import android.media.AudioAttributes
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Alignment
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import android.provider.Settings
import android.net.Uri
import kotlinx.coroutines.launch

import com.watermelon.app.notifications.NotificationReceiver

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var authRepository: com.watermelon.domain.repository.AuthRepository

    @Inject
    lateinit var appInbox: com.watermelon.data.inbox.AppInbox

    @Inject
    lateinit var cachedSongDao: com.watermelon.data.local.dao.CachedSongDao

    private val premiumViewModel: PremiumViewModel by viewModels()
    private var pendingDeepLink by mutableStateOf<android.net.Uri?>(null)
    /** An audio file opened with "Open with Watermelon". */
    private var pendingAudioFile by mutableStateOf<android.net.Uri?>(null)
    /** A Google Assistant "play …" request; "" means "play music" with no title. */
    private var pendingVoiceQuery by mutableStateOf<String?>(null)

    @Inject
    lateinit var musicCatalogRepository: com.watermelon.domain.repository.MusicCatalogRepository
    private var pendingShareImport by mutableStateOf(false)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            Timber.i("Notification permission granted")
        } else {
            Timber.w("Notification permission denied — media controls may not appear")
        }
    }

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            Timber.i("Storage permission granted — downloads will save to Music/watermelon/")
        } else {
            Timber.w("Storage permission denied — downloads will fall back to app-private storage")
        }
    }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        handlePaymentIntent(intent)

        // Initialize AdManager (for home screen banner ads only — no pop-ups or playback interruption)
        AdManager.init(applicationContext, authRepository)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        requestStoragePermission()
        checkBroadcasts()
        checkRemoteConfig()
        
        // Subscribe to FCM topic for Telegram Bot Broadcasts
        com.google.firebase.messaging.FirebaseMessaging.getInstance().subscribeToTopic("all_users")
            .addOnCompleteListener { task ->
                if (task.isSuccessful) {
                    Timber.d("Successfully subscribed to all_users topic")
                } else {
                    Timber.e("Failed to subscribe to all_users topic")
                }
            }

        // Schedule first alarm if not already scheduled
        val alarmIntent = Intent(this, NotificationReceiver::class.java).apply {
            action = NotificationReceiver.ACTION_TRIGGER_ENGAGEMENT
        }
        val alreadyScheduled = PendingIntent.getBroadcast(
            this,
            100,
            alarmIntent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) != null
        if (!alreadyScheduled) {
            NotificationReceiver.scheduleNextAlarm(this)
            Timber.d("No engagement alarm found; scheduled initial alarm")
        }

        val prefs = getSharedPreferences("watermelon_prefs", MODE_PRIVATE)
        val authPrefs = getSharedPreferences("watermelon_auth", MODE_PRIVATE)
        val hasSeenOnboarding = prefs.getBoolean("has_seen_onboarding", false)
        val isLoggedIn = authPrefs.getBoolean("is_logged_in", false)
        val isEmailVerified = authPrefs.getBoolean("auth_email_verified", false)

        val startDestination = if (!hasSeenOnboarding) {
            Routes.ONBOARDING
        } else if (isLoggedIn && isEmailVerified) {
            Routes.HOME
        } else if (isLoggedIn) {
            Routes.VERIFY_EMAIL
        } else {
            Routes.LOGIN
        }
        routeIntent(intent)

        setContent {
            val context = LocalContext.current
            val mode = remember { ThemeManager.get(context) }

            // Updater States
            var updateInfo by remember { mutableStateOf<com.watermelon.app.updater.AppUpdater.UpdateInfo?>(null) }
            var downloadProgress by remember { mutableStateOf<Int?>(null) }
            var isDownloading by remember { mutableStateOf(false) }
            var downloadedApk by remember { mutableStateOf<java.io.File?>(null) }
            var showUpdateDialog by remember { mutableStateOf(false) }
            var showPermissionDialog by remember { mutableStateOf(false) }
            val updaterScope = rememberCoroutineScope()
            var downloadJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

            /** Asks the server for a newer release. [manual] = the user tapped "Check for updates". */
            suspend fun runUpdateCheck(manual: Boolean) {
                appInbox.setCheckState(com.watermelon.data.inbox.AppInbox.CheckState.Checking)
                val result = com.watermelon.app.updater.AppUpdater.checkForUpdateResult(BuildConfig.VERSION_NAME)
                val info = result.getOrNull()
                when {
                    result.isFailure -> appInbox.setCheckState(com.watermelon.data.inbox.AppInbox.CheckState.Failed)
                    info == null -> appInbox.setCheckState(com.watermelon.data.inbox.AppInbox.CheckState.UpToDate)
                    else -> {
                        appInbox.setCheckState(com.watermelon.data.inbox.AppInbox.CheckState.Available(info.version))
                        val isNew = updateInfo?.version != info.version
                        if (isNew) updateInfo = info
                        if (isNew || manual) showUpdateDialog = true
                        appInbox.setUpdate(com.watermelon.data.inbox.AppInbox.UpdateNotice(info.version, info.changelog))
                        com.watermelon.app.updater.UpdateNotifier.notifyOnce(context, info)
                    }
                }
            }

            // Check on launch, again whenever the app comes back to the screen (at most every
            // 30 minutes), and whenever Settings asks.
            val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
            LaunchedEffect(lifecycleOwner) {
                var lastCheck = 0L
                lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                    val now = System.currentTimeMillis()
                    if (now - lastCheck > 30 * 60_000L) {
                        lastCheck = now
                        runUpdateCheck(manual = false)
                    }
                }
            }
            LaunchedEffect(Unit) {
                appInbox.checkRequests.collect { runUpdateCheck(manual = true) }
            }

            // The bell's "Update available" opens the same dialog.
            LaunchedEffect(Unit) {
                appInbox.openUpdate.collect { if (updateInfo != null) showUpdateDialog = true }
            }

            /** Installs the downloaded update, asking for the "install unknown apps" permission first if needed. */
            fun installUpdate(apk: java.io.File) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                    showPermissionDialog = true
                    return
                }
                com.watermelon.app.updater.AppUpdater.installApk(context, apk)
            }

            /** Downloads the update in the background; when done the pop-up returns with "Install now". */
            fun downloadUpdate(info: com.watermelon.app.updater.AppUpdater.UpdateInfo) {
                if (isDownloading || downloadedApk != null) return
                isDownloading = true
                downloadProgress = 0
                downloadJob = updaterScope.launch {
                    val apkFile = com.watermelon.app.updater.AppUpdater.downloadApk(context, info.downloadUrl) { progress ->
                        downloadProgress = progress
                    }
                    isDownloading = false
                    downloadProgress = null
                    if (apkFile != null) {
                        downloadedApk = apkFile
                        showUpdateDialog = true
                    } else {
                        android.widget.Toast.makeText(context, "Update download failed. Tap Update to retry.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }

            // Auto-download as soon as an update is known.
            LaunchedEffect(updateInfo) {
                updateInfo?.let { downloadUpdate(it) }
            }

            WatermelonTheme(themeMode = mode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    val navController = rememberNavController()
                    val activity = LocalContext.current as MainActivity
                    val playerViewModel = hiltViewModel<PlayerViewModel>(activity)

                    LaunchedEffect(pendingShareImport) {
                        if (pendingShareImport) {
                            navController.navigate(Routes.LIBRARY) { launchSingleTop = true }
                            pendingShareImport = false
                        }
                    }

                    LaunchedEffect(pendingAudioFile) {
                        // Clear the request only when done: changing the key would cancel this effect.
                        pendingAudioFile?.let { uri ->
                            val song = com.watermelon.app.media.OpenedAudioFile.toSong(activity, uri)
                            if (song == null) {
                                android.widget.Toast.makeText(activity, "Couldn't open this audio file", android.widget.Toast.LENGTH_SHORT).show()
                            } else {
                                playerViewModel.setPlayingFrom("Your files")
                                playerViewModel.playSong(song)
                                navController.navigate(Routes.PLAYER) { launchSingleTop = true }
                            }
                            pendingAudioFile = null
                        }
                    }

                    LaunchedEffect(pendingVoiceQuery) {
                        val query = pendingVoiceQuery ?: return@LaunchedEffect
                        if (query.isEmpty()) {
                            // "Play music on Watermelon": carry on with what was playing.
                            if (playerViewModel.uiState.value.currentSongId.isNotBlank()) playerViewModel.resume()
                            else navController.navigate(Routes.HOME) { launchSingleTop = true }
                            pendingVoiceQuery = null
                            return@LaunchedEffect
                        }
                        android.widget.Toast.makeText(activity, "Finding \"$query\"…", android.widget.Toast.LENGTH_SHORT).show()
                        val results = runCatching { musicCatalogRepository.searchOnDevice(query) }.getOrDefault(emptyList())
                        if (results.isEmpty()) {
                            android.widget.Toast.makeText(activity, "No songs found for \"$query\"", android.widget.Toast.LENGTH_LONG).show()
                        } else {
                            playerViewModel.playQueue(results, 0)
                            navController.navigate(Routes.PLAYER) { launchSingleTop = true }
                        }
                        pendingVoiceQuery = null
                    }

                    LaunchedEffect(pendingDeepLink) {
                        pendingDeepLink?.let { uri ->
                            handleDeepLink(navController, uri, activity.authRepository, this)
                            pendingDeepLink = null
                        }
                    }

                    val currentBackStackEntry by navController.currentBackStackEntryAsState()
                    val currentRoute = currentBackStackEntry?.destination?.route

                    // Only the two fields the root needs. Collecting the whole player state here
                    // recomposed the entire app 4x/second while playing (position ticks every 250ms).
                    val isPlaying by remember(playerViewModel) {
                        playerViewModel.uiState.map { it.isPlaying }.distinctUntilChanged()
                    }.collectAsStateWithLifecycle(initialValue = false)
                    val isSongActive by remember(playerViewModel) {
                        playerViewModel.uiState.map {
                            it.currentSongId.isNotBlank() || (it.isRadioStream && it.currentTitle.isNotBlank())
                        }.distinctUntilChanged()
                    }.collectAsStateWithLifecycle(initialValue = false)
                    LaunchedEffect(isPlaying) {
                        val intent = Intent(activity, PlaybackService::class.java)
                        if (isPlaying) {
                            try {
                                activity.startForegroundService(intent)
                            } catch (e: Exception) {
                                Timber.e(e, "Failed to start foreground service")
                            }
                        }
                    }

                    com.watermelon.app.ads.AdBreakHost(
                        activity = activity,
                        playerState = playerViewModel.uiState,
                        pauseMusic = { playerViewModel.pause() },
                        resumeMusic = { playerViewModel.resume() }
                    )

                    val showBottomNav = currentRoute in setOf(
                        Routes.HOME,
                        Routes.RADIO,
                        Routes.SEARCH,
                        Routes.LIBRARY
                    )

                    val showMiniPlayer = showBottomNav && isSongActive && currentRoute != Routes.PLAYER
                    // Real drawn height of the bottom bar (incl. gesture area), measured rather than
                    // taken from Scaffold padding, so the floating mini-player sits exactly above it.
                    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
                    val bottomBarHeight = with(LocalDensity.current) {
                        if (showBottomNav) bottomBarHeightPx.toDp() else 0.dp
                    }

                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        bottomBar = {
                            if (showBottomNav) {
                                BottomNavBar(
                                    modifier = Modifier.onSizeChanged { bottomBarHeightPx = it.height },
                                    currentRoute = currentRoute,
                                    onNavigate = { route ->
                                        if (currentRoute != route) {
                                            navController.navigateToTab(route)
                                        }
                                    }
                                )
                            }
                        }
                    ) { padding ->
                        // The mini-player floats over the screen (not part of the bottom bar), so
                        // content scrolls behind it and shows through the gap above the bottom nav.
                        CompositionLocalProvider(
                            LocalMiniPlayerInset provides if (showMiniPlayer) MiniPlayerFloatingHeight else 0.dp
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                WatermelonNavHost(
                                    navController = navController,
                                    playerViewModel = playerViewModel,
                                    // Keep screens above the bottom nav only; the mini-player overlays them.
                                    // consumeWindowInsets: the bottom bar already covers the gesture area, so
                                    // screens' own Scaffolds must not reserve it again (that left a black strip).
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(bottom = maxOf(bottomBarHeight, padding.calculateBottomPadding()))
                                        .consumeWindowInsets(PaddingValues(bottom = maxOf(bottomBarHeight, padding.calculateBottomPadding()))),
                                    startDestination = startDestination,
                                    onOnboardingComplete = {
                                        prefs.edit().putBoolean("has_seen_onboarding", true).apply()
                                    },
                                    onStartCheckout = { orderIdAndSessionId, amount, label ->
                                        startCashfreeCheckout(orderIdAndSessionId)
                                    }
                                )
                                AnimatedVisibility(
                                    visible = showMiniPlayer,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = bottomBarHeight + 6.dp),
                                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                                    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
                                ) {
                                    MiniPlayer(
                                        onClick = { navController.navigate(Routes.PLAYER) },
                                        viewModel = playerViewModel
                                    )
                                }
                            }
                        }

                        // Update pop-up ("Later" only hides it; the download keeps going)
                        val pendingUpdate = updateInfo
                        if (showUpdateDialog && pendingUpdate != null) {
                            com.watermelon.app.updater.UpdateDialog(
                                info = pendingUpdate,
                                currentVersion = BuildConfig.VERSION_NAME,
                                isDownloading = isDownloading,
                                downloadProgress = downloadProgress,
                                readyToInstall = downloadedApk != null,
                                onUpdate = { downloadedApk?.let { installUpdate(it) } ?: downloadUpdate(pendingUpdate) },
                                onCancelDownload = {
                                    downloadJob?.cancel()
                                    isDownloading = false
                                    downloadProgress = null
                                },
                                onLater = { showUpdateDialog = false }
                            )
                        }

                        if (showPermissionDialog) {
                            AlertDialog(
                                onDismissRequest = { showPermissionDialog = false },
                                title = { Text("Permission Required") },
                                text = { Text("To install the update directly, please enable the 'Install unknown apps' permission for Watermelon in system settings.") },
                                confirmButton = {
                                    Button(
                                        onClick = {
                                            showPermissionDialog = false
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                                                    data = Uri.parse("package:${context.packageName}")
                                                }
                                                context.startActivity(intent)
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xDC, 0x26, 0x26))
                                    ) {
                                        Text("Settings")
                                    }
                                },
                                dismissButton = {
                                    TextButton(onClick = { showPermissionDialog = false }) {
                                        Text("Cancel")
                                    }
                                }
                            )
                        }

                    }
                }
            }
        }
    }

    fun startCashfreeCheckout(paymentLink: String) {
        Timber.d("Web Checkout: Preparing to start checkout with URL: $paymentLink")
        try {
            val customTabsIntent = androidx.browser.customtabs.CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
            customTabsIntent.launchUrl(this, android.net.Uri.parse(paymentLink))
        } catch (e: Exception) {
            Timber.e(e, "Web Checkout: Crash during CustomTabs checkout launch.")
            // Fallback to browser
            try {
                val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(paymentLink))
                startActivity(intent)
            } catch (e2: Exception) {
                Timber.e(e2, "Web Checkout: Browser fallback also failed.")
            }
        }
    }


    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        routeIntent(intent)
        handlePaymentIntent(intent)
    }

    /** "Share → Watermelon" from the YouTube / Spotify app opens the Library import dialog. */
    /** Sends each incoming intent to the right handler. */
    private fun routeIntent(intent: Intent?) {
        when {
            intent?.action == android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH ->
                pendingVoiceQuery = intent.getStringExtra(android.app.SearchManager.QUERY).orEmpty().trim()
            intent?.action == Intent.ACTION_VIEW && intent.isAudioFile() ->
                pendingAudioFile = intent.data
            else -> {
                pendingDeepLink = intent?.data
                handleShareIntent(intent)
            }
        }
    }

    private fun Intent.isAudioFile(): Boolean {
        val uri = data ?: return false
        if (uri.scheme != "content" && uri.scheme != "file") return false
        val mime = type ?: runCatching { contentResolver.getType(uri) }.getOrNull()
        return mime?.startsWith("audio/") == true
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val link = com.watermelon.domain.importer.PlaylistLinks.findSupportedLink(text)
        if (link == null) {
            android.widget.Toast.makeText(
                this, "Share a playlist, album or song link from YouTube or Spotify", android.widget.Toast.LENGTH_LONG
            ).show()
            return
        }
        com.watermelon.domain.importer.PlaylistLinks.pendingImport.value = link
        pendingShareImport = true
    }

    private fun handlePaymentIntent(intent: Intent?) {
        val action = intent?.action
        val data = intent?.data
        if (action == Intent.ACTION_VIEW && data != null) {
            if (data.scheme == "watermelon" && (data.host == "payment" || data.host == "payment-success")) {
                val orderId = data.getQueryParameter("order_id")
                if (orderId != null) {
                    Timber.d("Web Checkout Callback hit for order: $orderId")
                    premiumViewModel.verifyPayment(orderId)
                }
            }
        }
    }

    private fun checkRemoteConfig() {
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val cfg = authRepository.checkRemoteConfig()
                if (cfg != null) {
                    withContext(Dispatchers.Main) {
                        KillSwitchConfig.update(
                            disableYouTube = cfg.disableYouTube,
                            disableAudius = cfg.disableAudius,
                            disableJamendo = cfg.disableJamendo,
                            freeMaxPlaylists = cfg.freeMaxPlaylists,
                            maintenanceMode = cfg.maintenanceMode
                        )
                    }
                }
            }.onFailure { Timber.e(it, "Failed to check remote config") }
        }
    }

    private fun checkBroadcasts() {
        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val broadcasts = authRepository.fetchLatestActiveBroadcasts(6)
                if (broadcasts.isNotEmpty()) {
                    val prefs = getSharedPreferences("watermelon_prefs", MODE_PRIVATE)
                    val lastBroadcastId = prefs.getLong("last_broadcast_id", -1)
                    val newBroadcasts = broadcasts.filter { it.id > lastBroadcastId }.sortedBy { it.id }
                    if (newBroadcasts.isNotEmpty()) {
                        val maxId = newBroadcasts.maxOf { it.id }
                        prefs.edit().putLong("last_broadcast_id", maxId).commit()

                        newBroadcasts.forEach { broadcast ->
                            if (broadcast.message.startsWith("[REFRESH]")) {
                                cachedSongDao.clearAll()
                                withContext(Dispatchers.Main) {
                                    recreate()
                                }
                            } else {
                                withContext(Dispatchers.Main) {
                                    showBroadcastNotification(applicationContext, broadcast.id.toInt(), broadcast.message, broadcast.sender)
                                }
                            }
                        }
                    }
                }
            }.onFailure { Timber.e(it, "Failed to check broadcasts") }
        }
    }

    private fun showBroadcastNotification(context: Context, notificationId: Int, message: String, sender: String = "Watermelon") {
        val channelId = "watermelon_broadcasts_v2"
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val soundUri = Uri.parse("android.resource://${context.packageName}/${R.raw.watermelon_tone}")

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

        val builder = androidx.core.app.NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("${sender.takeIf { it.isNotBlank() } ?: "Watermelon"} 🍉")
            .setContentText(message)
            .setStyle(androidx.core.app.NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setSound(soundUri)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)

        notificationManager.notify(notificationId, builder.build())
    }

}



private fun handleDeepLink(
    navController: androidx.navigation.NavHostController,
    uri: android.net.Uri,
    authRepository: com.watermelon.domain.repository.AuthRepository,
    scope: kotlinx.coroutines.CoroutineScope
) {
    // Links to the configured Watermelon server (not a hard-coded host).
    val apiHost = android.net.Uri.parse(com.watermelon.data.BuildConfig.WATERMELON_API_URL).host
    when {
        uri.scheme == "watermelon" && uri.host == "confirm" -> {
            scope.launch {
                val verified = runCatching { authRepository.isEmailVerified() }.getOrDefault(false)
                val target = if (verified) Routes.HOME else Routes.LOGIN
                navController.navigate(target) {
                    popUpTo(0) { inclusive = true }
                }
            }
        }
        // Blend invite: watermelon://blend/<userId> or https://…/blend/<userId>
        (uri.scheme == "watermelon" && uri.host == "blend") ||
            (uri.scheme == "https" && uri.host == apiHost && uri.path?.startsWith("/blend/") == true) -> {
            val partnerId = com.watermelon.domain.importer.PlaylistLinks.blendPartnerId(uri.toString()) ?: return
            com.watermelon.domain.importer.PlaylistLinks.pendingBlend.value = partnerId
            navController.navigate(Routes.LIBRARY) { launchSingleTop = true }
        }
        // Playlist link / QR: the Library opens it if it's ours, otherwise adds a copy.
        (uri.scheme == "watermelon" && uri.host == "playlist") ||
            (uri.scheme == "https" && (uri.host == "watermelon.app" || uri.host == apiHost) && uri.path?.startsWith("/playlist/") == true) -> {
            com.watermelon.domain.importer.PlaylistLinks.pendingShared.value = uri.toString()
            navController.navigate(Routes.LIBRARY) { launchSingleTop = true }
        }
    }
}
