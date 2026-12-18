package de.taschengeld.app

import android.app.Application
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Phone-sized (1080 × 2160 px) screenshots with made-up sample data for the store listing:
 * build/store/N-name.png → fastlane/metadata/android/en-US/images/phoneScreenshots/N.png
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xxhdpi")
class StoreScreenshotTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val today = LocalDate.now()

    /** Three finished weeks of €35 and a bit of this week. */
    private fun demo(): AppViewModel {
        val vm = AppViewModel(app)
        val m0 = mondayOf(today)
        vm.finishSetup(3500, m0.minusWeeks(3), listOf("Cash", "Card"))
        val weeks = listOf(
            listOf(Triple(1420L, "Groceries", "Lidl"), Triple(1000L, "Fuel", "Aral"), Triple(450L, "Fun", "Cinema")),
            listOf(Triple(1675L, "Groceries", "REWE"), Triple(890L, "Shopping", "Socks"), Triple(320L, "Fun", "Coffee")),
            listOf(Triple(1180L, "Groceries", "Lidl"), Triple(1200L, "Fuel", "Shell"), Triple(599L, "Gifts", "Card for Sam")),
        )
        weeks.forEachIndexed { i, list ->
            val mon = m0.minusWeeks(3L - i)
            list.forEachIndexed { j, (c, cat, note) ->
                vm.save(null, c, Kind.OUT, cat, note, mon.plusDays(1L + 2 * j), if (j == 1) "Card" else "Cash")
            }
        }
        vm.save(null, 500, Kind.IN, "Bonus", "Birthday money", m0.minusWeeks(2).plusDays(5), "Cash")
        vm.save(null, 985, Kind.OUT, "Groceries", "Lidl", m0, "Cash")
        vm.save(null, 120, Kind.OUT, "Groceries", "Bread rolls", today, "Cash")
        // the remaining past days were confirmed as "nothing spent"
        var d = m0.minusWeeks(3)
        while (d < today) { if (vm.entries.none { it.date == d }) vm.toggleZero(d); d = d.plusDays(1) }
        vm.setGoal("New sneakers", 8000)
        return vm
    }

    @Test fun onboarding() {
        val vm = AppViewModel(app)
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        compose.onAllNodes(hasText("0.00")).onFirst().performTextInput("35")
        compose.waitForIdle()
        compose.onNode(isRoot()).captureRoboImage("build/store/1-onboarding.png")
    }

    @Test fun screens() {
        val vm = demo()
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        compose.onNode(isRoot()).captureRoboImage("build/store/2-quest.png")
        compose.onNodeWithText("Treasury").performClick()
        compose.onNode(isRoot()).captureRoboImage("build/store/3-treasury.png")
        compose.onNodeWithText("Hero").performClick()
        compose.onNode(isRoot()).captureRoboImage("build/store/4-hero.png")
        compose.onNodeWithText("Find").performClick()
        compose.onNodeWithText("Shop, note or amount, e.g. Lidl or 47,33").performTextInput("lidl")
        compose.waitForIdle()
        compose.onNode(isRoot()).captureRoboImage("build/store/5-find.png")
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun importPreview() {
        val vm = demo()
        fun d(n: Long) = today.minusDays(n).let { "%02d.%02d.%02d".format(it.dayOfMonth, it.monthValue, it.year % 100) }
        val csv = """
            "Auftragskonto";"Buchungstag";"Valutadatum";"Buchungstext";"Verwendungszweck";"Beguenstigter/Zahlungspflichtiger";"Betrag";"Waehrung";"Info"
            "DE1";"${d(1)}";"${d(1)}";"KARTENZAHLUNG";"";"ARAL Station";"-40,00";"EUR";"Umsatz gebucht"
            "DE1";"${d(1)}";"${d(1)}";"GUTSCHR. UEBERW. DAUERAUFTR";"Pocket money";"Sam Sample";"35,00";"EUR";"Umsatz gebucht"
            "DE1";"${d(3)}";"${d(3)}";"KARTENZAHLUNG";"";"REWE Markt GmbH";"-12,47";"EUR";"Umsatz gebucht"
            "DE1";"${d(4)}";"${d(4)}";"KARTENZAHLUNG";"";"Kino Center";"-8,50";"EUR";"Umsatz gebucht"
            "DE1";"${d(0)}";"${d(0)}";"KARTENZAHLUNG";"";"Bäckerei";"-3,10";"EUR";"Umsatz vorgemerkt"
        """.trimIndent()
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        vm.startImport(csv.toByteArray(charset("windows-1252")))
        compose.waitForIdle()
        captureScreenRoboImage("build/store/6-import.png")
    }
}
