package app.xpod.ui.renewals

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PauseCircleOutline
import androidx.compose.material.icons.filled.PlayCircleOutline
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.xpod.R
import app.xpod.data.CurrencySpendSummary
import app.xpod.data.RenewalCycle
import app.xpod.data.RenewalItemEntity
import app.xpod.data.daysUntilDue
import app.xpod.data.formatMinorAmount
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RenewalsScreen(
    state: RenewalsUiState,
    onVisible: () -> Unit,
    setFilter: (RenewalFilter) -> Unit,
    setQuery: (String) -> Unit,
    openNewEditor: () -> Unit,
    openEditEditor: (RenewalItemEntity) -> Unit,
    dismissEditor: () -> Unit,
    updateEditor: ((RenewalEditorState) -> RenewalEditorState) -> Unit,
    saveEditor: () -> Unit,
    markRenewed: (RenewalItemEntity) -> Unit,
    togglePaused: (RenewalItemEntity) -> Unit,
    requestDelete: (RenewalItemEntity) -> Unit,
    dismissDelete: () -> Unit,
    confirmDelete: () -> Unit,
    exportBackup: () -> Unit,
    importBackup: () -> Unit,
) {
  LaunchedEffect(Unit) { onVisible() }

  var searchOpen by rememberSaveable { mutableStateOf(false) }
  val dateFormatter = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
  val today = remember(state.todayEpochDay) { LocalDate.ofEpochDay(state.todayEpochDay) }

  BackHandler(enabled = searchOpen || state.query.isNotBlank()) {
    searchOpen = false
    setQuery("")
  }

  Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
      Row(
          Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
      ) {
        if (searchOpen) {
          OutlinedTextField(
              value = state.query,
              onValueChange = setQuery,
              modifier = Modifier.weight(1f).padding(vertical = 4.dp),
              textStyle = MaterialTheme.typography.bodyMedium,
              placeholder = {
                Text(
                    stringResource(R.string.search_renewals),
                    style = MaterialTheme.typography.bodyMedium,
                )
              },
              leadingIcon = { Icon(Icons.Filled.Search, null) },
              trailingIcon = {
                if (state.query.isNotBlank()) {
                  IconButton(onClick = { setQuery("") }) {
                    Icon(Icons.Filled.Close, stringResource(R.string.clear_search))
                  }
                }
              },
              singleLine = true,
          )
          IconButton(
              onClick = {
                searchOpen = false
                setQuery("")
              }
          ) {
            Icon(Icons.Filled.Close, stringResource(R.string.close_search))
          }
        } else {
          Text(
              stringResource(R.string.renewals),
              Modifier.weight(1f).padding(start = 4.dp),
              style = MaterialTheme.typography.headlineSmall,
          )
          if (state.allItems.isNotEmpty()) {
            IconButton(onClick = { searchOpen = true }) {
              Icon(Icons.Filled.Search, stringResource(R.string.search_renewals_action))
            }
          }
          TooltipBox(
              positionProvider =
                  TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
              tooltip = { PlainTooltip { Text(stringResource(R.string.export_renewals_backup)) } },
              state = rememberTooltipState(),
          ) {
            IconButton(onClick = exportBackup) {
              Icon(Icons.Filled.Upload, stringResource(R.string.export_renewals_backup))
            }
          }
          TooltipBox(
              positionProvider =
                  TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
              tooltip = { PlainTooltip { Text(stringResource(R.string.import_renewals_backup)) } },
              state = rememberTooltipState(),
          ) {
            IconButton(onClick = importBackup) {
              Icon(Icons.Filled.Download, stringResource(R.string.import_renewals_backup))
            }
          }
        }
      }

      if (state.allItems.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
          Surface(
              color = MaterialTheme.colorScheme.primaryContainer,
              shape = RoundedCornerShape(24.dp),
              modifier = Modifier.size(72.dp),
          ) {
            Box(contentAlignment = Alignment.Center) {
              Icon(
                  Icons.Filled.EventRepeat,
                  contentDescription = null,
                  modifier = Modifier.size(36.dp),
                  tint = MaterialTheme.colorScheme.onPrimaryContainer,
              )
            }
          }
          Text(
              stringResource(R.string.no_renewals_title),
              Modifier.padding(top = 20.dp),
              style = MaterialTheme.typography.titleLarge,
          )
          Text(
              stringResource(R.string.no_renewals_summary),
              Modifier.padding(top = 8.dp, bottom = 24.dp),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
          )
          Button(onClick = openNewEditor) {
            Icon(Icons.Filled.Add, null)
            Text(stringResource(R.string.add_renewal), Modifier.padding(start = 6.dp))
          }
        }
      } else {
        LazyRow(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          items(RenewalFilter.entries, key = { it.name }) { item ->
            val selected = state.filter == item
            val count =
                when (item) {
                  RenewalFilter.Active -> state.activeCount
                  RenewalFilter.Paused -> state.pausedCount
                  RenewalFilter.All -> state.allItems.size
                }
            val label =
                stringResource(
                    when (item) {
                      RenewalFilter.Active -> R.string.renewal_filter_active
                      RenewalFilter.Paused -> R.string.renewal_filter_paused
                      RenewalFilter.All -> R.string.renewal_filter_all
                    }
                )
            FilterChip(
                selected = selected,
                onClick = { setFilter(item) },
                leadingIcon =
                    if (selected) {
                      {
                        Icon(
                            Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                        )
                      }
                    } else {
                      null
                    },
                label = { Text("$label $count") },
            )
          }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          item(key = "summary") {
            RenewalSummaryCard(
                summaries = state.spendSummaries,
                activeCount = state.activeCount,
                upcomingCount = state.upcomingIn7DaysCount,
            )
          }
          if (state.visibleItems.isEmpty()) {
            item(key = "empty_filtered") {
              Text(
                  stringResource(R.string.no_renewals_match),
                  Modifier.padding(20.dp),
                  style = MaterialTheme.typography.bodyLarge,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          } else {
            items(state.visibleItems, key = { "renewal:${it.id}" }) { item ->
              RenewalCard(
                  item = item,
                  today = today,
                  dateFormatter = dateFormatter,
                  modifier = Modifier.animateItem(),
                  onClick = { openEditEditor(item) },
                  onMarkRenewed = { markRenewed(item) },
                  onTogglePaused = { togglePaused(item) },
                  onDelete = { requestDelete(item) },
              )
            }
          }
        }
      }
    }

    if (state.allItems.isNotEmpty()) {
      FloatingActionButton(
          onClick = openNewEditor,
          modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("renewals_add_fab"),
      ) {
        Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.add_renewal))
      }
    }
  }

  state.editor?.let { editorState ->
    RenewalEditorSheet(
        state = editorState,
        onDismiss = dismissEditor,
        onUpdate = updateEditor,
        onSave = saveEditor,
    )
  }

  state.deleteTarget?.let { target ->
    AlertDialog(
        onDismissRequest = dismissDelete,
        title = { Text(stringResource(R.string.delete_renewal_title)) },
        text = { Text(stringResource(R.string.delete_renewal_message, target.name)) },
        confirmButton = {
          TextButton(onClick = confirmDelete) { Text(stringResource(R.string.delete)) }
        },
        dismissButton = {
          TextButton(onClick = dismissDelete) { Text(stringResource(R.string.cancel)) }
        },
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RenewalSummaryCard(
    summaries: List<CurrencySpendSummary>,
    activeCount: Int,
    upcomingCount: Int,
) {
  Surface(
      color = MaterialTheme.colorScheme.primaryContainer,
      shape = RoundedCornerShape(20.dp),
      modifier = Modifier.fillMaxWidth(),
  ) {
    Column(Modifier.fillMaxWidth().padding(18.dp)) {
      Row(
          Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
            stringResource(R.string.renewal_spend_overview),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
        )
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
            shape = RoundedCornerShape(100.dp),
        ) {
          Text(
              pluralStringResource(R.plurals.renewal_active_count, activeCount, activeCount),
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurface,
          )
        }
      }
      Spacer(Modifier.height(10.dp))
      if (summaries.isEmpty()) {
        Text(
            stringResource(R.string.renewal_no_priced_items),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
        )
      } else {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          summaries.forEach { summary ->
            Column {
              Text(
                  stringResource(
                      R.string.renewal_per_month,
                      formatMinorAmount(summary.monthlyMinor, summary.currencyCode),
                  ),
                  style = MaterialTheme.typography.headlineSmall,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.onPrimaryContainer,
              )
              Text(
                  stringResource(
                      R.string.renewal_per_year,
                      formatMinorAmount(summary.yearlyMinor, summary.currencyCode),
                  ),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
              )
            }
          }
        }
      }
      if (upcomingCount > 0) {
        Spacer(Modifier.height(12.dp))
        Surface(
            color = MaterialTheme.colorScheme.tertiaryContainer,
            shape = RoundedCornerShape(12.dp),
        ) {
          Row(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
                Icons.Filled.NotificationsActive,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Text(
                pluralStringResource(
                    R.plurals.renewal_upcoming_7_days,
                    upcomingCount,
                    upcomingCount,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun RenewalCard(
    item: RenewalItemEntity,
    today: LocalDate,
    dateFormatter: DateTimeFormatter,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onMarkRenewed: () -> Unit,
    onTogglePaused: () -> Unit,
    onDelete: () -> Unit,
) {
  val days = daysUntilDue(item.nextDueEpochDay, today)
  val dueDate = LocalDate.ofEpochDay(item.nextDueEpochDay)
  val cycle = RenewalCycle.fromStorage(item.billingCycle)
  var menuExpanded by remember(item.id) { mutableStateOf(false) }

  val badgeContainerColor =
      when {
        item.isPaused -> MaterialTheme.colorScheme.surfaceVariant
        days <= 3L -> MaterialTheme.colorScheme.errorContainer
        days <= 7L -> MaterialTheme.colorScheme.tertiaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
      }
  val badgeContentColor =
      when {
        item.isPaused -> MaterialTheme.colorScheme.onSurfaceVariant
        days <= 3L -> MaterialTheme.colorScheme.onErrorContainer
        days <= 7L -> MaterialTheme.colorScheme.onTertiaryContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
      }
  val progressColor =
      when {
        item.isPaused -> MaterialTheme.colorScheme.outlineVariant
        days <= 3L -> MaterialTheme.colorScheme.error
        days <= 7L -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
      }

  val cycleSpanDays =
      when (cycle) {
        RenewalCycle.Monthly -> 30f
        RenewalCycle.Quarterly -> 90f
        RenewalCycle.Yearly -> 365f
        RenewalCycle.CustomDays -> (item.customCycleDays ?: 30).coerceAtLeast(1).toFloat()
        RenewalCycle.OneTime -> 30f
      }
  val cycleProgress =
      if (item.isPaused) {
        0f
      } else {
        (1f - (days.coerceAtLeast(0L).toFloat() / cycleSpanDays)).coerceIn(0.06f, 1f)
      }

  Surface(
      color = MaterialTheme.colorScheme.surfaceContainerLow,
      shape = RoundedCornerShape(18.dp),
      modifier =
          modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable(onClick = onClick),
  ) {
    Column(Modifier.fillMaxWidth()) {
      Row(
          modifier =
              Modifier.fillMaxWidth()
                  .padding(start = 14.dp, top = 12.dp, bottom = 10.dp, end = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
      ) {
        RenewalAvatar(name = item.name, isPaused = item.isPaused)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
          Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (item.category.isNotBlank()) {
              Surface(
                  color = MaterialTheme.colorScheme.surfaceVariant,
                  shape = RoundedCornerShape(6.dp),
              ) {
                Text(
                    item.category,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
              }
            }
          }
          Spacer(Modifier.height(3.dp))
          val amountText =
              item.amountMinor
                  ?.takeIf { it > 0L }
                  ?.let {
                    formatMinorAmount(it, item.currencyCode)
                  }
          val cycleText = renewalCycleLabel(cycle, item.customCycleDays)
          Text(
              if (amountText != null) "$amountText · $cycleText" else cycleText,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
          )
          Spacer(Modifier.height(2.dp))
          Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
                dueDate.format(dateFormatter),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (item.reminderDaysBefore >= 0 && !item.isPaused) {
              Icon(
                  Icons.Filled.NotificationsActive,
                  contentDescription = null,
                  modifier = Modifier.size(13.dp),
                  tint = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }

        Surface(
            color = badgeContainerColor,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.padding(start = 8.dp).widthIn(min = 64.dp),
        ) {
          Column(
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            when {
              item.isPaused -> {
                Text(
                    stringResource(R.string.renewal_status_paused),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeContentColor,
                )
              }
              days == 0L -> {
                Text(
                    stringResource(R.string.renewal_due_today),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = badgeContentColor,
                )
              }
              days < 0L -> {
                val overdue = (-days).toInt()
                Text(
                    "-$overdue",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = badgeContentColor,
                )
                Text(
                    pluralStringResource(R.plurals.renewal_overdue_days, overdue, overdue),
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeContentColor,
                )
              }
              else -> {
                val remaining = days.toInt()
                Text(
                    remaining.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = badgeContentColor,
                )
                Text(
                    pluralStringResource(R.plurals.renewal_due_in_days, remaining, remaining),
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeContentColor,
                )
              }
            }
          }
        }

        Box {
          IconButton(onClick = { menuExpanded = true }) {
            Icon(Icons.Filled.MoreVert, stringResource(R.string.renewal_item_actions))
          }
          DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            if (!item.isPaused) {
              DropdownMenuItem(
                  text = { Text(stringResource(R.string.renewal_mark_renewed)) },
                  leadingIcon = { Icon(Icons.Filled.CheckCircle, null) },
                  onClick = {
                    menuExpanded = false
                    onMarkRenewed()
                  },
              )
            }
            DropdownMenuItem(
                text = {
                  Text(
                      stringResource(
                          if (item.isPaused) R.string.renewal_resume else R.string.renewal_pause
                      )
                  )
                },
                leadingIcon = {
                  Icon(
                      if (item.isPaused) Icons.Filled.PlayCircleOutline
                      else Icons.Filled.PauseCircleOutline,
                      null,
                  )
                },
                onClick = {
                  menuExpanded = false
                  onTogglePaused()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.edit)) },
                leadingIcon = { Icon(Icons.Filled.Edit, null) },
                onClick = {
                  menuExpanded = false
                  onClick()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.delete)) },
                leadingIcon = { Icon(Icons.Filled.Delete, null) },
                onClick = {
                  menuExpanded = false
                  onDelete()
                },
            )
          }
        }
      }
      if (!item.isPaused) {
        LinearProgressIndicator(
            progress = { cycleProgress },
            modifier = Modifier.fillMaxWidth().height(3.dp),
            color = progressColor,
            trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            strokeCap = StrokeCap.Butt,
            drawStopIndicator = {},
        )
      }
    }
  }
}

@Composable
private fun RenewalAvatar(name: String, isPaused: Boolean) {
  val paletteIndex = abs(name.hashCode()) % 3
  val containerColor =
      if (isPaused) {
        MaterialTheme.colorScheme.surfaceVariant
      } else {
        when (paletteIndex) {
          0 -> MaterialTheme.colorScheme.primaryContainer
          1 -> MaterialTheme.colorScheme.secondaryContainer
          else -> MaterialTheme.colorScheme.tertiaryContainer
        }
      }
  val contentColor =
      if (isPaused) {
        MaterialTheme.colorScheme.onSurfaceVariant
      } else {
        when (paletteIndex) {
          0 -> MaterialTheme.colorScheme.onPrimaryContainer
          1 -> MaterialTheme.colorScheme.onSecondaryContainer
          else -> MaterialTheme.colorScheme.onTertiaryContainer
        }
      }
  val initial = name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"
  Surface(
      color = containerColor,
      shape = RoundedCornerShape(14.dp),
      modifier = Modifier.size(44.dp),
  ) {
    Box(contentAlignment = Alignment.Center) {
      Text(
          initial,
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = contentColor,
      )
    }
  }
}

@Composable
internal fun renewalCycleLabel(cycle: RenewalCycle, customDays: Int?): String =
    when (cycle) {
      RenewalCycle.Monthly -> stringResource(R.string.renewal_cycle_monthly)
      RenewalCycle.Quarterly -> stringResource(R.string.renewal_cycle_quarterly)
      RenewalCycle.Yearly -> stringResource(R.string.renewal_cycle_yearly)
      RenewalCycle.CustomDays -> {
        val days = (customDays ?: 30).coerceAtLeast(1)
        pluralStringResource(R.plurals.renewal_cycle_custom_days, days, days)
      }
      RenewalCycle.OneTime -> stringResource(R.string.renewal_cycle_one_time)
    }
