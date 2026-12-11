@file:Suppress("UnstableApiUsage")

package voice.core.playback.di

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.MediaLibraryService
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import voice.core.cloudDrive.CloudDriveDataSourceFactory
import voice.core.featureflag.FeatureFlag
import voice.core.featureflag.Media3AudioOffloadFeatureFlagQualifier
import voice.core.online.OnlineDataSourceFactory
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlineStreamAuthProvider
import voice.core.online.OnlineUri
import voice.core.playback.misc.VolumeGain
import voice.core.playback.notification.MainActivityIntentProvider
import voice.core.playback.player.DurationInconsistenciesUpdater
import voice.core.playback.player.OnlyAudioRenderersFactory
import voice.core.playback.player.PlaybackIoPriorityUpdater
import voice.core.playback.player.SkipIntroOutro
import voice.core.playback.player.VoicePlayer
import voice.core.playback.player.onAudioSessionIdChanged
import voice.core.playback.playstate.PlayStateDelegatingListener
import voice.core.playback.playstate.PositionUpdater
import voice.core.playback.session.BookPlaylistSynchronizer
import voice.core.playback.session.LibrarySessionCallback
import voice.core.playback.session.OnlineHlsMediaSourceFactory
import voice.core.playback.session.OnlineSourceLoadErrorHandlingPolicy
import voice.core.playback.session.PlaybackService
import voice.core.playback.session.RoutingDataSource
import voice.core.playback.session.hlsDataSourceFactory
import voice.core.playback.session.notificationButtonPreferences
import voice.core.webdav.WebDavDataSourceFactory

@ContributesTo(PlaybackScope::class)
interface PlaybackModule {

  @Provides
  @SingleIn(PlaybackScope::class)
  fun mediaSourceFactory(
    webDavDataSourceFactory: WebDavDataSourceFactory,
    onlineDataSourceFactory: OnlineDataSourceFactory,
    cloudDriveDataSourceFactory: CloudDriveDataSourceFactory,
    onlinePlaybackCatalog: OnlinePlaybackCatalog,
    onlineStreamAuth: OnlineStreamAuthProvider,
  ): MediaSource.Factory {
    val extractorsFactory = DefaultExtractorsFactory()
      .setConstantBitrateSeekingEnabled(true)
    val webDav = webDavDataSourceFactory
    val upstream = DataSource.Factory {
      RoutingDataSource(
        routes = listOf(
          { uri: Uri -> OnlineUri.isOnlineUri(uri.toString()) } to onlineDataSourceFactory,
          { uri: Uri -> uri.scheme == "cloud" } to cloudDriveDataSourceFactory,
        ),
        fallback = webDav,
      )
    }
    // progressive stays the default: every direct-link source keeps the exact
    // data source chain it had. Only a chapter whose resolved url is an HLS
    // playlist is handed to HlsMediaSource, by OnlineHlsMediaSourceFactory.
    val progressive = DefaultMediaSourceFactory(upstream, extractorsFactory)
      .setLoadErrorHandlingPolicy(OnlineSourceLoadErrorHandlingPolicy())
    return OnlineHlsMediaSourceFactory(
      progressive = progressive,
      hlsForChapter = { chapterUri ->
        HlsMediaSource.Factory(hlsDataSourceFactory(onlineStreamAuth, chapterUri))
          .setLoadErrorHandlingPolicy(OnlineSourceLoadErrorHandlingPolicy(onlineHls = true))
      },
      catalog = onlinePlaybackCatalog,
    )
  }

  @Provides
  @SingleIn(PlaybackScope::class)
  fun player(
    context: Context,
    onlyAudioRenderersFactory: OnlyAudioRenderersFactory,
    mediaSourceFactory: MediaSource.Factory,
    playStateDelegatingListener: PlayStateDelegatingListener,
    positionUpdater: PositionUpdater,
    bookPlaylistSynchronizer: BookPlaylistSynchronizer,
    skipIntroOutro: SkipIntroOutro,
    volumeGain: VolumeGain,
    durationInconsistenciesUpdater: DurationInconsistenciesUpdater,
    playbackIoPriorityUpdater: PlaybackIoPriorityUpdater,
    @Media3AudioOffloadFeatureFlagQualifier media3AudioOffloadFeatureFlag: FeatureFlag<Boolean>,
    scope: CoroutineScope,
  ): Player {
    val audioAttributes = AudioAttributes.Builder()
      .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
      .setUsage(C.USAGE_MEDIA)
      .build()

    return ExoPlayer.Builder(context, onlyAudioRenderersFactory, mediaSourceFactory)
      .setAudioAttributes(audioAttributes, true)
      .setHandleAudioBecomingNoisy(true)
      // streaming from webdav needs the network to stay alive while the
      // player holds a buffer, local playback is unaffected by the network wake lock
      .setWakeMode(C.WAKE_MODE_NETWORK)
      .build()
      .also { player ->
        player.updateAudioOffload(media3AudioOffloadFeatureFlag.get())
        media3AudioOffloadFeatureFlag.flow
          .map { it.value }
          .distinctUntilChanged()
          .onEach { enabled -> player.updateAudioOffload(enabled) }
          .launchIn(scope)
        playStateDelegatingListener.attachTo(player)
        positionUpdater.attachTo(player)
        durationInconsistenciesUpdater.attachTo(player)
        // the import pauses its analysis while the player buffers, so starting
        // a chapter isn't queued behind the import's storage traffic
        playbackIoPriorityUpdater.attachTo(player)
        // keeps a book that is still being imported playable by appending the
        // chapters as soon as they are known
        bookPlaylistSynchronizer.attachTo(player)
        // skips the intro and outro the current book was configured with
        skipIntroOutro.attachTo(player)
        player.onAudioSessionIdChanged {
          volumeGain.audioSessionId = it
        }
      }
  }

  @Provides
  @SingleIn(PlaybackScope::class)
  fun scope(): CoroutineScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())

  @Provides
  @SingleIn(PlaybackScope::class)
  fun session(
    service: PlaybackService,
    player: VoicePlayer,
    callback: LibrarySessionCallback,
    mainActivityIntentProvider: MainActivityIntentProvider,
    context: Context,
  ): MediaLibraryService.MediaLibrarySession {
    return MediaLibraryService.MediaLibrarySession.Builder(service, player, callback)
      .setSessionActivity(mainActivityIntentProvider.toCurrentBook())
      // Default pair; NotificationButtonsUpdater applies the user's choice as
      // soon as the service starts, so a default install keeps seek buttons.
      .setMediaButtonPreferences(notificationButtonPreferences(context, chapterButtons = false))
      .build()
  }
}

private fun ExoPlayer.updateAudioOffload(enabled: Boolean) {
  val mode = if (enabled) {
    TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
  } else {
    TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
  }
  trackSelectionParameters = trackSelectionParameters
    .buildUpon()
    .setAudioOffloadPreferences(
      TrackSelectionParameters.AudioOffloadPreferences.Builder()
        .setAudioOffloadMode(mode)
        .setIsGaplessSupportRequired(enabled)
        .setIsSpeedChangeSupportRequired(enabled)
        .build(),
    )
    .build()
}
