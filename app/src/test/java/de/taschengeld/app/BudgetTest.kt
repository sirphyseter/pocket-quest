package de.taschengeld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class BudgetTest {
    private val start = LocalDate.of(2026, 11, 30) // Montag, KW 49
    private val s = Settings(listOf(Change(start, 2500)))
    private fun out(c: Long, d: LocalDate, cat: String = "Food") = Entry(d.toString() + c, c, Kind.OUT, cat, "", d, 0)

    @Test fun mondayAndWeek() {
        assertEquals(start, mondayOf(LocalDate.of(2026, 12, 4)))
        assertEquals(start, mondayOf(LocalDate.of(2026, 12, 6)))
        assertEquals(49, isoWeek(start))
    }

    @Test fun weekLeftWithExtra() {
        val es = listOf(out(450, LocalDate.of(2026, 12, 4)), out(1200, LocalDate.of(2026, 12, 6)),
            Entry("x", 1000, Kind.IN, "Bonus", "Grandma", LocalDate.of(2026, 12, 1), 0),
            out(999, LocalDate.of(2026, 12, 7)))
        val w = Budget.week(s, es, start)
        assertEquals(1650, w.spent)
        assertEquals(1000, w.extra)
        assertEquals(3500 - 1650, w.left)
        assertEquals(450L, w.perDay[4])
    }

    @Test fun beforeStartNoBudget() = assertEquals(0, Budget.budget(s, start.minusWeeks(1)))

    @Test fun monthCountsWeeksByMonday() {
        assertEquals(4, Budget.mondaysOf(YearMonth.of(2026, 12)).size)
        assertEquals(5, Budget.mondaysOf(YearMonth.of(2026, 11)).size) // 2.,9.,16.,23.,30.
        assertEquals(5, Budget.mondaysOf(YearMonth.of(2027, 3)).size)
        val m = Budget.month(s, emptyList(), YearMonth.of(2026, 12))
        assertEquals(10000, m.budget)
        val nov = Budget.month(s, emptyList(), YearMonth.of(2026, 11))
        assertEquals(2500, nov.budget) // nur die Woche ab 30.11.
    }

    @Test fun setAllowanceKeepsLaterPlan() {
        val s2 = Budget.setAllowance(s, 3000, LocalDate.of(2026, 12, 16)) // any day → its Monday
        assertEquals(2500, Budget.budget(s2, LocalDate.of(2026, 12, 7)))
        assertEquals(3000, Budget.budget(s2, LocalDate.of(2026, 12, 14)))
        assertEquals(2500 + 3 * 3000, Budget.month(s2, emptyList(), YearMonth.of(2026, 12)).budget)
        val s3 = Budget.setAllowance(s2, 4000, LocalDate.of(2026, 12, 7))
        assertEquals(3000, Budget.budget(s3, LocalDate.of(2026, 12, 14))) // later entry kept
        assertEquals(s2, Budget.removeChange(s3, LocalDate.of(2026, 12, 7)))
        assertEquals(s3, Budget.removeChange(s3, start)) // first entry stays
    }

    @Test fun planWithShortFirstWeekAndOpenMonth() {
        // Fri 4 – Sun 6 Dec €1.66, then €35 a week up to Sun 3 Jan; January still open
        val p = Settings(listOf(
            Change(LocalDate.of(2026, 11, 30), 166),
            Change(LocalDate.of(2026, 12, 7), 3500),
            Change(LocalDate.of(2027, 1, 4), UNSET),
        ))
        assertEquals(166, Budget.budget(p, LocalDate.of(2026, 11, 30)))   // Fri 4 – Sun 6 Dec
        assertEquals(3500, Budget.budget(p, LocalDate.of(2026, 12, 28)))  // 28 Dec – 3 Jan
        assertEquals(0, Budget.budget(p, LocalDate.of(2027, 1, 4)))
        assertEquals(true, Budget.week(p, emptyList(), LocalDate.of(2027, 1, 4)).unset)
        assertEquals(166, Budget.month(p, emptyList(), YearMonth.of(2026, 11)).budget)
        assertEquals(4 * 3500, Budget.month(p, emptyList(), YearMonth.of(2026, 12)).budget)
        assertEquals(4, Budget.month(p, emptyList(), YearMonth.of(2027, 1)).unsetWeeks)
    }

    @Test fun overspendingIsTakenFromNextWeek() {
        val es = listOf(out(3000, LocalDate.of(2026, 12, 2)), out(500, LocalDate.of(2026, 12, 8)))
        val w1 = Budget.week(s, es, start)
        val w2 = Budget.week(s, es, LocalDate.of(2026, 12, 7))
        assertEquals(-500, w1.left)
        assertEquals(-500, w2.carry)
        assertEquals(2500 - 500 - 500, w2.left)
        assertEquals(0, Budget.week(s, es, LocalDate.of(2026, 12, 14)).carry) // surplus is not carried
        // a deficit in the last week of a month reduces the next month
        val es2 = listOf(out(4000, LocalDate.of(2026, 12, 29)))
        val jan = Budget.month(s, es2, YearMonth.of(2027, 1))
        assertEquals(-1500, jan.carryIn)
        assertEquals(4 * 2500 - 1500, jan.left)
    }

    @Test fun vaultCollectsLeftoversAndPaysOut() {
        // week 30 Nov: spent 10 of 25 → 15 into the vault; week 7 Dec: spent 30 → −5 (not from the vault)
        val es = mutableListOf(out(1000, LocalDate.of(2026, 12, 1)), out(3000, LocalDate.of(2026, 12, 8)))
        assertEquals(0, Budget.vault(s, es, LocalDate.of(2026, 12, 4)))      // week not finished yet
        assertEquals(1500, Budget.vault(s, es, LocalDate.of(2026, 12, 9)))
        assertEquals(1500, Budget.vault(s, es, LocalDate.of(2026, 12, 15)))  // deficit week adds nothing
        // take €5 out in week 14 Dec → that week has 25 − 5 carry + 5 = 25
        es += Entry("v", 500, Kind.IN, VAULT_CAT, "From the vault", LocalDate.of(2026, 12, 15), 0)
        assertEquals(1000, Budget.vault(s, es, LocalDate.of(2026, 12, 16)))
        assertEquals(2500, Budget.week(s, es, LocalDate.of(2026, 12, 14)).available)
        // unspent withdrawal flows back at the end of the week
        assertEquals(1000 + 2500, Budget.vault(s, es, LocalDate.of(2026, 12, 21)))
    }

    @Test fun goalSurvivesBackup() {
        val g = s.copy(goalName = "Sneakers", goalCents = 8000)
        assertEquals(g, Codec.decode(Codec.encode(g, emptyList())).first)
    }

    @Test fun totalSaved() {
        val es = listOf(out(3000, LocalDate.of(2026, 12, 2)), out(500, LocalDate.of(2026, 12, 8)))
        assertEquals(-500 + 2000, Budget.totalSaved(s, es, LocalDate.of(2026, 12, 9)))
    }

    @Test fun parsing() {
        assertEquals(450L, parseCents("4,50"))
        assertEquals(450L, parseCents("4.5"))
        assertEquals(1200L, parseCents("12 €"))
        assertNull(parseCents("abc"))
        assertNull(parseCents("-3"))
        assertEquals("€4.50", euro(450))
        assertEquals("−€1,234.05", euro(-123405))
    }

    @Test fun backupRoundTrip() {
        val es = listOf(out(450, LocalDate.of(2026, 12, 4)).copy(note = "Kebab \"large\""))
        val (s2, e2) = Codec.decode(Codec.encode(s, es))
        assertEquals(s, s2)
        assertEquals(es, e2)
    }

    @Test fun readsWebBackup() {
        val raw = """{"S":{"weekly":25,"start":"2026-11-30","changes":[{"from":"2026-11-30","weekly":25}]},
            "entries":[{"id":"e1","amt":4.5,"kind":"out","cat":"Essen","note":"Döner","date":"2026-12-04","ts":1}]}"""
        val (s2, e2) = Codec.decode(raw)
        assertEquals(2500, s2.currentWeekly)
        assertEquals(450, e2.single().cents)
    }
}
