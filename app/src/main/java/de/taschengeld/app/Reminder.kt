package de.taschengeld.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * Evening check, once a day at the chosen hour:
 * - nothing logged today → reminder with "Nothing spent" / "Log spending"
 * - otherwise, low HP → short warning
 */
object Reminder {
    private const val WORK = "evening-check"
    const val CHANNEL = "evening"
    const val NOTIFICATION_ID = 21
    const val EXTRA_QUICK_ADD = "quick_add"

    fun schedule(context: Context, s: Settings, replace: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!s.reminderOn) { wm.cancelUniqueWork(WORK); return }
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(s.reminderHour, 0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val req = PeriodicWorkRequestBuilder<EveningWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(Duration.between(now, next).toMinutes(), TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(WORK,
            if (replace) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun ensureChannel(context: Context) {
        val ch = NotificationChannel(CHANNEL, "Evening check", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "Daily reminder to log your spending, and low-HP warnings" }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    fun openAppIntent(context: Context, quickAdd: Boolean): PendingIntent {
        val i = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_QUICK_ADD, quickAdd)
        return PendingIntent.getActivity(context, if (quickAdd) 1 else 0, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** Builds the text for today; null = nothing to say. Pure, so it is unit-tested. */
    fun message(st: Status): Pair<String, String>? = when {
        st.unset -> null
        !st.loggedToday -> "Did you spend anything today?" to
            "${euro(st.left)} left this week. Log it now or confirm a no-spend day" +
            if (st.streak > 0) " — keep your ★ ${st.streak} streak alive." else "."
        st.lowHp && st.left < 0 -> "You're in the red" to
            "${euro(-st.left)} over this week. It will be taken from next week."
        st.lowHp -> "Low HP: ${euro(st.left)} left" to
            "That's ${euro(st.left / st.daysLeft)} a day for the next ${st.daysLeft} days."
        else -> null
    }

    fun notify(context: Context) {
        val today = LocalDate.now()
        val (s, e) = Store(context).load(today)
        if (!s.reminderOn) return
        val st = Budget.status(s, e, today)
        val (title, text) = message(st) ?: return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel(context)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_coin)
            .setColor(0xFFFFC23D.toInt())
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openAppIntent(context, quickAdd = false))
            .setAutoCancel(true)
        if (!st.loggedToday) {
            val zero = PendingIntent.getBroadcast(context, 2, Intent(context, ZeroDayReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            b.addAction(0, "Nothing spent ★", zero)
            b.addAction(0, "Log spending", openAppIntent(context, quickAdd = true))
        }
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, b.build())
    }
}

class EveningWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Reminder.notify(applicationContext)
        Widget.refreshNow(applicationContext)
        return Result.success()
    }
}

/** "Nothing spent ★" from the notification: confirms today without opening the app. */
class ZeroDayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store(context).confirmZero(LocalDate.now())
        NotificationManagerCompat.from(context).cancel(Reminder.NOTIFICATION_ID)
        Widget.refresh(context)
    }
}
