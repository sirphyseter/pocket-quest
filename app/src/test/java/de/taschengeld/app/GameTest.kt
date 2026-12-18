package de.taschengeld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GameTest {
    private val start = LocalDate.of(2026, 11, 2) // Monday
    private val s = Settings(listOf(Change(start, 2500)))
    private fun out(c: Long, d: LocalDate) = Entry("$d$c", c, Kind.OUT, "Food", "", d, 0)

    @Test fun xpRules() {
        assertEquals(50, Game.xpFor(0))
        assertEquals(50 + 85, Game.xpFor(850))   // €8.50 left → +85
        assertEquals(0, Game.xpFor(-1))
    }

    @Test fun levels() {
        assertEquals(1, Game.level(0)); assertEquals(1, Game.level(99))
        assertEquals(2, Game.level(100)); assertEquals(3, Game.level(400)); assertEquals(4, Game.level(900))
        assertEquals(400, Game.xpForLevel(3))
    }

    @Test fun heroStreaksAndBadges() {
        // weeks: 2 Nov win (spent 5), 9 Nov LOSS (spent 30 → −5 carried), 16 Nov win (20 left of 20 → spent 15),
        // 23 Nov win (spent 10); today in week of 30 Nov
        val es = listOf(out(500, LocalDate.of(2026, 11, 3)), out(3000, LocalDate.of(2026, 11, 10)),
            out(1500, LocalDate.of(2026, 11, 17)), out(1000, LocalDate.of(2026, 11, 24)),
            out(9999, LocalDate.of(2026, 12, 1))) // current week: not counted yet
        val h = Game.hero(s, es, LocalDate.of(2026, 12, 2))
        assertEquals(3, h.won); assertEquals(1, h.lost)
        assertEquals(2, h.streak); assertEquals(2, h.bestStreak)
        assertEquals((50 + 200) + 0 + (50 + 50) + (50 + 150), h.xp)
        assertEquals(Game.level(h.xp), h.level)
        assertTrue(h.badges.first { it.name == "First Victory" }.unlocked)
        assertFalse(h.badges.first { it.name == "On Fire" }.unlocked)
    }

    @Test fun openWeeksGiveNoXp() {
        val p = Settings(listOf(Change(start, 2500), Change(start.plusWeeks(1), UNSET)))
        val h = Game.hero(p, listOf(out(100, start.plusWeeks(1))), start.plusWeeks(3))
        assertEquals(1, h.won); assertEquals(0, h.lost)
    }

    @Test fun noSpendDaysMustBeConfirmed() {
        val w = Budget.week(s, listOf(out(300, LocalDate.of(2026, 11, 3))), start)
        assertEquals(0, Game.noSpendDays(w, emptySet()))
        // Mon confirmed, Tue "confirmed" but has spending → doesn't count
        assertEquals(1, Game.noSpendDays(w, setOf(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 3))))
    }

    @Test fun monkModeCountsConfirmedDaysOnly() {
        val days = (0L..9L).map { start.plusDays(it) }.toSet()
        val h = Game.hero(s.copy(zeroDays = days), emptyList(), start.plusDays(12))
        assertTrue(h.badges.first { it.name == "Monk Mode" }.unlocked)
        assertFalse(Game.hero(s, emptyList(), start.plusDays(12)).badges.first { it.name == "Monk Mode" }.unlocked)
    }
}
