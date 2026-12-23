package app.xpod.ui.renewals

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CalendarViewMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import app.xpod.R
import app.xpod.data.RENEWAL_REMINDER_OPTIONS
import app.xpod.data.RenewalCycle
import app.xpod.data.SUPPORTED_RENEWAL_CURRENCIES
import app.xpod.data.renewalCurrencySymbol
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RenewalEditorSheet(
    state: RenewalEditorState,
    onDismiss: () -> Unit,
    onUpdate: ((RenewalEditorState) -> RenewalEditorState) -> Unit,
    onSave: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val scrollState = rememberScrollState()
  var showDatePicker by remember { mutableStateOf(false) }
  var currencyMenuExpanded by remember { mutableStateOf(false) }
  val dateFormatter = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
  val selectedDate = remember(state.nextDueEpochDay) { LocalDate.ofEpochDay(state.nextDueEpochDay) }

  LaunchedEffect(showDatePicker) {
    if (showDatePicker) {
      delay(160)
      scrollState.animateScrollTo((scrollState.value + 520).coerceAtMost(scrollState.maxValue))
    }
  }

  ModalBottomSheet(
      onDismissRequest = onDismiss,
      sheetState = sheetState,
  ) {
    Column(
        modifier = Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp),
    ) {
      Row(
          modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(onClick = onDismiss) {
          Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.cancel))
        }
        Text(
            stringResource(if (state.isEditing) R.string.edit_renewal else R.string.add_renewal),
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            style = MaterialTheme.typography.titleLarge,
        )
        FilledIconButton(onClick = onSave) {
          Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.save))
        }
      }

      Column(
          modifier = Modifier.fillMaxWidth().verticalScroll(scrollState).padding(bottom = 24.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        OutlinedTextField(
            value = state.name,
            onValueChange = { value -> onUpdate { it.copy(name = value, showNameError = false) } },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.renewal_name_label)) },
            placeholder = { Text(stringResource(R.string.renewal_name_placeholder)) },
            isError = state.showNameError,
            supportingText =
                if (state.showNameError) {
                  { Text(stringResource(R.string.renewal_name_required)) }
                } else {
                  null
                },
            singleLine = true,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedTextField(
              value = state.amountInput,
              onValueChange = { value ->
                val filtered = value.filter { it.isDigit() || it == '.' }
                onUpdate { it.copy(amountInput = filtered) }
              },
              modifier = Modifier.weight(1f),
              label = { Text(stringResource(R.string.renewal_amount_label)) },
              placeholder = {
                Text(
                    stringResource(R.string.renewal_amount_placeholder),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
              },
              prefix = { Text("${renewalCurrencySymbol(state.currencyCode).trim()} ") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              singleLine = true,
          )
          Box(modifier = Modifier.padding(top = 8.dp)) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier =
                    Modifier.width(84.dp).height(56.dp).clip(RoundedCornerShape(12.dp)).clickable {
                      currencyMenuExpanded = true
                    },
            ) {
              Row(
                  modifier = Modifier.padding(horizontal = 10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.Center,
              ) {
                Text(
                    state.currencyCode,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Icon(
                    Icons.Filled.ArrowDropDown,
                    contentDescription = stringResource(R.string.renewal_currency_label),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
              }
            }
            if (currencyMenuExpanded) {
              val popupOffsetY = with(LocalDensity.current) { 60.dp.roundToPx() }
              Popup(
                  alignment = Alignment.TopCenter,
                  offset = IntOffset(0, popupOffsetY),
                  onDismissRequest = { currencyMenuExpanded = false },
                  properties = PopupProperties(focusable = true),
              ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(14.dp),
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier.width(84.dp),
                ) {
                  Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    SUPPORTED_RENEWAL_CURRENCIES.forEach { code ->
                      val selected = state.currencyCode == code
                      Box(
                          modifier =
                              Modifier.fillMaxWidth()
                                  .background(
                                      if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(
                                            alpha = 0.6f
                                        )
                                      } else {
                                        MaterialTheme.colorScheme.surfaceContainer
                                      }
                                  )
                                  .clickable {
                                    onUpdate { it.copy(currencyCode = code) }
                                    currencyMenuExpanded = false
                                  }
                                  .padding(vertical = 10.dp),
                          contentAlignment = Alignment.Center,
                      ) {
                        Text(
                            code,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color =
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface,
                        )
                      }
                    }
                  }
                }
              }
            }
          }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          val selectedCycleName =
              when (state.cycle) {
                RenewalCycle.Monthly -> stringResource(R.string.renewal_cycle_monthly)
                RenewalCycle.Quarterly -> stringResource(R.string.renewal_cycle_quarterly)
                RenewalCycle.Yearly -> stringResource(R.string.renewal_cycle_yearly)
                RenewalCycle.CustomDays -> stringResource(R.string.renewal_cycle_custom)
                RenewalCycle.OneTime -> stringResource(R.string.renewal_cycle_one_time)
              }
          Text(
              "${stringResource(R.string.renewal_cycle_label)} · $selectedCycleName",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            RenewalCycle.entries.forEach { cycle ->
              val selected = state.cycle == cycle
              val cycleDescription =
                  when (cycle) {
                    RenewalCycle.Monthly -> stringResource(R.string.renewal_cycle_monthly)
                    RenewalCycle.Quarterly -> stringResource(R.string.renewal_cycle_quarterly)
                    RenewalCycle.Yearly -> stringResource(R.string.renewal_cycle_yearly)
                    RenewalCycle.CustomDays -> stringResource(R.string.renewal_cycle_custom)
                    RenewalCycle.OneTime -> stringResource(R.string.renewal_cycle_one_time)
                  }
              Surface(
                  color =
                      if (selected) MaterialTheme.colorScheme.secondaryContainer
                      else MaterialTheme.colorScheme.surfaceContainerHigh,
                  shape = RoundedCornerShape(12.dp),
                  modifier =
                      Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(12.dp)).clickable {
                        onUpdate {
                          it.copy(
                              cycle = cycle,
                              autoRenew =
                                  if (cycle == RenewalCycle.OneTime) false else it.autoRenew,
                          )
                        }
                      },
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Icon(
                      when (cycle) {
                        RenewalCycle.Monthly -> Icons.Filled.CalendarViewMonth
                        RenewalCycle.Quarterly -> Icons.Filled.DateRange
                        RenewalCycle.Yearly -> Icons.Filled.Event
                        RenewalCycle.CustomDays -> Icons.Filled.Tune
                        RenewalCycle.OneTime -> Icons.Filled.EventAvailable
                      },
                      contentDescription = cycleDescription,
                      tint =
                          if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                          else MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }
          }
        }

        if (state.cycle == RenewalCycle.CustomDays) {
          OutlinedTextField(
              value = state.customCycleDaysInput,
              onValueChange = { value ->
                onUpdate { it.copy(customCycleDaysInput = value.filter(Char::isDigit).take(4)) }
              },
              modifier = Modifier.fillMaxWidth(),
              label = { Text(stringResource(R.string.renewal_custom_days_label)) },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              singleLine = true,
          )
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(14.dp),
            modifier =
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
                  showDatePicker = !showDatePicker
                },
        ) {
          Row(
              modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column {
              Text(
                  stringResource(R.string.renewal_next_due_label),
                  style = MaterialTheme.typography.labelMedium,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Spacer(Modifier.height(2.dp))
              Text(
                  selectedDate.format(dateFormatter),
                  style = MaterialTheme.typography.bodyLarge,
                  fontWeight = FontWeight.Medium,
              )
            }
            Icon(
                Icons.Filled.CalendarMonth,
                contentDescription = stringResource(R.string.renewal_pick_date),
                tint = MaterialTheme.colorScheme.primary,
            )
          }
        }

        AnimatedVisibility(
            visible = showDatePicker,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
          InlineCalendarPicker(
              selectedDate = selectedDate,
              onDateSelected = { picked ->
                onUpdate { it.copy(nextDueEpochDay = picked.toEpochDay()) }
                showDatePicker = false
              },
          )
        }

        if (state.cycle != RenewalCycle.OneTime) {
          Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) {
              Text(
                  stringResource(R.string.renewal_auto_renew_label),
                  style = MaterialTheme.typography.bodyLarge,
              )
              Text(
                  stringResource(R.string.renewal_auto_renew_summary),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            Switch(
                checked = state.autoRenew,
                onCheckedChange = { checked -> onUpdate { it.copy(autoRenew = checked) } },
            )
          }
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
              stringResource(R.string.renewal_reminder_label),
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(RENEWAL_REMINDER_OPTIONS, key = { it }) { days ->
              val selected = state.reminderDaysBefore == days
              FilterChip(
                  selected = selected,
                  onClick = { onUpdate { it.copy(reminderDaysBefore = days) } },
                  label = {
                    Text(
                        when {
                          days < 0 -> stringResource(R.string.renewal_reminder_off)
                          days == 0 -> stringResource(R.string.renewal_reminder_same_day)
                          else ->
                              pluralStringResource(
                                  R.plurals.renewal_reminder_days_before,
                                  days,
                                  days,
                              )
                        }
                    )
                  },
              )
            }
          }
        }

        OutlinedTextField(
            value = state.category,
            onValueChange = { value -> onUpdate { it.copy(category = value.take(32)) } },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.renewal_category_label)) },
            placeholder = { Text(stringResource(R.string.renewal_category_placeholder)) },
            singleLine = true,
        )

        OutlinedTextField(
            value = state.note,
            onValueChange = { value -> onUpdate { it.copy(note = value.take(500)) } },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.renewal_note_label)) },
            minLines = 2,
            maxLines = 4,
        )
      }
    }
  }
}

@Composable
private fun InlineCalendarPicker(
    selectedDate: LocalDate,
    onDateSelected: (LocalDate) -> Unit,
) {
  var displayedMonth by remember(selectedDate) { mutableStateOf(YearMonth.from(selectedDate)) }
  val today = remember { LocalDate.now(ZoneId.systemDefault()) }
  val locale = LocalLocale.current.platformLocale
  val monthFormatter = remember(locale) { DateTimeFormatter.ofPattern("yyyy / MM", locale) }
  val daysOfWeek = remember {
    listOf(
        DayOfWeek.MONDAY,
        DayOfWeek.TUESDAY,
        DayOfWeek.WEDNESDAY,
        DayOfWeek.THURSDAY,
        DayOfWeek.FRIDAY,
        DayOfWeek.SATURDAY,
        DayOfWeek.SUNDAY,
    )
  }

  Surface(
      color = MaterialTheme.colorScheme.surfaceContainer,
      shape = RoundedCornerShape(18.dp),
      modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
      Row(
          modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        IconButton(onClick = { displayedMonth = displayedMonth.minusMonths(1) }) {
          Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = null)
        }
        Text(
            displayedMonth.format(monthFormatter),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        IconButton(onClick = { displayedMonth = displayedMonth.plusMonths(1) }) {
          Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
        }
      }

      Row(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        daysOfWeek.forEach { dayOfWeek ->
          Text(
              text = dayOfWeek.getDisplayName(TextStyle.NARROW, locale),
              modifier = Modifier.weight(1f),
              textAlign = TextAlign.Center,
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      val firstDayOfMonth = displayedMonth.atDay(1)
      val leadingEmpty = firstDayOfMonth.dayOfWeek.value - 1
      val daysInMonth = displayedMonth.lengthOfMonth()
      val totalCells = ((leadingEmpty + daysInMonth + 6) / 7) * 7

      for (rowStart in 0 until totalCells step 7) {
        Row(modifier = Modifier.fillMaxWidth()) {
          for (col in 0 until 7) {
            val dayNumber = rowStart + col - leadingEmpty + 1
            if (dayNumber !in 1..daysInMonth) {
              Spacer(modifier = Modifier.weight(1f).aspectRatio(1f))
            } else {
              val date = displayedMonth.atDay(dayNumber)
              val isSelected = date == selectedDate
              val isToday = date == today
              Box(
                  modifier =
                      Modifier.weight(1f)
                          .aspectRatio(1f)
                          .padding(2.dp)
                          .clip(CircleShape)
                          .clickable { onDateSelected(date) },
                  contentAlignment = Alignment.Center,
              ) {
                Surface(
                    color =
                        when {
                          isSelected -> MaterialTheme.colorScheme.primary
                          isToday -> MaterialTheme.colorScheme.secondaryContainer
                          else -> MaterialTheme.colorScheme.surfaceContainer
                        },
                    shape = CircleShape,
                    modifier = Modifier.size(36.dp),
                ) {
                  Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = dayNumber.toString(),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight =
                            if (isSelected || isToday) FontWeight.SemiBold else FontWeight.Normal,
                        color =
                            when {
                              isSelected -> MaterialTheme.colorScheme.onPrimary
                              isToday -> MaterialTheme.colorScheme.onSecondaryContainer
                              else -> MaterialTheme.colorScheme.onSurface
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
  }
}
