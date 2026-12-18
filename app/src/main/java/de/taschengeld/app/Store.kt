package de.taschengeld.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Stores everything locally as JSON in SharedPreferences. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("taschengeld", Context.MODE_PRIVATE)
    private companion object { const val BROKEN = "broken_notice" }

    /** False on a fresh install: the first-run screen asks for the plan. */
    fun hasData(): Boolean = prefs.getString("data", null) != null

    /**
     * Stored data; before the first run [noPlan]. Data in an older format is converted and saved again in the
     * current format right away. Data that can't be read is moved aside (see [brokenKey]), never overwritten,
     * and the first-run screen appears again.
     */
    fun load(today: LocalDate): Pair<Settings, List<Entry>> {
        val raw = prefs.getString("data", null) ?: return noPlan(today) to emptyList()
        val decoded = runCatching { Codec.decode(raw) }.getOrNull()
        if (decoded == null) {
            val key = "data_broken_${System.currentTimeMillis()}"
            prefs.edit().putString(key, raw).putString(BROKEN, key).remove("data").commit()
            return noPlan(today) to emptyList()
        }
        if (Codec.version(raw) < Codec.VERSION) save(decoded.first, decoded.second)
        return decoded
    }

    /** Prefs key under which unreadable data was kept aside (null = nothing to report). */
    fun brokenKey(): String? = prefs.getString(BROKEN, null)

    fun clearBrokenNotice() { prefs.edit().remove(BROKEN).commit() }

    fun save(s: Settings, entries: List<Entry>) {
        prefs.edit().putString("data", Codec.encode(s, entries)).commit()
    }

    /** Marks [day] as "nothing spent" (used from the notification without opening the app). */
    fun confirmZero(day: LocalDate) {
        if (!hasData()) return
        val (s, e) = load(day)
        save(s.copy(zeroDays = s.zeroDays + day), e)
    }
}

/**
 * JSON format, also used for backups. Compatible with the web version's backup (amounts in euros).
 *
 * Format versions:
 * - "v": 2 (app 1.5+): the full spreadsheet names of every category and account, and the import's income and
 *   transfer categories ("income", "skip"), are written, so a backup doesn't depend on the defaults of the
 *   version that reads it.
 * - no "v" (backups made before version 1.5): read with today's generic defaults. Those versions stored only the
 *   spreadsheet names that differed from their own defaults, so some spreadsheet names (and the accounts list, if
 *   it is missing) may come back as the generic defaults; set them again under Hero. Entries and the plan are kept.
 */
object Codec {
    const val VERSION = 2

    /** Format version of stored or backed-up data (1 = written before "v" existed). */
    fun version(raw: String): Int = runCatching { JSONObject(raw.trim()).optInt("v", 1) }.getOrDefault(1)

    fun encode(s: Settings, entries: List<Entry>): String {
        val cats = Sheet.MAPPABLE.associateWith { Sheet.sheetCat(s, it) } + s.sheetCats
        val accts = s.accounts.associateWith { Sheet.accountName(s, it) } + s.sheetAccts
        val st = JSONObject()
            .put("weekly", s.currentWeekly.coerceAtLeast(0) / 100.0)
            .put("start", s.start.toString())
            .put("changes", JSONArray(s.changes.map {
                JSONObject().put("from", it.from.toString()).put("weekly", it.weeklyCents / 100.0)
            }))
            .put("goal", JSONObject().put("name", s.goalName).put("amt", s.goalCents / 100.0))
            .put("zeroDays", JSONArray(s.zeroDays.sorted().map { it.toString() }))
            .put("reminder", JSONObject().put("on", s.reminderOn).put("hour", s.reminderHour))
            .put("sheet", JSONObject().put("account", s.sheetAccount)
                .put("cats", JSONObject(cats as Map<*, *>)).put("exported", s.exportedTs)
                .put("accts", JSONObject(accts as Map<*, *>))
                .put("income", JSONArray(s.incomeCats.sorted())).put("skip", JSONArray(s.skipCats.sorted())))
            .put("lastAcct", s.lastAcct)
            .put("accounts", JSONArray(s.accounts))
        val es = JSONArray(entries.map {
            JSONObject().put("id", it.id).put("amt", it.cents / 100.0)
                .put("kind", if (it.kind == Kind.IN) "in" else "out")
                .put("cat", it.cat).put("note", it.note).put("date", it.date.toString()).put("ts", it.ts)
                .apply { if (it.acct.isNotEmpty()) put("acct", it.acct); if (it.receipt.isNotEmpty()) put("receipt", it.receipt) }
        })
        return JSONObject().put("v", VERSION).put("S", st).put("entries", es).toString()
    }

    fun decode(raw: String): Pair<Settings, List<Entry>> {
        val o = JSONObject(raw.trim())
        val s = o.getJSONObject("S")
        val start = LocalDate.parse(s.getString("start"))
        val chArr = s.optJSONArray("changes") ?: JSONArray()
        val changes = (0 until chArr.length()).map {
            val c = chArr.getJSONObject(it)
            Change(LocalDate.parse(c.getString("from")), toCents(c.getDouble("weekly")))
        }.ifEmpty { listOf(Change(start, toCents(s.optDouble("weekly", 25.0)))) }
            .map { if (it.weeklyCents < 0) it.copy(weeklyCents = UNSET) else it.copy(from = mondayOf(it.from)) }
        val arr = o.getJSONArray("entries")
        val entries = (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val e = arr.getJSONObject(i)
                Entry(
                    id = e.getString("id"),
                    cents = toCents(e.getDouble("amt")),
                    kind = if (e.optString("kind") == "in") Kind.IN else Kind.OUT,
                    cat = e.optString("cat", "Other"),
                    note = e.optString("note", ""),
                    date = LocalDate.parse(e.getString("date")),
                    ts = e.optLong("ts", 0),
                    acct = e.optString("acct", ""),
                    receipt = e.optString("receipt", ""),
                )
            }.getOrNull()
        }
        val goal = s.optJSONObject("goal")
        val zd = s.optJSONArray("zeroDays") ?: JSONArray()
        val zeroDays = (0 until zd.length()).mapNotNull { runCatching { LocalDate.parse(zd.getString(it)) }.getOrNull() }.toSet()
        val rem = s.optJSONObject("reminder")
        val sheet = s.optJSONObject("sheet")
        fun names(key: String): Map<String, String> {
            val m = sheet?.optJSONObject(key) ?: return emptyMap()
            return m.keys().asSequence().associateWith { m.optString(it).trim() }.filterValues { it.isNotBlank() }
        }
        val cats = names("cats")
        val accts = names("accts")
        val sheetAccount = sheet?.optString("account", "")?.trim().orEmpty()
        fun words(key: String, default: Set<String>): Set<String> {
            val a = sheet?.optJSONArray(key) ?: return default
            return (0 until a.length()).map { a.optString(it).trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        }
        return Settings(
            changes = changes,
            goalName = goal?.optString("name", "") ?: "",
            goalCents = goal?.let { toCents(it.optDouble("amt", 0.0)) } ?: 0,
            zeroDays = zeroDays,
            reminderOn = rem?.optBoolean("on", true) ?: true,
            reminderHour = (rem?.optInt("hour", 21) ?: 21).coerceIn(0, 23),
            sheetAccount = sheetAccount,
            // only what differs from today's defaults (same name as in the app) is kept in memory
            sheetCats = cats.filter { (k, v) -> v != Sheet.defaultName(k) },
            exportedTs = sheet?.optLong("exported", 0) ?: 0,
            lastAcct = s.optString("lastAcct", ""),
            accounts = s.optJSONArray("accounts")?.let { a -> (0 until a.length()).map { a.getString(it) }.filter { it.isNotBlank() } }
                ?.ifEmpty { null } ?: DEFAULT_ACCOUNTS,
            sheetAccts = accts.filter { (k, v) -> v != Sheet.defaultAccountName(k) },
            incomeCats = words("income", DEFAULT_INCOME_CATS),
            skipCats = words("skip", DEFAULT_SKIP_CATS),
        ) to entries
    }

    private fun toCents(v: Double) = Math.round(v * 100)

    fun csv(entries: List<Entry>): String = buildString {
        append("Date,Type,Category,Note,Amount\n")
        entries.sortedBy { it.date }.forEach {
            append("${it.date},${if (it.kind == Kind.IN) "Bonus" else "Spending"},${it.cat},")
            append("\"${it.note.replace("\"", "\"\"")}\",")
            append("%.2f".format(java.util.Locale.UK, it.cents / 100.0)).append('\n')
        }
    }
}
