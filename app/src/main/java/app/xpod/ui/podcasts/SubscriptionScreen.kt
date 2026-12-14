package app.xpod.ui.podcasts

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RssFeed
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.xpod.R
import app.xpod.data.DownloadPhase
import app.xpod.data.DownloadState
import app.xpod.data.EpisodeEntity
import app.xpod.data.PodcastEntity
import app.xpod.playback.NowPlaying
import app.xpod.ui.player.Artwork
import app.xpod.ui.player.mediaTimeLabel
import app.xpod.ui.shell.MainUiState
import app.xpod.ui.shell.PodcastEpisodeFilter
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun SubscriptionScreen(
    state: MainUiState,
    wide: Boolean,
    selectedPodcastId: String?,
    episodes: List<EpisodeEntity>,
    episodeFilter: PodcastEpisodeFilter?,
    setEpisodeQuery: (String) -> Unit,
    setUnplayedOnly: (Boolean) -> Unit,
    select: (String) -> Unit,
    refresh: (String) -> Unit,
    refreshAll: () -> Unit,
    play: (EpisodeEntity) -> Unit,
    download: (EpisodeEntity) -> Unit,
    requestRemoveFailedDownload: (EpisodeEntity) -> Unit,
    favorite: (String) -> Unit,
    played: (String, Boolean) -> Unit,
    nowPlaying: NowPlaying?,
    downloadStates: Map<String, DownloadState>,
    openEpisode: (EpisodeEntity) -> Unit,
    togglePlayback: () -> Unit,
    addToQueue: (EpisodeEntity) -> Unit,
    showQueue: () -> Unit,
    delete: (PodcastEntity) -> Unit,
    requestMarkAllPlayed: (String) -> Unit,
    bulkActionBusy: Boolean,
    openSettings: () -> Unit,
    modifier: Modifier = Modifier,
    episodesLoading: Boolean = false,
) {
  when {
    state.podcasts.isEmpty() -> EmptySubscriptions(openSettings, modifier.fillMaxSize())
    wide ->
        Row(modifier.fillMaxSize()) {
          PodcastList(
              state.podcasts,
              state.newEpisodeCounts,
              state.unplayedEpisodeCounts,
              select,
              refresh,
              refreshAll,
              showQueue,
              delete,
              requestMarkAllPlayed,
              bulkActionBusy,
              Modifier.weight(0.42f),
              state.isRefreshingPodcasts,
          )
          EpisodeList(
              episodes,
              play,
              download,
              requestRemoveFailedDownload,
              favorite,
              played,
              nowPlaying,
              downloadStates,
              openEpisode,
              togglePlayback,
              addToQueue,
              Modifier.weight(0.58f),
              true,
              episodesLoading,
              episodeFilter,
              setEpisodeQuery,
              setUnplayedOnly,
          )
        }
    selectedPodcastId == null ->
        PodcastList(
            state.podcasts,
            state.newEpisodeCounts,
            state.unplayedEpisodeCounts,
            select,
            refresh,
            refreshAll,
            showQueue,
            delete,
            requestMarkAllPlayed,
            bulkActionBusy,
            modifier.fillMaxSize(),
            state.isRefreshingPodcasts,
        )
    else ->
        EpisodeList(
            episodes,
            play,
            download,
            requestRemoveFailedDownload,
            favorite,
            played,
            nowPlaying,
            downloadStates,
            openEpisode,
            togglePlayback,
            addToQueue,
            modifier.fillMaxSize(),
            false,
            episodesLoading,
            episodeFilter,
            setEpisodeQuery,
            setUnplayedOnly,
        )
  }
}

@Composable
private fun EmptySubscriptions(openSettings: () -> Unit, modifier: Modifier) =
    Column(
        modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
      Icon(
          Icons.Filled.RssFeed,
          null,
          Modifier.size(48.dp),
          tint = MaterialTheme.colorScheme.primary,
      )
      Spacer(Modifier.height(16.dp))
      Text(stringResource(R.string.no_subscriptions), style = MaterialTheme.typography.titleMedium)
      Spacer(Modifier.height(8.dp))
      FilledIconButton(onClick = openSettings) {
        Icon(Icons.Filled.Settings, stringResource(R.string.open_settings))
      }
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PodcastList(
    items: List<PodcastEntity>,
    newEpisodeCounts: Map<String, Int>,
    unplayedEpisodeCounts: Map<String, Int>,
    select: (String) -> Unit,
    refresh: (String) -> Unit,
    refreshAll: () -> Unit,
    showQueue: () -> Unit,
    delete: (PodcastEntity) -> Unit,
    requestMarkAllPlayed: (String) -> Unit,
    bulkActionBusy: Boolean,
    modifier: Modifier,
    isRefreshing: Boolean,
) {
  PullToRefreshBox(
      isRefreshing = isRefreshing,
      onRefresh = refreshAll,
      modifier = modifier.padding(12.dp),
  ) {
    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      item {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Text(
              stringResource(R.string.subscriptions),
              Modifier.weight(1f),
              style = MaterialTheme.typography.headlineSmall,
          )
          // The PullToRefreshBox indicator is the single refresh spinner; the button
          // only disables while a refresh is running.
          IconButton(onClick = refreshAll, enabled = !isRefreshing) {
            Icon(Icons.Filled.Refresh, stringResource(R.string.refresh_all_podcasts))
          }
          IconButton(onClick = showQueue) {
            Icon(Icons.AutoMirrored.Filled.QueueMusic, stringResource(R.string.queue))
          }
        }
      }
      items(items, key = { it.id }) { podcast ->
        var menuExpanded by remember(podcast.id) { mutableStateOf(false) }
        Card(
            onClick = { select(podcast.id) },
            modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
              Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
          ) {
            Artwork(podcast.artworkUrl, null, Modifier.size(28.dp))
            Column(
                Modifier.weight(1f).padding(start = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
              Text(
                  podcast.author.ifBlank { stringResource(R.string.unknown_author) },
                  style = MaterialTheme.typography.titleMedium.copy(fontSize = 18.sp),
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
              )
              newEpisodeCounts[podcast.id]
                  ?.takeIf { it > 0 }
                  ?.let {
                    Text(
                        pluralStringResource(R.plurals.new_episodes_count, it, it),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                  }
            }
            Box {
              IconButton(
                  onClick = { menuExpanded = true },
                  modifier = Modifier.size(36.dp),
              ) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.subscription_actions))
              }
              DropdownMenu(
                  expanded = menuExpanded,
                  onDismissRequest = { menuExpanded = false },
                  modifier = Modifier.widthIn(min = 200.dp, max = 240.dp),
                  shape = RoundedCornerShape(16.dp),
                  containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                  tonalElevation = 3.dp,
              ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.refresh_feed)) },
                    leadingIcon = { Icon(Icons.Filled.Refresh, null) },
                    enabled = !isRefreshing,
                    onClick = {
                      menuExpanded = false
                      refresh(podcast.feedUrl)
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.mark_all_episodes_played)) },
                    leadingIcon = { Icon(Icons.Filled.CheckCircle, null) },
                    enabled = (unplayedEpisodeCounts[podcast.id] ?: 0) > 0 && !bulkActionBusy,
                    onClick = {
                      menuExpanded = false
                      requestMarkAllPlayed(podcast.id)
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.remove_subscription)) },
                    leadingIcon = { Icon(Icons.Filled.Delete, null) },
                    enabled = !bulkActionBusy,
                    onClick = {
                      menuExpanded = false
                      delete(podcast)
                    },
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun EpisodeList(
    items: List<EpisodeEntity>,
    play: (EpisodeEntity) -> Unit,
    download: (EpisodeEntity) -> Unit,
    requestRemoveFailedDownload: (EpisodeEntity) -> Unit,
    favorite: (String) -> Unit,
    played: (String, Boolean) -> Unit,
    nowPlaying: NowPlaying?,
    downloadStates: Map<String, DownloadState>,
    openEpisode: (EpisodeEntity) -> Unit,
    togglePlayback: () -> Unit,
    addToQueue: (EpisodeEntity) -> Unit,
    modifier: Modifier,
    showTitle: Boolean,
    loading: Boolean = false,
    episodeFilter: PodcastEpisodeFilter?,
    setEpisodeQuery: (String) -> Unit,
    setUnplayedOnly: (Boolean) -> Unit,
) =
    LazyColumn(modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (showTitle)
          item {
            Text(stringResource(R.string.episodes), style = MaterialTheme.typography.headlineSmall)
          }
      if (episodeFilter != null)
          item {
            OutlinedTextField(
                value = episodeFilter.query,
                onValueChange = setEpisodeQuery,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.search_podcast_episodes)) },
                singleLine = true,
            )
            FilterChip(
                selected = episodeFilter.unplayedOnly,
                onClick = { setUnplayedOnly(!episodeFilter.unplayedOnly) },
                label = { Text(stringResource(R.string.unplayed)) },
            )
          }
      if (!loading && items.isEmpty() && episodeFilter?.isActive == true)
          item { Text(stringResource(R.string.no_matching_podcast_episodes)) }
      if (loading)
          item {
            val loadingDescription = stringResource(R.string.loading_episodes)
            LinearProgressIndicator(
                Modifier.fillMaxWidth().semantics {
                  contentDescription = loadingDescription
                }
            )
          }
      items(items, key = { it.id }) {
        EpisodeCard(
            it,
            play,
            download,
            requestRemoveFailedDownload,
            favorite,
            played,
            nowPlaying,
            downloadStates[it.id],
            openEpisode,
            togglePlayback,
            addToQueue,
        )
      }
    }

@Composable
internal fun EpisodeCard(
    episode: EpisodeEntity,
    play: (EpisodeEntity) -> Unit,
    download: (EpisodeEntity) -> Unit,
    requestRemoveFailedDownload: (EpisodeEntity) -> Unit,
    favorite: (String) -> Unit,
    played: (String, Boolean) -> Unit,
    nowPlaying: NowPlaying?,
    downloadState: DownloadState?,
    openEpisode: (EpisodeEntity) -> Unit,
    togglePlayback: () -> Unit,
    addToQueue: (EpisodeEntity) -> Unit,
) {
  val publishedAtFormatter = rememberPublishedAtFormatter()
  Card(
      onClick = { openEpisode(episode) },
      modifier = Modifier.fillMaxWidth().testTag("episode_card_${episode.id}"),
  ) {
    Column(
        Modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(verticalAlignment = Alignment.Top) {
        Artwork(episode.artworkUrl, null, Modifier.size(52.dp))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
          Text(
              episode.title,
              style = MaterialTheme.typography.titleMedium,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
          )
          val metadata =
              listOfNotNull(
                  episode.publishedEpochMs
                      .takeIf { it > 0L }
                      ?.let { formatPublishedAt(it, publishedAtFormatter) },
                  episode.durationMs?.takeIf { it > 0L }?.let(::mediaTimeLabel),
              )
          if (metadata.isNotEmpty())
              Text(metadata.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
          if (episode.description.isNotBlank())
              Text(episode.description, maxLines = 2, overflow = TextOverflow.Ellipsis)
          if (downloadState != null && !downloadState.isCompleted) {
            if (downloadState.phase != DownloadPhase.Failed && downloadState.progress != null)
                LinearProgressIndicator(
                    progress = { downloadState.progress },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            else if (downloadState.phase != DownloadPhase.Failed)
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            Text(
                when (downloadState.phase) {
                  DownloadPhase.WaitingForNetwork -> stringResource(R.string.waiting_for_network)
                  DownloadPhase.Queued -> stringResource(R.string.waiting_for_download)
                  DownloadPhase.Downloading ->
                      stringResource(
                          R.string.downloaded_size,
                          Formatter.formatFileSize(
                              LocalContext.current,
                              downloadState.bytesDownloaded,
                          ),
                      )
                  DownloadPhase.Failed -> stringResource(R.string.download_failed)
                },
                style = MaterialTheme.typography.bodySmall,
            )
          }
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val active = nowPlaying?.item?.id == episode.id
        IconButton(onClick = { if (active) togglePlayback() else play(episode) }) {
          Icon(
              if (active && nowPlaying.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
              stringResource(if (active && nowPlaying.isPlaying) R.string.pause else R.string.play),
          )
        }
        IconButton(onClick = { favorite(episode.id) }) {
          Icon(
              if (episode.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
              stringResource(
                  if (episode.isFavorite) R.string.remove_favorite else R.string.favorite
              ),
          )
        }
        IconButton(onClick = { played(episode.id, !episode.isPlayed) }) {
          Icon(
              if (episode.isPlayed) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
              stringResource(
                  if (episode.isPlayed) R.string.mark_unplayed else R.string.mark_played
              ),
          )
        }
        DownloadAction(
            episode = episode,
            downloadState = downloadState,
            onDownload = { download(episode) },
            onRequestRemoveFailedDownload = { requestRemoveFailedDownload(episode) },
        )
        IconButton(onClick = { addToQueue(episode) }) {
          Icon(Icons.AutoMirrored.Filled.QueueMusic, stringResource(R.string.add_to_queue))
        }
      }
    }
  }
}

@Composable
internal fun EpisodeDetailScreen(
    episode: EpisodeEntity,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onTogglePlayback: () -> Unit,
    onFavorite: () -> Unit,
    onPlayed: () -> Unit,
    downloadState: DownloadState?,
    onDownload: () -> Unit,
    onRequestRemoveFailedDownload: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onSaveToCloudMemos: (() -> Unit)?,
) {
  val publishedAtFormatter = rememberPublishedAtFormatter()
  LazyColumn(
      Modifier.fillMaxSize().padding(20.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
  ) {
    item { Text(episode.title, style = MaterialTheme.typography.headlineSmall) }
    episode.publishedEpochMs
        .takeIf { it > 0L }
        ?.let {
          item {
            Text(
                formatPublishedAt(it, publishedAtFormatter),
                style = MaterialTheme.typography.bodyMedium,
            )
          }
        }
    item {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledIconButton(onClick = { if (isPlaying) onTogglePlayback() else onPlay() }) {
          Icon(
              if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
              stringResource(if (isPlaying) R.string.pause else R.string.play),
          )
        }
        IconButton(onClick = onFavorite) {
          Icon(
              if (episode.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
              stringResource(
                  if (episode.isFavorite) R.string.remove_favorite else R.string.favorite
              ),
          )
        }
        IconButton(onClick = onPlayed) {
          Icon(
              if (episode.isPlayed) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
              stringResource(
                  if (episode.isPlayed) R.string.mark_unplayed else R.string.mark_played
              ),
          )
        }
        DownloadAction(
            episode = episode,
            downloadState = downloadState,
            onDownload = onDownload,
            onRequestRemoveFailedDownload = onRequestRemoveFailedDownload,
        )
        IconButton(onClick = onPlayNext) {
          Icon(Icons.AutoMirrored.Filled.PlaylistAdd, stringResource(R.string.play_next))
        }
        IconButton(onClick = onAddToQueue) {
          Icon(Icons.AutoMirrored.Filled.QueueMusic, stringResource(R.string.add_to_queue))
        }
      }
    }
    onSaveToCloudMemos?.let { save ->
      item {
        OutlinedButton(onClick = save) {
          Icon(Icons.Filled.CloudUpload, null)
          Text(
              stringResource(R.string.save_to_cloud_memos),
              modifier = Modifier.padding(start = 8.dp),
          )
        }
      }
    }
    if (episode.description.isNotBlank())
        item { Text(episode.description, style = MaterialTheme.typography.bodyLarge) }
  }
}

@Composable
private fun DownloadAction(
    episode: EpisodeEntity,
    downloadState: DownloadState?,
    onDownload: () -> Unit,
    onRequestRemoveFailedDownload: () -> Unit,
) {
  val failed = downloadState?.phase == DownloadPhase.Failed
  val icon =
      if (downloadState?.isCompleted == true) Icons.Filled.CheckCircle
      else if (failed) Icons.Filled.Error
      else if (downloadState != null) Icons.Filled.CloudDownload else Icons.Filled.Download
  val label =
      if (downloadState?.isCompleted == true) R.string.remove_download
      else if (failed) R.string.retry_download
      else if (downloadState != null) R.string.download_in_progress else R.string.download

  IconButton(onClick = onDownload) { Icon(icon, stringResource(label)) }
  if (failed) {
    var menuExpanded by remember { mutableStateOf(false) }
    Box {
      IconButton(
          onClick = { menuExpanded = true },
          modifier = Modifier.testTag("download_actions_${episode.id}"),
      ) {
        Icon(Icons.Filled.MoreVert, stringResource(R.string.download_actions))
      }
      DropdownMenu(
          expanded = menuExpanded,
          onDismissRequest = { menuExpanded = false },
      ) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.retry_download)) },
            leadingIcon = { Icon(Icons.Filled.Refresh, null) },
            modifier = Modifier.testTag("retry_download_${episode.id}"),
            onClick = {
              menuExpanded = false
              onDownload()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.remove_download)) },
            leadingIcon = { Icon(Icons.Filled.Delete, null) },
            modifier = Modifier.testTag("remove_download_${episode.id}"),
            onClick = {
              menuExpanded = false
              onRequestRemoveFailedDownload()
            },
        )
      }
    }
  }
}

@Composable
private fun rememberPublishedAtFormatter(): DateTimeFormatter {
  val locale = LocalLocale.current.platformLocale
  val zone = ZoneId.systemDefault()
  return remember(locale, zone) {
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(locale)
        .withZone(zone)
  }
}

private fun formatPublishedAt(publishedEpochMs: Long, formatter: DateTimeFormatter): String =
    formatter.format(Instant.ofEpochMilli(publishedEpochMs))
