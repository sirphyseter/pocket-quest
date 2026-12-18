package de.taschengeld.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Backup / storage format: version 2 writes every setting in full; data without "v" gets the generic defaults. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupFormatTest {
    companion object {
        /** A sample setup that renames things for its own spreadsheet. */
        val SAMPLE = Settings(
            listOf(Change(LocalDate.of(2026, 11, 30), 1000), Change(LocalDate.of(2026, 12, 7), 2500)),
            goalName = "Bike", goalCents = 12000,
            accounts = listOf("Cash", "Visa", "Wallet"), lastAcct = "Visa",
            sheetAccount = "Pocket", sheetAccts = mapOf("Cash" to "Bar", "Visa" to "Main account", "Wallet" to "Pocket"),
            sheetCats = mapOf("Fuel" to "Car", "Bonus" to "Extra income"),
            incomeCats = setOf("salary", "extra income"), skipCats = setOf("savings", "top-up"),
        )
        val ENTRIES = listOf(
            Entry("1", 4733, Kind.OUT, "Fuel", "Super E10", LocalDate.of(2026, 12, 10), 1, "Visa"),
            Entry("2", 820, Kind.OUT, "Tobacco", "", LocalDate.of(2026, 12, 11), 2),
            Entry("3", 1649, Kind.OUT, "Groceries", "Lidl: Groceries", LocalDate.of(2026, 12, 11), 3, "Cash", "r-1"),
            Entry("4", 1528, Kind.OUT, "Dog food", "Lidl: Dog treats", LocalDate.of(2026, 12, 11), 4, "Cash", "r-1"),
            Entry("5", 500, Kind.IN, "Bonus", "Birthday money", LocalDate.of(2026, 12, 13), 5, "Wallet"),
        )
        val SAMPLE_ROWS = listOf(
            "10.12.2026\tSuper E10\tCar\t47,33\t\t\t\t\tMain account\t\t",
            "11.12.2026\tTobacco\tTobacco\t8,20\t\t\t\t\tPocket\t\t",
            "11.12.2026\tLidl: Groceries\tGroceries\t16,49\t\t\t\t\tBar\tBeleg 31,77 € bar, aufgeteilt\t",
            "11.12.2026\tLidl: Dog treats\tDog food\t15,28\t\t\t\t\tBar\tBeleg 31,77 € bar, aufgeteilt\t",
            "13.12.2026\tBirthday money\tExtra income\t5,00\t\t\t\t\tPocket\t\t",
        ).joinToString("") { it + "\n" }

        /** A backup without "v" (made before 1.5), with only a few settings. */
        const val OLD_FORMAT = """{"S":{"start":"2026-11-30","weekly":25,
            "sheet":{"account":"Pocket","cats":{"Fun":"Going out"},"exported":5,"accts":{"Card":"Main account"}}},
          "entries":[{"id":"a","amt":9.99,"kind":"out","cat":"Groceries","note":"Lidl","date":"2026-12-08","ts":1,"acct":"Card"}]}"""

        fun rows(s: Settings, e: List<Entry>) = Sheet.export(Sheet.pick(e, s, Sheet.Scope.ALL), s, e)
    }

    @Test fun sampleExport() = assertEquals(SAMPLE_ROWS, rows(SAMPLE, ENTRIES))

    @Test fun version2WritesEverythingInFull() {
        val o = JSONObject(Codec.encode(SAMPLE, ENTRIES))
        assertEquals(Codec.VERSION, o.getInt("v"))
        val sheet = o.getJSONObject("S").getJSONObject("sheet")
        Sheet.MAPPABLE.forEach { c -> assertEquals(Sheet.sheetCat(SAMPLE, c), sheet.getJSONObject("cats").getString(c)) }
        SAMPLE.accounts.forEach { a -> assertEquals(Sheet.accountName(SAMPLE, a), sheet.getJSONObject("accts").getString(a)) }
        assertEquals(setOf("salary", "extra income"), (0 until sheet.getJSONArray("income").length()).map { sheet.getJSONArray("income").getString(it) }.toSet())
        val (s, e) = Codec.decode(o.toString())
        assertEquals(SAMPLE, s); assertEquals(ENTRIES, e)
        assertEquals(SAMPLE_ROWS, rows(s, e))
        // generic settings round-trip too, and keep only real renames in memory
        val (g, _) = Codec.decode(Codec.encode(Settings(SAMPLE.changes), emptyList()))
        assertEquals(Settings(SAMPLE.changes), g)
        assertTrue(g.sheetCats.isEmpty() && g.sheetAccts.isEmpty())
    }

    @Test fun ownIncomeAndTransferWordsForImport() {
        val (s, _) = Codec.decode(Codec.encode(SAMPLE, emptyList()))
        fun parse(row: String) = Importer.parse(row, emptyList(), s)
        val salary = (parse("15.12.2026\tSalary\tSalary\t300,00\t\t\t\t\tPocket\t\t") as ImportResult.Rows).rows.single()
        assertEquals(Kind.IN, salary.kind); assertEquals("Money in: Salary", salary.flag); assertEquals("Bonus", salary.cat)
        val extra = (parse("15.12.2026\tGift\tExtra income\t20,00\t\t\t\t\tPocket\t\t") as ImportResult.Rows).rows.single()
        assertEquals(Kind.IN, extra.kind)
        assertTrue(parse("15.12.2026\tTo savings\tSavings\t50,00\t\t\t\t\tPocket\t\t") is ImportResult.Error)
        // a word that isn't one of yours: ordinary spending on the pocket-money account
        val other = (parse("15.12.2026\tAufladung\tAufladung\t35,00\t\t\t\t\tPocket\t\t") as ImportResult.Rows).rows.single()
        assertEquals(Kind.OUT, other.kind); assertEquals("Other", other.cat)
        val car = (parse("15.12.2026\tShell\tCar\t30,00\t\t\t\t\tMain account\t\t") as ImportResult.Rows).rows.single()
        assertEquals("Fuel" to "Visa", car.cat to car.acct)
    }

    @Test fun dataWithoutVersionGetsGenericDefaults() {
        val (s, e) = Codec.decode(OLD_FORMAT)
        assertEquals(DEFAULT_ACCOUNTS, s.accounts)
        assertEquals("", s.lastAcct)
        assertEquals("Pocket", s.sheetAccount)
        assertEquals(mapOf("Fun" to "Going out"), s.sheetCats)
        assertEquals(mapOf("Card" to "Main account"), s.sheetAccts)
        assertEquals(DEFAULT_INCOME_CATS, s.incomeCats); assertEquals(DEFAULT_SKIP_CATS, s.skipCats)
        assertEquals(listOf(Change(LocalDate.of(2026, 11, 30), 2500)), s.changes)
        assertEquals(5L, s.exportedTs)
        assertEquals("08.12.2026\tLidl\tGroceries\t9,99\t\t\t\t\tMain account\t\t\n", rows(s, e))
    }

    /** Stored data in the old format is converted once on load and saved as version 2. */
    @Test fun storedOldFormatIsResavedAsVersion2() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val prefs = app.getSharedPreferences("taschengeld", Context.MODE_PRIVATE)
        prefs.edit().putString("data", OLD_FORMAT).commit()
        val (s, e) = Store(app).load(LocalDate.now())
        val stored = JSONObject(prefs.getString("data", null)!!)
        assertEquals(Codec.VERSION, stored.getInt("v"))
        assertEquals("Main account", stored.getJSONObject("S").getJSONObject("sheet").getJSONObject("accts").getString("Card"))
        assertEquals(s to e, Codec.decode(stored.toString()))
        assertFalse(AppViewModel(app).needsSetup)
    }
}

class BackupAgeTest {
    @org.junit.Test fun oldBackupsAreMarked() {
        val s = Settings(listOf(Change(java.time.LocalDate.of(2026, 11, 30), 3500)))
        val v2 = Importer.parse(Codec.encode(s, emptyList()), emptyList(), s) as ImportResult.Backup
        org.junit.Assert.assertFalse(v2.old)
        val old = Importer.parse("""{"S":{"start":"2026-11-30","weekly":35},"entries":[]}""", emptyList(), s) as ImportResult.Backup
        org.junit.Assert.assertTrue(old.old)
    }

    @org.junit.Test fun ownBonusRowsComeBackWithoutPocketAccount() {
        val s = Settings(listOf(Change(java.time.LocalDate.of(2026, 11, 30), 3500)), accounts = listOf("Cash", "Card"), sheetAccount = "")
        val e = Entry("b", 500, Kind.IN, "Bonus", "Gift", java.time.LocalDate.of(2026, 12, 13), 1, "Cash")
        val r = Importer.parse(Sheet.export(listOf(e), s), emptyList(), s) as ImportResult.Rows
        org.junit.Assert.assertEquals(Kind.IN, r.rows.single().kind)
        org.junit.Assert.assertEquals(500L, r.rows.single().cents)
        // other income words still stay out without a pocket-money account
        val salary = Importer.parse("13.12.2026\tSalary\tIncome\t2000,00\t\t\t\t\tCard\t\t", emptyList(), s)
        org.junit.Assert.assertTrue(salary is ImportResult.Error)
    }
}
