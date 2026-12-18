package de.taschengeld.app

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** One parsed line of an import file, shown in the preview before anything is saved. */
data class ImportRow(
    val id: String,
    val date: LocalDate,
    val cents: Long,
    val kind: Kind,
    val cat: String,
    val note: String,
    val selected: Boolean,
    /** Why the row needs a look (or is unticked), shown in the preview. */
    val flag: String? = null,
    /** Paid with ("" = choose in the preview). */
    val acct: String = "",
) {
    fun toEntry(ts: Long) = Entry(id, cents, kind, if (kind == Kind.IN) "Bonus" else cat, note, date, ts, acct)
}

sealed interface ImportResult {
    /** A file of bookings (bank CSV, Pocket Quest CSV or any CSV with date + amount). */
    data class Rows(val format: String, val rows: List<ImportRow>, val skipped: Int, val otherAccount: Int = 0) : ImportResult
    /** A full Pocket Quest backup (JSON). */
    /** [old] = written by a version before 1.5 (no "v"): custom names and import words fall back to defaults. */
    data class Backup(val settings: Settings, val entries: List<Entry>, val old: Boolean = false) : ImportResult
    data class Error(val message: String) : ImportResult
}

object Importer {
    const val MAX_BYTES = 5 * 1024 * 1024

    /** Bank exports are often Windows-1252, newer ones UTF-8 (with or without BOM). */
    fun decode(bytes: ByteArray): String {
        val utf8 = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try { utf8.decode(ByteBuffer.wrap(bytes)).toString() }
            catch (_: CharacterCodingException) { String(bytes, Charset.forName("windows-1252")) }
        return text.removePrefix("﻿")
    }

    fun parse(text: String, existing: List<Entry>, s: Settings): ImportResult {
        val t = text.trim()
        if (t.isEmpty()) return ImportResult.Error("The file is empty.")
        if (t.startsWith("{")) {
            return runCatching { Codec.decode(t) }.fold(
                { (st, e) -> ImportResult.Backup(st, e, old = org.json.JSONObject(t).optInt("v", 0) < 2) },
                { ImportResult.Error("This JSON is not a Pocket Quest backup.") })
        }
        return parseCsv(t, existing, s)
    }

    /* ---------------- CSV ---------------- */

    private fun norm(h: String) = h.trim().trim('"').lowercase()
        .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")

    private fun col(header: List<String>, vararg names: String): Int {
        for (n in names) { val i = header.indexOf(n); if (i >= 0) return i }
        for (n in names) { val i = header.indexOfFirst { it.startsWith(n) }; if (i >= 0) return i }
        return -1
    }

    private fun parseCsv(text: String, existing: List<Entry>, s: Settings): ImportResult {
        val firstLine = text.lineSequence().first()
        val delim = listOf(';', '\t', ',').maxBy { c -> firstLine.count { it == c } }
        val table = splitCsv(text, delim).filter { r -> r.any { it.isNotBlank() } }
        if (table.isEmpty()) return ImportResult.Error("No bookings found.")

        // Rows copied straight out of your spreadsheet have no header: Date, Description, Category, Amount, …, Account (I).
        val headerless = table[0].size >= 4 && parseDate(table[0][0]) != null && parseAmount(table[0][3]) != null
        val header = if (headerless) emptyList() else table[0].map(::norm)
        if (!headerless && table.size < 2) return ImportResult.Error("No bookings found. Expected a header line and at least one row.")

        val iDate: Int; val iAmount: Int; val iPayee: Int; val iPurpose: Int; val iType: Int; val iCat: Int; val iInfo: Int; val iAccount: Int; val iAuslage: Int
        if (headerless) {
            iDate = 0; iPurpose = 1; iCat = 2; iAmount = 3; iPayee = -1; iType = -1; iInfo = -1
            iAccount = if (table.any { it.size > 8 }) 8 else -1
            iAuslage = 4
        } else {
            iDate = col(header, "buchungstag", "buchungsdatum", "date", "datum", "valutadatum", "wertstellung")
            iAmount = col(header, "betrag", "amount", "betrag (eur)", "umsatz", "summe")
            if (iDate < 0 || iAmount < 0) {
                return ImportResult.Error("Couldn't find a date and an amount column. The first line must name them, e.g. \"Datum;Betrag\".")
            }
            iPayee = col(header, "beguenstigter/zahlungspflichtiger", "beguenstigter", "zahlungsempfaenger", "empfaenger",
                "auftraggeber", "counterparty", "payee", "name", "haendler", "merchant")
            iPurpose = col(header, "verwendungszweck", "description", "beschreibung", "note", "notiz", "text", "zweck")
            iType = col(header, "type", "art", "typ", "buchungstext")
            iCat = col(header, "category", "kategorie")
            iInfo = col(header, "info", "status")
            iAccount = listOf("konto", "account").map { header.indexOf(it) }.firstOrNull { it >= 0 } ?: -1
            iAuslage = header.indexOfFirst { it.startsWith("auslage") }
        }
        val sparkasse = "buchungstag" in header && header.any { it.startsWith("beguenstigter") }
        val pocketQuest = header.take(5) == listOf("date", "type", "category", "note", "amount")
        // Spreadsheet semantics: positive = spent, negative = money back; only your pocket-money account counts.
        val sheet = !sparkasse && (headerless || iAccount >= 0 || iAuslage >= 0)

        data class Raw(val date: LocalDate, val signed: Long, val type: String, val payee: String, val purpose: String, val cat: String, val info: String, val account: String)
        var skipped = 0
        var otherAccount = 0
        val raws = table.drop(if (headerless) 0 else 1).mapNotNull { r ->
            fun cell(i: Int) = if (i in r.indices) r[i].trim() else ""
            val date = parseDate(cell(iDate))
            val amt = parseAmount(cell(iAmount))
            val account = cell(iAccount)
            when {
                date == null || amt == null || amt == 0L -> { skipped++; null }
                // spreadsheet rows: transfers and top-ups, Auslagen (refunded), what's before your plan,
                // and anything that is neither booked on the pocket-money account nor in one of your categories
                sheet && Sheet.isTransfer(s, cell(iCat)) -> { otherAccount++; null }
                sheet && cell(iAuslage).equals("ja", ignoreCase = true) -> { otherAccount++; null }
                sheet && date < s.start -> { otherAccount++; null }
                // with no pocket-money account set, the app's own bonus rows (exported as money in) still come back
                sheet && s.sheetAccount.isBlank() && cell(iCat).equals(Sheet.sheetCat(s, "Bonus"), ignoreCase = true) ->
                    Raw(date, amt, cell(iType), cell(iPayee), cell(iPurpose), cell(iCat), cell(iInfo), account)
                // with no pocket-money account set, a row without an account is like any other account's row
                sheet && (s.sheetAccount.isBlank() || !account.equals(s.sheetAccount, ignoreCase = true)) &&
                    (Sheet.exactAppCat(s, cell(iCat)).let { it == null || it == "Other" }) -> { otherAccount++; null }
                else -> Raw(date, amt, cell(iType), cell(iPayee), cell(iPurpose), cell(iCat), cell(iInfo), account)
            }
        }
        if (raws.isEmpty()) {
            return ImportResult.Error(
                if (sheet && otherAccount > 0) "None of these $otherAccount rows is pocket-money spending since ${shortDate(s.start)} ${s.start.year}: " +
                    "none in your categories" +
                    (if (s.sheetAccount.isBlank()) " (no pocket-money account is set, see Hero → Accounts)" else " or on account \"${s.sheetAccount}\"") +
                    ", or only Auslagen, transfers and top-ups."
                else "No readable bookings: check the date and amount columns.")
        }

        // A file with only positive amounts and no type column is a list of expenses.
        val allPositiveExpenses = raws.none { it.signed < 0 } && raws.none { typeKind(it.type) != null }
        val existingIds = existing.map { it.id }.toSet()
        val existingCount = existing.groupingBy { "${it.date}|${it.cents}|${it.kind}" }.eachCount()
        val seen = HashMap<String, Int>()
        val seenPlain = HashMap<String, Int>()

        val rows = raws.map { r ->
            val kind = when {
                sheet -> if (Sheet.isIncome(s, r.cat) || r.signed < 0) Kind.IN else Kind.OUT
                else -> typeKind(r.type) ?: if (r.signed < 0 || allPositiveExpenses) Kind.OUT else Kind.IN
            }
            val cents = abs(r.signed)
            val note = cleanNote(if (r.payee.isNotBlank()) r.payee else r.purpose)
            val cat = when {
                kind == Kind.IN -> "Bonus"
                sheet -> Sheet.appCat(s, r.cat, note + " " + r.purpose)
                else -> guessCategory(r.cat, note + " " + r.purpose)
            }
            val key = "${r.date}|$cents|$kind|${note.lowercase()}"
            val n = seen.merge(key, 1, Int::plus)!!
            val id = "imp-" + sha(key + "|" + n)
            val plain = "${r.date}|$cents|$kind"
            val nPlain = seenPlain.merge(plain, 1, Int::plus)!!
            val pending = r.info.contains("vorgemerkt", ignoreCase = true)
            val duplicate = id in existingIds || if (sheet) nPlain <= (existingCount[plain] ?: 0)
                else existing.any { it.date == r.date && it.cents == cents && it.kind == kind && !it.id.startsWith("imp-") }
            val beforeStart = r.date < s.start
            val bankCredit = kind == Kind.IN && !pocketQuest && !sheet
            val flag = when {
                id in existingIds -> "Already imported"
                duplicate && sheet -> "Already in the app (same day and amount)"
                duplicate -> "Looks like an entry you already logged"
                beforeStart -> "Before your budget start"
                bankCredit -> "Incoming money: your weekly top-up? Tick only for extra money or a refund."
                sheet && kind == Kind.IN -> if (r.signed < 0) "Money back (negative amount)" else "Money in: ${r.cat}"
                pending -> "Pending at the bank"
                else -> null
            }
            ImportRow(id, r.date, cents, kind, cat, note, selected = !duplicate && !beforeStart && !bankCredit, flag = flag,
                acct = if (sheet) Sheet.accountKey(s, r.account) else "")
        }.sortedWith(compareBy<ImportRow> { it.date }.thenBy { it.note })

        val format = when { sparkasse -> "Sparkasse CSV"; pocketQuest -> "Pocket Quest CSV"; sheet -> "Spreadsheet rows"; else -> "CSV" }
        return ImportResult.Rows(format, rows, skipped, otherAccount)
    }

    private fun typeKind(t: String): Kind? = when (t.trim().lowercase()) {
        "spending", "ausgabe", "expense", "out" -> Kind.OUT
        "bonus", "extra", "income", "einnahme", "in" -> Kind.IN
        else -> null
    }

    private fun cleanNote(s: String) = s.replace(Regex("\\s+"), " ").trim().take(60)

    private fun sha(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(16)

    /** RFC-4180 style: quotes, doubled quotes, delimiters and line breaks inside quotes. */
    fun splitCsv(text: String, delim: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == delim -> { row += cell.toString(); cell.clear() }
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row += cell.toString(); cell.clear(); rows += row; row = mutableListOf()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row += cell.toString(); rows += row }
        return rows
    }

    /** "-12,50", "12.50", "1.234,56", "-1,234.56", "12,50 €", "EUR -3,00" → signed cents. */
    fun parseAmount(raw: String): Long? {
        var t = raw.replace(Regex("[€\\s\\u00A0]|EUR|eur"), "").replace('−', '-')
        if (t.isEmpty()) return null
        val neg = t.startsWith("-") || t.endsWith("-")
        t = t.trim('-', '+')
        val lastComma = t.lastIndexOf(',')
        val lastDot = t.lastIndexOf('.')
        t = when {
            lastComma >= 0 && lastDot >= 0 ->
                if (lastComma > lastDot) t.replace(".", "").replace(',', '.') else t.replace(",", "")
            lastComma >= 0 -> t.replace(',', '.')
            else -> t
        }
        val v = t.toBigDecimalOrNull() ?: return null
        val c = v.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
        return if (neg) -c else c
    }

    private val dateFormats = listOf("d.M.yyyy", "d.M.yy", "yyyy-MM-dd", "d/M/yyyy", "d/M/yy", "yyyy/MM/dd")
        .map { DateTimeFormatter.ofPattern(it) }

    fun parseDate(raw: String): LocalDate? {
        val t = raw.trim().take(10).trim()
        for (f in dateFormats) {
            val d = runCatching { LocalDate.parse(t, f) }.getOrNull() ?: continue
            // two-digit years: "14.12.26" → 2026
            return if (d.year < 100) d.plusYears(2000) else d
        }
        return null
    }

    private val rules: List<Pair<String, List<String>>> = listOf(
        "Fuel" to listOf("aral", "shell", "esso", "jet ", "total", "agip", "avia", "star tank", "hem ", "tankstelle", "tank ", "raiffeisen", "orlen", "q1 "),
        "Tobacco" to listOf("tabak", "tobacco", "zigarette", "kiosk", "lotto", "presse"),
        "Groceries" to listOf("rewe", "edeka", "aldi", "lidl", "netto", "penny", "kaufland", "real ", "norma", "globus", "marktkauf",
            "tegut", "famila", "nahkauf", "baeckerei", "bäckerei", "backhaus", "metzgerei", "supermarkt", "lebensmittel", "denns", "alnatura", "bio company"),
        "Fun" to listOf("kino", "cinema", "cinemaxx", "uci", "steam", "playstation", "xbox", "nintendo", "spotify", "netflix", "bar ",
            "restaurant", "mcdonald", "burger king", "kfc", "subway", "pizza", "doener", "döner", "imbiss", "cafe", "café", "starbucks", "bowling", "fitness", "lieferando"),
        "Dog food" to listOf("fressnapf", "futterhaus", "zooplus", "hundefutter", "kauartikel", "tierbedarf"),
        "Household" to listOf("dm-drogerie", "dm drogerie", "rossmann", "mueller drogerie", "müller drogerie", "drogerie", "lufterfrischer", "putzmittel"),
        "Gifts" to listOf("geschenk"),
        "Shopping" to listOf("amazon", "zalando", "h&m", "zara", "primark", "tk maxx", "mediamarkt", "saturn", "ikea",
            "mueller", "müller", "otto", "ebay", "paypal", "deichmann", "action", "tedi", "kik", "decathlon"),
    )

    private val categoryAliases = mapOf(
        "lebensmittel" to "Groceries", "groceries" to "Groceries", "food" to "Groceries", "essen" to "Groceries",
        "tanken" to "Fuel", "fuel" to "Fuel", "sprit" to "Fuel", "benzin" to "Fuel",
        "tabak" to "Tobacco", "tobacco" to "Tobacco", "rauchen" to "Tobacco",
        "shopping" to "Shopping", "einkaufen" to "Shopping", "kleidung" to "Shopping",
        "freizeit" to "Fun", "fun" to "Fun", "entertainment" to "Fun", "restaurants" to "Fun",
        "transport" to "Fuel", "haushalt" to "Household", "household" to "Household", "drogerie" to "Household",
        "hundefutter" to "Dog food", "dog food" to "Dog food", "tierfutter" to "Dog food",
        "geschenke" to "Gifts", "geschenk" to "Gifts", "gifts" to "Gifts",
        "other" to "Other", "sonstiges" to "Other",
    )

    fun guessCategory(fileCategory: String, text: String): String {
        categoryAliases[fileCategory.trim().lowercase()]?.let { return it }
        CATEGORIES.firstOrNull { it.equals(fileCategory.trim(), ignoreCase = true) }?.let { return it }
        val t = " " + text.lowercase() + " "
        return rules.firstOrNull { (_, keys) -> keys.any { t.contains(it) } }?.first ?: "Other"
    }
}
