@file:OptIn(ExperimentalLayoutApi::class)

package de.taschengeld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalDate

/* ---------------- Catch up: days you didn't log ---------------- */

@Composable
fun CatchUpCard(days: List<LocalDate>, onDay: (LocalDate) -> Unit) {
    val pal = LocalPal.current
    Panel(glow = pal.accent) {
        Heading("Catch up · ${days.size} ${if (days.size == 1) "day" else "days"} not logged")
        Label("Tap a day to add what you spent, or confirm you spent nothing.")
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            days.forEach { d ->
                Text("${WEEKDAYS[d.dayOfWeek.value - 1]} ${shortDate(d)}",
                    Modifier.clip(ChipShape).background(pal.raised).border(1.dp, pal.accent, ChipShape)
                        .clickable { onDay(d) }.padding(horizontal = 12.dp, vertical = 10.dp),
                    fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = pal.ink)
            }
        }
    }
}

/* ---------------- One day: log it or confirm it ---------------- */

@Composable
fun DayDialog(vm: AppViewModel, day: LocalDate, onDismiss: () -> Unit) {
    val pal = LocalPal.current
    val es = vm.entries.filter { it.date == day }
    val spent = es.filter { it.kind == Kind.OUT }.sumOf { it.cents }
    val confirmed = day in vm.settings.zeroDays
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = pal.panel,
        shape = CardShape,
        title = { Text("${WEEKDAYS[day.dayOfWeek.value - 1]}, ${shortDate(day)} ${day.year}", fontFamily = Mono, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when {
                    spent > 0 -> "${euro(spent)} spent in ${es.count { it.kind == Kind.OUT }} ${if (es.count { it.kind == Kind.OUT } == 1) "entry" else "entries"}."
                    confirmed -> "Confirmed: nothing spent ★"
                    es.isNotEmpty() -> "Only bonus gold logged."
                    else -> "Nothing logged for this day yet."
                }, color = pal.mute)
                Button(onClick = { onDismiss(); vm.openForm(day) }, Modifier.fillMaxWidth().height(48.dp), shape = ChipShape, colors = goldButtonColors()) {
                    Text("Add entry for this day", fontFamily = Mono, fontWeight = FontWeight.Bold)
                }
                if (spent == 0L) {
                    OutlinedButton(onClick = { vm.toggleZero(day); onDismiss() }, Modifier.fillMaxWidth().height(48.dp), shape = ChipShape) {
                        Text(if (confirmed) "Undo “nothing spent”" else "Nothing spent ★", fontFamily = Mono, fontWeight = FontWeight.Bold, color = pal.gold)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = pal.mute) } },
    )
}

/* ---------------- Import preview ---------------- */

@Composable
fun ImportDialog(vm: AppViewModel, result: ImportResult, onImported: (Int) -> Unit) {
    val pal = LocalPal.current
    val close = { vm.pendingImport = null }
    when (result) {
        is ImportResult.Error -> AlertDialog(
            onDismissRequest = close, containerColor = pal.panel, shape = CardShape,
            title = { Text("Can't import this", fontFamily = Mono, fontWeight = FontWeight.Bold) },
            text = { Text(result.message, color = pal.mute) },
            confirmButton = { TextButton(onClick = close) { Text("OK", color = pal.gold) } },
        )
        is ImportResult.Backup -> {
            val new = result.entries.count { e -> vm.entries.none { it.id == e.id } }
            AlertDialog(
                onDismissRequest = close, containerColor = pal.panel, shape = CardShape,
                title = { Text("Pocket Quest backup", fontFamily = Mono, fontWeight = FontWeight.Bold) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (result.old) Text("This backup is from a version before 1.5. Entries and your plan come back complete, but " +
                            "spreadsheet names, accounts' spreadsheet names and import words fall back to the defaults: check them under Hero afterwards. " +
                            "Better: open it in your old app updated to 1.5 and make a new backup there.",
                            color = pal.gold, fontSize = 13.sp, lineHeight = 17.sp)
                        if (vm.needsSetup) Text("${result.entries.size} entries in the backup. Restore it to continue where you left off.", color = pal.mute)
                        else {
                            Text("${result.entries.size} entries in the backup, $new of them not in the app yet.", color = pal.mute)
                            Button(onClick = { onImported(vm.mergeBackup(result)) }, Modifier.fillMaxWidth().height(48.dp), shape = ChipShape,
                                colors = goldButtonColors(), enabled = new > 0) {
                                Text("Add the $new missing", fontFamily = Mono, fontWeight = FontWeight.Bold)
                            }
                            Label("Keeps your plan, goal and settings.")
                        }
                        OutlinedButton(onClick = { vm.replaceWithBackup(result) }, Modifier.fillMaxWidth().height(48.dp), shape = ChipShape) {
                            Text("Replace everything", fontFamily = Mono, fontWeight = FontWeight.Bold, color = pal.hp)
                        }
                        Label("Restores the backup exactly, including its plan. Your current data is replaced.")
                    }
                },
                confirmButton = { TextButton(onClick = close) { Text("Cancel", color = pal.mute) } },
            )
        }
        is ImportResult.Rows -> RowsDialog(result, vm.settings.defaultAcct, vm.settings.accounts, close) { rows -> onImported(vm.importRows(rows)) }
    }
}

@Composable
private fun RowsDialog(result: ImportResult.Rows, defaultAcct: String, accounts: List<String>, onCancel: () -> Unit, onImport: (List<ImportRow>) -> Unit) {
    val pal = LocalPal.current
    var rows by remember(result) { mutableStateOf(result.rows) }
    // bank files don't say which card it was; spreadsheet rows bring their account
    val needsAcct = result.rows.any { it.acct.isEmpty() }
    var acct by remember(result) { mutableStateOf(defaultAcct) }
    val chosen = rows.filter { it.selected }
    val net = chosen.sumOf { if (it.kind == Kind.OUT) -it.cents else it.cents }
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(pal.bg).systemBarsPadding().padding(14.dp)) {
            Text("Review import", fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 22.sp, color = pal.ink)
            Label("${result.format} · ${rows.size} bookings" +
                (if (result.skipped > 0) " · ${result.skipped} unreadable lines skipped" else "") +
                (if (result.otherAccount > 0) " · ${result.otherAccount} rows of other accounts or top-ups left out" else ""))
            Spacer(Modifier.height(6.dp))
            Label("Ticked lines are imported. Incoming money and lines you already have start unticked. Tap a category to change it.")
            if (needsAcct) {
                Spacer(Modifier.height(6.dp))
                Label("Paid with (for lines without an account)")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    accounts.forEach { a ->
                        FilterChip(selected = acct == a, onClick = { acct = a }, label = { Text(a, fontFamily = Mono) }, shape = ChipShape,
                            colors = FilterChipDefaults.filterChipColors(containerColor = pal.raised, labelColor = pal.ink,
                                selectedContainerColor = pal.gold, selectedLabelColor = pal.edge))
                    }
                }
            }
            Row(Modifier.padding(top = 4.dp)) {
                TextButton(onClick = { rows = rows.map { it.copy(selected = true) } }) { Text("Tick all", color = pal.gold) }
                TextButton(onClick = { rows = rows.map { it.copy(selected = false) } }) { Text("Untick all", color = pal.mute) }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(rows, key = { _, r -> r.id }) { i, r ->
                    ImportRowView(r,
                        onToggle = { rows = rows.toMutableList().also { it[i] = r.copy(selected = !r.selected) } },
                        onCat = { c -> rows = rows.toMutableList().also { it[i] = r.copy(cat = c, selected = true) } })
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onCancel, Modifier.height(54.dp), shape = ChipShape, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Cancel", color = pal.ink) }
                Button(onClick = { onImport(rows.map { if (it.acct.isEmpty()) it.copy(acct = acct) else it }) }, Modifier.weight(1f).height(54.dp), shape = ChipShape, colors = goldButtonColors(),
                    enabled = chosen.isNotEmpty(), contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Text(px("Import ${chosen.size} · ${if (net > 0) "+" else ""}${euro(net)}"), fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ImportRowView(r: ImportRow, onToggle: () -> Unit, onCat: (String) -> Unit) {
    val pal = LocalPal.current
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(ChipShape).background(pal.panel)
            .border(1.dp, if (r.selected) pal.line else pal.panel, ChipShape)
            .clickable(onClick = onToggle).padding(start = 2.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = r.selected, onCheckedChange = { onToggle() },
            colors = CheckboxDefaults.colors(checkedColor = pal.gold, checkmarkColor = pal.edge, uncheckedColor = pal.mute))
        Column(Modifier.weight(1f).alpha(if (r.selected) 1f else .55f)) {
            Text(r.note.ifBlank { "(no description)" }, color = LocalPal.current.ink, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("${WEEKDAYS[r.date.dayOfWeek.value - 1]}, ${shortDate(r.date)} ${r.date.year}  ·  ")
                if (r.kind == Kind.OUT) {
                    Box {
                        Text(r.cat + " ▾", Modifier.clip(ChipShape).clickable { menu = true }.padding(horizontal = 4.dp, vertical = 2.dp),
                            color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            CATEGORIES.forEach { c -> DropdownMenuItem(text = { Text(c) }, onClick = { onCat(c); menu = false }) }
                        }
                    }
                } else Text("Bonus", color = pal.good, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            r.flag?.let { Text(it, color = pal.gold, fontSize = 12.sp, lineHeight = 15.sp) }
        }
        Text(px((if (r.kind == Kind.IN) "+" else "−") + euro(r.cents)), Modifier.padding(start = 8.dp).alpha(if (r.selected) 1f else .55f),
            fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (r.kind == Kind.IN) pal.good else pal.hp)
    }
}
