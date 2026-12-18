package de.taschengeld.app

import java.time.LocalDate
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Game rules
 * - A finished week with money left (>= €0) is "won": +50 XP, plus 10 XP per euro left.
 * - An overspent week is "lost": 0 XP, the streak resets, and the missing amount is taken from next week.
 * - Level n needs (n-1)² × 100 XP: L2 = 100, L3 = 400, L4 = 900, L5 = 1600 …
 */
data class WeekResult(val monday: LocalDate, val left: Long, val won: Boolean, val xp: Long)

data class Badge(val name: String, val desc: String, val unlocked: Boolean)

data class Hero(
    val xp: Long,
    val level: Int,
    val title: String,
    val levelStartXp: Long,
    val nextLevelXp: Long,
    val streak: Int,
    val bestStreak: Int,
    val won: Int,
    val lost: Int,
    val badges: List<Badge>,
) {
    val levelProgress: Float get() = ((xp - levelStartXp).toFloat() / (nextLevelXp - levelStartXp)).coerceIn(0f, 1f)
}

object Game {
    val TITLES = listOf("Rookie", "Coin Finder", "Saver", "Budgeteer", "Coin Keeper", "Treasurer", "Vault Guardian", "Gold Hoarder", "Money Mage", "Legend")

    fun xpFor(left: Long): Long = if (left >= 0) 50 + left / 10 else 0

    fun level(xp: Long): Int = 1 + floor(sqrt(xp / 100.0)).toInt()
    fun xpForLevel(level: Int): Long = (level - 1).toLong() * (level - 1) * 100
    fun title(level: Int): String = TITLES[(level - 1).coerceIn(0, TITLES.lastIndex)]

    /** All finished weeks (before the current one) since the budget start. */
    fun results(s: Settings, entries: List<Entry>, today: LocalDate): List<WeekResult> {
        val now = mondayOf(today)
        if (now <= s.start) return emptyList()
        return Budget.timeline(s, entries, now.minusWeeks(1))
            .filter { !it.unset && (it.base + it.extra > 0 || it.spent > 0) }
            .map { WeekResult(it.monday, it.left, it.left >= 0, xpFor(it.left)) }
    }

    /** Days of the week you confirmed as "nothing spent" (and really have no spending). */
    fun noSpendDays(w: WeekStats, zeroDays: Set<LocalDate>): Int =
        w.perDay.withIndex().count { (i, v) -> v == 0L && w.monday.plusDays(i.toLong()) in zeroDays }

    fun hero(s: Settings, entries: List<Entry>, today: LocalDate): Hero {
        val r = results(s, entries, today)
        val xp = r.sumOf { it.xp }
        val lvl = level(xp)
        var streak = 0
        for (w in r.asReversed()) if (w.won) streak++ else break
        var best = 0; var run = 0
        for (w in r) { run = if (w.won) run + 1 else 0; best = maxOf(best, run) }
        val saved = Budget.vault(s, entries, today)
        val zeroDays = s.zeroDays.count { d -> !d.isAfter(today) && entries.none { it.date == d && it.kind == Kind.OUT } }
        val badges = listOf(
            Badge("First Coin", "Log your first entry", entries.isNotEmpty()),
            Badge("First Victory", "Win a week", r.any { it.won }),
            Badge("On Fire", "3-week streak", best >= 3),
            Badge("Unstoppable", "8-week streak", best >= 8),
            Badge("Piggy Bank", "€50 in the vault", saved >= 5_000),
            Badge("Dragon Hoard", "€200 in the vault", saved >= 20_000),
            Badge("Monk Mode", "10 confirmed no-spend days", zeroDays >= 10),
            Badge("Bookkeeper", "Log 50 entries", entries.size >= 50),
        )
        return Hero(
            xp = xp, level = lvl, title = title(lvl),
            levelStartXp = xpForLevel(lvl), nextLevelXp = xpForLevel(lvl + 1),
            streak = streak, bestStreak = best,
            won = r.count { it.won }, lost = r.count { !it.won },
            badges = badges,
        )
    }
}
