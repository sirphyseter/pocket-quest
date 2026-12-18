package de.taschengeld.app

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.glance.appwidget.testing.unit.runGlanceAppWidgetUnitTest
import androidx.glance.testing.unit.hasText
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidIntegrationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val today = LocalDate.now()
    private val plan = Settings(listOf(Change(mondayOf(today), 3500)))

    @Test fun eveningReminderAndNothingSpentButton() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Store(app).save(plan, emptyList())
        Reminder.notify(app)
        val nm = shadowOf(app.getSystemService(NotificationManager::class.java))
        val n = nm.getNotification(Reminder.NOTIFICATION_ID)
        assertEquals("Did you spend anything today?", n.extras.getString("android.title"))
        assertEquals(listOf("Nothing spent ★", "Log spending"), n.actions.map { it.title.toString() })

        // tapping "Nothing spent" confirms today without opening the app and clears the notification
        ZeroDayReceiver().onReceive(app, Intent(app, ZeroDayReceiver::class.java))
        assertTrue(today in Store(app).load(today).first.zeroDays)
        assertEquals(null, nm.getNotification(Reminder.NOTIFICATION_ID))

        // next evening check stays quiet: today is logged and HP is fine
        Reminder.notify(app)
        assertEquals(null, nm.getNotification(Reminder.NOTIFICATION_ID))
    }

    @Test fun lowHpWarning() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val e = Entry("x", 3400, Kind.OUT, "Fuel", "", today, 0)
        Store(app).save(plan, listOf(e))
        Reminder.notify(app)
        val n = shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(Reminder.NOTIFICATION_ID)
        val daysLeft = 7 - (today.dayOfWeek.value - 1)
        if (daysLeft > 2) assertTrue(n.extras.getString("android.title")!!.startsWith("Low HP"))
        else assertEquals(null, n)
    }

    @Test fun reminderOffMeansSilence() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Store(app).save(plan.copy(reminderOn = false), emptyList())
        Reminder.notify(app)
        assertEquals(null, shadowOf(app.getSystemService(NotificationManager::class.java)).getNotification(Reminder.NOTIFICATION_ID))
    }

    @Test fun widgetShowsGoldStreakAndVault() = runGlanceAppWidgetUnitTest {
        val st = Status(left = 1240, available = 3500, daysLeft = 3, unset = false, streak = 3, vault = 1500, loggedToday = false)
        provideComposable { WidgetContent(app, st) }
        onNode(hasText("€12.40")).assertExists()
        onNode(hasText("★ 3")).assertExists()
        onNode(hasText("◆ €15.00")).assertExists()
        onNode(hasText("log today?")).assertExists()
        onNode(hasText("+")).assertExists()
    }
}
