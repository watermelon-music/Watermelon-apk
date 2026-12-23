package com.watermelon.app.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.watermelon.app.R
import com.watermelon.core.navigation.Routes
import com.watermelon.domain.model.RadioStation
import com.watermelon.domain.model.Song
import com.watermelon.feature.auth.AuthViewModel
import com.watermelon.feature.auth.EmailVerificationScreen
import com.watermelon.feature.auth.ForgotPasswordScreen
import com.watermelon.feature.auth.LoginScreen
import com.watermelon.feature.auth.RegisterScreen
import com.watermelon.feature.downloads.DownloadsScreen
import com.watermelon.feature.home.HomeScreen
import com.watermelon.feature.library.LibraryScreen
import com.watermelon.feature.player.LyricsScreen
import com.watermelon.feature.player.PlayerScreen
import com.watermelon.feature.player.PlayerViewModel
import com.watermelon.feature.player.QueueScreen
import com.watermelon.feature.playlist.PlaylistDetailScreen
import com.watermelon.feature.search.SearchScreen
import com.watermelon.app.screens.AboutScreen
import com.watermelon.app.screens.CreatePlaylistScreen
import com.watermelon.app.screens.OnboardingScreen
import com.watermelon.app.screens.PremiumScreen
import com.watermelon.app.screens.ProfileScreen
import com.watermelon.app.screens.ArtistScreen
import com.watermelon.app.screens.ArtistViewModel
import com.watermelon.app.screens.RadioScreen
import com.watermelon.feature.settings.SettingsScreen
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.watermelon.feature.library.LibraryViewModel

@Composable
fun WatermelonNavHost(
    modifier: Modifier = Modifier,
    navController: NavHostController,
    playerViewModel: PlayerViewModel,
    startDestination: String = Routes.SPLASH,
    onOnboardingComplete: () -> Unit = {},
    onStartCheckout: (orderId: String, amountPaise: Int, planLabel: String) -> Unit = { _, _, _ -> }
) {
    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier,
        enterTransition = { NavMotion.enter(initialState.destination.route, targetState.destination.route) },
        exitTransition = { NavMotion.exit(initialState.destination.route, targetState.destination.route) },
        popEnterTransition = { NavMotion.popEnter(initialState.destination.route, targetState.destination.route) },
        popExitTransition = { NavMotion.popExit(initialState.destination.route, targetState.destination.route) }
    ) {
        composable(Routes.SPLASH) {
            val authViewModel: AuthViewModel = hiltViewModel()
            val isAuthenticated by authViewModel.isAuthenticated.collectAsState()
            val hasNavigated = remember { mutableStateOf(false) }

            // Resolve the destination once Supabase has reported a definitive
            // session state (Authenticated or NotAuthenticated). The minimum
            // splash dwell is enforced in parallel so branding is preserved
            // without coupling it to the session timing.
            LaunchedEffect(isAuthenticated) {
                if (hasNavigated.value) return@LaunchedEffect
                val auth = isAuthenticated ?: return@LaunchedEffect
                
                hasNavigated.value = true
                val target = when {
                    !auth -> Routes.LOGIN
                    authViewModel.isEmailVerified() -> Routes.HOME
                    else -> Routes.VERIFY_EMAIL
                }
                navController.navigate(target) {
                    popUpTo(Routes.SPLASH) { inclusive = true }
                }
            }
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                // Background Pattern
                Image(
                    painter = painterResource(id = R.drawable.watermelon_pattern),
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().alpha(0.3f) // Subdued pattern
                )
                // Center Slice Logo
                Image(
                    painter = painterResource(id = R.drawable.watermelon_slice),
                    contentDescription = "Watermelon",
                    modifier = Modifier.size(200.dp)
                )
            }
        }
        composable(Routes.ONBOARDING) {
            OnboardingScreen(
                onGetStarted = {
                    onOnboardingComplete()
                    navController.navigate(Routes.LOGIN) {
                        popUpTo(Routes.ONBOARDING) { inclusive = true }
                    }
                }
            )
        }
        composable(Routes.LOGIN) {
            val authViewModel: AuthViewModel = hiltViewModel()
            val uiState by authViewModel.uiState.collectAsState()

            LaunchedEffect(uiState.needsEmailVerification) {
                if (uiState.needsEmailVerification) {
                    authViewModel.clearMessage()
                    val current = navController.currentDestination?.route
                    if (current != Routes.VERIFY_EMAIL) {
                        navController.navigate(Routes.VERIFY_EMAIL) {
                            current?.let { popUpTo(it) { inclusive = true } }
                        }
                    }
                }
            }

            LoginScreen(
                onNavigateToRegister = { navController.navigate(Routes.REGISTER) },
                onNavigateToForgotPassword = { navController.navigate(Routes.FORGOT_PASSWORD) },
                onAuthSuccess = {
                    navController.navigate(Routes.HOME) {
                        popUpTo(Routes.LOGIN) { inclusive = true }
                    }
                }
            )
        }
        composable(Routes.REGISTER) {
            RegisterScreen(
                onNavigateToLogin = { navController.popBackStack() },
                onAuthSuccess = {
                    navController.navigate(Routes.HOME) {
                        popUpTo(Routes.LOGIN) { inclusive = true }
                    }
                },
                onNavigateToVerifyEmail = {
                    val current = navController.currentDestination?.route
                    if (current != Routes.VERIFY_EMAIL) {
                        navController.navigate(Routes.VERIFY_EMAIL) {
                            current?.let { popUpTo(it) { inclusive = true } }
                        }
                    }
                }
            )
        }
        composable(Routes.VERIFY_EMAIL) {
            val authViewModel: AuthViewModel = hiltViewModel()
            EmailVerificationScreen(
                onVerified = {
                    navController.navigate(Routes.HOME) {
                        popUpTo(Routes.VERIFY_EMAIL) { inclusive = true }
                    }
                },
                onBackToLogin = {
                    navController.navigate(Routes.LOGIN) {
                        popUpTo(Routes.VERIFY_EMAIL) { inclusive = true }
                    }
                }
            )
        }
        composable(Routes.FORGOT_PASSWORD) {
            ForgotPasswordScreen(
                onNavigateToLogin = { navController.popBackStack() }
            )
        }
        composable(Routes.HOME) {
            HomeScreen(
                // Search is a tab: switch to it rather than stacking a copy on top of Home.
                onSearchClick = { navController.navigateToTab(Routes.SEARCH) },
                onSettingsClick = { navController.navigate(Routes.SETTINGS) },
                onProfileClick = { navController.navigate(Routes.PROFILE) },
                onSongClick = { song: Song, songs: List<Song> ->
                    playerViewModel.playQueue(songs, songs.indexOf(song))
                    navController.navigate(Routes.PLAYER)
                },
                onContinueListening = { song: Song, songs: List<Song> ->
                    playerViewModel.playQueue(songs, songs.indexOf(song), resume = true)
                    navController.navigate(Routes.PLAYER)
                },
                playerViewModel = playerViewModel,
                onPlayerClick = { navController.navigate(Routes.PLAYER) },
                onArtistClick = { artist ->
                    val encoded = java.net.URLEncoder.encode(artist.id, "UTF-8")
                    navController.navigate("artist/$encoded")
                },
                onPlaylistClick = { playlist ->
                    if (!playlist.id.startsWith("ytpl_")) {
                        navController.navigate("playlist_detail/${playlist.id}")
                    }
                },
                onRadioPlay = { station: RadioStation ->
                    playerViewModel.playRadio(station)
                }
            )
        }
        composable(Routes.RADIO) {
            RadioScreen(
                onOpenRecap = { navController.navigate(Routes.RECAP) },
                onOpenStats = { navController.navigate(Routes.LISTENING_STATS) },
                onPlayStation = { station: RadioStation ->
                    playerViewModel.playRadio(station)
                }
            )
        }
        composable(Routes.PREMIUM) {
            PremiumScreen(
                onBack = { navController.popBackStack() },
                onStartCheckout = onStartCheckout
            )
        }
        composable(Routes.SEARCH) {
            SearchScreen(
                onBackClick = { navController.popBackStack() },
                onSongClick = { song: Song, index: Int, results: List<Song> ->
                    playerViewModel.playQueue(results, index)
                    navController.navigate(Routes.PLAYER)
                },
                onArtistClick = { artist ->
                    val encoded = java.net.URLEncoder.encode(artist.id, "UTF-8")
                    navController.navigate("artist/$encoded")
                }
            )
        }
        composable(Routes.LIBRARY) {
            LibraryScreen(
                onBackClick = { navController.popBackStack() },
                onPlaylistClick = { playlist ->
                    navController.navigate("playlist_detail/${playlist.id}")
                },
                onSongClick = { song: Song, songs: List<Song> ->
                    playerViewModel.playQueue(songs, songs.indexOf(song).takeIf { it >= 0 } ?: 0)
                    navController.navigate(Routes.PLAYER)
                },
                onCreatePlaylist = { navController.navigate(Routes.CREATE_PLAYLIST) },
                onNavigateToPremium = { navController.navigate(Routes.PREMIUM) }
            )
        }
        composable(
            route = "playlist_detail/{playlistId}",
            arguments = listOf(navArgument("playlistId") { type = NavType.StringType })
        ) { backStackEntry ->
            val playlistId = backStackEntry.arguments?.getString("playlistId") ?: ""
            PlaylistDetailScreen(
                playlistId = playlistId,
                onBackClick = { navController.popBackStack() },
                onSongClick = { song: Song, songs: List<Song> ->
                    playerViewModel.playQueue(songs, songs.indexOf(song).takeIf { it >= 0 } ?: 0)
                    navController.navigate(Routes.PLAYER)
                },
                onPlayAllClick = { songs: List<Song> ->
                    playerViewModel.playQueue(songs, 0)
                    navController.navigate(Routes.PLAYER)
                },
                onShuffleClick = { songs: List<Song> ->
                    playerViewModel.playQueue(songs.shuffled(), 0)
                    navController.navigate(Routes.PLAYER)
                },
                onPlayFrom = { name -> playerViewModel.setPlayingFrom(name) }
            )
        }
        composable(Routes.PLAYER) {
            PlayerScreen(
                onArtistClick = { artist ->
                    navController.navigate("artist/${java.net.URLEncoder.encode(artist.id, "UTF-8")}")
                },
                onBackClick = { navController.popBackStack() },
                onQueueClick = { navController.navigate(Routes.QUEUE) },
                onLyricsClick = { navController.navigate(Routes.LYRICS) { launchSingleTop = true } },
                onCreatePlaylist = { navController.navigate(Routes.CREATE_PLAYLIST) },
                onOpenDownloads = { navController.navigate(Routes.DOWNLOADS) },
                rewardedAdUnitId = com.watermelon.app.ads.AdConfig.getRewardedInterstitialUnitId(),
                viewModel = playerViewModel
            )
        }
        composable(Routes.LYRICS) {
            LyricsScreen(
                onClose = { navController.popBackStack() },
                viewModel = playerViewModel
            )
        }
        composable(Routes.QUEUE) {
            QueueScreen(
                onBackClick = { navController.popBackStack() },
                viewModel = playerViewModel
            )
        }
        composable(Routes.DOWNLOADS) {
            DownloadsScreen(
                onBackClick = { navController.popBackStack() },
                onPlaySong = { song ->
                    playerViewModel.playSong(song)
                    navController.navigate(Routes.PLAYER)
                }
            )
        }
        composable(Routes.PROFILE) {
            val profileViewModel: com.watermelon.app.screens.ProfileViewModel = hiltViewModel()
            ProfileScreen(
                viewModel = profileViewModel,
                onBack = { navController.popBackStack() },
                onOpenRecap = { navController.navigate(Routes.RECAP) },
                onOpenStats = { navController.navigate(Routes.LISTENING_STATS) },
                onLogout = {
                    playerViewModel.clearPlayer()
                    navController.navigate(Routes.LOGIN) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }
        composable(
            route = Routes.ARTIST,
            arguments = listOf(navArgument("channelUrl") { type = NavType.StringType })
        ) { backStackEntry ->
            val artistViewModel: ArtistViewModel = hiltViewModel()
            ArtistScreen(
                viewModel = artistViewModel,
                playerViewModel = playerViewModel,
                onBackClick = { navController.popBackStack() },
                onSongClick = { song: Song, songs: List<Song> ->
                    playerViewModel.playQueue(songs, songs.indexOf(song).takeIf { it >= 0 } ?: 0)
                    navController.navigate(Routes.PLAYER)
                }
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                onNavigateBack = { navController.popBackStack() },
                onLogoutComplete = {
                    playerViewModel.clearPlayer()
                    navController.navigate(Routes.LOGIN) {
                        popUpTo(0) { inclusive = true }
                    }
                },
                onNavigateToAbout = { navController.navigate(Routes.ABOUT) },
                onNavigateToStats = { navController.navigate(Routes.LISTENING_STATS) },
                onNavigateToPremium = { navController.navigate(Routes.PREMIUM) }
            )
        }
        composable(Routes.ABOUT) {
            AboutScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.LISTENING_STATS) {
            com.watermelon.app.screens.ListeningStatsScreen(
                onBack = { navController.popBackStack() },
                onOpenRecap = { navController.navigate(Routes.RECAP) }
            )
        }
        composable(Routes.RECAP) {
            com.watermelon.app.screens.RecapScreen(onClose = { navController.popBackStack() })
        }
        composable(Routes.CREATE_PLAYLIST) { entry ->
            // The Library's own ViewModel when we came from there (it shows the result message).
            // From the player there may be no Library screen to share it with.
            val library = remember(entry) { runCatching { navController.getBackStackEntry(Routes.LIBRARY) }.getOrNull() }
            val libraryViewModel: LibraryViewModel = hiltViewModel(library ?: entry)
            CreatePlaylistScreen(
                onBack = { navController.popBackStack() },
                onCreate = { name ->
                    libraryViewModel.createPlaylist(name, null).getOrThrow()
                }
            )
        }
    }
}

/**
 * Screen-change motion: bottom tabs cross-fade, detail screens slide in from the right
 * (and back out on Back), the player rises from the bottom. Short, eased, never bouncy.
 */
private object NavMotion {
    private const val DURATION = 280
    private const val FADE = 180
    private val easing = androidx.compose.animation.core.FastOutSlowInEasing
    private val tabs = setOf(Routes.HOME, Routes.RADIO, Routes.SEARCH, Routes.LIBRARY)
    private val sheets = setOf(Routes.PLAYER, Routes.QUEUE, Routes.LYRICS)

    private fun base(route: String?) = route?.substringBefore("/")?.substringBefore("?")
    private fun isTab(route: String?) = base(route) in tabs
    private fun isSheet(route: String?) = base(route) in sheets

    fun enter(from: String?, to: String?): androidx.compose.animation.EnterTransition = when {
        isSheet(to) -> androidx.compose.animation.slideInVertically(tween(DURATION, easing = easing)) { it / 3 } +
            fadeIn(tween(FADE))
        isTab(from) && isTab(to) -> fadeIn(tween(FADE))
        else -> androidx.compose.animation.slideInHorizontally(tween(DURATION, easing = easing)) { it / 4 } +
            fadeIn(tween(FADE, delayMillis = 40))
    }

    fun exit(from: String?, to: String?): androidx.compose.animation.ExitTransition = when {
        isSheet(to) -> fadeOut(tween(DURATION), targetAlpha = 0.6f)
        isTab(from) && isTab(to) -> fadeOut(tween(FADE))
        else -> androidx.compose.animation.slideOutHorizontally(tween(DURATION, easing = easing)) { -it / 10 } +
            fadeOut(tween(FADE))
    }

    fun popEnter(from: String?, to: String?): androidx.compose.animation.EnterTransition = when {
        isSheet(from) -> fadeIn(tween(DURATION), initialAlpha = 0.6f)
        isTab(from) && isTab(to) -> fadeIn(tween(FADE))
        else -> androidx.compose.animation.slideInHorizontally(tween(DURATION, easing = easing)) { -it / 10 } +
            fadeIn(tween(FADE))
    }

    fun popExit(from: String?, to: String?): androidx.compose.animation.ExitTransition = when {
        isSheet(from) -> androidx.compose.animation.slideOutVertically(tween(DURATION, easing = easing)) { it / 3 } +
            fadeOut(tween(FADE))
        isTab(from) && isTab(to) -> fadeOut(tween(FADE))
        else -> androidx.compose.animation.slideOutHorizontally(tween(DURATION, easing = easing)) { it / 4 } +
            fadeOut(tween(FADE))
    }
}
