package com.watermelon.data.di

import com.watermelon.data.repository.ArtistRepositoryImpl
import com.watermelon.data.repository.AuthRepositoryImpl
import com.watermelon.data.repository.AutoplayRepositoryImpl
import com.watermelon.data.repository.LeaderboardRepositoryImpl
import com.watermelon.data.repository.ProfileStatsRepositoryImpl
import com.watermelon.domain.player.PlaybackCommandDispatcher
import com.watermelon.data.repository.DownloadRepositoryImpl
import com.watermelon.data.repository.LyricsRepositoryImpl
import com.watermelon.data.repository.MusicCatalogRepositoryImpl
import com.watermelon.data.repository.MusicRepositoryImpl
import com.watermelon.data.repository.PlaylistRepositoryImpl
import com.watermelon.data.repository.RadioStationRepositoryImpl
import com.watermelon.data.repository.RecommendationEngineImpl
import com.watermelon.data.repository.StreamingRepositoryImpl
import com.watermelon.data.repository.UserActionsRepositoryImpl
import com.watermelon.data.remote.youtube.NewPipeUrlExtractorImpl
import com.watermelon.domain.autoplay.AutoplayEngine
import com.watermelon.domain.autoplay.RecommendationEngine
import com.watermelon.domain.autoplay.RecommendationScorer
import com.watermelon.domain.autoplay.TransitionTracker
import com.watermelon.domain.repository.ArtistRepository
import com.watermelon.domain.repository.LeaderboardRepository
import com.watermelon.domain.repository.LyricsRepository
import com.watermelon.domain.repository.AuthRepository
import com.watermelon.domain.repository.ProfileStatsRepository
import com.watermelon.domain.repository.MusicCatalogRepository
import com.watermelon.domain.repository.MusicRepository
import com.watermelon.domain.repository.PlaylistRepository
import com.watermelon.domain.repository.RadioStationRepository
import com.watermelon.domain.repository.StreamingRepository
import com.watermelon.domain.repository.DownloadRepository
import com.watermelon.domain.repository.UrlExtractorRepository
import com.watermelon.domain.repository.UserActionsRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindFriendRequestRepository(
        impl: com.watermelon.data.repository.FriendRequestRepositoryImpl
    ): com.watermelon.domain.repository.FriendRequestRepository

    @Binds
    @Singleton
    abstract fun bindProfileStatsRepository(impl: ProfileStatsRepositoryImpl): ProfileStatsRepository

    @Binds
    @Singleton
    abstract fun bindLeaderboardRepository(impl: LeaderboardRepositoryImpl): LeaderboardRepository

    // Legacy binding — kept for backward compatibility until full migration
    @Binds
    @Singleton
    abstract fun bindMusicRepository(impl: MusicRepositoryImpl): MusicRepository

    @Binds
    @Singleton
    abstract fun bindAuthRepository(impl: AuthRepositoryImpl): AuthRepository

    @Binds
    @Singleton
    abstract fun bindMusicCatalogRepository(impl: MusicCatalogRepositoryImpl): MusicCatalogRepository

    @Binds
    @Singleton
    abstract fun bindTrackInsightsRepository(impl: com.watermelon.data.repository.TrackInsightsRepositoryImpl): com.watermelon.domain.repository.TrackInsightsRepository

    @Binds
    @Singleton
    abstract fun bindDailyMixRepository(impl: com.watermelon.data.repository.DailyMixRepositoryImpl): com.watermelon.domain.repository.DailyMixRepository

    @Binds
    @Singleton
    abstract fun bindUserActionsRepository(impl: UserActionsRepositoryImpl): UserActionsRepository

    @Binds
    @Singleton
    abstract fun bindStreamingRepository(impl: StreamingRepositoryImpl): StreamingRepository

    @Binds
    @Singleton
    abstract fun bindDownloadRepository(impl: DownloadRepositoryImpl): DownloadRepository

    @Binds
    @Singleton
    abstract fun bindUrlExtractorRepository(impl: NewPipeUrlExtractorImpl): UrlExtractorRepository

    @Binds
    @Singleton
    abstract fun bindPlaylistRepository(impl: PlaylistRepositoryImpl): PlaylistRepository

    @Binds
    @Singleton
    abstract fun bindBlendRepository(impl: com.watermelon.data.repository.BlendRepositoryImpl): com.watermelon.domain.repository.BlendRepository

    @Binds
    @Singleton
    abstract fun bindLyricsRepository(impl: LyricsRepositoryImpl): LyricsRepository

    @Binds
    @Singleton
    abstract fun bindRadioStationRepository(impl: RadioStationRepositoryImpl): RadioStationRepository

    @Binds
    @Singleton
    abstract fun bindRecommendationEngine(impl: RecommendationEngineImpl): RecommendationEngine

    @Binds
    @Singleton
    abstract fun bindAutoplayEngine(impl: AutoplayRepositoryImpl): AutoplayEngine

    @Binds
    @Singleton
    abstract fun bindTransitionTracker(impl: AutoplayRepositoryImpl): TransitionTracker

    @Binds
    @Singleton
    abstract fun bindRecommendationScorer(impl: AutoplayRepositoryImpl): RecommendationScorer

    @Binds
    @Singleton
    abstract fun bindArtistRepository(impl: ArtistRepositoryImpl): ArtistRepository

    companion object {
        @Provides
        @Singleton
        fun providePlaybackCommandDispatcher(): PlaybackCommandDispatcher = PlaybackCommandDispatcher()
    }
}
