package app.xpod.ui.navigation

import androidx.lifecycle.SavedStateHandle
import app.xpod.data.AppTab
import java.util.Locale

internal const val NAVIGATION_ROUTE_KEY = "navigation_route_v2"
internal const val NAVIGATION_SUBVIEW_KEY = "navigation_subview_v2"
internal const val NAVIGATION_PODCAST_ID_KEY = "navigation_podcast_id_v2"
internal const val NAVIGATION_EPISODE_ID_KEY = "navigation_episode_id_v2"
internal const val NAVIGATION_ARTICLE_ID_KEY = "navigation_article_id_v2"
internal const val NAVIGATION_BOOK_ID_KEY = "navigation_book_id_v2"
internal const val NAVIGATION_NOTE_ID_KEY = "navigation_note_id_v2"
internal const val NAVIGATION_FULL_PLAYER_KEY = "navigation_full_player_v2"

internal enum class AppRoute(val key: String) {
  Podcasts("podcasts"),
  Reader("reader"),
  Music("music"),
  Video("video"),
  Memos("memos"),
  Notes("notes"),
  Books("books"),
  Renewals("renewals"),
  Settings("settings"),
}

internal enum class PodcastSubView {
  Subscriptions,
  Library,
}

internal data class PodcastNavigationState(
    val subView: PodcastSubView = PodcastSubView.Subscriptions,
    val selectedPodcastId: String? = null,
)

internal data class MainNavigationState(
    val destination: AppRoute = AppRoute.Podcasts,
    val podcast: PodcastNavigationState = PodcastNavigationState(),
    val selectedEpisodeId: String? = null,
    val selectedArticleId: String? = null,
    val selectedBookId: String? = null,
    val selectedNoteId: Long? = null,
    val fullPlayer: Boolean = false,
)

internal sealed interface NavigationAction {
  data class SelectDestination(val route: AppRoute) : NavigationAction

  data class SelectPodcastSubView(val value: PodcastSubView) : NavigationAction

  data class OpenPodcast(val id: String) : NavigationAction

  data class OpenEpisode(val id: String) : NavigationAction

  data class OpenArticle(val id: String) : NavigationAction

  data class OpenBook(val id: String) : NavigationAction

  data class OpenNote(val id: Long) : NavigationAction

  data object OpenFullPlayer : NavigationAction

  data object CloseFullPlayer : NavigationAction

  data object ClearEpisodeSelection : NavigationAction

  data object ClearPodcastSelection : NavigationAction

  data object ClearArticleSelection : NavigationAction

  data object ClearNoteSelection : NavigationAction

  data object NavigateBack : NavigationAction
}

internal fun reduceNavigation(
    state: MainNavigationState,
    action: NavigationAction,
): MainNavigationState =
    when (action) {
      is NavigationAction.SelectDestination ->
          state.copy(
              destination = action.route,
              podcast = state.podcast.copy(selectedPodcastId = null),
              selectedEpisodeId = null,
              selectedArticleId = null,
              selectedBookId = null,
              selectedNoteId = null,
              fullPlayer = false,
          )
      is NavigationAction.SelectPodcastSubView ->
          state.copy(
              podcast =
                  PodcastNavigationState(
                      subView = action.value,
                      selectedPodcastId = null,
                  ),
              selectedEpisodeId = null,
          )
      is NavigationAction.OpenPodcast -> openPodcast(state, action.id)
      is NavigationAction.OpenEpisode ->
          state.copy(
              selectedEpisodeId = action.id,
              selectedArticleId = null,
              selectedBookId = null,
              selectedNoteId = null,
              fullPlayer = false,
          )
      is NavigationAction.OpenArticle ->
          state.copy(
              selectedEpisodeId = null,
              selectedArticleId = action.id,
              selectedBookId = null,
              selectedNoteId = null,
          )
      is NavigationAction.OpenBook ->
          state.copy(
              selectedEpisodeId = null,
              selectedArticleId = null,
              selectedBookId = action.id,
              selectedNoteId = null,
          )
      is NavigationAction.OpenNote ->
          state.copy(
              destination = AppRoute.Notes,
              selectedEpisodeId = null,
              selectedArticleId = null,
              selectedBookId = null,
              selectedNoteId = action.id,
              fullPlayer = false,
          )
      NavigationAction.OpenFullPlayer -> state.copy(fullPlayer = true)
      NavigationAction.CloseFullPlayer -> state.copy(fullPlayer = false)
      NavigationAction.ClearEpisodeSelection -> state.copy(selectedEpisodeId = null)
      NavigationAction.ClearPodcastSelection ->
          state.copy(podcast = state.podcast.copy(selectedPodcastId = null))
      NavigationAction.ClearArticleSelection -> state.copy(selectedArticleId = null)
      NavigationAction.ClearNoteSelection -> state.copy(selectedNoteId = null)
      NavigationAction.NavigateBack ->
          when {
            state.fullPlayer -> state.copy(fullPlayer = false)
            state.selectedEpisodeId != null -> state.copy(selectedEpisodeId = null)
            state.selectedArticleId != null -> state.copy(selectedArticleId = null)
            state.selectedBookId != null -> state.copy(selectedBookId = null)
            state.destination == AppRoute.Notes && state.selectedNoteId != null ->
                state.copy(selectedNoteId = null)
            state.destination == AppRoute.Podcasts && state.podcast.selectedPodcastId != null ->
                state.copy(podcast = state.podcast.copy(selectedPodcastId = null))
            else -> state
          }
    }

private fun openPodcast(state: MainNavigationState, id: String): MainNavigationState =
    state.copy(
        destination = AppRoute.Podcasts,
        podcast = PodcastNavigationState(PodcastSubView.Subscriptions, id),
        selectedEpisodeId = null,
        selectedArticleId = null,
        selectedBookId = null,
        selectedNoteId = null,
        fullPlayer = false,
    )

internal fun AppTab.toAppRoute(): AppRoute =
    when (this) {
      AppTab.Podcasts -> AppRoute.Podcasts
      AppTab.Reader -> AppRoute.Reader
      AppTab.Music -> AppRoute.Music
      AppTab.Video -> AppRoute.Video
      AppTab.Memos -> AppRoute.Memos
      AppTab.Notes -> AppRoute.Notes
      AppTab.Books -> AppRoute.Books
      AppTab.Renewals -> AppRoute.Renewals
      AppTab.Settings -> AppRoute.Settings
    }

internal fun List<AppTab>.toAppRoutes(): List<AppRoute> = map(AppTab::toAppRoute)

internal fun restoreNavigationState(savedStateHandle: SavedStateHandle): MainNavigationState {
  val subView = podcastSubViewFromKey(savedStateHandle.get<String>(NAVIGATION_SUBVIEW_KEY))
  return MainNavigationState(
      destination = appRouteFromKey(savedStateHandle.get<String>(NAVIGATION_ROUTE_KEY)),
      podcast =
          PodcastNavigationState(
              subView = subView,
              selectedPodcastId = savedStateHandle.get<String>(NAVIGATION_PODCAST_ID_KEY),
          ),
      selectedEpisodeId = savedStateHandle.get<String>(NAVIGATION_EPISODE_ID_KEY),
      selectedArticleId = savedStateHandle.get<String>(NAVIGATION_ARTICLE_ID_KEY),
      selectedBookId = savedStateHandle.get<String>(NAVIGATION_BOOK_ID_KEY),
      selectedNoteId = savedStateHandle.get<Long>(NAVIGATION_NOTE_ID_KEY),
      fullPlayer = savedStateHandle.get<Boolean>(NAVIGATION_FULL_PLAYER_KEY) == true,
  )
}

internal fun persistNavigationState(
    savedStateHandle: SavedStateHandle,
    state: MainNavigationState,
) {
  savedStateHandle[NAVIGATION_ROUTE_KEY] = state.destination.key
  savedStateHandle[NAVIGATION_SUBVIEW_KEY] = state.podcast.subView.name.lowercase(Locale.ROOT)
  savedStateHandle[NAVIGATION_PODCAST_ID_KEY] = state.podcast.selectedPodcastId
  savedStateHandle[NAVIGATION_EPISODE_ID_KEY] = state.selectedEpisodeId
  savedStateHandle[NAVIGATION_ARTICLE_ID_KEY] = state.selectedArticleId
  savedStateHandle[NAVIGATION_BOOK_ID_KEY] = state.selectedBookId
  savedStateHandle[NAVIGATION_NOTE_ID_KEY] = state.selectedNoteId
  savedStateHandle[NAVIGATION_FULL_PLAYER_KEY] = state.fullPlayer
}

internal fun resolveRoute(
    requested: AppRoute,
    visibleRoutes: List<AppRoute>,
): AppRoute =
    requested.takeIf(visibleRoutes::contains)
        ?: AppRoute.Podcasts.takeIf(visibleRoutes::contains)
        ?: visibleRoutes.firstOrNull()
        ?: AppRoute.Settings

internal fun appRouteFromKey(value: String?): AppRoute {
  val normalized = value?.trim()?.lowercase(Locale.ROOT)
  return AppRoute.entries.firstOrNull { it.key == normalized } ?: AppRoute.Podcasts
}

internal fun podcastSubViewFromKey(value: String?): PodcastSubView {
  val normalized = value?.trim()?.lowercase(Locale.ROOT)
  return when (normalized) {
    "library" -> PodcastSubView.Library
    else -> PodcastSubView.Subscriptions
  }
}
