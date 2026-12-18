package de.taschengeld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class FeaturesTest {
    private val plan = Settings(listOf(Change(LocalDate.of(2026, 11, 30), 166), Change(LocalDate.of(2026, 12, 7), 3500)))
    private fun d(m: Int, day: Int) = LocalDate.of(if (m >= 11) 2026 else 2027, m, day)

    /** A spreadsheet that calls things differently than the app. */
    private val mapped = plan.copy(
        accounts = listOf("Cash", "Card", "Pocket"), sheetAccount = "Pocket money",
        sheetAccts = mapOf("Cash" to "Bar", "Card" to "Giro", "Pocket" to "Pocket money"),
        sheetCats = mapOf("Fuel" to "Car", "Dog food" to "Pets"),
    )

    @Test fun accountsMapToSpreadsheetNames() {
        // generic defaults: same names as in the app, no pocket-money account
        assertEquals(listOf("Cash", "Card"), plan.accounts)
        assertEquals("Cash", Sheet.accountName(plan, "Cash"))
        assertEquals("Card", Sheet.accountName(plan, "Card"))
        assertEquals("", Sheet.accountName(plan, ""))
        assertEquals(null, Sheet.pocketAccount(plan))
        assertEquals("Card", Sheet.accountKey(plan, "card"))
        // own names
        assertEquals("Bar", Sheet.accountName(mapped, "Cash"))
        assertEquals("Giro", Sheet.accountName(mapped, "Card"))
        assertEquals("Pocket money", Sheet.accountName(mapped, ""))
        assertEquals("Pocket", Sheet.pocketAccount(mapped))
        assertEquals("Cash", Sheet.accountKey(mapped, "bar"))
        assertEquals("Mastercard", Sheet.accountKey(mapped, "Mastercard"))
        val own = plan.copy(accounts = listOf("Wallet", "Sparkasse"), sheetAccts = mapOf("Wallet" to "Bar"))
        assertEquals("Wallet", Sheet.accountKey(own, "Bar"))
        assertEquals("Sparkasse", Sheet.accountName(own, "Sparkasse"))
    }

    @Test fun splitReceiptExportsAsSpreadsheetRows() {
        val all = listOf(
            Entry("1", 1649, Kind.OUT, "Groceries", "Lidl: Groceries", d(12, 11), 1, "Cash", "r-1"),
            Entry("2", 1528, Kind.OUT, "Dog food", "Lidl: Dog treats", d(12, 11), 2, "Cash", "r-1"),
            Entry("3", 255, Kind.OUT, "Shopping", "Lidl: Socks", d(12, 11), 3, "Cash", "r-1"),
            Entry("4", 4733, Kind.OUT, "Fuel", "Super E10", d(12, 10), 4, "Card"),
        )
        val lines = Sheet.export(Sheet.pick(all, plan, Sheet.Scope.ALL), plan, all).trimEnd().split("\n")
        assertEquals("10.12.2026\tSuper E10\tFuel\t47,33\t\t\t\t\tCard\t\t", lines[0])
        assertEquals("11.12.2026\tLidl: Dog treats\tDog food\t15,28\t\t\t\t\tCash\tBeleg 34,32 € bar, aufgeteilt\t", lines[2])
        val own = Sheet.export(Sheet.pick(all, mapped, Sheet.Scope.ALL), mapped, all).trimEnd().split("\n")
        assertEquals("10.12.2026\tSuper E10\tCar\t47,33\t\t\t\t\tGiro\t\t", own[0])
        assertEquals("11.12.2026\tLidl: Dog treats\tPets\t15,28\t\t\t\t\tBar\tBeleg 34,32 € bar, aufgeteilt\t", own[2])
        // only part of a receipt exported: the hint still names the whole receipt
        assertTrue(Sheet.export(listOf(all[2]), plan, all).contains("Beleg 34,32 € bar"))
    }

    @Test fun spreadsheetImportKeepsTheAccount() {
        val r = Importer.parse("11.12.2026\tLidl: Socks\tShopping\t2,55\t\t\t\tVariabel\tBar\t\t\t12/2026\n" +
            "12.12.2026\tAmazon\tShopping\t9,99\t\t\t\tVariabel\tMastercard\t\t\t12/2026", emptyList(), mapped) as ImportResult.Rows
        assertEquals(listOf("Cash", "Mastercard"), r.rows.map { it.acct })
        assertEquals("Cash", r.rows[0].toEntry(0).acct)
        val bank = Importer.parse("Datum;Betrag\n12.12.2026;-3,00", emptyList(), mapped) as ImportResult.Rows
        assertEquals("", bank.rows[0].acct) // chosen in the preview
    }

    @Test fun codecKeepsAccountsAndReceipts() {
        val s = plan.copy(accounts = listOf("Bar", "Karte"), lastAcct = "Karte", sheetAccts = mapOf("Karte" to "Main account"))
        val e = Entry("x", 100, Kind.OUT, "Fuel", "", d(12, 8), 0, "Karte", "r-9")
        val (s2, e2) = Codec.decode(Codec.encode(s, listOf(e)))
        assertEquals(listOf("Bar", "Karte"), s2.accounts)
        assertEquals("Karte", s2.lastAcct)
        assertEquals(mapOf("Karte" to "Main account"), s2.sheetAccts)
        assertEquals(e, e2.single())
        // current format without accounts: today's defaults
        val (s3, e3) = Codec.decode("""{"v":2,"S":{"start":"2026-11-30","weekly":35},"entries":[{"id":"a","amt":1,"kind":"out","cat":"Fuel","date":"2026-12-08"}]}""")
        assertEquals(DEFAULT_ACCOUNTS, s3.accounts); assertEquals("", e3.single().acct)
        assertEquals("", s3.sheetAccount); assertEquals("Cash", s3.defaultAcct)
    }

    @Test fun trendAveragesFinishedMonths() {
        val es = listOf(
            Entry("a", 10000, Kind.OUT, "Fuel", "", d(10, 5), 0),
            Entry("b", 6000, Kind.OUT, "Fuel", "", d(11, 9), 0),
            Entry("c", 2000, Kind.OUT, "Groceries", "", d(11, 10), 0),
            Entry("d", 4733, Kind.OUT, "Fuel", "", d(12, 10), 0),
            Entry("e", 500, Kind.IN, "Bonus", "", d(12, 10), 0),
        ).map { if (it.id == "a") it.copy(date = LocalDate.of(2026, 10, 5)) else it }
        val t = Insights.trend(es, YearMonth.of(2026, 12), now = YearMonth.of(2026, 12))
        assertEquals(6, t.months.size); assertEquals(2, t.avgMonths) // Oct + Nov finished
        val fuel = t.rows.first { it.name == "Fuel" }
        assertEquals(listOf(0L, 0L, 0L, 10000L, 6000L, 4733L), fuel.values)
        assertEquals(8000L, fuel.avg); assertEquals(1846L, fuel.perWeek)
        assertEquals("Fuel", t.rows.first().name)
        assertEquals(22733L, t.total.values.sum())
        // first month: average of the month so far
        assertEquals(1, Insights.trend(es.filter { it.date.monthValue == 12 }, YearMonth.of(2026, 12), now = YearMonth.of(2026, 12)).avgMonths)
    }

    @Test fun findByTextAmountCategoryAccount() {
        val today = d(12, 17)
        val es = listOf(
            Entry("1", 4733, Kind.OUT, "Fuel", "Tankstelle Nord", d(12, 10), 1, "Card"),
            Entry("2", 255, Kind.OUT, "Shopping", "Lidl: Socks", d(12, 11), 2, "Cash"),
            Entry("3", 1649, Kind.OUT, "Groceries", "Lidl: Groceries", d(12, 11), 3, "Cash"),
            Entry("4", 500, Kind.IN, "Bonus", "Birthday money", d(12, 13), 4, "Cash"),
            Entry("5", 900, Kind.OUT, "Groceries", "Lidl", LocalDate.of(2026, 6, 1), 5, "Cash"),
        )
        fun f(q: String, cat: String? = null, acct: String? = null, p: Insights.Period = Insights.Period.M3) =
            Insights.find(es, q, cat, acct, p, today).map { it.id }
        assertEquals(listOf("3", "2"), f("lidl"))
        assertEquals(listOf("5", "3", "2").sorted(), f("lidl", p = Insights.Period.ALL).sorted())
        assertEquals(listOf("1"), f("47,33"))
        assertEquals(listOf("1"), f("47.33"))
        assertEquals(listOf("4"), f("", cat = "Bonus"))
        assertEquals(listOf("4", "3", "2"), f("", acct = "Cash"))
        assertEquals(listOf("3"), f("", cat = "Groceries", acct = "Cash"))
    }

    private class FakeFolder : BackupFolder {
        val files = sortedMapOf<String, String>()
        override fun list() = files.keys.toList()
        override fun write(name: String, text: String) { files[name] = text }
        override fun delete(name: String) { files.remove(name) }
    }

    @Test fun autoBackupKeepsEightWeeks() {
        val f = FakeFolder()
        f.files["notes.txt"] = "mine"
        assertEquals("PocketQuest-backup-2026-W51.json", AutoBackup.fileName(d(12, 17)))
        assertEquals("PocketQuest-backup-2026-W53.json", AutoBackup.fileName(LocalDate.of(2027, 1, 1)))
        var day = d(12, 17)
        repeat(12) { AutoBackup.run(f, "{\"n\":$it}", day); day = day.plusWeeks(1) }
        AutoBackup.run(f, "{\"n\":\"again\"}", day.minusWeeks(1)) // same week: overwritten, not added
        val backups = f.files.keys.filter { it.startsWith(AutoBackup.PREFIX) }
        assertEquals(8, backups.size)
        assertEquals("{\"n\":\"again\"}", f.files[backups.last()])
        assertEquals("mine", f.files["notes.txt"])
    }
}
