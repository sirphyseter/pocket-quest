package de.taschengeld.app

import java.time.LocalDate
import java.time.YearMonth

/** Spending per category over the last months, and search across all entries. */
object Insights {
    data class Row(val name: String, val values: List<Long>, val avg: Long) {
        /** Average month spread over a week (12 months = 52 weeks). */
        val perWeek: Long get() = Math.round(avg * 12.0 / 52.0)
    }
    data class Trend(val months: List<YearMonth>, val total: Row, val rows: List<Row>, val avgMonths: Int)

    /** The month an entry is counted in: the month of its week's Monday, like everywhere else in the app. */
    fun monthOf(e: Entry): YearMonth = YearMonth.from(mondayOf(e.date))

    /**
     * Spending of the [n] months up to [end]. The average uses the finished months you have data for;
     * with no finished month yet, it uses the current one so far.
     */
    fun trend(entries: List<Entry>, end: YearMonth, now: YearMonth = YearMonth.from(mondayOf(LocalDate.now())), n: Int = 6): Trend {
        val months = (n - 1 downTo 0).map { end.minusMonths(it.toLong()) }
        val outs = entries.filter { it.kind == Kind.OUT }
        val first = outs.minOfOrNull(::monthOf)
        val inData = months.filter { first != null && it >= first }
        val avgMonths = inData.filter { it < now }.ifEmpty { inData.filter { it <= now } }
        fun row(name: String, pick: (Entry) -> Boolean): Row {
            val byMonth = outs.filter(pick).groupBy(::monthOf).mapValues { (_, es) -> es.sumOf { it.cents } }
            val values = months.map { byMonth[it] ?: 0L }
            val avg = if (avgMonths.isEmpty()) 0L else avgMonths.sumOf { byMonth[it] ?: 0L } / avgMonths.size
            return Row(name, values, avg)
        }
        val cats = (CATEGORIES + outs.map { it.cat }).distinct()
        val rows = cats.map { c -> row(c) { it.cat == c } }.filter { r -> r.values.any { it > 0 } }
            .sortedWith(compareByDescending<Row> { it.avg }.thenByDescending { it.values.sum() })
        return Trend(months, row("All spending") { true }, rows, avgMonths.size)
    }

    /** Spending of one month per account ("" = not recorded). */
    fun byAccount(entries: List<Entry>, m: YearMonth): List<Pair<String, Long>> =
        entries.filter { it.kind == Kind.OUT && monthOf(it) == m }.groupBy { it.acct }
            .map { (a, es) -> a to es.sumOf { it.cents } }.sortedByDescending { it.second }

    enum class Period(val label: String) { MONTH("This month"), M3("3 months"), YEAR("12 months"), ALL("All") }

    /**
     * Entries matching [query] (note, category, account or amount, e.g. "lidl", "47,33", "cash"),
     * newest first. [cat] "Bonus" finds money in.
     */
    fun find(entries: List<Entry>, query: String, cat: String?, acct: String?, period: Period, today: LocalDate = LocalDate.now()): List<Entry> {
        val from = when (period) {
            Period.MONTH -> today.withDayOfMonth(1)
            Period.M3 -> today.minusMonths(3)
            Period.YEAR -> today.minusYears(1)
            Period.ALL -> LocalDate.MIN
        }
        val q = query.trim().lowercase()
        val qCents = parseCents(q)?.takeIf { q.any(Char::isDigit) }
        return entries.asSequence()
            .filter { it.date >= from }
            .filter { cat == null || (if (cat == "Bonus") it.kind == Kind.IN else it.kind == Kind.OUT && it.cat == cat) }
            .filter { acct == null || it.acct == acct }
            .filter { e ->
                q.isEmpty() || e.note.lowercase().contains(q) || e.cat.lowercase().contains(q) || e.acct.lowercase().contains(q) ||
                    (qCents != null && e.cents == qCents)
            }
            .sortedWith(compareByDescending<Entry> { it.date }.thenByDescending { it.ts })
            .toList()
    }
}
