package app.xpod.data

import java.io.ByteArrayInputStream
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RenewalsTest {
  @Test
  fun parseAndFormatAmountsRoundTripCleanly() {
    assertEquals(1990L, parseAmountToMinor("19.90"))
    assertEquals(1990L, parseAmountToMinor(" 19.9 "))
    assertEquals(120000L, parseAmountToMinor("1,200"))
    assertNull(parseAmountToMinor(""))
    assertNull(parseAmountToMinor("0"))
    assertNull(parseAmountToMinor("-5"))

    assertEquals("¥19.90", formatMinorAmount(1990L, "CNY"))
    assertEquals("$12", formatMinorAmount(1200L, "USD"))
    assertEquals("19.90", formatMinorForInput(1990L))
    assertEquals("12", formatMinorForInput(1200L))
  }

  @Test
  fun advanceAndRollForwardDueDatesHandleCycles() {
    val start = LocalDate.of(2026, 1, 31)
    assertEquals(LocalDate.of(2026, 2, 28), advanceDueDate(start, RenewalCycle.Monthly, null))
    assertEquals(LocalDate.of(2026, 4, 30), advanceDueDate(start, RenewalCycle.Quarterly, null))
    assertEquals(LocalDate.of(2027, 1, 31), advanceDueDate(start, RenewalCycle.Yearly, null))
    assertEquals(LocalDate.of(2026, 2, 14), advanceDueDate(start, RenewalCycle.CustomDays, 14))
    assertNull(advanceDueDate(start, RenewalCycle.OneTime, null))

    val rolled =
        rollForwardAutoRenewDate(
            dueDate = LocalDate.of(2026, 1, 15),
            today = LocalDate.of(2026, 4, 1),
            cycle = RenewalCycle.Monthly,
            customDays = null,
        )
    assertEquals(LocalDate.of(2026, 4, 15), rolled)
  }

  @Test
  fun summarizeRenewalSpendGroupsByCurrencyAndIgnoresPausedOrOneTime() {
    val today = LocalDate.of(2026, 6, 1).toEpochDay()
    val items =
        listOf(
            RenewalItemEntity(
                id = 1,
                name = "Music",
                amountMinor = 1800L,
                currencyCode = "CNY",
                billingCycle = RenewalCycle.Monthly.name,
                nextDueEpochDay = today + 10,
            ),
            RenewalItemEntity(
                id = 2,
                name = "Cloud",
                amountMinor = 12000L,
                currencyCode = "CNY",
                billingCycle = RenewalCycle.Yearly.name,
                nextDueEpochDay = today + 20,
            ),
            RenewalItemEntity(
                id = 3,
                name = "AI",
                amountMinor = 2000L,
                currencyCode = "USD",
                billingCycle = RenewalCycle.Monthly.name,
                nextDueEpochDay = today + 5,
            ),
            RenewalItemEntity(
                id = 4,
                name = "Paused",
                amountMinor = 9900L,
                currencyCode = "CNY",
                billingCycle = RenewalCycle.Monthly.name,
                nextDueEpochDay = today + 5,
                isPaused = true,
            ),
            RenewalItemEntity(
                id = 5,
                name = "Domain",
                amountMinor = 8000L,
                currencyCode = "CNY",
                billingCycle = RenewalCycle.OneTime.name,
                nextDueEpochDay = today + 30,
            ),
        )

    val summaries = summarizeRenewalSpend(items)
    assertEquals(2, summaries.size)
    assertEquals("CNY", summaries[0].currencyCode)
    assertEquals(2800L, summaries[0].monthlyMinor)
    assertEquals(33600L, summaries[0].yearlyMinor)
    assertEquals("USD", summaries[1].currencyCode)
    assertEquals(2000L, summaries[1].monthlyMinor)
    assertEquals(24000L, summaries[1].yearlyMinor)
  }

  @Test
  fun reminderEligibilityDeduplicatesByDueEpochDay() {
    val today = LocalDate.of(2026, 6, 10)
    val item =
        RenewalItemEntity(
            id = 1,
            name = "iCloud+",
            nextDueEpochDay = today.plusDays(2).toEpochDay(),
            reminderDaysBefore = 3,
        )

    assertTrue(isDueForReminder(item, today))
    assertFalse(isDueForReminder(item.copy(lastNotifiedDueEpochDay = item.nextDueEpochDay), today))
    assertFalse(isDueForReminder(item.copy(reminderDaysBefore = 1), today))
    assertFalse(isDueForReminder(item.copy(isPaused = true), today))
  }

  @Test
  fun backupCodecRoundTripsItems() = runBlocking {
    val item =
        RenewalItemEntity(
            id = 7,
            name = "Spotify",
            amountMinor = 1500L,
            currencyCode = "CNY",
            billingCycle = RenewalCycle.Monthly.name,
            nextDueEpochDay = LocalDate.of(2026, 7, 1).toEpochDay(),
            autoRenew = true,
            reminderDaysBefore = 3,
            category = "Media",
            note = "Family plan",
        )

    val encoded = RenewalBackupCodec.encode(listOf(item))
    val decoded =
        RenewalBackupCodec.decode(ByteArrayInputStream(encoded.toByteArray(Charsets.UTF_8)), 100L)

    assertEquals(1, decoded.size)
    assertEquals("Spotify", decoded[0].name)
    assertEquals(1500L, decoded[0].amountMinor)
    assertEquals("CNY", decoded[0].currencyCode)
    assertEquals("Media", decoded[0].category)
    assertEquals("Family plan", decoded[0].note)
  }
}
