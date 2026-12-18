package de.taschengeld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SheetTest {
    private val plan = Settings(listOf(Change(LocalDate.of(2026, 11, 30), 166), Change(LocalDate.of(2026, 12, 7), 3500)))
    /** A sample spreadsheet with its own category and account names; pocket-money rows have account "Pocket". */
    private val mine = plan.copy(
        sheetAccount = "Pocket", accounts = listOf("Cash", "Card"),
        sheetAccts = mapOf("Cash" to "Bar", "Card" to "Giro"),
        sheetCats = mapOf("Fuel" to "Car", "Tobacco" to "Smoking", "Fun" to "Going out", "Household" to "Home",
            "Dog food" to "Pets", "Gifts" to "Presents", "Bonus" to "Extra income"),
    )
    private fun e(id: String, cents: Long, kind: Kind, cat: String, note: String, d: Int, ts: Long = d.toLong()) =
        Entry(id, cents, kind, cat, note, LocalDate.of(2026, 12, d), ts)

    private val entries = listOf(
        e("a", 1247, Kind.OUT, "Groceries", "REWE", 12),
        e("b", 4000, Kind.OUT, "Fuel", "Aral\tA2", 14),
        e("c", 500, Kind.IN, "Bonus", "Birthday money", 13),
        e("v", 1000, Kind.IN, VAULT_CAT, "From the vault", 14),
        e("d", 820, Kind.OUT, "Tobacco", "", 11),
    )

    @Test fun exportMatchesSpreadsheetPasteFormat() {
        val txt = Sheet.export(Sheet.pick(entries, plan, Sheet.Scope.ALL), plan)
        val lines = txt.trimEnd('\n').split("\n")
        assertEquals(4, lines.size) // vault withdrawal stays out
        lines.forEach { assertEquals(Sheet.COLUMNS, it.split("\t").size) }
        // generic defaults: the app's own names, no pocket-money account
        assertEquals("11.12.2026\tTobacco\tTobacco\t8,20\t\t\t\t\t\t\t", lines[0])
        assertEquals("12.12.2026\tREWE\tGroceries\t12,47\t\t\t\t\t\t\t", lines[1])
        assertEquals("13.12.2026\tBirthday money\tBonus\t5,00\t\t\t\t\t\t\t", lines[2])
        assertEquals("14.12.2026\tAral A2\tFuel\t40,00\t\t\t\t\t\t\t", lines[3])
        // with your own names
        val own = Sheet.export(Sheet.pick(entries, mine, Sheet.Scope.ALL), mine).trimEnd('\n').split("\n")
        assertEquals("11.12.2026\tSmoking\tSmoking\t8,20\t\t\t\t\tPocket\t\t", own[0])
        assertEquals("13.12.2026\tBirthday money\tExtra income\t5,00\t\t\t\t\tPocket\t\t", own[2])
        assertEquals("14.12.2026\tAral A2\tCar\t40,00\t\t\t\t\tPocket\t\t", own[3])
    }

    @Test fun renamedCategoriesAndScopes() {
        val s = plan.copy(sheetCats = mapOf("Groceries" to "Lebensmittel", "Fun" to "Freizeit"), exportedTs = 12)
        assertEquals("Fun", Sheet.sheetCat(plan, "Fun"))
        assertEquals("Going out", Sheet.sheetCat(mine, "Fun"))
        val txt = Sheet.export(Sheet.pick(entries, s, Sheet.Scope.NEW), s)
        assertEquals(2, txt.trimEnd('\n').split("\n").size) // only ts > 12
        assertTrue(Sheet.export(listOf(entries[0]), s).contains("\tLebensmittel\t"))
        assertEquals("Groceries", Sheet.appCat(s, "lebensmittel", "x"))
        assertEquals("Fun", Sheet.appCat(s, "Freizeit", "x"))
        assertEquals("Fuel", Sheet.appCat(s, "Tanken", "x"))
        assertEquals(4, Sheet.pick(entries, plan, Sheet.Scope.MONTH, LocalDate.of(2026, 12, 20)).size)
        assertEquals(0, Sheet.pick(entries, plan, Sheet.Scope.MONTH, LocalDate.of(2027, 1, 2)).size)
    }

    /** Rows as they are in a sample spreadsheet (A–L, with header, copied as a block). */
    @Test fun importsRowsCopiedFromSpreadsheet() {
        val pasted = listOf(
            "Date\tDescription\tCategory\tAmount\tAuslage\tTotal\tReserve\tType\tAccount\tNote\tMonth\tMonth (auto)",
            "28.10.2026\tLidl\tGroceries\t43,02 €\t\t\t\tVariabel\tGiro\t\t\t10/2026",
            "01.12.2026\tMiete\tRent\t425,00 €\t\t\t\tFixkosten\tGiro\t\t\t12/2026",
            "01.12.2026\tGehalt\tIncome\t900,00 €\t\t\t\tEinnahmen\tGiro\t\t\t12/2026",
            "04.12.2026\tMastercard-Abrechnung (Überweisung)\tKreditkarte (Abrechnung)\t448,20 €\t\t\t\tUmbuchung\tGiro\t\t\t12/2026",
            "07.12.2026\tAufladung\tPocket\t35,00 €\t\t\t\tVariabel\tGiro\t\t\t12/2026",
            "09.12.2026\tNetto: Pizza\tGroceries\t2,99 €\t\t\t\tVariabel\tBar\tBeleg 8,21 € bar, aufgeteilt\t\t12/2026",
            "10.12.2026\tTankstelle Nord: Super E10\tCar\t47,33 €\t\t\t\tVariabel\tGiro\t\t\t12/2026",
            "10.12.2026\tTankstelle Nord: Feuerzeug\tSmoking\t0,80 €\t\t\t\tVariabel\tGiro\t\t\t12/2026",
            "11.12.2026\tLidl: Pets und Kauartikel\tPets\t15,28 €\t\t\t\tVariabel\tBar\t\t\t12/2026",
            "11.12.2026\tLidl: Lufterfrischer\tHome\t1,18 €\t\t\t\tVariabel\tBar\t\t\t12/2026",
            "11.12.2026\tLidl: Geschenkpapier\tPresents\t0,95 €\t\t\t\tVariabel\tBar\t\t\t12/2026",
            "12.12.2026\tPayPal (unbekannt)\tOther\t19,00 €\t\t\t\tVariabel\tGiro\t\t\t12/2026",
            "13.12.2026\tTextbook\tUni\t7,66 €\t\t\t\tVariabel\tGiro\t\t\t12/2026",
            "14.12.2026\tApotheke\tHealth\t28,45 €\tJa\t\t\tVariabel\tGiro\tAuslage, wird erstattet\t\t12/2026",
            "14.12.2026\tKiosk\tOther\t3,00 €\t\t\t\tVariabel\tPocket\t\t\t12/2026",
            "14.12.2026\tRückgabe Socken\tShopping\t-2,55 €\t\t\t\tVariabel\tPocket\t\t\t12/2026",
        ).joinToString("\n")
        val r = Importer.parse(pasted, emptyList(), mine) as ImportResult.Rows
        assertEquals("Spreadsheet rows", r.format)
        assertEquals(8, r.otherAccount)
        val by = r.rows.associateBy { it.note }
        assertEquals(setOf("Netto: Pizza", "Tankstelle Nord: Super E10", "Tankstelle Nord: Feuerzeug",
            "Lidl: Pets und Kauartikel", "Lidl: Lufterfrischer", "Lidl: Geschenkpapier", "Kiosk", "Rückgabe Socken"), by.keys)
        assertEquals("Fuel", by["Tankstelle Nord: Super E10"]!!.cat)
        assertEquals("Tobacco", by["Tankstelle Nord: Feuerzeug"]!!.cat)
        assertEquals("Dog food", by["Lidl: Pets und Kauartikel"]!!.cat)
        assertEquals("Household", by["Lidl: Lufterfrischer"]!!.cat)
        assertEquals("Gifts", by["Lidl: Geschenkpapier"]!!.cat)
        assertEquals(4733L, by["Tankstelle Nord: Super E10"]!!.cents)
        assertEquals(Kind.IN, by["Rückgabe Socken"]!!.kind)
        assertTrue(r.rows.all { it.selected })
    }

    @Test fun incomeOnPocketMoneyAccount() {
        val r = Importer.parse("15.12.2026\tBirthday money\tExtra income\t20,00\t\t\t\t\tPocket\t\t", emptyList(), mine) as ImportResult.Rows
        assertEquals(Kind.IN, r.rows.single().kind); assertEquals(2000L, r.rows.single().cents)
        // generic: money in is "Bonus" (the app's name) or a usual income category
        val wallet = plan.copy(sheetAccount = "Wallet")
        val g = Importer.parse("15.12.2026\tGift\tBonus\t20,00\t\t\t\t\tWallet\t\t\n16.12.2026\tRefund\tIncome\t3,00\t\t\t\t\tWallet\t\t", emptyList(), wallet) as ImportResult.Rows
        assertEquals(listOf(Kind.IN, Kind.IN), g.rows.map { it.kind })
        // your own income and transfer words
        val own = wallet.copy(incomeCats = setOf("salary"), skipCats = setOf("savings"))
        val o = Importer.parse("15.12.2026\tJob\tSalary\t20,00\t\t\t\t\tWallet\t\t\n16.12.2026\tTo savings\tSavings\t50,00\t\t\t\t\tWallet\t\t\n" +
            "16.12.2026\tRefund\tIncome\t3,00\t\t\t\t\tWallet\t\t", emptyList(), own) as ImportResult.Rows
        assertEquals(listOf("Job" to Kind.IN, "Refund" to Kind.OUT), o.rows.map { it.note to it.kind })
        assertEquals(1, o.otherAccount)
    }

    @Test fun roundTripRecognisesWhatIsAlreadyHere() {
        // twice the same coffee on one day: one logged in the app, two in the sheet → only the second is new
        val app = entries + e("k", 250, Kind.OUT, "Fun", "Kaffee", 15)
        val txt = Sheet.export(Sheet.pick(app, mine, Sheet.Scope.ALL), mine) +
            "15.12.2026\tKaffee\tFun\t2,50\t\t\t\t\tPocket\t\t\n"
        val r = Importer.parse(txt, app, mine) as ImportResult.Rows
        assertEquals(6, r.rows.size)
        assertEquals(1, r.rows.count { it.selected })
        assertEquals("Kaffee", r.rows.single { it.selected }.note)
        assertTrue(r.rows.filterNot { it.selected }.all { it.flag!!.startsWith("Already") })
    }

    @Test fun nothingForMyAccount() {
        val r = Importer.parse("05.12.2026\tApotheke\tHealth\t10,00\t\t\t\t\tGiro\t\t", emptyList(), mine)
        assertTrue(r is ImportResult.Error && r.message.contains("Pocket"))
        // no pocket-money account set: only rows in your categories count, with or without an account
        val none = Importer.parse("05.12.2026\tApotheke\tHealth\t10,00\t\t\t\t\tGiro\t\t", emptyList(), plan)
        assertTrue(none is ImportResult.Error && none.message.contains("no pocket-money account"))
        val rent = Importer.parse("15.12.2026\tMiete\tRent\t600,00", emptyList(), plan)
        assertTrue(rent is ImportResult.Error)
        val mixed = Importer.parse("15.12.2026\tMiete\tRent\t600,00\n15.12.2026\tLidl\tGroceries\t9,99\n15.12.2026\tKiosk\tOther\t2,00", emptyList(), plan) as ImportResult.Rows
        assertEquals(listOf("Lidl"), mixed.rows.map { it.note }); assertEquals(2, mixed.otherAccount)
    }

    @Test fun headerWithKontoColumnAndOnlyFirstFourColumns() {
        val withHeader = "Date;Description;Category;Amount;Konto\n08.12.2026;Lidl;Groceries;9,99;Pocket\n08.12.2026;Miete;Housing;500,00;Giro"
        val r = Importer.parse(withHeader, emptyList(), mine) as ImportResult.Rows
        assertEquals("Spreadsheet rows", r.format)
        assertEquals(1, r.rows.size); assertEquals(Kind.OUT, r.rows[0].kind)
        val short = Importer.parse("08.12.2026\tLidl\tGroceries\t9,99", emptyList(), mine) as ImportResult.Rows
        assertEquals(1, short.rows.size); assertEquals(999L, short.rows[0].cents)
    }

    @Test fun settingsSurviveBackup() {
        val s = plan.copy(sheetAccount = "TG", sheetCats = mapOf("Fun" to "Freizeit"), exportedTs = 42)
        val (back, _) = Codec.decode(Codec.encode(s, emptyList()))
        assertEquals("TG", back.sheetAccount)
        assertEquals(mapOf("Fun" to "Freizeit"), back.sheetCats)
        assertEquals(42L, back.exportedTs)
        assertFalse(Codec.decode(Codec.encode(plan, emptyList())).first.sheetCats.isNotEmpty())
    }
}
