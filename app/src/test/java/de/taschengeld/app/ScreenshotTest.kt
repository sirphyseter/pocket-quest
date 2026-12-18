package de.taschengeld.app

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollToNode
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** Renders the three screens with sample data. Run: ./gradlew testDebugUnitTest -Droborazzi.test.record=true */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h1600dp-xxhdpi")
class ScreenshotTest {
    @get:Rule val compose = createComposeRule()

    /** First run done two weeks ago (€35 a week, Cash and Card) with one sample entry today. */
    private fun sample(): AppViewModel {
        val vm = AppViewModel(ApplicationProvider.getApplicationContext<Application>())
        vm.finishSetup(3500, LocalDate.now().minusWeeks(2), listOf("Cash", "Card"))
        vm.save(null, 120, Kind.OUT, "Groceries", "Bread rolls", LocalDate.now())
        vm.setGoal("New sneakers", 8000)
        return vm
    }

    @Test fun screens() {
        val vm = sample()
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        compose.onRoot().captureRoboImage("build/shots/1-quest.png")
        compose.onNodeWithText("Treasury").performClick()
        compose.onRoot().captureRoboImage("build/shots/2-treasury.png")
        compose.onNodeWithText("Hero").performClick()
        compose.onRoot().captureRoboImage("build/shots/3-hero.png")
        compose.onNode(androidx.compose.ui.test.hasScrollToNodeAction())
            .performScrollToNode(androidx.compose.ui.test.hasText("▸ Names in your sheet"))
        compose.onNodeWithText("▸ Names in your sheet").performClick()
        compose.onNode(androidx.compose.ui.test.hasScrollToNodeAction())
            .performScrollToNode(androidx.compose.ui.test.hasText("Bonus / money in"))
        compose.onRoot().captureRoboImage("build/shots/5-planner.png")
    }

    /** Import preview from a Sparkasse export, then import, then undo. */
    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun importFlow() {
        val vm = sample()
        val before = vm.entries.size
        val t = LocalDate.now()
        fun d(n: Long) = t.minusDays(n).let { "%02d.%02d.%02d".format(it.dayOfMonth, it.monthValue, it.year % 100) }
        val csv = """
            "Auftragskonto";"Buchungstag";"Valutadatum";"Buchungstext";"Verwendungszweck";"Beguenstigter/Zahlungspflichtiger";"Betrag";"Waehrung";"Info"
            "DE1";"${d(1)}";"${d(1)}";"KARTENZAHLUNG";"";"ARAL Station Nord";"-40,00";"EUR";"Umsatz gebucht"
            "DE1";"${d(1)}";"${d(1)}";"GUTSCHR. UEBERW. DAUERAUFTR";"Taschengeld";"Max Mustermann";"35,00";"EUR";"Umsatz gebucht"
            "DE1";"${d(3)}";"${d(3)}";"KARTENZAHLUNG";"";"REWE Markt GmbH";"-12,47";"EUR";"Umsatz gebucht"
            "DE1";"${d(4)}";"${d(4)}";"KARTENZAHLUNG";"";"Tabak Börse Kiosk";"-8,20";"EUR";"Umsatz gebucht"
            "DE1";"${d(0)}";"${d(0)}";"KARTENZAHLUNG";"";"Bäckerei Müller";"-3,10";"EUR";"Umsatz vorgemerkt"
        """.trimIndent()
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        vm.startImport(csv.toByteArray(charset("windows-1252")))
        compose.waitForIdle()
        captureScreenRoboImage("build/shots/4-import.png")
        compose.onNodeWithText("Import 4", substring = true).performClick()
        compose.waitForIdle()
        assertEquals(before + 4, vm.entries.size)
        assertEquals(null, vm.pendingImport)
        vm.undoImport()
        assertEquals(before, vm.entries.size)
    }

    /** Delete in the edit form, several at once from the battle log, undo from the snackbar. */
    @Test fun deleteFlow() {
        val vm = sample()
        val t = LocalDate.now()
        vm.save(null, 4733, Kind.OUT, "Fuel", "Super E10", t)
        vm.save(null, 80, Kind.OUT, "Tobacco", "Lighter", t)
        vm.save(null, 299, Kind.OUT, "Groceries", "Pizza", t)
        assertEquals(4, vm.entries.size)
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        val list = compose.onNode(androidx.compose.ui.test.hasScrollToNodeAction())

        // edit an entry, delete it from the form, undo via snackbar
        vm.editing = vm.entries.first { it.note == "Pizza" }
        list.performScrollToNode(androidx.compose.ui.test.hasText("Delete entry"))
        compose.onNodeWithText("Delete entry").performClick()
        compose.waitForIdle()
        assertEquals(3, vm.entries.size); assertEquals(null, vm.editing)
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        assertEquals(4, vm.entries.size)

        // select mode: all, then delete
        list.performScrollToNode(androidx.compose.ui.test.hasText("Select"))
        compose.onNodeWithText("Select").performClick()
        for (n in listOf("Lighter", "Super E10")) {
            list.performScrollToNode(androidx.compose.ui.test.hasText(n))
            compose.onNodeWithText(n).performClick()
        }
        compose.waitForIdle()
        assertEquals(2, vm.selected.size)
        list.performScrollToNode(androidx.compose.ui.test.hasText("Delete 2"))
        compose.onRoot().captureRoboImage("build/shots/6-delete.png")
        compose.onNodeWithText("Delete 2").performClick()
        compose.waitForIdle()
        assertEquals(listOf("Bread rolls", "Pizza"), vm.entries.map { it.note }.sorted())
        assertEquals(false, vm.selecting)
        vm.undoDelete()
        assertEquals(4, vm.entries.size)

        // delete all keeps the plan
        val plan = vm.settings.changes
        vm.deleteAllEntries()
        assertEquals(0, vm.entries.size); assertEquals(plan, vm.settings.changes)
        vm.undoDelete()
        assertEquals(4, vm.entries.size)
    }

    /** Split receipt, own accounts, search and trend through the real screens. */
    @Test fun receiptsAccountsFindTrend() {
        val vm = sample()
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        val list = compose.onNode(androidx.compose.ui.test.hasScrollToNodeAction())

        // receipt: total 36,45, two parts, rest to Groceries, paid cash
        list.performScrollToNode(androidx.compose.ui.test.hasText("▸ Split receipt (several categories)"))
        compose.onNodeWithText("▸ Split receipt (several categories)").performClick()
        compose.onAllNodes(androidx.compose.ui.test.hasText("0.00")).onFirst().performTextInput("36,45")
        compose.onAllNodes(androidx.compose.ui.test.hasText("0.00")).onFirst().performTextInput("15,28")
        compose.onNodeWithText("Groceries ▾").performClick()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Dog food")).onLast().performClick()
        compose.onNodeWithText("What, e.g. Socks (optional)").performTextInput("Hundefutter")
        compose.onNodeWithText("Shop, e.g. Lidl").performTextInput("Lidl")
        list.performScrollToNode(androidx.compose.ui.test.hasText("Cash"))
        compose.onNodeWithText("Cash").performClick()
        list.performScrollToNode(androidx.compose.ui.test.hasText("Rest", substring = true))
        compose.onRoot().captureRoboImage("build/shots/7-receipt.png")
        list.performScrollToNode(androidx.compose.ui.test.hasText("Save receipt · 2 parts"))
        compose.onNodeWithText("Save receipt · 2 parts").performClick()
        compose.waitForIdle()
        val parts = vm.entries.filter { it.receipt.isNotEmpty() }
        assertEquals(listOf("Lidl: Groceries" to 2117L, "Lidl: Hundefutter" to 1528L), parts.map { it.note to it.cents }.sortedBy { it.first })
        assertEquals(setOf("Cash"), parts.map { it.acct }.toSet())
        assertEquals("Cash", vm.settings.lastAcct)

        // own account: rename Card → Visa with another name in the spreadsheet, entries move along
        vm.save(null, 4733, Kind.OUT, "Fuel", "Super E10", LocalDate.now(), "Card")
        assertEquals(null, vm.saveAccount("Card", "Visa", "Giro", pocket = false))
        assertEquals("Visa", vm.entries.first { it.note == "Super E10" }.acct)
        assertEquals("Giro", Sheet.accountName(vm.settings, "Visa"))
        // pocket-money account: set, then unset again
        assertEquals(null, vm.saveAccount("Cash", "Cash", "", pocket = true))
        assertEquals("Cash", Sheet.pocketAccount(vm.settings)); assertEquals("Cash", vm.settings.sheetAccount)
        assertEquals(null, vm.saveAccount("Cash", "Cash", "", pocket = false))
        assertEquals(null, Sheet.pocketAccount(vm.settings)); assertEquals("", vm.settings.sheetAccount)
        assertEquals(null, vm.saveAccount("Cash", "Cash", "", pocket = true))
        assertEquals("You already have \"Cash\".", vm.saveAccount(null, "cash", "", pocket = false))
        assertEquals(null, vm.saveAccount(null, "Mastercard", "", pocket = false))
        assertEquals("Mastercard", vm.settings.accounts.last())
        compose.onNodeWithText("Hero").performClick()
        list.performScrollToNode(androidx.compose.ui.test.hasText("+ Add account"))
        compose.onRoot().captureRoboImage("build/shots/8-accounts.png")

        // find
        compose.onNodeWithText("Find").performClick()
        compose.onNodeWithText("Shop, note or amount, e.g. Lidl or 47,33").performTextInput("lidl")
        compose.waitForIdle()
        compose.onNodeWithText("2 entries", substring = true).assertExists()
        compose.onRoot().captureRoboImage("build/shots/9-find.png")

        // trend
        compose.onNodeWithText("Treasury").performClick()
        list.performScrollToNode(androidx.compose.ui.test.hasText("All spending"))
        compose.onRoot().captureRoboImage("build/shots/10-trend.png")
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onRoot() = onNode(androidx.compose.ui.test.isRoot())
