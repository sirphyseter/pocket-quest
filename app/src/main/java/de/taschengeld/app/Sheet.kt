package de.taschengeld.app

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Exchange with your own spreadsheet, one tab-separated row per entry, 11 columns, no header:
 * A Date (dd.MM.yyyy) · B Description · C Category · D Amount · E Auslage (expense to be refunded: "Ja") ·
 * F–H (left empty, room for formulas) · I Account ("Konto") · J Note · K (left empty).
 * Amounts are positive (income too, it's told apart by its category); a negative amount is money back.
 */
object Sheet {
    const val COLUMNS = 11
    /** Categories you can rename for the spreadsheet ("Bonus" = extra money in). */
    val MAPPABLE = CATEGORIES + "Bonus"
    private val DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    enum class Scope(val label: String) { NEW("New"), MONTH("Month"), ALL("All") }

    /** By default a category has the same name in the spreadsheet as in the app. */
    fun defaultName(appCat: String) = appCat

    /** By default an account has the same name in the spreadsheet as in the app. */
    fun defaultAccountName(acct: String) = acct

    /** Account column value for an entry; entries without an account count as pocket-money account. */
    fun accountName(s: Settings, acct: String): String =
        if (acct.isEmpty()) s.sheetAccount else s.sheetAccts[acct]?.takeIf { it.isNotBlank() } ?: defaultAccountName(acct)

    /** The account that is your pocket-money account in the spreadsheet (null = none set). */
    fun pocketAccount(s: Settings): String? =
        if (s.sheetAccount.isBlank()) null else s.accounts.firstOrNull { accountName(s, it).equals(s.sheetAccount, ignoreCase = true) }

    /** Spreadsheet account value → app account (unknown names such as "Mastercard" are kept as they are). */
    fun accountKey(s: Settings, konto: String): String {
        val k = konto.trim()
        if (k.isEmpty()) return ""
        return s.accounts.firstOrNull { accountName(s, it).equals(k, ignoreCase = true) } ?: k
    }

    fun sheetCat(s: Settings, appCat: String): String =
        s.sheetCats[appCat]?.takeIf { it.isNotBlank() } ?: defaultName(appCat)

    /** The app category a spreadsheet category stands for, or null if it isn't one of yours (Rent, Insurance, …). */
    fun exactAppCat(s: Settings, sheetCat: String): String? {
        val c = sheetCat.trim()
        return CATEGORIES.firstOrNull { sheetCat(s, it).equals(c, ignoreCase = true) }
    }

    /** Spreadsheet category → app category (your names first, then the usual guesses). */
    fun appCat(s: Settings, sheetCat: String, text: String): String =
        exactAppCat(s, sheetCat) ?: Importer.guessCategory(sheetCat.trim(), text)

    /** Transfers, top-ups, card bills: never pocket-money spending ([Settings.skipCats]). */
    fun isTransfer(s: Settings, sheetCat: String) = sheetCat.trim().lowercase() in s.skipCats
    /** Money in: one of [Settings.incomeCats] or the spreadsheet name of "Bonus". */
    fun isIncome(s: Settings, sheetCat: String) =
        sheetCat.trim().lowercase().let { it in s.incomeCats || it == sheetCat(s, "Bonus").lowercase() }

    /** Entries for the spreadsheet: vault withdrawals stay out (that money never left your account). */
    fun pick(entries: List<Entry>, s: Settings, scope: Scope, today: LocalDate = LocalDate.now()): List<Entry> =
        entries.filter { !(it.kind == Kind.IN && it.cat == VAULT_CAT) }.filter {
            when (scope) {
                Scope.NEW -> it.ts > s.exportedTs
                Scope.MONTH -> YearMonth.from(it.date) == YearMonth.from(today)
                Scope.ALL -> true
            }
        }.sortedWith(compareBy<Entry> { it.date }.thenBy { it.ts })

    /** Note for parts of a split receipt: "Beleg 36,45 € bar, aufgeteilt" (receipt €36.45, cash, split). [all] = every entry, for the receipt total. */
    fun receiptHint(e: Entry, all: List<Entry>): String {
        if (e.receipt.isEmpty()) return ""
        val total = all.filter { it.receipt == e.receipt }.sumOf { it.cents }
        return "Beleg ${amount(total)} € ${if (e.acct == "Cash") "bar" else "Karte"}, aufgeteilt"
    }

    fun export(entries: List<Entry>, s: Settings, all: List<Entry> = entries): String = buildString {
        entries.forEach { e ->
            val cat = sheetCat(s, if (e.kind == Kind.IN) "Bonus" else e.cat)
            // income is a positive amount in its own category
            val signed = e.cents
            val desc = clean(e.note).ifBlank { cat }
            val cols = arrayOfNulls<String>(COLUMNS).also { it.fill("") }
            cols[0] = e.date.format(DATE)
            cols[1] = desc
            cols[2] = cat
            cols[3] = amount(signed)
            cols[8] = accountName(s, e.acct)
            cols[9] = receiptHint(e, all)
            append(cols.joinToString("\t")).append('\n')
        }
    }

    /** German number format without thousands separator: 151,98 / -4,50. */
    fun amount(cents: Long) = String.format(Locale.GERMANY, "%.2f", cents / 100.0)

    private fun clean(t: String) = t.replace(Regex("[\\t\\r\\n]+"), " ").trim()
}
