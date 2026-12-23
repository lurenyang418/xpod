package app.xpod.refresh

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.xpod.MainActivity
import app.xpod.R
import app.xpod.data.RenewalRepository
import app.xpod.data.daysUntilDue
import app.xpod.data.formatMinorAmount
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class RenewalReminderWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {
  override suspend fun doWork(): Result {
    val entryPoint =
        EntryPointAccessors.fromApplication(
            applicationContext,
            RenewalReminderWorkerEntryPoint::class.java,
        )
    val repository = entryPoint.renewals()
    val today = LocalDate.now(ZoneId.systemDefault())
    repository.syncAutoRenewals(today)
    val dueItems = repository.dueForReminder(today)
    if (dueItems.isEmpty()) return Result.success()

    val hasNotificationPermission =
        ContextCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    if (!hasNotificationPermission) return Result.success()

    ensureChannel(applicationContext)
    val notificationManager = NotificationManagerCompat.from(applicationContext)
    val launchIntent =
        Intent(applicationContext, MainActivity::class.java).apply {
          flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
    val pendingIntent =
        PendingIntent.getActivity(
            applicationContext,
            NOTIFICATION_REQUEST_CODE,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    dueItems.forEach { item ->
      val days = daysUntilDue(item.nextDueEpochDay, today).toInt()
      val countdown =
          if (days <= 0) {
            applicationContext.getString(R.string.renewal_due_today)
          } else {
            applicationContext.resources.getQuantityString(
                R.plurals.renewal_due_in_days,
                days,
                days,
            )
          }
      val price =
          item.amountMinor?.takeIf { it > 0L }?.let { formatMinorAmount(it, item.currencyCode) }
      val contentText =
          if (price != null) {
            applicationContext.getString(R.string.renewal_notification_body_price, countdown, price)
          } else {
            countdown
          }
      val notification =
          NotificationCompat.Builder(applicationContext, CHANNEL_ID)
              .setSmallIcon(R.drawable.ic_launcher_foreground)
              .setContentTitle(
                  applicationContext.getString(R.string.renewal_notification_title, item.name)
              )
              .setContentText(contentText)
              .setPriority(NotificationCompat.PRIORITY_DEFAULT)
              .setAutoCancel(true)
              .setContentIntent(pendingIntent)
              .build()
      notificationManager.notify(NOTIFICATION_ID_BASE + (item.id % 10_000L).toInt(), notification)
      repository.markNotified(item.id, item.nextDueEpochDay)
    }

    return Result.success()
  }

  private fun ensureChannel(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return
    val channel =
        NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.renewal_notification_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            )
            .apply {
              description = context.getString(R.string.renewal_notification_channel_description)
            }
    manager.createNotificationChannel(channel)
  }

  private companion object {
    const val CHANNEL_ID = "renewal_reminders"
    const val NOTIFICATION_ID_BASE = 41_000
    const val NOTIFICATION_REQUEST_CODE = 41_001
  }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface RenewalReminderWorkerEntryPoint {
  fun renewals(): RenewalRepository
}

object RenewalReminderScheduler {
  private const val UNIQUE_WORK_NAME = "renewal_reminders"

  fun schedule(context: Context) {
    val request = PeriodicWorkRequestBuilder<RenewalReminderWorker>(1, TimeUnit.DAYS).build()
    WorkManager.getInstance(context)
        .enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
  }
}
