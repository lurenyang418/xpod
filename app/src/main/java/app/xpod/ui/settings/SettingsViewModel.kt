package app.xpod.ui.settings

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.xpod.R
import app.xpod.data.AppTab
import app.xpod.data.DEFAULT_WEBDAV_REMOTE_FOLDER
import app.xpod.data.DownloadRepository
import app.xpod.data.InvalidWebDavCredentialsException
import app.xpod.data.InvalidWebDavPathException
import app.xpod.data.InvalidWebDavUrlException
import app.xpod.data.ReadingPreferences
import app.xpod.data.ReadingPreferencesRepository
import app.xpod.data.ReadingTheme
import app.xpod.data.SettingsRepository
import app.xpod.data.ThemeMode
import app.xpod.data.WebDavCredentialsDecryptionException
import app.xpod.data.WebDavHttpException
import app.xpod.data.WebDavNotConfiguredException
import app.xpod.data.WebDavRemoteFileNotFoundException
import app.xpod.data.WebDavSyncRepository
import app.xpod.data.defaultTabOrder
import app.xpod.ui.shared.StatusSeverity
import app.xpod.ui.shared.UiStatus
import app.xpod.util.runCatchingCancellable
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class WebDavUiState(
    val serverUrl: String = "",
    val username: String = "",
    val remoteFolder: String = DEFAULT_WEBDAV_REMOTE_FOLDER,
    val isConfigured: Boolean = false,
    val isBusy: Boolean = false,
)

/** Settings state and persistence actions shared by the Settings screen and app chrome. */
@HiltViewModel
class SettingsViewModel
@Inject
constructor(
    private val settings: SettingsRepository,
    private val readingPreferences: ReadingPreferencesRepository,
    private val downloads: DownloadRepository,
    private val webDavSync: WebDavSyncRepository,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
  private val webDavBusy = MutableStateFlow(false)
  private val _status = MutableStateFlow<UiStatus?>(null)
  val status: StateFlow<UiStatus?> = _status

  val webDav: StateFlow<WebDavUiState> =
      combine(webDavSync.connection, webDavBusy) { conn, busy ->
            WebDavUiState(
                serverUrl = conn.serverUrl,
                username = conn.username,
                remoteFolder = conn.remoteFolder,
                isConfigured = conn.isConfigured,
                isBusy = busy,
            )
          }
          .stateIn(
              viewModelScope,
              SharingStarted.WhileSubscribed(5_000),
              WebDavUiState(),
          )
  val dynamicColor: StateFlow<Boolean> =
      settings.useDynamicColor.stateIn(
          viewModelScope,
          SharingStarted.WhileSubscribed(5_000),
          true,
      )

  val appTheme: StateFlow<ThemeMode> =
      settings.appTheme.stateIn(
          viewModelScope,
          SharingStarted.WhileSubscribed(5_000),
          ThemeMode.System,
      )

  val readerPreferences: StateFlow<ReadingPreferences> =
      readingPreferences.preferences.stateIn(
          viewModelScope,
          SharingStarted.WhileSubscribed(5_000),
          ReadingPreferences(),
      )

  val wifiOnlyDownloads: StateFlow<Boolean> =
      settings.useWifiOnlyDownloads.stateIn(
          viewModelScope,
          SharingStarted.WhileSubscribed(5_000),
          true,
      )

  val showVideoPlayerClock: StateFlow<Boolean> =
      settings.showVideoPlayerClock.stateIn(
          viewModelScope,
          SharingStarted.WhileSubscribed(5_000),
          false,
      )
  val showVideoPlayerBattery: StateFlow<Boolean> =
      settings.showVideoPlayerBattery.stateIn(
          viewModelScope,
          SharingStarted.WhileSubscribed(5_000),
          false,
      )
  val allowVideoBackgroundPlayback: StateFlow<Boolean> =
      settings.allowVideoBackgroundPlayback.stateIn(
          viewModelScope,
          SharingStarted.WhileSubscribed(5_000),
          false,
      )

  val tabOrder: StateFlow<List<AppTab>> =
      settings.tabOrder.stateIn(
          viewModelScope,
          SharingStarted.Eagerly,
          defaultTabOrder,
      )

  val enabledTabs: StateFlow<Set<AppTab>> =
      settings.enabledTabs.stateIn(
          viewModelScope,
          SharingStarted.Eagerly,
          defaultTabOrder.toSet(),
      )

  init {
    viewModelScope.launch {
      runCatching { settings.useWifiOnlyDownloads.first() }.getOrNull()?.let(downloads::setWifiOnly)
    }
  }

  fun setDynamicColor(enabled: Boolean) = viewModelScope.launch {
    settings.setDynamicColor(enabled)
  }

  fun setAppTheme(theme: ThemeMode) = viewModelScope.launch { settings.setAppTheme(theme) }

  fun setReadingFontSize(value: Float) = viewModelScope.launch {
    readingPreferences.setFontSizeSp(value)
  }

  fun setReadingLineHeight(value: Float) = viewModelScope.launch {
    readingPreferences.setLineHeightMultiplier(value)
  }

  fun setReadingTheme(value: ReadingTheme) = viewModelScope.launch {
    readingPreferences.setTheme(value)
  }

  fun setWifiOnlyDownloads(enabled: Boolean) = viewModelScope.launch {
    settings.setWifiOnlyDownloads(enabled)
    downloads.setWifiOnly(enabled)
  }

  fun setShowVideoPlayerClock(enabled: Boolean) = viewModelScope.launch {
    settings.setShowVideoPlayerClock(enabled)
  }

  fun setShowVideoPlayerBattery(enabled: Boolean) = viewModelScope.launch {
    settings.setShowVideoPlayerBattery(enabled)
  }

  fun setAllowVideoBackgroundPlayback(enabled: Boolean) = viewModelScope.launch {
    settings.setAllowVideoBackgroundPlayback(enabled)
  }

  fun moveTab(tab: AppTab, offset: Int) = viewModelScope.launch {
    settings.moveTab(tab, offset)
  }

  fun setTabEnabled(tab: AppTab, enabled: Boolean) = viewModelScope.launch {
    settings.setTabEnabled(tab, enabled)
  }

  fun dismissStatus() {
    _status.value = null
  }

  fun configureWebDav(
      serverUrl: String,
      username: String,
      password: String,
      remoteFolder: String,
      onSuccess: () -> Unit = {},
  ) {
    if (webDavBusy.value) return
    viewModelScope.launch {
      webDavBusy.value = true
      try {
        runCatchingCancellable { webDavSync.connect(serverUrl, username, password, remoteFolder) }
            .fold(
                {
                  _status.value = UiStatus(context.getString(R.string.webdav_connected))
                  onSuccess()
                },
                { error ->
                  Log.w("XPOD", "Unable to connect WebDAV", error)
                  _status.value =
                      UiStatus(
                          context.getString(
                              R.string.webdav_connect_failed_reason,
                              webDavFailureReason(error),
                          ),
                          StatusSeverity.Error,
                      )
                },
            )
      } finally {
        webDavBusy.value = false
      }
    }
  }

  fun disconnectWebDav() {
    if (webDavBusy.value) return
    viewModelScope.launch {
      webDavBusy.value = true
      try {
        runCatchingCancellable { webDavSync.disconnect() }
            .onSuccess { _status.value = UiStatus(context.getString(R.string.webdav_disconnected)) }
            .onFailure {
              Log.w("XPOD", "Unable to disconnect WebDAV", it)
              _status.value =
                  UiStatus(context.getString(R.string.webdav_sync_failed), StatusSeverity.Error)
            }
      } finally {
        webDavBusy.value = false
      }
    }
  }

  fun syncWebDav() {
    if (webDavBusy.value) return
    viewModelScope.launch {
      webDavBusy.value = true
      try {
        runCatchingCancellable { webDavSync.syncSubscriptions() }
            .fold(
                { report ->
                  val message =
                      if (report.pullFailures > 0) {
                        context.getString(
                            R.string.webdav_synced_with_failures,
                            report.pulledNew,
                            report.uploadedTotal,
                            report.pullFailures,
                        )
                      } else {
                        context.getString(
                            R.string.webdav_synced,
                            report.pulledNew,
                            report.uploadedTotal,
                        )
                      }
                  _status.value =
                      UiStatus(
                          message,
                          if (report.pullFailures > 0) StatusSeverity.Error
                          else StatusSeverity.Info,
                      )
                },
                { error ->
                  Log.w("XPOD", "Unable to sync subscriptions via WebDAV", error)
                  _status.value =
                      UiStatus(
                          context.getString(
                              R.string.webdav_sync_failed_reason,
                              webDavFailureReason(error),
                          ),
                          StatusSeverity.Error,
                      )
                },
            )
      } finally {
        webDavBusy.value = false
      }
    }
  }

  fun uploadWebDav() {
    if (webDavBusy.value) return
    viewModelScope.launch {
      webDavBusy.value = true
      try {
        runCatchingCancellable { webDavSync.uploadSubscriptions() }
            .fold(
                { count ->
                  _status.value =
                      UiStatus(
                          context.resources.getQuantityString(
                              R.plurals.webdav_uploaded,
                              count,
                              count,
                          )
                      )
                },
                { error ->
                  Log.w("XPOD", "Unable to upload subscriptions to WebDAV", error)
                  _status.value =
                      UiStatus(
                          context.getString(
                              R.string.webdav_sync_failed_reason,
                              webDavFailureReason(error),
                          ),
                          StatusSeverity.Error,
                      )
                },
            )
      } finally {
        webDavBusy.value = false
      }
    }
  }

  fun downloadWebDav() {
    if (webDavBusy.value) return
    viewModelScope.launch {
      webDavBusy.value = true
      try {
        runCatchingCancellable { webDavSync.downloadAndMergeSubscriptions() }
            .fold(
                { report ->
                  val message =
                      when {
                        report.attempted == 0 ->
                            context.getString(R.string.webdav_already_up_to_date)
                        report.failures.isNotEmpty() ->
                            context.getString(
                                R.string.webdav_downloaded_with_failures,
                                report.imported,
                                report.failures.size,
                            )
                        else ->
                            context.resources.getQuantityString(
                                R.plurals.webdav_downloaded,
                                report.imported,
                                report.imported,
                            )
                      }
                  _status.value =
                      UiStatus(
                          message,
                          if (report.failures.isNotEmpty()) StatusSeverity.Error
                          else StatusSeverity.Info,
                      )
                },
                { error ->
                  Log.w("XPOD", "Unable to download subscriptions from WebDAV", error)
                  _status.value =
                      UiStatus(
                          context.getString(
                              R.string.webdav_sync_failed_reason,
                              webDavFailureReason(error),
                          ),
                          StatusSeverity.Error,
                      )
                },
            )
      } finally {
        webDavBusy.value = false
      }
    }
  }

  private fun webDavFailureReason(error: Throwable): String =
      when (error) {
        is InvalidWebDavUrlException -> context.getString(R.string.feed_error_https_required)
        is InvalidWebDavCredentialsException -> context.getString(R.string.webdav_error_credentials)
        is InvalidWebDavPathException -> context.getString(R.string.webdav_error_path)
        is WebDavNotConfiguredException -> context.getString(R.string.webdav_not_connected)
        is WebDavCredentialsDecryptionException ->
            context.getString(R.string.webdav_error_credentials)
        is WebDavRemoteFileNotFoundException -> context.getString(R.string.webdav_error_not_found)
        is WebDavHttpException ->
            if (error.statusCode == 401 || error.statusCode == 403) {
              context.getString(R.string.webdav_error_auth)
            } else {
              context.getString(R.string.feed_error_http, error.statusCode)
            }
        is IOException -> context.getString(R.string.feed_error_network)
        else -> context.getString(R.string.webdav_sync_failed)
      }
}
