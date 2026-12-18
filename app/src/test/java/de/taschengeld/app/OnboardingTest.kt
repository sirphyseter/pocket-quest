package de.taschengeld.app

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/** First run on a fresh install. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w400dp-h1600dp-xxhdpi")
class OnboardingTest {
    @get:Rule val compose = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun freshInstallShowsOnboardingAndStartCreatesThePlan() {
        val vm = AppViewModel(app)
        assertTrue(vm.needsSetup)
        assertFalse(Store(app).hasData())
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        compose.onNodeWithText("Weekly allowance").assertIsDisplayed()
        compose.onNodeWithText("Quest").assertDoesNotExist()
        compose.onAllNodes(hasText("0.00")).onFirst().performTextInput("35")
        compose.waitForIdle()
        compose.onNode(isRoot()).captureRoboImage("build/shots/0-onboarding.png")
        compose.onNodeWithText("Start").performScrollTo().performClick()
        compose.waitForIdle()

        assertFalse(vm.needsSetup)
        assertEquals(listOf(Change(mondayOf(LocalDate.now()), 3500)), vm.settings.changes)
        assertEquals(listOf("Cash", "Card"), vm.settings.accounts)
        assertEquals("Cash", vm.settings.lastAcct)
        assertEquals("", vm.settings.sheetAccount)
        assertTrue(vm.settings.sheetCats.isEmpty() && vm.settings.sheetAccts.isEmpty())
        assertTrue(Store(app).hasData())
        compose.onNodeWithText("Quest").assertIsDisplayed()
        // a restart goes straight to the app
        assertFalse(AppViewModel(app).needsSetup)
    }

    @Test fun nextWeekAndOwnAccounts() {
        val vm = AppViewModel(app)
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        compose.onAllNodes(hasText("0.00")).onFirst().performTextInput("20,50")
        compose.onNodeWithText("Next week", substring = true).performClick()
        compose.onNodeWithText("Card").performClick() // unselect
        compose.onNodeWithText("Add your own, e.g. Visa").performTextInput("Visa")
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithText("Add your own, e.g. Visa").performTextInput("cash") // already there: just selected
        compose.onNodeWithText("Add").performClick()
        compose.onNodeWithText("Start").performScrollTo().performClick()
        compose.waitForIdle()

        assertFalse(vm.needsSetup)
        assertEquals(listOf(Change(mondayOf(LocalDate.now()).plusWeeks(1), 2050)), vm.settings.changes)
        assertEquals(listOf("Cash", "Visa"), vm.settings.accounts)
        assertEquals("Cash", vm.settings.defaultAcct)
    }

    @Test fun startNeedsAnAmount() {
        val vm = AppViewModel(app)
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        compose.onNodeWithText("Start").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(vm.needsSetup)
        compose.onNodeWithText("Enter an amount above 0.").assertExists()
        assertFalse(Store(app).hasData())
    }

    @Test fun storedDataSkipsOnboarding() {
        Store(app).save(Settings(listOf(Change(mondayOf(LocalDate.now()), 2500))), emptyList())
        val vm = AppViewModel(app)
        assertFalse(vm.needsSetup)
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        compose.onNodeWithText("Quest").assertIsDisplayed()
        compose.onNodeWithText("Weekly allowance").assertDoesNotExist()
    }

    @Test fun backupCanBeRestoredOnFirstRun() {
        val vm = AppViewModel(app)
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        vm.startImport(Codec.encode(BackupFormatTest.SAMPLE, BackupFormatTest.ENTRIES))
        compose.waitForIdle()
        // nothing to merge into yet: only "Replace everything"
        compose.onNodeWithText("Add the", substring = true).assertDoesNotExist()
        assertEquals(0, vm.mergeBackup(vm.pendingImport as ImportResult.Backup))
        assertTrue(vm.entries.isEmpty()); assertFalse(Store(app).hasData()); assertTrue(vm.needsSetup)
        compose.onNodeWithText("Replace everything").performClick()
        compose.waitForIdle()
        assertFalse(vm.needsSetup)
        assertEquals(BackupFormatTest.SAMPLE_ROWS, vm.sheetText(Sheet.Scope.ALL))
        compose.onNodeWithText("Quest").assertIsDisplayed()
    }

    /** A CSV shared during the first run is read only after the plan exists. */
    @Test fun importDuringSetupWaitsForThePlan() {
        val vm = AppViewModel(app)
        val day = LocalDate.now().minusDays(10)
        vm.startImport("Datum;Betrag;Beschreibung\n%02d.%02d.%d;-12,50;REWE".format(day.dayOfMonth, day.monthValue, day.year))
        assertEquals(null, vm.pendingImport)
        vm.finishSetup(3500, LocalDate.now().minusWeeks(3), listOf("Cash", "Card"))
        val row = (vm.pendingImport as ImportResult.Rows).rows.single()
        assertTrue(row.selected); assertEquals(null, row.flag)
    }

    @Test fun importErrorDuringSetupShowsAfterwards() {
        val vm = AppViewModel(app)
        vm.startImport("no bookings here")
        assertEquals(null, vm.pendingImport)
        vm.finishSetup(3500, LocalDate.now(), listOf("Cash"))
        assertTrue(vm.pendingImport is ImportResult.Error)
    }

    /** Unreadable stored data is kept aside, never overwritten, and the first-run screen says so. */
    @Test fun brokenDataIsKeptAside() {
        val prefs = app.getSharedPreferences("taschengeld", 0)
        prefs.edit().putString("data", "{\"S\": broken").commit()
        val vm = AppViewModel(app)
        assertTrue(vm.needsSetup)
        val kept = prefs.all.filterKeys { it.startsWith("data_broken_") }
        assertEquals(listOf("{\"S\": broken"), kept.values.toList())
        assertFalse(Store(app).hasData())
        compose.setContent { TaschengeldTheme { App(vm, { _, _ -> }) } }
        compose.onNodeWithText("couldn't be read", substring = true).assertExists()
        vm.finishSetup(2000, LocalDate.now(), listOf("Cash"))
        assertEquals(null, vm.brokenNotice)
        assertEquals(kept, app.getSharedPreferences("taschengeld", 0).all.filterKeys { it.startsWith("data_broken_") })
        assertFalse(AppViewModel(app).needsSetup)
    }
}
