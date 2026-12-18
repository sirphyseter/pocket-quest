package de.taschengeld.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)

    private val loaded = store.load(LocalDate.now())
    var settings by mutableStateOf(loaded.first); private set
    var entries by mutableStateOf(loaded.second); private set
    /** Fresh install (or unreadable data): show the first-run screen until [finishSetup]. */
    var needsSetup by mutableStateOf(!store.hasData()); private set
    /** Set when stored data couldn't be read and was kept aside: told on the first-run screen. */
    var brokenNotice by mutableStateOf(store.brokenKey()); private set

    /** An import opened during the first run: read only once the plan exists (dates, duplicates). */
    private var deferredImport: (() -> ImportResult)? = null

    /** First run: your weekly allowance from the week of [start] on, and the accounts you pay with. */
    fun finishSetup(weeklyCents: Long, start: LocalDate, accounts: List<String>) {
        settings = firstPlan(weeklyCents, start, accounts).copy(zeroDays = settings.zeroDays)
        viewMonday = mondayOf(LocalDate.now())
        endSetup()
        persist() // the evening check is already scheduled by MainActivity (same default hour)
        deferredImport?.let { pendingImport = it() }
        deferredImport = null
    }

    private fun endSetup() {
        needsSetup = false
        if (brokenNotice != null) { store.clearBrokenNotice(); brokenNotice = null }
    }

    var viewMonday by mutableStateOf(mondayOf(LocalDate.now()))
    var viewMonth by mutableStateOf(YearMonth.now())
    var editing by mutableStateOf<Entry?>(null)
    /** Set when the app was opened from the widget's "+" or the reminder: jump to the amount field. */
    var quickAdd by mutableStateOf(0)
    /** Date for the next entry when backfilling a past day (null = follow the shown week). */
    var formDate by mutableStateOf<LocalDate?>(null)

    /** The import waiting for review in the preview (null = no import open). */
    var pendingImport by mutableStateOf<ImportResult?>(null)
    /** Ids added by the last import, for "Undo". */
    var lastImport by mutableStateOf<List<String>>(emptyList()); private set

    /** Opens the entry form for [date], e.g. to log a day you forgot. */
    fun openForm(date: LocalDate) {
        formDate = date
        viewMonday = mondayOf(date)
        quickAdd++
    }

    fun startImport(text: String) = startImport { Importer.parse(text, entries, settings) }

    fun startImport(bytes: ByteArray) = startImport {
        if (bytes.size > Importer.MAX_BYTES) ImportResult.Error("The file is larger than 5 MB.")
        else Importer.parse(Importer.decode(bytes), entries, settings)
    }

    /** During the first run only a backup is shown right away (to restore it); anything else waits for the plan. */
    private fun startImport(parse: () -> ImportResult) {
        if (!needsSetup) { pendingImport = parse(); return }
        val r = parse()
        if (r is ImportResult.Backup) pendingImport = r else deferredImport = parse
    }

    /** Saves the ticked rows. Returns how many were added. */
    fun importRows(rows: List<ImportRow>): Int {
        val ids = entries.map { it.id }.toSet()
        val now = System.currentTimeMillis()
        val add = rows.filter { it.selected && it.id !in ids }.mapIndexed { i, r -> r.toEntry(now + i) }
        if (add.isEmpty()) return 0
        entries = entries + add
        val spentDays = add.filter { it.kind == Kind.OUT }.map { it.date }.toSet()
        if (settings.zeroDays.any { it in spentDays }) settings = settings.copy(zeroDays = settings.zeroDays - spentDays)
        lastImport = add.map { it.id }
        pendingImport = null
        persist()
        return add.size
    }

    fun undoImport() {
        val ids = lastImport.toSet()
        entries = entries.filterNot { it.id in ids }
        lastImport = emptyList()
        persist()
    }

    /** Adds the backup's entries that aren't in the app yet; keeps your plan and settings. */
    fun mergeBackup(b: ImportResult.Backup): Int {
        if (needsSetup) return 0 // there is nothing to merge into yet: only "Replace everything"
        val ids = entries.map { it.id }.toSet()
        val add = b.entries.filter { it.id !in ids }
        entries = entries + add
        lastImport = add.map { it.id }
        pendingImport = null
        persist()
        return add.size
    }

    fun replaceWithBackup(b: ImportResult.Backup): Int {
        settings = b.settings; entries = b.entries
        endSetup()
        lastImport = emptyList()
        pendingImport = null
        persist()
        return b.entries.size
    }

    private fun persist() {
        store.save(settings, entries)
        Widget.refresh(getApplication())
    }

    /** Reloads data changed outside the app (e.g. "Nothing spent" from the notification). */
    fun reload() {
        val (s, e) = store.load(LocalDate.now())
        if (s != settings) settings = s
        if (e != entries) entries = e
    }

    /** Confirms or un-confirms a day as "nothing spent". Only possible for days without spending. */
    fun toggleZero(day: LocalDate) {
        if (day.isAfter(LocalDate.now()) || entries.any { it.date == day && it.kind == Kind.OUT }) return
        settings = settings.copy(zeroDays = if (day in settings.zeroDays) settings.zeroDays - day else settings.zeroDays + day)
        persist()
    }

    fun setReminder(on: Boolean, hour: Int) {
        settings = settings.copy(reminderOn = on, reminderHour = hour)
        persist()
        Reminder.schedule(getApplication(), settings, replace = true)
    }

    fun save(id: String?, cents: Long, kind: Kind, cat: String, note: String, date: LocalDate, acct: String = settings.defaultAcct) {
        val old = entries.find { it.id == id }
        val e = Entry(
            id = id ?: UUID.randomUUID().toString(),
            cents = cents, kind = kind,
            cat = if (kind == Kind.IN && cat != VAULT_CAT) "Bonus" else cat,
            note = note.trim().take(60), date = date,
            ts = old?.ts ?: System.currentTimeMillis(),
            acct = acct, receipt = old?.receipt ?: "",
        )
        entries = entries.filterNot { it.id == e.id } + e
        if (acct in settings.accounts && acct != settings.lastAcct) settings = settings.copy(lastAcct = acct)
        // a spending entry on a confirmed "nothing spent" day cancels that confirmation
        if (kind == Kind.OUT && date in settings.zeroDays) settings = settings.copy(zeroDays = settings.zeroDays - date)
        viewMonday = mondayOf(date)
        persist()
    }

    /** Last deleted entries, for "Undo"; [deleteTick] tells the UI to offer it. */
    var deleted by mutableStateOf<List<Entry>>(emptyList()); private set
    var deleteTick by mutableStateOf(0); private set
    var backupInfo by mutableStateOf(AutoBackup.info(app)); private set

    fun refreshBackup() { backupInfo = AutoBackup.info(getApplication()) }

    fun backupNow() {
        viewModelScope.launch(Dispatchers.IO) {
            AutoBackup.backupNow(getApplication())
            withContext(Dispatchers.Main) { refreshBackup() }
        }
    }

    fun disableBackup() { AutoBackup.disable(getApplication()); refreshBackup() }

    /* search (kept while switching tabs) */
    var findQuery by mutableStateOf("")
    var findCat by mutableStateOf<String?>(null)
    var findAcct by mutableStateOf<String?>(null)
    var findPeriod by mutableStateOf(Insights.Period.M3)

    /** Battle log in multi-select mode. */
    var selecting by mutableStateOf(false)
    var selected by mutableStateOf<Set<String>>(emptySet())

    fun toggleSelected(id: String) { selected = if (id in selected) selected - id else selected + id }
    fun stopSelecting() { selecting = false; selected = emptySet() }

    fun delete(e: Entry) = deleteMany(listOf(e.id))

    fun deleteMany(ids: Collection<String>) {
        val set = ids.toSet()
        val gone = entries.filter { it.id in set }
        stopSelecting()
        if (gone.isEmpty()) return
        entries = entries.filterNot { it.id in set }
        if (editing?.id in set) editing = null
        lastImport = lastImport.filterNot { it in set }
        deleted = gone
        deleteTick++
        persist()
    }

    /** Clears the log but keeps your plan, goal, vault settings and reminders. */
    fun deleteAllEntries() = deleteMany(entries.map { it.id })

    fun undoDelete() {
        val ids = entries.map { it.id }.toSet()
        entries = entries + deleted.filter { it.id !in ids }
        deleted = emptyList()
        persist()
    }
    fun restore(e: Entry) { entries = entries.filterNot { it.id == e.id } + e; persist() }

    fun setAllowance(weeklyCents: Long, from: LocalDate) {
        settings = Budget.setAllowance(settings, weeklyCents, from)
        persist()
    }

    fun setGoal(name: String, cents: Long) { settings = settings.copy(goalName = name.trim().take(40), goalCents = cents); persist() }

    /** Moves gold from the vault into the current week. */
    fun withdraw(cents: Long) = save(null, cents, Kind.IN, VAULT_CAT, "From the vault", LocalDate.now(), acct = "")

    /**
     * Saves one receipt split into parts (one entry each, so a spreadsheet gets one row per category).
     * Notes become "Lidl: Socks"; a part without a note is named after its category.
     */
    fun saveReceipt(shop: String, parts: List<Part>, date: LocalDate, acct: String): Int {
        val use = parts.filter { it.cents > 0 }
        if (use.isEmpty()) return 0
        val rid = "r-" + UUID.randomUUID().toString().take(8)
        val now = System.currentTimeMillis()
        val s = shop.trim()
        val add = use.mapIndexed { i, p ->
            val what = p.item.trim().ifEmpty { p.cat }
            Entry(UUID.randomUUID().toString(), p.cents, Kind.OUT, p.cat, (if (s.isEmpty()) what else "$s: $what").take(60), date, now + i, acct, rid)
        }
        entries = entries + add
        if (date in settings.zeroDays) settings = settings.copy(zeroDays = settings.zeroDays - date)
        if (acct in settings.accounts && acct != settings.lastAcct) settings = settings.copy(lastAcct = acct)
        viewMonday = mondayOf(date)
        persist()
        return add.size
    }

    /** Jumps to an entry's week and opens it in the form. */
    fun editEntry(e: Entry) {
        editing = e
        formDate = e.date
        viewMonday = mondayOf(e.date)
        quickAdd++
    }

    /* ---- accounts (Hero → Accounts) ---- */

    private fun clean(t: String) = t.replace(Regex("[\\t\\r\\n]"), " ").trim().take(30)

    /**
     * Adds an account ([old] = null) or renames/edits one. [konto] = its name in your spreadsheet.
     * [pocket] = it is your pocket-money account (unticking it on that account leaves you without one).
     * Renaming moves your entries along. Returns an error message, or null when saved.
     */
    fun saveAccount(old: String?, name: String, konto: String, pocket: Boolean): String? {
        val n = clean(name)
        if (n.isEmpty()) return "Enter a name."
        settings.accounts.firstOrNull { it != old && it.equals(n, ignoreCase = true) }?.let { return "You already have \"$it\"." }
        var s = settings
        val wasPocket = old != null && Sheet.pocketAccount(s) == old
        val accounts = if (old == null) s.accounts + n else s.accounts.map { if (it == old) n else it }
        var accts = if (old != null) s.sheetAccts - old else s.sheetAccts
        val k = clean(konto)
        if (k.isNotEmpty() && k != Sheet.defaultAccountName(n)) accts = accts + (n to k)
        s = s.copy(accounts = accounts, sheetAccts = accts, lastAcct = if (s.lastAcct == old) n else s.lastAcct)
        if (pocket) s = s.copy(sheetAccount = Sheet.accountName(s, n))
        else if (wasPocket) s = s.copy(sheetAccount = "")
        if (old != null && old != n) {
            entries = entries.map { if (it.acct == old) it.copy(acct = n) else it }
            if (findAcct == old) findAcct = n
        }
        settings = s
        persist()
        return null
    }

    /** Removes an account from the list; entries keep showing its name. */
    fun removeAccount(a: String) {
        val rest = settings.accounts - a
        if (rest.isEmpty()) return
        settings = settings.copy(accounts = rest, lastAcct = if (settings.lastAcct == a) rest.first() else settings.lastAcct)
        if (findAcct == a) findAcct = null
        persist()
    }

    fun moveAccount(a: String, up: Boolean) {
        val l = settings.accounts.toMutableList()
        val i = l.indexOf(a); val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in l.indices) return
        l[i] = l[j]; l[j] = a
        settings = settings.copy(accounts = l)
        persist()
    }

    fun removeChange(from: LocalDate) { settings = Budget.removeChange(settings, from); persist() }

    /* ---- your spreadsheet ---- */

    fun sheetRows(scope: Sheet.Scope): List<Entry> = Sheet.pick(entries, settings, scope)
    fun sheetText(scope: Sheet.Scope): String = Sheet.export(sheetRows(scope), settings, entries)

    /** After copying or sharing: everything logged until now counts as exported. */
    fun markExported() {
        settings = settings.copy(exportedTs = maxOf(System.currentTimeMillis(), entries.maxOfOrNull { it.ts } ?: 0))
        persist()
    }

    fun setSheetCat(appCat: String, name: String) {
        val n = name.replace(Regex("[\\t\\r\\n]"), " ").trim().take(40)
        val default = Sheet.defaultName(appCat)
        settings = settings.copy(sheetCats = if (n.isEmpty() || n == default) settings.sheetCats - appCat else settings.sheetCats + (appCat to n))
        persist()
    }

    fun backup(): String = Codec.encode(settings, entries)
    fun csv(): String = Codec.csv(entries)

    /** Replaces all data. Returns the number of entries, or null for invalid text. */
    fun importBackup(raw: String): Int? = runCatching {
        val (s, e) = Codec.decode(raw)
        settings = s; entries = e; endSetup(); persist(); e.size
    }.getOrNull()
}
