@file:OptIn(ExperimentalLayoutApi::class)

package de.taschengeld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

/**
 * First run: weekly allowance, start week and the accounts you pay with. Nothing else;
 * everything can be changed later under Hero.
 */
@Composable
fun Onboarding(
    onStart: (weeklyCents: Long, start: LocalDate, accounts: List<String>) -> Unit,
    notice: Boolean = false,
    today: LocalDate? = null,
) {
    val pal = LocalPal.current
    // saved across rotation; "this week" is fixed when the screen first opens, so the chips can't shift at midnight
    val thisMonday = rememberSaveable { mondayOf(today ?: LocalDate.now()) }
    var amount by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf(false) }
    var start by rememberSaveable { mutableStateOf(thisMonday) }
    var options by rememberSaveable { mutableStateOf(ArrayList(DEFAULT_ACCOUNTS)) }
    var chosen by rememberSaveable { mutableStateOf(ArrayList(DEFAULT_ACCOUNTS)) }
    var own by rememberSaveable { mutableStateOf("") }
    val cents = parseCents(amount)
    val ready = cents != null && cents > 0 && chosen.isNotEmpty()

    fun addOwn() {
        val n = own.replace(Regex("[\\t\\r\\n]"), " ").trim().take(30)
        if (n.isEmpty()) return
        val existing = options.firstOrNull { it.equals(n, ignoreCase = true) }
        if (existing == null) options = ArrayList(options + n)
        if ((existing ?: n) !in chosen) chosen = ArrayList(chosen + (existing ?: n))
        own = ""
    }

    val chipColors = FilterChipDefaults.filterChipColors(containerColor = pal.raised, labelColor = pal.ink,
        selectedContainerColor = pal.gold, selectedLabelColor = pal.edge)

    Column(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(pal.bgTop, pal.bg, pal.bg)))
            .systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.padding(top = 18.dp, bottom = 4.dp, start = 4.dp)) {
            Text("⚔ POCKET QUEST", fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = pal.gold)
            Spacer(Modifier.height(6.dp))
            Text("Your weekly allowance is the quest: stay in budget, earn XP, fill the vault.", color = pal.ink, fontSize = 16.sp)
            if (notice) Text("Your saved data couldn't be read. It was kept aside, not deleted. You can restore a backup after this step (Hero → Import).",
                color = pal.hp, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
        }
        Panel(glow = pal.gold) {
            Heading("Weekly allowance")
            Label("How much do you have to spend per week?")
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = amount, onValueChange = { amount = it; error = false },
                modifier = Modifier.fillMaxWidth(), singleLine = true, isError = error, shape = ChipShape,
                prefix = { Text("€ ", fontSize = 28.sp, fontWeight = FontWeight.Black, color = pal.gold) },
                placeholder = { Text("0.00", fontSize = 28.sp, fontWeight = FontWeight.Black) },
                textStyle = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Black, color = pal.ink),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                supportingText = if (error) {{ Text("Enter an amount above 0.") }} else null,
            )
        }
        Panel {
            Heading("First week")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(thisMonday to "This week", thisMonday.plusWeeks(1) to "Next week").forEach { (d, l) ->
                    FilterChip(selected = start == d, onClick = { start = d }, modifier = Modifier.weight(1f), shape = ChipShape, colors = chipColors,
                        label = {
                            Column(Modifier.padding(vertical = 6.dp)) {
                                Text(l, fontFamily = Mono, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text("from Mon ${shortDate(d)}", fontSize = 12.sp, maxLines = 1)
                            }
                        })
                }
            }
            Label("Weeks run Monday to Sunday.")
        }
        Panel {
            Heading("Paid with")
            Label("Where you pay from. You pick one for every entry.")
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEach { a ->
                    FilterChip(selected = a in chosen, onClick = { chosen = ArrayList(if (a in chosen) chosen - a else chosen + a) },
                        label = { Text(a, fontFamily = Mono) }, shape = ChipShape, colors = chipColors)
                }
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(own, { own = it }, Modifier.weight(1f), singleLine = true, shape = ChipShape,
                    placeholder = { Text("Add your own, e.g. Visa") })
                OutlinedButton(onClick = ::addOwn, Modifier.height(56.dp), enabled = own.isNotBlank(), shape = ChipShape) {
                    Text("Add", color = pal.ink, fontFamily = Mono)
                }
            }
            if (chosen.isEmpty()) Text("Pick at least one.", color = pal.hp, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        }
        Button(
            onClick = {
                if (cents == null || cents <= 0) { error = true; return@Button }
                if (chosen.isEmpty()) return@Button
                onStart(cents, start, options.filter { it in chosen })
            },
            Modifier.fillMaxWidth().height(58.dp), shape = ChipShape, colors = goldButtonColors(), enabled = chosen.isNotEmpty(),
        ) { Text("Start", fontSize = 20.sp, fontFamily = Mono, fontWeight = FontWeight.Bold) }
        Label(if (ready) "${euro(cents!!)} per week from ${WEEKDAYS[0]}, ${shortDate(start)} ${start.year}. Change it any time under Hero."
            else "Everything stays on this phone. You can change all of it later under Hero.")
    }
}
