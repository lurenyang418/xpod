package app.xpod.ui.shared

import java.util.concurrent.atomic.AtomicLong

enum class StatusSeverity {
  Info,
  Error,
}

private val uiStatusIdGenerator = AtomicLong(0L)

private fun nextUiStatusId(): Long = uiStatusIdGenerator.incrementAndGet()

data class UiStatus(
    val message: String,
    val severity: StatusSeverity = StatusSeverity.Info,
    val id: Long = nextUiStatusId(),
)
