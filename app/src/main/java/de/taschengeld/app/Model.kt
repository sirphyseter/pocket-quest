package de.taschengeld.app

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.IsoFields
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs

/** Amounts are stored in cents to avoid rounding errors. */
enum class Kind { OUT, IN }

data class Entry(
    val id: String,
    val cents: Long,
    val kind: Kind,
    val cat: String,
    val note: String,
    val date: LocalDate,
    val ts: Long,
    /** Paid with: one of your accounts ([Settings.accounts]), an account name from a spreadsheet, or "" (not recorded). */
    val acct: String = "",
    /** Same id for all parts of one split receipt, "" otherwise. */
    val receipt: String = "",
)

/** Spreadsheet categories that are money in (lowercase); the spreadsheet name of "Bonus" always counts too. */
val DEFAULT_INCOME_CATS = setOf("income", "other income", "einnahme", "einnahmen", "sonstige einnahmen")

/** Spreadsheet categories that move money around and are never pocket-money spending (lowercase). */
val DEFAULT_SKIP_CATS = setOf(
    "taschengeld", "pocket money", "top-up", "aufladung", "umbuchung", "transfer",
    "kreditkarte (abrechnung)", "credit card payment", "erstattung auslagen", "ruecklage jahresausgaben", "rücklage jahresausgaben",
)

/** Starting set of accounts (chosen on the first run, changed under Hero → Accounts). */
val DEFAULT_ACCOUNTS = listOf("Cash", "Card")

/** One part of a split receipt. */
data class Part(val cents: Long, val cat: String, val item: String = "")

/** From Monday [from] on, the weekly allowance is [weeklyCents]. [UNSET] = amount still open. */
data class Change(val from: LocalDate, val weeklyCents: Long)

const val UNSET = -1L

/**
 * The allowance schedule (budget starts with the earliest change), an optional vault goal,
 * days you confirmed as "nothing spent", and the evening reminder.
 */
data class Settings(
    val changes: List<Change>,
    val goalName: String = "",
    val goalCents: Long = 0,
    val zeroDays: Set<LocalDate> = emptySet(),
    val reminderOn: Boolean = true,
    val reminderHour: Int = 21,
    /**
     * Account column value of your pocket-money account in your spreadsheet: used for entries without an
     * account, and on import every row with this value counts as pocket money. "" = no pocket-money account
     * (rows without an account value count instead).
     */
    val sheetAccount: String = "",
    /** App category → category name in your spreadsheet (only the ones that differ from the app's name). */
    val sheetCats: Map<String, String> = emptyMap(),
    /** Time of the last export to the spreadsheet: entries logged after it count as "new". */
    val exportedTs: Long = 0,
    /** Account of the last entry: preselected for the next one ("" = none yet). */
    val lastAcct: String = "",
    /** Your accounts (cash, cards), in the order shown in the form. */
    val accounts: List<String> = DEFAULT_ACCOUNTS,
    /** Account → its name in your spreadsheet's account column (only the ones that differ from the app's name). */
    val sheetAccts: Map<String, String> = emptyMap(),
    /** Spreadsheet import: categories that are money in (lowercase). */
    val incomeCats: Set<String> = DEFAULT_INCOME_CATS,
    /** Spreadsheet import: categories that are transfers / top-ups and are left out (lowercase). */
    val skipCats: Set<String> = DEFAULT_SKIP_CATS,
) {
    val sorted: List<Change> get() = changes.sortedBy { it.from }
    val start: LocalDate get() = sorted.first().from
    val currentWeekly: Long get() = sorted.last().weeklyCents
    /** Preselected account for a new entry: the last one used, else the first of your accounts. */
    val defaultAcct: String get() = lastAcct.ifEmpty { accounts.firstOrNull().orEmpty() }
}

/** First run: an allowance of [weeklyCents] from the week of [start] on, paid with [accounts]. */
fun firstPlan(weeklyCents: Long, start: LocalDate, accounts: List<String>): Settings {
    val acc = accounts.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.ifEmpty { DEFAULT_ACCOUNTS }
    return Settings(listOf(Change(mondayOf(start), weeklyCents)), accounts = acc, lastAcct = acc.first())
}

/** Stand-in before the first run is finished: this week, amount still open (no reminders, nothing counted). */
fun noPlan(today: LocalDate) = Settings(listOf(Change(mondayOf(today), UNSET)))

data class WeekStats(
    val monday: LocalDate,
    val entries: List<Entry>,
    val base: Long,
    val extra: Long,
    val spent: Long,
    val perDay: List<Long>,
    /** Overspending carried over from the previous week (always <= 0). */
    val carry: Long = 0,
    /** True if the allowance for this week is not set yet. */
    val unset: Boolean = false,
) {
    val available get() = base + extra + carry
    val left get() = available - spent
}

data class MonthStats(val month: YearMonth, val weeks: List<WeekStats>) {
    val budget get() = weeks.sumOf { it.base }
    val extra get() = weeks.sumOf { it.extra }
    val spent get() = weeks.sumOf { it.spent }
    /** Overspending carried in from the last week of the previous month. */
    val carryIn get() = weeks.firstOrNull()?.carry ?: 0
    val left get() = budget + extra + carryIn - spent
    val paidWeeks get() = weeks.count { it.base > 0 }
    val unsetWeeks get() = weeks.count { it.unset }
    val byCategory: List<Pair<String, Long>>
        get() = weeks.flatMap { it.entries }.filter { it.kind == Kind.OUT }
            .groupBy { it.cat }.mapValues { (_, v) -> v.sumOf { it.cents } }
            .toList().sortedByDescending { it.second }
}

/** Category of entries that move gold from the vault into the current week. */
const val VAULT_CAT = "Vault"

/** What the allowance is for. Rent, power, insurance and subscriptions are paid from the main account. */
val CATEGORIES = listOf("Groceries", "Fuel", "Tobacco", "Shopping", "Fun", "Household", "Dog food", "Gifts", "Other")

fun mondayOf(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
fun isoWeek(d: LocalDate): Int = d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)

/** Snapshot for the widget and notifications. */
data class Status(
    val left: Long,
    val available: Long,
    val daysLeft: Int,
    val unset: Boolean,
    val streak: Int,
    val vault: Long,
    val loggedToday: Boolean,
) {
    /** Less than 20 % left with more than 2 days to go, or already in the red. */
    val lowHp: Boolean get() = !unset && (left < 0 || (available > 0 && left * 5 < available && daysLeft > 2))
}

object Budget {
    fun status(s: Settings, entries: List<Entry>, today: LocalDate): Status {
        val w = week(s, entries, mondayOf(today))
        return Status(
            left = w.left, available = w.available,
            daysLeft = 7 - (today.dayOfWeek.value - 1),
            unset = w.unset,
            streak = Game.hero(s, entries, today).streak,
            vault = vault(s, entries, today),
            loggedToday = entries.any { it.date == today } || today in s.zeroDays,
        )
    }

    /** Raw schedule value for the week starting on [monday]: 0 before the start, [UNSET] if open. */
    fun scheduled(s: Settings, monday: LocalDate): Long {
        var w = 0L
        for (c in s.sorted) if (c.from <= monday) w = c.weeklyCents
        return w
    }

    /** Budget of the week starting on [monday] (0 before the start or while unset). */
    fun budget(s: Settings, monday: LocalDate): Long = scheduled(s, monday).coerceAtLeast(0)

    private fun stats(s: Settings, entries: List<Entry>, monday: LocalDate, carry: Long): WeekStats {
        val end = monday.plusDays(6)
        val es = entries.filter { it.date in monday..end }
        val perDay = (0..6).map { i ->
            val d = monday.plusDays(i.toLong())
            es.filter { it.date == d && it.kind == Kind.OUT }.sumOf { it.cents }
        }
        return WeekStats(
            monday = monday,
            entries = es.sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.ts }),
            base = budget(s, monday),
            extra = es.filter { it.kind == Kind.IN }.sumOf { it.cents },
            spent = es.filter { it.kind == Kind.OUT }.sumOf { it.cents },
            perDay = perDay,
            carry = carry,
            unset = scheduled(s, monday) == UNSET,
        )
    }

    /**
     * All weeks from the start up to and including [until], in order.
     * Rule: if a week ends below €0, the missing amount is taken from the next week.
     */
    fun timeline(s: Settings, entries: List<Entry>, until: LocalDate): List<WeekStats> {
        val out = mutableListOf<WeekStats>()
        var d = s.start
        var carry = 0L
        while (d <= until) {
            val w = stats(s, entries, d, carry)
            out += w
            carry = minOf(0L, w.left)
            d = d.plusWeeks(1)
        }
        return out
    }

    fun week(s: Settings, entries: List<Entry>, monday: LocalDate): WeekStats =
        if (monday < s.start) stats(s, entries, monday, 0) else timeline(s, entries, monday).last()

    /**
     * Past days (up to [lookBack] days, not today) in weeks with a budget that have no entry
     * and weren't confirmed as "nothing spent": the days you may have forgotten to log.
     */
    fun unloggedDays(s: Settings, entries: List<Entry>, today: LocalDate, lookBack: Long = 14): List<LocalDate> {
        val logged = entries.map { it.date }.toSet()
        var d = maxOf(s.start, today.minusDays(lookBack))
        val out = mutableListOf<LocalDate>()
        while (d < today) {
            if (d !in logged && d !in s.zeroDays && budget(s, mondayOf(d)) > 0) out += d
            d = d.plusDays(1)
        }
        return out
    }

    /** Mondays inside the month: every week belongs to exactly one month. */
    fun mondaysOf(m: YearMonth): List<LocalDate> {
        var d = m.atDay(1).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY))
        val out = mutableListOf<LocalDate>()
        while (YearMonth.from(d) == m) { out += d; d = d.plusWeeks(1) }
        return out
    }

    fun month(s: Settings, entries: List<Entry>, m: YearMonth): MonthStats {
        val mondays = mondaysOf(m)
        val tl = timeline(s, entries, mondays.last()).associateBy { it.monday }
        return MonthStats(m, mondays.map { tl[it] ?: stats(s, entries, it, 0) })
    }

    /**
     * The vault: money left over at the end of each finished week goes in,
     * withdrawals ("Vault" bonus entries) come out.
     */
    fun vault(s: Settings, entries: List<Entry>, today: LocalDate): Long {
        val now = mondayOf(today)
        val deposits = if (now <= s.start) 0L
            else timeline(s, entries, now.minusWeeks(1)).sumOf { maxOf(0L, it.left) }
        val withdrawals = entries.filter { it.kind == Kind.IN && it.cat == VAULT_CAT }.sumOf { it.cents }
        return deposits - withdrawals
    }

    /** Everything received minus everything spent, from the start up to and including the current week. */
    fun totalSaved(s: Settings, entries: List<Entry>, today: LocalDate): Long =
        timeline(s, entries, mondayOf(today)).sumOf { it.base + it.extra - it.spent }

    /**
     * Sets the weekly amount from the week of [from] on. Later plan entries are kept,
     * so you can plan single periods; an entry for the same week is replaced.
     */
    fun setAllowance(old: Settings, weeklyCents: Long, from: LocalDate): Settings {
        val f = mondayOf(from)
        return old.copy(changes = (old.changes.filterNot { it.from == f } + Change(f, weeklyCents)).sortedBy { it.from })
    }

    /** Removes a plan entry (the first one cannot be removed). */
    fun removeChange(old: Settings, from: LocalDate): Settings =
        if (old.changes.size <= 1 || from == old.start) old else old.copy(changes = old.changes.filterNot { it.from == from })
}

fun euro(cents: Long): String {
    val sign = if (cents < 0) "−" else ""
    val a = abs(cents)
    val whole = String.format(Locale.UK, "%,d", a / 100)
    return "$sign€$whole.${"%02d".format(a % 100)}"
}

/** "4.50", "4,50", "€12" → cents. Invalid → null. */
fun parseCents(input: String): Long? {
    val t = input.replace("€", "").replace(" ", "").replace(',', '.')
    val v = t.toBigDecimalOrNull() ?: return null
    if (v.signum() < 0) return null
    return v.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
}

/** Default date for a new entry in the shown week: today, the Sunday of a past week, the Monday of a future one. */
fun defaultEntryDate(monday: LocalDate, today: LocalDate = LocalDate.now()): LocalDate = when {
    monday == mondayOf(today) -> today
    monday < mondayOf(today) -> monday.plusDays(6)
    else -> monday
}

fun shortDate(d: LocalDate) = "${d.dayOfMonth} ${MONTHS[d.monthValue - 1].take(3)}"
val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
