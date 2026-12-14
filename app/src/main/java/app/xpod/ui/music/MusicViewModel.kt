package app.xpod.ui.music

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.xpod.R
import app.xpod.data.LOCAL_MUSIC_MEDIA_SOURCE
import app.xpod.data.LocalMusicRepository
import app.xpod.data.LocalTrackEntity
import app.xpod.data.MusicDeleteResult
import app.xpod.data.appendRelativePath
import app.xpod.playback.PlaybackController
import app.xpod.ui.shared.StatusSeverity
import app.xpod.ui.shared.UiStatus
import app.xpod.util.runCatchingCancellable
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class MusicFolder(
    val path: String,
    val name: String,
    val trackCount: Int,
)

sealed interface MusicDeleteTarget {
  data class Track(val track: LocalTrackEntity) : MusicDeleteTarget

  data class Folder(val folder: MusicFolder) : MusicDeleteTarget
}

data class MusicUiState(
    val tracks: List<LocalTrackEntity> = emptyList(),
    val visibleTracks: List<LocalTrackEntity> = emptyList(),
    val visibleFolders: List<MusicFolder> = emptyList(),
    val playbackTracks: List<LocalTrackEntity> = emptyList(),
    val currentFolderPath: String = "",
    val selectedTreeUri: String? = null,
    val isGlobalSource: Boolean = false,
    val hasAudioPermission: Boolean = false,
    val query: String = "",
    val isScanning: Boolean = false,
    val deleteTarget: MusicDeleteTarget? = null,
)

internal data class MusicFolderContents(
    val currentFolderPath: String,
    val folders: List<MusicFolder>,
    val directTracks: List<LocalTrackEntity>,
    val playbackTracks: List<LocalTrackEntity>,
)

@HiltViewModel
class MusicViewModel
@Inject
constructor(
    private val localMusic: LocalMusicRepository,
    private val player: PlaybackController,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
  private val musicQuery = MutableStateFlow("")
  private val musicFolderPath = MutableStateFlow("")
  private val musicScanning = MutableStateFlow(false)
  private val audioPermission = MutableStateFlow(localMusic.hasAudioPermission())
  private val deleteTarget = MutableStateFlow<MusicDeleteTarget?>(null)
  private var musicScanJob: Job? = null
  private var pendingDeleteTracks: List<LocalTrackEntity> = emptyList()
  private var automaticScanStarted = false
  private var automaticAudioPermissionRequested = false
  private val deleteRequests = Channel<IntentSender>(Channel.BUFFERED)
  val musicDeleteRequests = deleteRequests.receiveAsFlow()
  private val _status = MutableStateFlow<UiStatus?>(null)
  val status: StateFlow<UiStatus?> = _status

  val musicState: StateFlow<MusicUiState> =
      combine(
              localMusic.tracks,
              localMusic.treeUri,
              musicQuery,
              musicScanning,
              musicFolderPath,
              audioPermission,
              deleteTarget,
          ) { values ->
            @Suppress("UNCHECKED_CAST") val tracks = values[0] as List<LocalTrackEntity>
            val treeUri = values[1] as String?
            val query = values[2] as String
            val scanning = values[3] as Boolean
            val requestedFolderPath = values[4] as String
            val hasAudioPermission = values[5] as Boolean
            val activeDeleteTarget = values[6] as MusicDeleteTarget?
            val normalizedQuery = query.trim()
            val folderContents = musicFolderContents(tracks, requestedFolderPath)
            val searchTracks =
                if (normalizedQuery.isBlank()) {
                  emptyList()
                } else {
                  tracks.filter {
                    it.title.contains(normalizedQuery, ignoreCase = true) ||
                        it.artist.contains(normalizedQuery, ignoreCase = true) ||
                        it.album.contains(normalizedQuery, ignoreCase = true)
                  }
                }
            MusicUiState(
                tracks = tracks,
                visibleTracks =
                    if (normalizedQuery.isBlank()) folderContents.directTracks else searchTracks,
                visibleFolders =
                    if (normalizedQuery.isBlank()) folderContents.folders else emptyList(),
                playbackTracks =
                    if (normalizedQuery.isBlank()) folderContents.playbackTracks else searchTracks,
                currentFolderPath = folderContents.currentFolderPath,
                selectedTreeUri = treeUri,
                isGlobalSource = treeUri == LOCAL_MUSIC_MEDIA_SOURCE,
                hasAudioPermission = hasAudioPermission,
                query = query,
                isScanning = scanning,
                deleteTarget = activeDeleteTarget,
            )
          }
          .stateIn(
              viewModelScope,
              SharingStarted.WhileSubscribed(5_000),
              MusicUiState(),
          )

  fun dismissStatus() {
    _status.value = null
  }

  /** Returns true only for the first automatic permission prompt in this ViewModel lifetime. */
  fun shouldRequestAutomaticAudioPermission(): Boolean {
    if (automaticAudioPermissionRequested) return false
    automaticAudioPermissionRequested = true
    return true
  }

  fun onMusicScreenVisible() {
    audioPermission.value = localMusic.hasAudioPermission()
    if (!audioPermission.value || musicScanJob?.isActive == true || automaticScanStarted) return
    musicScanJob = viewModelScope.launch {
      val source = localMusic.sourceValue()
      if (shouldStartAutomaticMusicScan(source)) {
        automaticScanStarted = true
        scanGlobalMusic()
      } else {
        musicScanJob = null
      }
    }
  }

  fun onAudioPermissionResult(granted: Boolean) {
    audioPermission.value = granted && localMusic.hasAudioPermission()
    if (audioPermission.value) startGlobalScan()
  }

  fun startGlobalScan() {
    audioPermission.value = localMusic.hasAudioPermission()
    if (!audioPermission.value || musicScanJob?.isActive == true) return
    automaticScanStarted = true
    musicScanJob = viewModelScope.launch { scanGlobalMusic() }
  }

  fun selectMusicFolder(uri: Uri) {
    if (musicScanJob?.isActive == true) return
    musicScanJob = viewModelScope.launch {
      scanSelectedMusicFolder(uri)
    }
  }

  private suspend fun scanSelectedMusicFolder(uri: Uri) {
    musicScanning.value = true
    try {
      runCatchingCancellable { localMusic.selectTree(uri) }
          .fold(
              { count ->
                musicFolderPath.value = ""
                musicQuery.value = ""
                runCatchingCancellable {
                      player.removeMissingLocalTracks(localMusic.trackIds())
                    }
                    .onFailure { Log.w("XPOD", "Unable to clean the local music queue", it) }
                _status.value =
                    UiStatus(
                        context.resources.getQuantityString(
                            R.plurals.local_tracks_scanned,
                            count,
                            count,
                        )
                    )
              },
              {
                Log.w("XPOD", "Unable to scan the selected music folder", it)
                _status.value =
                    UiStatus(
                        context.getString(R.string.local_music_scan_failed),
                        StatusSeverity.Error,
                    )
              },
          )
    } finally {
      musicScanning.value = false
      musicScanJob = null
    }
  }

  private suspend fun scanGlobalMusic() {
    musicScanning.value = true
    try {
      runCatchingCancellable { localMusic.enableGlobalScan() }
          .fold(
              { count ->
                musicFolderPath.value = ""
                musicQuery.value = ""
                runCatchingCancellable {
                      player.removeMissingLocalTracks(localMusic.trackIds())
                    }
                    .onFailure { Log.w("XPOD", "Unable to clean the local music queue", it) }
                _status.value =
                    UiStatus(
                        context.resources.getQuantityString(
                            R.plurals.local_tracks_scanned,
                            count,
                            count,
                        )
                    )
              },
              {
                automaticScanStarted = false
                Log.w("XPOD", "Unable to scan global music", it)
                _status.value =
                    UiStatus(
                        context.getString(R.string.local_music_scan_failed),
                        StatusSeverity.Error,
                    )
              },
          )
    } finally {
      musicScanning.value = false
      musicScanJob = null
    }
  }

  fun refreshLocalMusic() {
    if (musicScanJob?.isActive == true) return
    musicScanJob = viewModelScope.launch {
      refreshSelectedMusicFolder()
    }
  }

  private suspend fun refreshSelectedMusicFolder() {
    musicScanning.value = true
    try {
      runCatchingCancellable { localMusic.refresh() }
          .fold(
              { count ->
                runCatchingCancellable {
                      player.removeMissingLocalTracks(localMusic.trackIds())
                    }
                    .onFailure { Log.w("XPOD", "Unable to clean the local music queue", it) }
                _status.value =
                    UiStatus(
                        context.resources.getQuantityString(
                            R.plurals.local_tracks_scanned,
                            count,
                            count,
                        )
                    )
              },
              {
                Log.w("XPOD", "Unable to refresh local music", it)
                _status.value =
                    UiStatus(
                        context.getString(R.string.local_music_scan_failed),
                        StatusSeverity.Error,
                    )
              },
          )
    } finally {
      musicScanning.value = false
      musicScanJob = null
    }
  }

  fun cancelLocalMusicScan() {
    if (musicScanJob?.isActive != true) return
    musicScanJob?.cancel()
    _status.value = UiStatus(context.getString(R.string.local_music_scan_cancelled))
  }

  fun setMusicQuery(query: String) {
    musicQuery.value = query
  }

  fun openMusicFolder(path: String) {
    musicFolderPath.value = normalizeMusicPath(path)
    musicQuery.value = ""
  }

  fun playMusic(tracks: List<LocalTrackEntity>, startTrackId: String) = viewModelScope.launch {
    runCatchingCancellable { player.playMusic(tracks, startTrackId) }
        .onFailure {
          _status.value =
              UiStatus(context.getString(R.string.could_not_start_playback), StatusSeverity.Error)
        }
  }

  fun playMusicNext(track: LocalTrackEntity) = viewModelScope.launch {
    runCatchingCancellable { player.playNext(track) }
        .onSuccess { _status.value = UiStatus(context.getString(R.string.added_next)) }
        .onFailure {
          _status.value =
              UiStatus(context.getString(R.string.could_not_update_queue), StatusSeverity.Error)
        }
  }

  fun addMusicToQueue(track: LocalTrackEntity) = viewModelScope.launch {
    runCatchingCancellable { player.addToQueue(track) }
        .onSuccess { _status.value = UiStatus(context.getString(R.string.added_to_queue)) }
        .onFailure {
          _status.value =
              UiStatus(context.getString(R.string.could_not_update_queue), StatusSeverity.Error)
        }
  }

  fun requestDeleteTrackConfirmation(track: LocalTrackEntity) {
    deleteTarget.value = MusicDeleteTarget.Track(track)
  }

  fun requestDeleteFolderConfirmation(folder: MusicFolder) {
    deleteTarget.value = MusicDeleteTarget.Folder(folder)
  }

  fun dismissDeleteConfirmation() {
    deleteTarget.value = null
  }

  fun confirmDelete() {
    val target = deleteTarget.value ?: return
    deleteTarget.value = null
    when (target) {
      is MusicDeleteTarget.Track -> deleteTrack(target.track)
      is MusicDeleteTarget.Folder -> deleteFolder(target.folder.path)
    }
  }

  fun deleteTrack(track: LocalTrackEntity) {
    requestDeleteTracks(listOf(track))
  }

  fun deleteFolder(path: String) {
    requestDeleteTracks(tracksInMusicFolder(musicState.value.tracks, path))
  }

  fun onDeleteConfirmationResult(approved: Boolean) {
    val tracks = pendingDeleteTracks
    pendingDeleteTracks = emptyList()
    if (!approved || tracks.isEmpty()) return
    viewModelScope.launch {
      runCatchingCancellable {
            localMusic.refresh()
            runCatchingCancellable { player.removeMissingLocalTracks(localMusic.trackIds()) }
                .onFailure { Log.w("XPOD", "Unable to clean the local music queue", it) }
          }
          .onSuccess { _status.value = UiStatus(context.getString(R.string.music_deleted)) }
          .onFailure {
            Log.w("XPOD", "Unable to refresh local music after deletion", it)
            _status.value =
                UiStatus(context.getString(R.string.music_delete_failed), StatusSeverity.Error)
          }
    }
  }

  private fun requestDeleteTracks(tracks: List<LocalTrackEntity>) {
    if (tracks.isEmpty()) return
    viewModelScope.launch {
      runCatchingCancellable { localMusic.deleteTracks(tracks) }
          .onSuccess { result ->
            when (result) {
              MusicDeleteResult.Completed -> {
                runCatchingCancellable {
                      localMusic.refresh()
                      runCatchingCancellable {
                            player.removeMissingLocalTracks(localMusic.trackIds())
                          }
                          .onFailure { Log.w("XPOD", "Unable to clean the local music queue", it) }
                    }
                    .onSuccess {
                      _status.value = UiStatus(context.getString(R.string.music_deleted))
                    }
                    .onFailure {
                      Log.w("XPOD", "Unable to refresh local music after deletion", it)
                      _status.value =
                          UiStatus(
                              context.getString(R.string.music_delete_failed),
                              StatusSeverity.Error,
                          )
                    }
              }
              is MusicDeleteResult.NeedsUserConfirmation -> {
                pendingDeleteTracks = tracks
                deleteRequests.trySend(result.intentSender)
              }
            }
          }
          .onFailure {
            Log.w("XPOD", "Unable to delete local music", it)
            _status.value =
                UiStatus(context.getString(R.string.music_delete_failed), StatusSeverity.Error)
          }
    }
  }

  override fun onCleared() {
    deleteRequests.close()
  }
}

internal fun tracksInMusicFolder(
    tracks: List<LocalTrackEntity>,
    path: String,
): List<LocalTrackEntity> {
  val normalizedPath = normalizeMusicPath(path)
  if (normalizedPath.isBlank()) return emptyList()
  val prefix = "$normalizedPath/"
  return tracks.filter { track ->
    val trackPath = normalizeMusicPath(track.relativePath)
    trackPath == normalizedPath || trackPath.startsWith(prefix)
  }
}

internal fun shouldStartAutomaticMusicScan(source: String?): Boolean = source == null

internal fun musicFolderContents(
    tracks: List<LocalTrackEntity>,
    requestedFolderPath: String,
): MusicFolderContents {
  val normalizedTracks = tracks.map { it to normalizeMusicPath(it.relativePath) }
  val requestedPath = normalizeMusicPath(requestedFolderPath)
  val requestedPrefix = if (requestedPath.isBlank()) "" else "$requestedPath/"
  val requestedPathExists =
      requestedPath.isBlank() ||
          normalizedTracks.any { (_, path) ->
            path == requestedPath || path.startsWith(requestedPrefix)
          }
  val currentPath = if (requestedPathExists) requestedPath else ""

  val prefix = if (currentPath.isBlank()) "" else "$currentPath/"
  val directTracks =
      normalizedTracks.filter { (_, path) -> path == currentPath }.map { (track, _) -> track }
  val playbackTracks =
      normalizedTracks
          .filter { (_, path) ->
            currentPath.isBlank() || path == currentPath || path.startsWith(prefix)
          }
          .map { (track, _) -> track }

  val childPaths = linkedSetOf<String>()
  normalizedTracks.forEach { (_, path) ->
    if (path == currentPath) return@forEach
    if (currentPath.isNotBlank() && !path.startsWith(prefix)) return@forEach
    val remainder = if (currentPath.isBlank()) path else path.removePrefix(prefix)
    if (remainder.isBlank()) return@forEach
    val childName = remainder.substringBefore('/')
    childPaths += appendRelativePath(currentPath, childName)
  }

  val folders =
      childPaths
          .sortedBy { it.substringAfterLast('/').lowercase(Locale.ROOT) }
          .map { path ->
            val folderPrefix = "$path/"
            MusicFolder(
                path = path,
                name = path.substringAfterLast('/'),
                trackCount =
                    normalizedTracks.count { (_, trackPath) ->
                      trackPath == path || trackPath.startsWith(folderPrefix)
                    },
            )
          }

  return MusicFolderContents(
      currentFolderPath = currentPath,
      folders = folders,
      directTracks = directTracks,
      playbackTracks = playbackTracks,
  )
}

internal fun normalizeMusicPath(path: String): String =
    path.trim('/').split('/').filter(String::isNotBlank).joinToString("/")

internal fun parentMusicFolderPath(path: String): String =
    normalizeMusicPath(path).substringBeforeLast('/', missingDelimiterValue = "")
