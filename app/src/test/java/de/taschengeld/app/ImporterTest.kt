package de.taschengeld.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ImporterTest {
    private val plan = Settings(listOf(Change(LocalDate.of(2026, 11, 30), 166), Change(LocalDate.of(2026, 12, 7), 3500)))

    /** Sparkasse "CSV-CAMT" export of the pocket-money account, as the bank delivers it (Windows-1252). */
    private val sparkasse = """
        "Auftragskonto";"Buchungstag";"Valutadatum";"Buchungstext";"Verwendungszweck";"Glaeubiger ID";"Mandatsreferenz";"Kundenreferenz (End-to-End)";"Sammlerreferenz";"Lastschrift Ursprungsbetrag";"Auslagenersatz Ruecklastschrift";"Beguenstigter/Zahlungspflichtiger";"Kontonummer/IBAN";"BIC (SWIFT-Code)";"Betrag";"Waehrung";"Info"
        "DE11500000000000000001";"14.12.26";"14.12.26";"KARTENZAHLUNG";"2026-12-13T18:22 Debitk.1 2029-12";"";"";"";"";"";"";"ARAL Station Nord";"DE00";"";"-40,00";"EUR";"Umsatz gebucht"
        "DE11500000000000000001";"14.12.26";"14.12.26";"GUTSCHR. UEBERW. DAUERAUFTR";"Taschengeld KW 51";"";"";"";"";"";"";"Max Mustermann";"DE00";"";"35,00";"EUR";"Umsatz gebucht"
        "DE11500000000000000001";"12.12.26";"12.12.26";"KARTENZAHLUNG";"2026-12-12T10:05 Debitk.1";"";"";"";"";"";"";"REWE Markt GmbH Zweigniederl. Nord";"DE00";"";"-12,47";"EUR";"Umsatz gebucht"
        "DE11500000000000000001";"11.12.26";"11.12.26";"KARTENZAHLUNG";"Tabakwaren";"";"";"";"";"";"";"Tabak Börse Kiosk";"DE00";"";"-8,20";"EUR";"Umsatz gebucht"
        "DE11500000000000000001";"15.12.26";"15.12.26";"KARTENZAHLUNG";"";"";"";"";"";"";"";"Bäckerei Müller";"DE00";"";"-3,10";"EUR";"Umsatz vorgemerkt"
        "DE11500000000000000001";"10.12.26";"10.12.26";"KARTENZAHLUNG";"";"";"";"";"";"";"";"Kino Palast";"DE00";"";"0,00";"EUR";"Umsatz gebucht"
        "DE11500000000000000001";"01.12.26";"01.12.26";"KARTENZAHLUNG";"";"";"";"";"";"";"";"Lidl sagt Danke";"DE00";"";"-5,00";"EUR";"Umsatz gebucht"
        "DE11500000000000000001";"13.12.26";"13.12.26";"GUTSCHRIFT";"Erstattung Retoure";"";"";"";"";"";"";"Zalando SE";"DE00";"";"19,99";"EUR";"Umsatz gebucht"
    """.trimIndent().replace("\n", "\r\n")

    private fun rows(text: String, existing: List<Entry> = emptyList()) =
        (Importer.parse(text, existing, plan) as ImportResult.Rows)

    @Test fun decodesWindows1252AndUtf8() {
        val bytes = sparkasse.toByteArray(charset("windows-1252"))
        assertTrue(Importer.decode(bytes).contains("Tabak Börse Kiosk"))
        val utf8Bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Datum;Betrag\n01.12.2026;-1,00".toByteArray()
        assertTrue(Importer.decode(utf8Bom).startsWith("Datum"))
    }

    @Test fun sparkasseExport() {
        val r = rows(Importer.decode(sparkasse.toByteArray(charset("windows-1252"))))
        assertEquals("Sparkasse CSV", r.format)
        assertEquals(1, r.skipped) // the 0,00 line
        val byNote = r.rows.associateBy { it.note }

        val aral = byNote.getValue("ARAL Station Nord")
        assertEquals(LocalDate.of(2026, 12, 14), aral.date)
        assertEquals(4000, aral.cents); assertEquals(Kind.OUT, aral.kind); assertEquals("Fuel", aral.cat); assertTrue(aral.selected)

        assertEquals("Groceries", byNote.getValue("REWE Markt GmbH Zweigniederl. Nord").cat)
        assertEquals("Tobacco", byNote.getValue("Tabak Börse Kiosk").cat)

        // weekly top-up from the main account: incoming, unticked
        val topUp = byNote.getValue("Max Mustermann")
        assertEquals(Kind.IN, topUp.kind); assertFalse(topUp.selected); assertTrue(topUp.flag!!.contains("top-up"))
        // refund: also incoming, unticked until you tick it
        assertFalse(byNote.getValue("Zalando SE").selected)

        val pending = byNote.getValue("Bäckerei Müller")
        assertTrue(pending.selected); assertEquals("Pending at the bank", pending.flag); assertEquals("Groceries", pending.cat)

        // 1 Dec is in the plan (week starts 30 Nov), so it's ticked
        assertTrue(byNote.getValue("Lidl sagt Danke").selected)
        assertEquals(r.rows.sortedBy { it.date }.map { it.date }, r.rows.map { it.date })
    }

    @Test fun reimportIsRecognised() {
        val first = rows(sparkasse)
        val imported = first.rows.filter { it.selected }.map { it.toEntry(0) }
        val again = rows(sparkasse, imported)
        assertTrue(again.rows.filter { it.kind == Kind.OUT }.none { it.selected })
        assertEquals("Already imported", again.rows.first { it.note.startsWith("ARAL") }.flag)
    }

    @Test fun manualEntryCountsAsDuplicate() {
        val manual = Entry("m1", 4000, Kind.OUT, "Fuel", "Tanken", LocalDate.of(2026, 12, 14), 0)
        val aral = rows(sparkasse, listOf(manual)).rows.first { it.note.startsWith("ARAL") }
        assertFalse(aral.selected)
        assertEquals("Looks like an entry you already logged", aral.flag)
    }

    @Test fun beforeBudgetStartIsUnticked() {
        val r = rows("Datum;Betrag;Beschreibung\n20.11.2026;-4,00;Döner\n02.12.2026;-4,00;Döner")
        assertFalse(r.rows[0].selected); assertEquals("Before your budget start", r.rows[0].flag)
        assertTrue(r.rows[1].selected)
        assertEquals("Fun", r.rows[1].cat)
    }

    @Test fun ownCsvRoundTrip() {
        val es = listOf(
            Entry("a", 1247, Kind.OUT, "Groceries", "Rewe, \"big\" shop", LocalDate.of(2026, 12, 8), 1),
            Entry("b", 1000, Kind.IN, "Bonus", "Grandma", LocalDate.of(2026, 12, 9), 2),
        )
        val r = rows(Codec.csv(es))
        assertEquals("Pocket Quest CSV", r.format)
        assertEquals(listOf(1247L, 1000L), r.rows.map { it.cents })
        assertEquals(listOf(Kind.OUT, Kind.IN), r.rows.map { it.kind })
        assertEquals("Rewe, \"big\" shop", r.rows[0].note)
        assertEquals("Groceries", r.rows[0].cat)
        assertTrue(r.rows.all { it.selected }) // own bonus entries are ticked
    }

    @Test fun plainListOfExpenses() {
        // all positive, no type column → everything is spending
        val r = rows("date,amount,note,category\n2026-12-08,4.50,Kebab,Freizeit\n2026-12-09,\"1,234.50\",Laptop,")
        assertTrue(r.rows.all { it.kind == Kind.OUT })
        assertEquals(listOf(450L, 123450L), r.rows.map { it.cents })
        assertEquals("Fun", r.rows[0].cat)
        assertEquals("CSV", r.format)
    }

    @Test fun amountsAndDates() {
        assertEquals(-1250L, Importer.parseAmount("-12,50"))
        assertEquals(123456L, Importer.parseAmount("1.234,56"))
        assertEquals(-123456L, Importer.parseAmount("-1,234.56"))
        assertEquals(1250L, Importer.parseAmount("12,50 €"))
        assertEquals(-300L, Importer.parseAmount("EUR -3,00"))
        assertEquals(-300L, Importer.parseAmount("3,00-"))
        assertNull(Importer.parseAmount("abc"))
        assertEquals(LocalDate.of(2026, 12, 14), Importer.parseDate("14.12.26"))
        assertEquals(LocalDate.of(2026, 12, 4), Importer.parseDate("4.12.2026"))
        assertEquals(LocalDate.of(2026, 12, 13), Importer.parseDate("2026-12-13T18:22"))
        assertNull(Importer.parseDate("gestern"))
    }

    @Test fun backupAndErrors() {
        val backup = Codec.encode(plan, listOf(Entry("x", 100, Kind.OUT, "Fuel", "", LocalDate.of(2026, 12, 8), 0)))
        val b = Importer.parse(backup, emptyList(), plan) as ImportResult.Backup
        assertEquals(1, b.entries.size)
        assertTrue(Importer.parse("", emptyList(), plan) is ImportResult.Error)
        assertTrue(Importer.parse("{\"foo\":1}", emptyList(), plan) is ImportResult.Error)
        assertTrue(Importer.parse("Name;Ort\nA;B", emptyList(), plan) is ImportResult.Error)
    }

    @Test fun unloggedDaysAndDefaultDate() {
        val today = LocalDate.of(2026, 12, 10) // Thu
        val es = listOf(Entry("a", 100, Kind.OUT, "Fuel", "", LocalDate.of(2026, 12, 8), 0))
        val s = plan.copy(zeroDays = setOf(LocalDate.of(2026, 12, 7)))
        // window: 30 Nov … 9 Dec, minus Mon 7 (confirmed) and Tue 8 (entry)
        val days = Budget.unloggedDays(s, es, today)
        assertEquals(LocalDate.of(2026, 11, 30), days.first())
        assertFalse(LocalDate.of(2026, 12, 7) in days); assertFalse(LocalDate.of(2026, 12, 8) in days)
        assertTrue(LocalDate.of(2026, 12, 9) in days); assertFalse(today in days)
        // open weeks (no amount yet) are not nagged about
        val open = Settings(listOf(Change(LocalDate.of(2026, 12, 7), UNSET)))
        assertTrue(Budget.unloggedDays(open, emptyList(), today).isEmpty())

        assertEquals(today, defaultEntryDate(LocalDate.of(2026, 12, 7), today))
        assertEquals(LocalDate.of(2026, 12, 6), defaultEntryDate(LocalDate.of(2026, 11, 30), today)) // past week → its Sunday
        assertEquals(LocalDate.of(2026, 12, 14), defaultEntryDate(LocalDate.of(2026, 12, 14), today))
    }
}
