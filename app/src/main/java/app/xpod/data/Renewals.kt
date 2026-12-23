package app.xpod.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.InputStream
import java.io.OutputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

enum class RenewalCycle {
  Monthly,
  Quarterly,
  Yearly,
  CustomDays,
  OneTime;

  companion object {
    fun fromStorage(value: String): RenewalCycle =
        entries.firstOrNull { it.name == value } ?: Monthly
  }
}

data class CurrencySpendSummary(
    val currencyCode: String,
    val monthlyMinor: Long,
    val yearlyMinor: Long,
)

val SUPPORTED_RENEWAL_CURRENCIES: List<String> = listOf("CNY", "USD", "HKD", "EUR", "JPY", "GBP")

val RENEWAL_REMINDER_OPTIONS: List<Int> = listOf(-1, 0, 1, 3, 7)

fun renewalCurrencySymbol(currencyCode: String): String =
    when (currencyCode.uppercase(Locale.ROOT)) {
      "CNY" -> "¥"
      "USD" -> "$"
      "HKD" -> "HK$"
      "EUR" -> "€"
      "JPY" -> "JP¥"
      "GBP" -> "£"
      else -> "${currencyCode.uppercase(Locale.ROOT)} "
    }

fun formatMinorAmount(amountMinor: Long, currencyCode: String): String {
  val symbol = renewalCurrencySymbol(currencyCode)
  val major = BigDecimal.valueOf(amountMinor).movePointLeft(2)
  val isWhole = amountMinor % 100L == 0L
  val pattern = if (isWhole) "#,##0" else "#,##0.00"
  val formatted = DecimalFormat(pattern).format(major)
  return "$symbol$formatted"
}

fun parseAmountToMinor(input: String): Long? {
  val cleaned = input.trim().replace(",", "")
  if (cleaned.isEmpty()) return null
  val decimal = cleaned.toBigDecimalOrNull() ?: return null
  if (decimal <= BigDecimal.ZERO) return null
  val scaled = decimal.movePointRight(2).setScale(0, RoundingMode.HALF_UP)
  return runCatching { scaled.longValueExact() }.getOrNull()?.takeIf { it > 0L }
}

fun formatMinorForInput(amountMinor: Long?): String {
  if (amountMinor == null || amountMinor <= 0L) return ""
  val major = BigDecimal.valueOf(amountMinor).movePointLeft(2)
  return if (amountMinor % 100L == 0L) {
    major.setScale(0, RoundingMode.DOWN).toPlainString()
  } else {
    major.setScale(2, RoundingMode.HALF_UP).toPlainString()
  }
}

fun advanceDueDate(dueDate: LocalDate, cycle: RenewalCycle, customDays: Int?): LocalDate? =
    when (cycle) {
      RenewalCycle.Monthly -> dueDate.plusMonths(1)
      RenewalCycle.Quarterly -> dueDate.plusMonths(3)
      RenewalCycle.Yearly -> dueDate.plusYears(1)
      RenewalCycle.CustomDays -> {
        val days = (customDays ?: 30).coerceAtLeast(1)
        dueDate.plusDays(days.toLong())
      }
      RenewalCycle.OneTime -> null
    }

fun rollForwardAutoRenewDate(
    dueDate: LocalDate,
    today: LocalDate,
    cycle: RenewalCycle,
    customDays: Int?,
): LocalDate {
  if (cycle == RenewalCycle.OneTime || !dueDate.isBefore(today)) return dueDate
  var current = dueDate
  var steps = 0
  while (current.isBefore(today) && steps < MAX_AUTO_ROLL_STEPS) {
    current = advanceDueDate(current, cycle, customDays) ?: break
    steps++
  }
  return current
}

fun daysUntilDue(dueEpochDay: Long, today: LocalDate): Long = dueEpochDay - today.toEpochDay()

fun monthlyCostMinor(item: RenewalItemEntity): Long? {
  val amount = item.amountMinor?.takeIf { it > 0L } ?: return null
  return when (RenewalCycle.fromStorage(item.billingCycle)) {
    RenewalCycle.Monthly -> amount
    RenewalCycle.Quarterly -> (amount / 3.0).roundToLong()
    RenewalCycle.Yearly -> (amount / 12.0).roundToLong()
    RenewalCycle.CustomDays -> {
      val days = (item.customCycleDays ?: 30).coerceAtLeast(1)
      (amount * 30.4375 / days).roundToLong()
    }
    RenewalCycle.OneTime -> null
  }
}

fun yearlyCostMinor(item: RenewalItemEntity): Long? {
  val amount = item.amountMinor?.takeIf { it > 0L } ?: return null
  return when (RenewalCycle.fromStorage(item.billingCycle)) {
    RenewalCycle.Monthly -> amount * 12L
    RenewalCycle.Quarterly -> amount * 4L
    RenewalCycle.Yearly -> amount
    RenewalCycle.CustomDays -> {
      val days = (item.customCycleDays ?: 30).coerceAtLeast(1)
      (amount * 365.25 / days).roundToLong()
    }
    RenewalCycle.OneTime -> null
  }
}

fun summarizeRenewalSpend(items: List<RenewalItemEntity>): List<CurrencySpendSummary> {
  val activeRecurring = items.filter { !it.isPaused && (it.amountMinor ?: 0L) > 0L }
  val grouped = linkedMapOf<String, Pair<Long, Long>>()
  activeRecurring.forEach { item ->
    val monthly = monthlyCostMinor(item) ?: return@forEach
    val yearly = yearlyCostMinor(item) ?: return@forEach
    val code = item.currencyCode.uppercase(Locale.ROOT)
    val prev = grouped[code] ?: (0L to 0L)
    grouped[code] = (prev.first + monthly) to (prev.second + yearly)
  }
  return grouped.entries.map { (code, totals) ->
    CurrencySpendSummary(
        currencyCode = code,
        monthlyMinor = totals.first,
        yearlyMinor = totals.second,
    )
  }
}

fun isDueForReminder(item: RenewalItemEntity, today: LocalDate): Boolean {
  if (item.isPaused || item.reminderDaysBefore < 0) return false
  val days = daysUntilDue(item.nextDueEpochDay, today)
  if (days < 0L || days > item.reminderDaysBefore.toLong()) return false
  return item.lastNotifiedDueEpochDay != item.nextDueEpochDay
}

internal object RenewalBackupCodec {
  private const val MAX_BACKUP_BYTES = 5 * 1024 * 1024
  private val json = Json { prettyPrint = true }

  fun encode(items: List<RenewalItemEntity>): String {
    val root = buildJsonObject {
      put("version", 1)
      put(
          "items",
          buildJsonArray {
            items.forEach { item ->
              add(
                  buildJsonObject {
                    put("name", item.name)
                    if (item.amountMinor != null) put("amountMinor", item.amountMinor)
                    else put("amountMinor", JsonNull)
                    put("currencyCode", item.currencyCode)
                    put("billingCycle", item.billingCycle)
                    if (item.customCycleDays != null) put("customCycleDays", item.customCycleDays)
                    else put("customCycleDays", JsonNull)
                    put("nextDueEpochDay", item.nextDueEpochDay)
                    put("autoRenew", item.autoRenew)
                    put("reminderDaysBefore", item.reminderDaysBefore)
                    put("category", item.category)
                    put("note", item.note)
                    put("isPaused", item.isPaused)
                  }
              )
            }
          },
      )
    }
    return json.encodeToString(JsonObject.serializer(), root)
  }

  suspend fun decode(input: InputStream, nowEpochMs: Long): List<RenewalItemEntity> {
    val bytes = readBytesAtMost(input, MAX_BACKUP_BYTES)
    val root = json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
    val items = root["items"]?.jsonArray ?: return emptyList()
    return items.mapNotNull { element ->
      val obj = element.jsonObject
      val trimmedName = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
      if (trimmedName.isEmpty()) return@mapNotNull null
      val nextDueEpochDay =
          obj["nextDueEpochDay"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
      val cycle =
          RenewalCycle.fromStorage(
              obj["billingCycle"]?.jsonPrimitive?.contentOrNull ?: RenewalCycle.Monthly.name
          )
      val currency =
          obj["currencyCode"]
              ?.jsonPrimitive
              ?.contentOrNull
              ?.trim()
              ?.uppercase(Locale.ROOT)
              ?.ifBlank { "CNY" }
              ?.take(6) ?: "CNY"
      val customDays = obj["customCycleDays"]?.jsonPrimitive?.intOrNull
      val autoRenew = obj["autoRenew"]?.jsonPrimitive?.booleanOrNull ?: true
      val reminderDays = obj["reminderDaysBefore"]?.jsonPrimitive?.intOrNull ?: 3
      val amountMinor = obj["amountMinor"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
      RenewalItemEntity(
          name = trimmedName,
          amountMinor = amountMinor,
          currencyCode = currency,
          billingCycle = cycle.name,
          customCycleDays =
              if (cycle == RenewalCycle.CustomDays) (customDays ?: 30).coerceIn(1, 3650) else null,
          nextDueEpochDay = nextDueEpochDay,
          autoRenew = if (cycle == RenewalCycle.OneTime) false else autoRenew,
          reminderDaysBefore = reminderDays.coerceIn(-1, 30),
          category = obj["category"]?.jsonPrimitive?.contentOrNull?.trim()?.take(32).orEmpty(),
          note = obj["note"]?.jsonPrimitive?.contentOrNull?.trim()?.take(500).orEmpty(),
          isPaused = obj["isPaused"]?.jsonPrimitive?.booleanOrNull ?: false,
          createdEpochMs = nowEpochMs,
          modifiedEpochMs = nowEpochMs,
      )
    }
  }

  fun write(output: OutputStream, items: List<RenewalItemEntity>) {
    output.write(encode(items).toByteArray(Charsets.UTF_8))
  }
}

@Singleton
class RenewalRepository
@Inject
constructor(
    @param:ApplicationContext private val context: Context,
    private val database: XpodDatabase,
    private val clock: Clock,
) {
  fun observeAll(): Flow<List<RenewalItemEntity>> = database.renewals().observeAll()

  suspend fun all(): List<RenewalItemEntity> =
      withContext(Dispatchers.IO) {
        database.renewals().all()
      }

  suspend fun save(item: RenewalItemEntity): Long =
      withContext(Dispatchers.IO) {
        val now = clock.millis()
        val cycle = RenewalCycle.fromStorage(item.billingCycle)
        val normalized =
            item.copy(
                name = item.name.trim(),
                amountMinor = item.amountMinor?.takeIf { it > 0L },
                currencyCode =
                    item.currencyCode.trim().uppercase(Locale.ROOT).ifBlank { "CNY" }.take(6),
                billingCycle = cycle.name,
                customCycleDays =
                    if (cycle == RenewalCycle.CustomDays) {
                      (item.customCycleDays ?: 30).coerceIn(1, 3650)
                    } else {
                      null
                    },
                autoRenew = if (cycle == RenewalCycle.OneTime) false else item.autoRenew,
                reminderDaysBefore = item.reminderDaysBefore.coerceIn(-1, 30),
                category = item.category.trim().take(32),
                note = item.note.trim().take(500),
                createdEpochMs = if (item.id == 0L) now else item.createdEpochMs,
                modifiedEpochMs = now,
            )
        database.renewals().upsert(normalized)
      }

  suspend fun markRenewed(id: Long) =
      withContext(Dispatchers.IO) {
        val existing = database.renewals().find(id) ?: return@withContext
        val cycle = RenewalCycle.fromStorage(existing.billingCycle)
        val currentDue = LocalDate.ofEpochDay(existing.nextDueEpochDay)
        val nextDue = advanceDueDate(currentDue, cycle, existing.customCycleDays)
        val now = clock.millis()
        val updated =
            if (nextDue != null) {
              existing.copy(
                  nextDueEpochDay = nextDue.toEpochDay(),
                  lastNotifiedDueEpochDay = null,
                  modifiedEpochMs = now,
              )
            } else {
              existing.copy(
                  isPaused = true,
                  modifiedEpochMs = now,
              )
            }
        database.renewals().upsert(updated)
      }

  suspend fun setPaused(id: Long, paused: Boolean) =
      withContext(Dispatchers.IO) {
        val existing = database.renewals().find(id) ?: return@withContext
        database
            .renewals()
            .upsert(existing.copy(isPaused = paused, modifiedEpochMs = clock.millis()))
      }

  suspend fun delete(id: Long) = withContext(Dispatchers.IO) { database.renewals().delete(id) }

  suspend fun syncAutoRenewals(today: LocalDate = LocalDate.now(ZoneId.systemDefault())) =
      withContext(Dispatchers.IO) {
        val items = database.renewals().all()
        val now = clock.millis()
        val updated = items.mapNotNull { item ->
          if (item.isPaused || !item.autoRenew) return@mapNotNull null
          val cycle = RenewalCycle.fromStorage(item.billingCycle)
          val due = LocalDate.ofEpochDay(item.nextDueEpochDay)
          val rolled = rollForwardAutoRenewDate(due, today, cycle, item.customCycleDays)
          if (rolled == due) {
            null
          } else {
            item.copy(
                nextDueEpochDay = rolled.toEpochDay(),
                lastNotifiedDueEpochDay = null,
                modifiedEpochMs = now,
            )
          }
        }
        if (updated.isNotEmpty()) {
          database.withTransaction { database.renewals().upsertAll(updated) }
        }
      }

  suspend fun dueForReminder(
      today: LocalDate = LocalDate.now(ZoneId.systemDefault())
  ): List<RenewalItemEntity> =
      withContext(Dispatchers.IO) {
        database.renewals().all().filter { isDueForReminder(it, today) }
      }

  suspend fun markNotified(id: Long, dueEpochDay: Long) =
      withContext(Dispatchers.IO) { database.renewals().markNotified(id, dueEpochDay) }

  suspend fun exportJson(uri: Uri): Int =
      withContext(Dispatchers.IO) {
        val items = database.renewals().all()
        val output =
            context.contentResolver.openOutputStream(uri)
                ?: error("Unable to open renewal export destination")
        output.use { RenewalBackupCodec.write(it, items) }
        items.size
      }

  suspend fun importJson(uri: Uri): Int =
      withContext(Dispatchers.IO) {
        val input =
            context.contentResolver.openInputStream(uri)
                ?: error("Unable to open renewal import file")
        val imported = input.use { RenewalBackupCodec.decode(it, clock.millis()) }
        if (imported.isNotEmpty()) {
          database.withTransaction { database.renewals().upsertAll(imported) }
        }
        imported.size
      }
}

private const val MAX_AUTO_ROLL_STEPS = 240
