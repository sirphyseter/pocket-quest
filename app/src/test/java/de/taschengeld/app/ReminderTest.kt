package de.taschengeld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReminderTest {
    private fun st(left: Long, avail: Long = 3500, days: Int = 4, logged: Boolean = true, unset: Boolean = false, streak: Int = 0) =
        Status(left, avail, days, unset, streak, 0, logged)

    @Test fun lowHpRule() {
        assertTrue(st(600, days = 4).lowHp)      // < 20 % with 4 days left
        assertFalse(st(600, days = 2).lowHp)     // only 2 days left: fine
        assertFalse(st(800, days = 4).lowHp)     // ≥ 20 %
        assertTrue(st(-100, days = 1).lowHp)     // in the red
        assertFalse(st(-100, unset = true).lowHp)
    }

    @Test fun messages() {
        val r = Reminder.message(st(1240, logged = false, streak = 3))!!
        assertEquals("Did you spend anything today?", r.first)
        assertTrue(r.second.contains("€12.40") && r.second.contains("★ 3"))
        assertTrue(Reminder.message(st(600))!!.first.startsWith("Low HP"))
        assertEquals("€1.50", Reminder.message(st(600))!!.second.substringAfter("That's ").substringBefore(" a day"))
        assertEquals("You're in the red", Reminder.message(st(-500))!!.first)
        assertNull(Reminder.message(st(2000)))                 // logged and healthy: stay quiet
        assertNull(Reminder.message(st(0, logged = false, unset = true)))
    }

    @Test fun statusKnowsIfTodayIsLogged() {
        val today = LocalDate.of(2026, 12, 9)
        val s = Settings(listOf(Change(LocalDate.of(2026, 12, 7), 3500)))
        assertFalse(Budget.status(s, emptyList(), today).loggedToday)
        assertTrue(Budget.status(s.copy(zeroDays = setOf(today)), emptyList(), today).loggedToday)
        val e = Entry("a", 500, Kind.OUT, "Fuel", "", today, 0)
        val st = Budget.status(s, listOf(e), today)
        assertTrue(st.loggedToday)
        assertEquals(3000, st.left)
        assertEquals(5, st.daysLeft) // Wed → Wed..Sun
    }

    @Test fun newFieldsSurviveBackup() {
        val s = Settings(listOf(Change(LocalDate.of(2026, 12, 7), 3500)), zeroDays = setOf(LocalDate.of(2026, 12, 8)),
            reminderOn = false, reminderHour = 20)
        assertEquals(s, Codec.decode(Codec.encode(s, emptyList())).first)
    }
}
