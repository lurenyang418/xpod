package app.xpod.ui.renewals

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.xpod.R
import app.xpod.data.CurrencySpendSummary
import app.xpod.data.RenewalCycle
import app.xpod.data.RenewalItemEntity
import app.xpod.data.RenewalRepository
import app.xpod.data.daysUntilDue
import app.xpod.data.formatMinorForInput
import app.xpod.data.parseAmountToMinor
import app.xpod.data.summarizeRenewalSpend
import app.xpod.ui.shared.StatusSeverity
import app.xpod.ui.shared.UiStatus
import app.xpod.util.runCatchingCancellable
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class RenewalFilter {
  Active,
  Paused,
  All,
}

data class RenewalEditorState(
    val id: Long = 0L,
    val name: String = "",
    val amountInput: String = "",
    val currencyCode: String = "CNY",
    val cycle: RenewalCycle = RenewalCycle.Monthly,
    val customCycleDaysInput: String = "30",
    val nextDueEpochDay: Long = LocalDate.now(ZoneId.systemDefault()).plusMonths(1).toEpochDay(),
    val autoRenew: Boolean = true,
    val reminderDaysBefore: Int = 3,
    val category: String = "",
    val note: String = "",
    val isPaused: Boolean = false,
    val createdEpochMs: Long = 0L,
    val showNameError: Boolean = false,
) {
  val isEditing: Boolean
    get() = id != 0L
}

data class RenewalsUiState(
    val allItems: List<RenewalItemEntity> = emptyList(),
    val visibleItems: List<RenewalItemEntity> = emptyList(),
    val spendSummaries: List<CurrencySpendSummary> = emptyList(),
    val activeCount: Int = 0,
    val pausedCount: Int = 0,
    val upcomingIn7DaysCount: Int = 0,
    val filter: RenewalFilter = RenewalFilter.Active,
    val query: String = "",
    val editor: RenewalEditorState? = null,
    val deleteTarget: RenewalItemEntity? = null,
    val todayEpochDay: Long = LocalDate.now(ZoneId.systemDefault()).toEpochDay(),
)

@HiltViewModel
class RenewalsViewModel
@Inject
constructor(
    private val repository: RenewalRepository,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
  private val filter = MutableStateFlow(RenewalFilter.Active)
  private val query = MutableStateFlow("")
  private val editor = MutableStateFlow<RenewalEditorState?>(null)
  private val deleteTarget = MutableStateFlow<RenewalItemEntity?>(null)
  private val todayEpochDay = MutableStateFlow(LocalDate.now(ZoneId.systemDefault()).toEpochDay())
  private val _status = MutableStateFlow<UiStatus?>(null)
  val status: StateFlow<UiStatus?> = _status

  val state: StateFlow<RenewalsUiState> =
      combine(
              repository.observeAll(),
              filter,
              query,
              editor,
              deleteTarget,
              todayEpochDay,
          ) { values ->
            @Suppress("UNCHECKED_CAST") val items = values[0] as List<RenewalItemEntity>
            val currentFilter = values[1] as RenewalFilter
            val currentQuery = values[2] as String
            val currentEditor = values[3] as RenewalEditorState?
            val currentDeleteTarget = values[4] as RenewalItemEntity?
            val currentTodayEpochDay = values[5] as Long
            val today = LocalDate.ofEpochDay(currentTodayEpochDay)

            val normalizedQuery = currentQuery.trim()
            val filtered = items.filter { item ->
              val matchesFilter =
                  when (currentFilter) {
                    RenewalFilter.Active -> !item.isPaused
                    RenewalFilter.Paused -> item.isPaused
                    RenewalFilter.All -> true
                  }
              val matchesQuery =
                  normalizedQuery.isBlank() ||
                      item.name.contains(normalizedQuery, ignoreCase = true) ||
                      item.category.contains(normalizedQuery, ignoreCase = true) ||
                      item.note.contains(normalizedQuery, ignoreCase = true)
              matchesFilter && matchesQuery
            }

            val activeItems = items.filterNot(RenewalItemEntity::isPaused)
            val upcoming7 = activeItems.count { item ->
              val days = daysUntilDue(item.nextDueEpochDay, today)
              days in 0L..7L
            }

            RenewalsUiState(
                allItems = items,
                visibleItems = filtered,
                spendSummaries = summarizeRenewalSpend(items),
                activeCount = activeItems.size,
                pausedCount = items.size - activeItems.size,
                upcomingIn7DaysCount = upcoming7,
                filter = currentFilter,
                query = currentQuery,
                editor = currentEditor,
                deleteTarget = currentDeleteTarget,
                todayEpochDay = currentTodayEpochDay,
            )
          }
          .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RenewalsUiState())

  fun dismissStatus() {
    _status.value = null
  }

  fun onScreenVisible() {
    val today = LocalDate.now(ZoneId.systemDefault())
    todayEpochDay.value = today.toEpochDay()
    viewModelScope.launch {
      runCatchingCancellable { repository.syncAutoRenewals(today) }
          .onFailure { Log.w("XPOD", "Unable to sync auto-renewals", it) }
    }
  }

  fun setFilter(value: RenewalFilter) {
    filter.value = value
  }

  fun setQuery(value: String) {
    query.value = value
  }

  fun openNewEditor() {
    val today = LocalDate.now(ZoneId.systemDefault())
    editor.value =
        RenewalEditorState(
            nextDueEpochDay = today.plusMonths(1).toEpochDay(),
        )
  }

  fun openEditEditor(item: RenewalItemEntity) {
    editor.value =
        RenewalEditorState(
            id = item.id,
            name = item.name,
            amountInput = formatMinorForInput(item.amountMinor),
            currencyCode = item.currencyCode,
            cycle = RenewalCycle.fromStorage(item.billingCycle),
            customCycleDaysInput = (item.customCycleDays ?: 30).toString(),
            nextDueEpochDay = item.nextDueEpochDay,
            autoRenew = item.autoRenew,
            reminderDaysBefore = item.reminderDaysBefore,
            category = item.category,
            note = item.note,
            isPaused = item.isPaused,
            createdEpochMs = item.createdEpochMs,
        )
  }

  fun dismissEditor() {
    editor.value = null
  }

  fun updateEditor(transform: (RenewalEditorState) -> RenewalEditorState) {
    val current = editor.value ?: return
    editor.value = transform(current)
  }

  fun saveEditor(onSavedWithReminder: () -> Unit = {}) {
    val current = editor.value ?: return
    if (current.name.trim().isEmpty()) {
      editor.value = current.copy(showNameError = true)
      return
    }
    val customDays =
        if (current.cycle == RenewalCycle.CustomDays) {
          current.customCycleDaysInput.trim().toIntOrNull()?.coerceIn(1, 3650) ?: 30
        } else {
          null
        }
    val entity =
        RenewalItemEntity(
            id = current.id,
            name = current.name.trim(),
            amountMinor = parseAmountToMinor(current.amountInput),
            currencyCode = current.currencyCode,
            billingCycle = current.cycle.name,
            customCycleDays = customDays,
            nextDueEpochDay = current.nextDueEpochDay,
            autoRenew = if (current.cycle == RenewalCycle.OneTime) false else current.autoRenew,
            reminderDaysBefore = current.reminderDaysBefore,
            category = current.category.trim(),
            note = current.note.trim(),
            isPaused = current.isPaused,
            createdEpochMs = current.createdEpochMs,
        )
    editor.value = null
    if (entity.reminderDaysBefore >= 0 && !entity.isPaused) {
      onSavedWithReminder()
    }
    viewModelScope.launch {
      runCatchingCancellable { repository.save(entity) }
          .onSuccess {
            _status.value = UiStatus(context.getString(R.string.renewal_saved))
          }
          .onFailure {
            Log.w("XPOD", "Unable to save renewal item", it)
            _status.value =
                UiStatus(context.getString(R.string.renewal_save_failed), StatusSeverity.Error)
          }
    }
  }

  fun markRenewed(item: RenewalItemEntity) {
    viewModelScope.launch {
      runCatchingCancellable { repository.markRenewed(item.id) }
          .onSuccess {
            _status.value = UiStatus(context.getString(R.string.renewal_marked_renewed))
          }
          .onFailure {
            Log.w("XPOD", "Unable to mark renewal item renewed", it)
            _status.value =
                UiStatus(context.getString(R.string.renewal_save_failed), StatusSeverity.Error)
          }
    }
  }

  fun togglePaused(item: RenewalItemEntity) {
    viewModelScope.launch {
      runCatchingCancellable { repository.setPaused(item.id, !item.isPaused) }
          .onFailure {
            Log.w("XPOD", "Unable to toggle renewal paused state", it)
            _status.value =
                UiStatus(context.getString(R.string.renewal_save_failed), StatusSeverity.Error)
          }
    }
  }

  fun requestDelete(item: RenewalItemEntity) {
    deleteTarget.value = item
  }

  fun dismissDelete() {
    deleteTarget.value = null
  }

  fun confirmDelete() {
    val target = deleteTarget.value ?: return
    deleteTarget.value = null
    viewModelScope.launch {
      runCatchingCancellable { repository.delete(target.id) }
          .onSuccess { _status.value = UiStatus(context.getString(R.string.renewal_deleted)) }
          .onFailure {
            Log.w("XPOD", "Unable to delete renewal item", it)
            _status.value =
                UiStatus(context.getString(R.string.renewal_delete_failed), StatusSeverity.Error)
          }
    }
  }

  fun exportBackup(uri: Uri) {
    viewModelScope.launch {
      runCatchingCancellable { repository.exportJson(uri) }
          .onSuccess { count ->
            _status.value =
                UiStatus(
                    context.resources.getQuantityString(
                        R.plurals.renewals_exported,
                        count,
                        count,
                    )
                )
          }
          .onFailure {
            Log.w("XPOD", "Unable to export renewals backup", it)
            _status.value =
                UiStatus(context.getString(R.string.renewals_export_failed), StatusSeverity.Error)
          }
    }
  }

  fun importBackup(uri: Uri) {
    viewModelScope.launch {
      runCatchingCancellable { repository.importJson(uri) }
          .onSuccess { count ->
            _status.value =
                UiStatus(
                    context.resources.getQuantityString(
                        R.plurals.renewals_imported,
                        count,
                        count,
                    )
                )
          }
          .onFailure {
            Log.w("XPOD", "Unable to import renewals backup", it)
            _status.value =
                UiStatus(context.getString(R.string.renewals_import_failed), StatusSeverity.Error)
          }
    }
  }
}
