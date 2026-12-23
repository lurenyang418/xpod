package app.xpod.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TabOrderTest {
  @Test
  fun missingAndUnknownTabsAreNormalized() {
    assertEquals(
        listOf(
            AppTab.Memos,
            AppTab.Podcasts,
            AppTab.Reader,
            AppTab.Music,
            AppTab.Video,
            AppTab.Notes,
            AppTab.Books,
            AppTab.Renewals,
            AppTab.Settings,
        ),
        parseTabOrder("Memos,Unknown,Podcasts,Memos"),
    )
  }

  @Test
  fun newBooksTabIsInsertedBeforeSavedSettingsTab() {
    assertEquals(
        listOf(
            AppTab.Memos,
            AppTab.Podcasts,
            AppTab.Reader,
            AppTab.Music,
            AppTab.Video,
            AppTab.Notes,
            AppTab.Books,
            AppTab.Renewals,
            AppTab.Settings,
        ),
        parseTabOrder("Memos,Settings"),
    )
  }

  @Test
  fun tabsCanMoveWithinBounds() {
    val moved = moveTab(defaultTabOrder, AppTab.Memos, -2)

    assertEquals(
        listOf(
            AppTab.Podcasts,
            AppTab.Reader,
            AppTab.Memos,
            AppTab.Music,
            AppTab.Video,
            AppTab.Notes,
            AppTab.Books,
            AppTab.Renewals,
            AppTab.Settings,
        ),
        moved,
    )
    assertEquals(moved, moveTab(moved, AppTab.Podcasts, -1))
    assertEquals(moved, moveTab(moved, AppTab.Settings, 1))
  }

  @Test
  fun disabledTabsIgnoreUnknownValuesAndKeepSettingsAvailable() {
    assertEquals(
        setOf(AppTab.Reader, AppTab.Memos),
        parseDisabledTabs("Reader,Unknown,Settings,Memos,Reader"),
    )
    assertEquals(emptySet<AppTab>(), parseDisabledTabs(null))
  }

  @Test
  fun removedLibraryTabIsIgnoredFromSavedPreferences() {
    assertEquals(
        listOf(
            AppTab.Memos,
            AppTab.Podcasts,
            AppTab.Reader,
            AppTab.Music,
            AppTab.Video,
            AppTab.Notes,
            AppTab.Books,
            AppTab.Renewals,
            AppTab.Settings,
        ),
        parseTabOrder("Memos,Library,Podcasts"),
    )
    assertEquals(setOf(AppTab.Reader), parseDisabledTabs("Library,Reader"))
  }
}
