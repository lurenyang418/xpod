package app.xpod.playback

import android.content.Context
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import app.xpod.data.EpisodeEntity
import app.xpod.data.LOCAL_VIDEO_ID_PREFIX
import app.xpod.data.LocalMusicRepository
import app.xpod.data.LocalTrackEntity
import app.xpod.data.LocalVideoRepository
import app.xpod.data.MusicPlaybackSettings
import app.xpod.data.MusicRepeatMode
import app.xpod.data.PlaybackItem
import app.xpod.data.PlaybackMediaType
import app.xpod.data.PlaybackReference
import app.xpod.data.PlaybackRepository
import app.xpod.data.PodcastRepository
import app.xpod.data.SettingsRepository
import app.xpod.data.asPlaybackItem
import app.xpod.util.runCatchingCancellable
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class PlaybackStatus {
  Playing,
  Paused,
  Buffering,
  Ended,
  Error;

  val showsPauseAction: Boolean
    get() = this == Playing || this == Buffering
}

data class NowPlaying(
    val item: PlaybackItem,
    val status: PlaybackStatus,
    val speed: Float = 1f,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
) {
  val isPlaying: Boolean
    get() = status.showsPauseAction
}

data class PlaybackQueue(
    val items: List<PlaybackItem> = emptyList(),
    val currentMediaId: String? = null,
    val mediaType: PlaybackMediaType? = null,
)

@Singleton
class PlaybackController
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val playbackRepository: PlaybackRepository,
    private val podcasts: PodcastRepository,
    private val localMusic: LocalMusicRepository,
    private val localVideos: LocalVideoRepository,
    private val settings: SettingsRepository,
    @param:app.xpod.di.ApplicationScope private val scope: CoroutineScope,
) {
  private var progressJob: Job? = null
  private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
  val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()
  private val _queue = MutableStateFlow(PlaybackQueue())
  val queue: StateFlow<PlaybackQueue> = _queue.asStateFlow()
  private val _musicPlaybackSettings = MutableStateFlow(MusicPlaybackSettings())
  val musicPlaybackSettings: StateFlow<MusicPlaybackSettings> = _musicPlaybackSettings.asStateFlow()
  private val playbackMutationMutex = Mutex()
  private var restoredQueueApplied = false
  private val queueRestoreCompleted = CompletableDeferred<Unit>()
  private val musicPlaybackSettingsReady = CompletableDeferred<Unit>()

  init {
    scope.launch {
      queueRestoreCompleted.await()
      try {
        settings.musicPlaybackSettings
            .catch { Log.w("XPOD", "Unable to observe music playback settings", it) }
            .collect { playbackSettings ->
              updateMusicPlaybackSettings(playbackSettings)
              musicPlaybackSettingsReady.complete(Unit)
            }
      } finally {
        musicPlaybackSettingsReady.complete(Unit)
      }
    }
    scope.launch(Dispatchers.IO) {
      try {
        runCatchingCancellable {
              val state = playbackRepository.state()
              val mediaType =
                  PlaybackMediaType.fromStored(state?.mediaType ?: PlaybackMediaType.Podcast.name)
              val persistedItems = playbackRepository.queue(mediaType)
              val currentMediaId = state?.mediaId
              val persistedMediaIds = persistedItems.map { it.mediaId }
              val idsToResolve =
                  persistedMediaIds +
                      listOfNotNull(currentMediaId).filterNot {
                        it in persistedMediaIds
                      }
              val resolvedById =
                  idsToResolve
                      .mapNotNull { id ->
                        resolve(PlaybackReference(id, mediaType))?.let { it.id to it }
                      }
                      .toMap()
              val restored =
                  assembleRestoredQueue(persistedMediaIds, resolvedById, mediaType, currentMediaId)
              withContext(Dispatchers.Main.immediate) {
                playbackMutationMutex.withLock {
                  if (!restoredQueueApplied) {
                    _queue.value =
                        PlaybackQueue(restored.items, restored.currentMediaId, restored.mediaType)
                    if (restored.needsPersist) {
                      playbackRepository.replaceQueue(
                          mediaType,
                          restored.items.map(PlaybackItem::id),
                      )
                    }
                  }
                }
              }
            }
            .onFailure { Log.w("XPOD", "Unable to restore the playback queue", it) }
      } finally {
        queueRestoreCompleted.complete(Unit)
      }
    }
    scope.launch {
      queueRestoreCompleted.await()
      runCatchingCancellable {
            playbackMutationMutex.withLock { synchronizeActivePlayback(controller()) }
          }
          .onFailure { Log.w("XPOD", "Unable to synchronize active playback", it) }
    }
  }

  private val mediaControllerHolder =
      MediaControllerHolder(
          context,
          readInitialPlaybackState = { _queue.value.mediaType to _musicPlaybackSettings.value },
          sink =
              object : PlayerEventSink {
                override fun onPlayerEvents(player: MediaController, events: Player.Events) {
                  _nowPlaying.value = _nowPlaying.value?.copy(status = player.playbackStatus())
                  if (
                      events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) &&
                          _queue.value.mediaType == PlaybackMediaType.Podcast &&
                          shouldClearCompletedQueue(
                              player.playbackState,
                              player.currentMediaItemIndex,
                              player.mediaItemCount,
                          )
                  ) {
                    scope.launch {
                      playbackMutationMutex.withLock { clearCompletedQueue(player) }
                    }
                  }
                }

                override fun onPlaybackParametersChanged(
                    parameters: androidx.media3.common.PlaybackParameters
                ) {
                  _nowPlaying.value = _nowPlaying.value?.copy(speed = parameters.speed)
                }

                override fun onMediaItemTransition(
                    player: MediaController,
                    mediaItem: MediaItem?,
                    reason: Int,
                ) {
                  scope.launch {
                    playbackMutationMutex.withLock {
                      handleMediaItemTransition(player, mediaItem, reason)
                    }
                  }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                  if (isPlaying) startProgressUpdates()
                }

                override fun onControllerDisconnected() {
                  progressJob?.cancel()
                  progressJob = null
                  // A disconnect is a normal service teardown, not a playback failure: keep the
                  // last snapshot but show it as paused instead of flagging an error forever.
                  _nowPlaying.value = _nowPlaying.value?.copy(status = PlaybackStatus.Paused)
                }
              },
      )

  private suspend fun controller(): MediaController = mediaControllerHolder.controller()

  suspend fun play(episode: EpisodeEntity) {
    queueRestoreCompleted.await()
    playbackMutationMutex.withLock {
      restoredQueueApplied = true
      // Keep the podcast queue intact no matter which queue is currently active: playing an
      // episode moves it to the front (matching playQueueItem) or inserts it there, never
      // replaces the whole queue with a single item.
      val podcastQueue =
          if (_queue.value.mediaType == PlaybackMediaType.Podcast) {
            _queue.value.items
          } else {
            playbackRepository.queue(PlaybackMediaType.Podcast).mapNotNull { resolve(it) }
          }
      val queueIndex = podcastQueue.indexOfFirst { it.id == episode.id }
      val items =
          if (queueIndex >= 0) {
            podcastQueue.moveItemToFront(queueIndex)
          } else {
            listOf(episode.asPlaybackItem()) + podcastQueue
          }
      val podcastState = playbackRepository.state(PlaybackMediaType.Podcast)
      val startPositionMs = if (podcastState?.mediaId == episode.id) podcastState.positionMs else 0L
      startQueuePlayback(items, 0, startPositionMs = startPositionMs)
    }
  }

  suspend fun playMusic(tracks: List<LocalTrackEntity>, startTrackId: String) {
    queueRestoreCompleted.await()
    musicPlaybackSettingsReady.await()
    playbackMutationMutex.withLock {
      restoredQueueApplied = true
      val items = tracks.map(LocalTrackEntity::asPlaybackItem)
      val startIndex = items.indexOfFirst { it.id == startTrackId }.coerceAtLeast(0)
      startQueuePlayback(items, startIndex, _musicPlaybackSettings.value)
    }
  }

  suspend fun playQueueItem(mediaId: String) {
    queueRestoreCompleted.await()
    musicPlaybackSettingsReady.await()
    playbackMutationMutex.withLock {
      restoredQueueApplied = true
      val queue = _queue.value
      val index = queue.items.indexOfFirst { it.id == mediaId }
      if (index < 0) return@withLock
      if (queue.mediaType == PlaybackMediaType.Podcast) {
        startQueuePlayback(queue.items.moveItemToFront(index), 0)
      } else {
        startQueuePlayback(queue.items, index, _musicPlaybackSettings.value)
      }
    }
  }

  suspend fun playNext(episode: EpisodeEntity) {
    queueRestoreCompleted.await()
    playbackMutationMutex.withLock {
      restoredQueueApplied = true
      insertNext(episode.asPlaybackItem())
    }
  }

  suspend fun playNext(track: LocalTrackEntity) {
    queueRestoreCompleted.await()
    playbackMutationMutex.withLock {
      restoredQueueApplied = true
      insertNext(track.asPlaybackItem())
    }
  }

  private suspend fun insertNext(item: PlaybackItem) {
    if (_queue.value.mediaType != null && _queue.value.mediaType != item.mediaType) {
      addToInactiveQueue(item, next = true)
      return
    }
    val player = controller()
    ensurePlayerQueue(player)
    val index =
        if (player.mediaItemCount == 0) 0 else player.currentMediaItemIndex.coerceAtLeast(0) + 1
    insertIntoQueue(player, item, index)
  }

  suspend fun addToQueue(episode: EpisodeEntity) {
    queueRestoreCompleted.await()
    playbackMutationMutex.withLock {
      restoredQueueApplied = true
      addItemToQueue(episode.asPlaybackItem())
    }
  }

  suspend fun addToQueue(track: LocalTrackEntity) {
    queueRestoreCompleted.await()
    playbackMutationMutex.withLock {
      restoredQueueApplied = true
      addItemToQueue(track.asPlaybackItem())
    }
  }

  private suspend fun addItemToQueue(item: PlaybackItem) {
    if (_queue.value.mediaType != null && _queue.value.mediaType != item.mediaType) {
      addToInactiveQueue(item, next = false)
      return
    }
    val player = controller()
    ensurePlayerQueue(player)
    insertIntoQueue(player, item, _queue.value.items.size)
  }

  suspend fun removeFromQueue(mediaId: String) {
    queueRestoreCompleted.await()
    playbackMutationMutex.withLock {
      restoredQueueApplied = true
      val player = controller()
      ensurePlayerQueue(player)
      val queue = _queue.value
      val items = queue.items
      val mediaType = queue.mediaType ?: return@withLock
      val index = items.indexOfFirst { it.id == mediaId }
      if (index < 0) return@withLock
      val removingCurrent =
          mediaId == queue.currentMediaId || mediaId == _nowPlaying.value?.item?.id
      val updated = items.toMutableList().also { it.removeAt(index) }
      playbackRepository.replaceQueue(mediaType, updated.map { it.id })
      try {
        player.removeMediaItem(index)
      } catch (error: Throwable) {
        rollbackPersistedQueue(mediaType, items, error)
        throw error
      }
      val currentMediaId = player.currentMediaItem?.mediaId
      _queue.value = PlaybackQueue(updated, currentMediaId, mediaType)
      if (removingCurrent) {
        _nowPlaying.value =
            updated.firstOrNull { it.id == currentMediaId }?.let { nowPlayingSnapshot(player, it) }
      }
    }
  }

  suspend fun removeDeletedEpisodes(episodeIds: Set<String>) {
    if (episodeIds.isEmpty()) return
    queueRestoreCompleted.await()
    playbackMutationMutex.withLock {
      restoredQueueApplied = true
      val previous = _queue.value
      if (previous.mediaType != PlaybackMediaType.Podcast) {
        val stored = playbackRepository.queue(PlaybackMediaType.Podcast)
        playbackRepository.replaceQueue(
            PlaybackMediaType.Podcast,
            stored.map { it.mediaId }.filterNot { it in episodeIds },
        )
        return@withLock
      }
      val updated = previous.items.filterNot { it.id in episodeIds }
      var activePlayer: MediaController? = null
      runCatchingCancellable {
            controller().also { player ->
              activePlayer = player
              val indexes =
                  (0 until player.mediaItemCount).filter { index ->
                    player.getMediaItemAt(index).mediaId in episodeIds
                  }
              indexes.asReversed().forEach(player::removeMediaItem)
            }
          }
          .onFailure { error ->
            Log.w("XPOD", "Unable to remove deleted episodes from the active player", error)
            activePlayer?.let { player ->
              runCatching { player.clearMediaItems() }
                  .onFailure { Log.w("XPOD", "Unable to reset the active player", it) }
            }
          }
      val currentMediaId =
          activePlayer?.currentMediaItem?.mediaId?.takeIf { id -> updated.any { it.id == id } }
              ?: previous.currentMediaId?.takeIf { it !in episodeIds && activePlayer == null }
      _queue.value = PlaybackQueue(updated, currentMediaId, PlaybackMediaType.Podcast)
      if (_nowPlaying.value?.item?.id in episodeIds || currentMediaId == null) {
        _nowPlaying.value = currentMediaId?.let { id ->
          val item = updated.firstOrNull { it.id == id } ?: return@let null
          activePlayer?.let { nowPlayingSnapshot(it, item) }
        }
      }
      if (updated.isEmpty()) progressJob?.cancel()
    }
  }

  suspend fun removeMissingLocalTracks(availableTrackIds: Set<String>) {
    queueRestoreCompleted.await()
    playbackMutationMutex.withLock {
      val stored = playbackRepository.queue(PlaybackMediaType.Music)
      playbackRepository.replaceQueue(
          PlaybackMediaType.Music,
          stored.map { it.mediaId }.filter { it in availableTrackIds },
      )
      val previous = _queue.value
      if (previous.mediaType != PlaybackMediaType.Music) return@withLock
      val removedIds = previous.items.map(PlaybackItem::id).toSet() - availableTrackIds
      if (removedIds.isEmpty()) return@withLock
      restoredQueueApplied = true
      val player = controller()
      ensurePlayerQueue(player)
      val indexes =
          (0 until player.mediaItemCount).filter { index ->
            player.getMediaItemAt(index).mediaId in removedIds
          }
      indexes.asReversed().forEach(player::removeMediaItem)
      val updated = previous.items.filter { it.id in availableTrackIds }
      val currentMediaId =
          player.currentMediaItem?.mediaId?.takeIf { id -> updated.any { it.id == id } }
      _queue.value = PlaybackQueue(updated, currentMediaId, PlaybackMediaType.Music)
      if (_nowPlaying.value?.item?.id in removedIds) {
        _nowPlaying.value = currentMediaId?.let { id ->
          updated.firstOrNull { it.id == id }?.let { nowPlayingSnapshot(player, it) }
        }
      }
      if (updated.isEmpty()) {
        progressJob?.cancel()
        _nowPlaying.value = null
      }
    }
  }

  suspend fun clearQueue() {
    queueRestoreCompleted.await()
    playbackMutationMutex.withLock {
      restoredQueueApplied = true
      clearQueue(controller())
    }
  }

  suspend fun moveQueueItem(fromIndex: Int, toIndex: Int) {
    queueRestoreCompleted.await()
    playbackMutationMutex.withLock {
      val queue = _queue.value
      val items = queue.items
      val mediaType = queue.mediaType ?: return@withLock
      if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex)
          return@withLock
      val currentIndex = items.indexOfFirst { it.id == queue.currentMediaId }
      if (
          mediaType == PlaybackMediaType.Podcast &&
              currentIndex >= 0 &&
              (fromIndex == currentIndex || toIndex <= currentIndex)
      )
          return@withLock
      restoredQueueApplied = true
      val player = controller()
      ensurePlayerQueue(player)
      val updated = items.toMutableList().also { it.add(toIndex, it.removeAt(fromIndex)) }
      playbackRepository.replaceQueue(mediaType, updated.map { it.id })
      try {
        player.moveMediaItem(fromIndex, toIndex)
      } catch (error: Throwable) {
        rollbackPersistedQueue(mediaType, items, error)
        throw error
      }
      _queue.value = PlaybackQueue(updated, player.currentMediaItem?.mediaId, mediaType)
    }
  }

  suspend fun toggle() {
    queueRestoreCompleted.await()
    musicPlaybackSettingsReady.await()
    playbackMutationMutex.withLock {
      controller().let { player ->
        prepareRestoredPlayerIfNeeded(player)
        when {
          player.playbackState == Player.STATE_ENDED -> {
            player.seekToDefaultPosition()
            player.prepare()
            player.play()
          }
          player.playerError != null -> {
            player.prepare()
            player.play()
          }
          player.playWhenReady -> player.pause()
          else -> player.play()
        }
        _nowPlaying.value = _nowPlaying.value?.copy(status = player.playbackStatus())
      }
    }
  }

  suspend fun pause() = playbackMutationMutex.withLock {
    controller().pause()
  }

  suspend fun seekTo(positionMs: Long) {
    queueRestoreCompleted.await()
    musicPlaybackSettingsReady.await()
    playbackMutationMutex.withLock {
      controller().let { player ->
        prepareRestoredPlayerIfNeeded(player)
        player.seekTo(positionMs)
        updateProgress(player)
      }
    }
  }

  suspend fun seekBy(deltaMs: Long) {
    queueRestoreCompleted.await()
    musicPlaybackSettingsReady.await()
    playbackMutationMutex.withLock {
      controller().let { player ->
        prepareRestoredPlayerIfNeeded(player)
        player.seekTo((player.currentPosition + deltaMs).coerceAtLeast(0L))
        updateProgress(player)
      }
    }
  }

  suspend fun setSpeed(speed: Float) = playbackMutationMutex.withLock {
    if (_queue.value.mediaType == PlaybackMediaType.Music) return@withLock
    settings.setDefaultSpeed(speed)
    controller().setPlaybackSpeed(speed)
    _nowPlaying.value = _nowPlaying.value?.copy(speed = speed)
  }

  suspend fun toggleMusicShuffle() {
    musicPlaybackSettingsReady.await()
    playbackMutationMutex.withLock {
      val shuffleEnabled = settings.toggleMusicShuffle()
      updateMusicPlaybackSettings(
          _musicPlaybackSettings.value.copy(shuffleEnabled = shuffleEnabled)
      )
    }
  }

  suspend fun cycleMusicRepeatMode() {
    musicPlaybackSettingsReady.await()
    playbackMutationMutex.withLock {
      val repeatMode = settings.cycleMusicRepeatMode()
      updateMusicPlaybackSettings(_musicPlaybackSettings.value.copy(repeatMode = repeatMode))
    }
  }

  suspend fun skipToNext() {
    queueRestoreCompleted.await()
    musicPlaybackSettingsReady.await()
    playbackMutationMutex.withLock {
      controller().let { player ->
        prepareRestoredPlayerIfNeeded(player)
        if (player.hasNextMediaItem()) {
          player.seekToNextMediaItem()
          player.play()
        }
      }
    }
  }

  suspend fun skipToPrevious() {
    queueRestoreCompleted.await()
    musicPlaybackSettingsReady.await()
    playbackMutationMutex.withLock {
      controller().let { player ->
        prepareRestoredPlayerIfNeeded(player)
        if (player.currentPosition > 3_000L || !player.hasPreviousMediaItem()) {
          player.seekTo(0L)
        } else {
          player.seekToPreviousMediaItem()
        }
        player.play()
      }
    }
  }

  private suspend fun startQueuePlayback(
      items: List<PlaybackItem>,
      startIndex: Int,
      musicSettings: MusicPlaybackSettings = MusicPlaybackSettings(),
      startPositionMs: Long = 0L,
  ) {
    if (items.isEmpty()) return
    val mediaType = items.first().mediaType
    require(items.all { it.mediaType == mediaType }) { "Playback queues cannot mix media types" }
    val player = controller()
    if (_queue.value.mediaType != null && _queue.value.mediaType != mediaType) {
      persistActivePlayback(player)
    }
    val speed = if (mediaType == PlaybackMediaType.Podcast) settings.defaultSpeed.first() else 1f
    val previous =
        _queue.value.takeIf { it.mediaType == mediaType }?.items
            ?: playbackRepository.queue(mediaType).mapNotNull { resolve(it) }
    playbackRepository.replaceQueue(mediaType, items.map { it.id })
    try {
      player.setMediaItems(
          items.map(::mediaItem),
          startIndex.coerceIn(items.indices),
          startPositionMs.coerceAtLeast(0L),
      )
      applyPlaybackSettings(player, mediaType, musicSettings)
      player.setPlaybackSpeed(speed)
      player.prepare()
      player.play()
    } catch (error: Throwable) {
      rollbackPersistedQueue(mediaType, previous, error)
      throw error
    }
    val item = items[startIndex.coerceIn(items.indices)]
    _nowPlaying.value = nowPlayingSnapshot(player, item)
    _queue.value = PlaybackQueue(items, item.id, mediaType)
    startProgressUpdates()
  }

  private suspend fun persistActivePlayback(player: MediaController) {
    val currentMediaItem = player.currentMediaItem ?: return
    val mediaType = PlaybackMediaType.fromMediaId(currentMediaItem.mediaId)
    if (_queue.value.items.none { it.id == currentMediaItem.mediaId }) return
    playbackRepository.save(
        mediaId = currentMediaItem.mediaId,
        mediaType = mediaType,
        positionMs = player.currentPosition,
        speed = player.playbackParameters.speed,
    )
  }

  private suspend fun prepareRestoredPlayerIfNeeded(player: MediaController) {
    if (player.mediaItemCount > 0 || _queue.value.items.isEmpty()) return
    restoredQueueApplied = true
    ensurePlayerQueue(player)
    val queue = _queue.value
    val mediaType = queue.mediaType ?: queue.items.first().mediaType
    val speed = if (mediaType == PlaybackMediaType.Podcast) settings.defaultSpeed.first() else 1f
    applyPlaybackSettings(player, mediaType, _musicPlaybackSettings.value)
    player.setPlaybackSpeed(speed)
    player.prepare()
    val currentItem =
        player.currentMediaItem?.mediaId?.let { id -> queue.items.firstOrNull { it.id == id } }
            ?: queue.items.firstOrNull { it.id == queue.currentMediaId }
            ?: queue.items.first()
    _queue.value = queue.copy(currentMediaId = currentItem.id, mediaType = mediaType)
    _nowPlaying.value = nowPlayingSnapshot(player, currentItem)
  }

  private suspend fun synchronizeActivePlayback(player: MediaController) {
    val currentMediaItem = player.currentMediaItem ?: return
    val mediaId = currentMediaItem.mediaId
    val queue = _queue.value
    val existingItem = queue.items.firstOrNull { it.id == mediaId }
    if (existingItem != null) {
      _queue.value = queue.copy(currentMediaId = mediaId, mediaType = existingItem.mediaType)
      _nowPlaying.value = nowPlayingSnapshot(player, existingItem)
    } else {
      val (rebuiltQueue, currentItem) = rebuildQueueFromPlayer(player, currentMediaItem)
      restoredQueueApplied = true
      _queue.value = rebuiltQueue
      _nowPlaying.value = nowPlayingSnapshot(player, currentItem)
    }
    startProgressUpdates()
  }

  private suspend fun rebuildQueueFromPlayer(
      player: MediaController,
      currentMediaItem: MediaItem,
  ): Pair<PlaybackQueue, PlaybackItem> {
    val playerItems = (0 until player.mediaItemCount).map(player::getMediaItemAt)
    val items =
        if (playerItems.isNotEmpty()) {
          playerItems.map { resolvePlayerItem(it) }
        } else {
          listOf(resolvePlayerItem(currentMediaItem))
        }
    val currentItem =
        items.firstOrNull { it.id == currentMediaItem.mediaId }
            ?: resolvePlayerItem(currentMediaItem)
    val finalItems = if (items.any { it.id == currentItem.id }) items else items + currentItem
    return PlaybackQueue(finalItems, currentItem.id, currentItem.mediaType) to currentItem
  }

  private suspend fun resolvePlayerItem(mediaItem: MediaItem): PlaybackItem {
    val mediaId = mediaItem.mediaId
    val mediaType = PlaybackMediaType.fromMediaId(mediaId)
    return resolve(PlaybackReference(mediaId, mediaType)) ?: fallbackPlaybackItem(mediaItem)
  }

  private fun updateMusicPlaybackSettings(playbackSettings: MusicPlaybackSettings) {
    if (_musicPlaybackSettings.value == playbackSettings) return
    _musicPlaybackSettings.value = playbackSettings
    if (_queue.value.mediaType == PlaybackMediaType.Music) {
      mediaControllerHolder.connected?.let {
        applyPlaybackSettings(it, PlaybackMediaType.Music, playbackSettings)
      }
    }
  }

  private suspend fun handleMediaItemTransition(
      player: MediaController,
      mediaItem: MediaItem?,
      reason: Int,
  ) {
    if (mediaItem == null) {
      _nowPlaying.value = null
      _queue.value = _queue.value.copy(currentMediaId = null)
      return
    }
    val queue = _queue.value
    val itemIndex = queue.items.indexOfFirst { it.id == mediaItem.mediaId }
    if (itemIndex < 0) {
      val (rebuiltQueue, currentItem) = rebuildQueueFromPlayer(player, mediaItem)
      restoredQueueApplied = true
      _queue.value = rebuiltQueue
      _nowPlaying.value = nowPlayingSnapshot(player, currentItem)
      startProgressUpdates()
      return
    }
    val item = queue.items[itemIndex]
    val requestedAction =
        if (queue.mediaType == PlaybackMediaType.Music) QueueTransitionAction.Keep
        else queueTransitionAction(reason, itemIndex)
    val playerIndex = player.currentMediaItemIndex
    val appliedAction = applyPlayerTransitionAction(player, requestedAction, playerIndex)
    val items = queue.items.applyTransition(appliedAction, itemIndex)
    _nowPlaying.value = nowPlayingSnapshot(player, item)
    _queue.value = PlaybackQueue(items, item.id, item.mediaType)
    startProgressUpdates()
    if (appliedAction != QueueTransitionAction.Keep) persistQueueSafely(item.mediaType, items)
  }

  private suspend fun clearCompletedQueue(player: MediaController) {
    if (
        !shouldClearCompletedQueue(
            player.playbackState,
            player.currentMediaItemIndex,
            player.mediaItemCount,
        )
    ) {
      return
    }
    restoredQueueApplied = true
    runCatchingCancellable { clearQueue(player) }
        .onFailure { Log.w("XPOD", "Unable to clear completed playback queue", it) }
  }

  private suspend fun clearQueue(player: MediaController) {
    val queue = _queue.value
    val mediaType = queue.mediaType ?: return
    val previous = queue.items
    playbackRepository.replaceQueue(mediaType, emptyList())
    try {
      player.clearMediaItems()
    } catch (error: Throwable) {
      rollbackPersistedQueue(mediaType, previous, error)
      throw error
    }
    progressJob?.cancel()
    _queue.value = PlaybackQueue()
    _nowPlaying.value = null
  }

  private fun applyPlayerTransitionAction(
      player: MediaController,
      action: QueueTransitionAction,
      playerIndex: Int,
  ): QueueTransitionAction {
    if (action == QueueTransitionAction.Keep || playerIndex <= 0) return action
    if (!player.isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS)) {
      Log.w("XPOD", "Unable to reorder playback queue: command unavailable")
      return QueueTransitionAction.Keep
    }
    return runCatching {
          when (action) {
            QueueTransitionAction.Keep -> Unit
            QueueTransitionAction.ConsumeEarlier -> player.removeMediaItems(0, playerIndex)
            QueueTransitionAction.PromoteCurrent -> player.moveMediaItem(playerIndex, 0)
          }
          action
        }
        .getOrElse {
          Log.w("XPOD", "Unable to reorder playback queue", it)
          QueueTransitionAction.Keep
        }
  }

  private fun nowPlayingSnapshot(
      player: MediaController,
      item: PlaybackItem,
  ): NowPlaying =
      NowPlaying(
          item = item,
          status = player.playbackStatus(),
          speed = player.playbackParameters.speed,
          positionMs = player.currentPosition.coerceAtLeast(0L),
          durationMs = playbackDuration(player.duration, item.durationMs),
      )

  private suspend fun persistQueueSafely(
      mediaType: PlaybackMediaType,
      items: List<PlaybackItem>,
  ) {
    runCatchingCancellable {
          playbackRepository.replaceQueue(mediaType, items.map(PlaybackItem::id))
        }
        .onFailure { Log.w("XPOD", "Unable to persist playback queue", it) }
  }

  private suspend fun rollbackPersistedQueue(
      mediaType: PlaybackMediaType,
      items: List<PlaybackItem>,
      originalError: Throwable,
  ) {
    runCatchingCancellable {
          playbackRepository.replaceQueue(mediaType, items.map(PlaybackItem::id))
        }
        .onFailure {
          originalError.addSuppressed(it)
          Log.w("XPOD", "Unable to roll back playback queue", it)
        }
  }

  private fun startProgressUpdates() {
    progressJob?.cancel()
    progressJob = scope.launch {
      while (isActive) {
        val player = mediaControllerHolder.connected
        if (player == null || !player.isPlaying) return@launch
        updateProgress(player)
        delay(PROGRESS_POLL_INTERVAL_MS)
      }
    }
  }

  private fun updateProgress(player: MediaController) {
    val current = _nowPlaying.value ?: return
    val positionMs = player.currentPosition.coerceAtLeast(0L)
    val durationMs = playbackDuration(player.duration, current.item.durationMs)
    if (current.positionMs == positionMs && current.durationMs == durationMs) return
    _nowPlaying.value = current.copy(positionMs = positionMs, durationMs = durationMs)
  }

  private suspend fun insertIntoQueue(
      player: MediaController,
      item: PlaybackItem,
      requestedIndex: Int,
  ) {
    val queue = _queue.value
    val mediaType = queue.mediaType ?: item.mediaType
    require(mediaType == item.mediaType) { "Playback queues cannot mix media types" }
    val current = queue.items
    if (current.any { it.id == item.id }) return
    val index = requestedIndex.coerceIn(0, current.size)
    val updated = current.toMutableList().also { it.add(index, item) }
    playbackRepository.replaceQueue(mediaType, updated.map { it.id })
    try {
      player.addMediaItem(index, mediaItem(item))
    } catch (error: Throwable) {
      rollbackPersistedQueue(mediaType, current, error)
      throw error
    }
    _queue.value = PlaybackQueue(updated, player.currentMediaItem?.mediaId, mediaType)
  }

  private suspend fun ensurePlayerQueue(player: MediaController) {
    val items = _queue.value.items
    val playerIds = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }
    if (playerIds == items.map { it.id }) return
    if (items.isEmpty()) {
      player.clearMediaItems()
      return
    }
    val startIndex =
        items.indexOfFirst { it.id == _queue.value.currentMediaId }.takeIf { it >= 0 } ?: 0
    // Editing a restored-but-not-yet-played queue must not reset the listening position:
    // seed it from the live player when it already holds the item, otherwise from the
    // persisted playback state.
    val startItem = items[startIndex]
    val startPositionMs =
        if (player.currentMediaItem?.mediaId == startItem.id) {
          player.currentPosition
        } else {
          _queue.value.mediaType
              ?.let { mediaType -> playbackRepository.state(mediaType) }
              ?.takeIf { it.mediaId == startItem.id }
              ?.positionMs ?: 0L
        }
    player.setMediaItems(items.map(::mediaItem), startIndex, startPositionMs.coerceAtLeast(0L))
  }

  private suspend fun addToInactiveQueue(item: PlaybackItem, next: Boolean) {
    val references = playbackRepository.queue(item.mediaType)
    val items = references.mapNotNull { resolve(it) }.filterNot { it.id == item.id }.toMutableList()
    val currentId = playbackRepository.state(item.mediaType)?.mediaId
    val index =
        if (next) {
          items.indexOfFirst { it.id == currentId }.takeIf { it >= 0 }?.plus(1) ?: 0
        } else {
          items.size
        }
    items.add(index.coerceIn(0, items.size), item)
    playbackRepository.replaceQueue(item.mediaType, items.map(PlaybackItem::id))
  }

  private suspend fun resolve(reference: PlaybackReference): PlaybackItem? =
      when (reference.mediaType) {
        PlaybackMediaType.Podcast -> podcasts.episode(reference.mediaId)?.asPlaybackItem()
        PlaybackMediaType.Music -> localMusic.track(reference.mediaId)?.asPlaybackItem()
        PlaybackMediaType.Video ->
            localVideos
                .video(reference.mediaId.removePrefix(LOCAL_VIDEO_ID_PREFIX))
                ?.asPlaybackItem()
      }

  private fun mediaItem(item: PlaybackItem) =
      MediaItem.Builder()
          .setMediaId(item.id)
          .setUri(item.uri)
          .setMediaMetadata(
              MediaMetadata.Builder()
                  .setTitle(item.title)
                  .setArtist(item.subtitle)
                  .setArtworkUri(item.artworkUri?.let(android.net.Uri::parse))
                  .setDurationMs(item.durationMs)
                  .build()
          )
          .build()
}

internal fun applyPlaybackSettings(
    player: Player,
    mediaType: PlaybackMediaType?,
    settings: MusicPlaybackSettings = MusicPlaybackSettings(),
) {
  val musicSettings = settings.takeIf { mediaType == PlaybackMediaType.Music }
  player.shuffleModeEnabled = musicSettings?.shuffleEnabled == true
  player.repeatMode = musicSettings?.repeatMode.toPlayerRepeatMode()
}

internal fun MusicRepeatMode?.toPlayerRepeatMode(): Int =
    when (this) {
      MusicRepeatMode.All -> Player.REPEAT_MODE_ALL
      MusicRepeatMode.One -> Player.REPEAT_MODE_ONE
      MusicRepeatMode.Off,
      null -> Player.REPEAT_MODE_OFF
    }

internal fun Int.toMusicRepeatMode(): MusicRepeatMode =
    when (this) {
      Player.REPEAT_MODE_ALL -> MusicRepeatMode.All
      Player.REPEAT_MODE_ONE -> MusicRepeatMode.One
      else -> MusicRepeatMode.Off
    }

internal fun fallbackPlaybackItem(mediaItem: MediaItem): PlaybackItem {
  val mediaId = mediaItem.mediaId
  val metadata = mediaItem.mediaMetadata
  return PlaybackItem(
      id = mediaId,
      mediaType = PlaybackMediaType.fromMediaId(mediaId),
      title = metadata.title?.toString().orEmpty().ifBlank { mediaId },
      subtitle = metadata.artist?.toString().orEmpty(),
      uri = mediaItem.localConfiguration?.uri?.toString().orEmpty(),
      artworkUri = metadata.artworkUri?.toString(),
      durationMs = metadata.durationMs?.takeIf { it > 0L },
  )
}

internal fun playbackDuration(playerDurationMs: Long, itemDurationMs: Long?): Long =
    playerDurationMs.takeIf { it > 0L } ?: itemDurationMs?.takeIf { it > 0L } ?: 0L

private const val PROGRESS_POLL_INTERVAL_MS = 500L
