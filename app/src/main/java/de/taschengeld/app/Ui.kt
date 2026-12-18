@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package de.taschengeld.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private enum class Tab(val label: String, val glyph: String) { WEEK("Quest", "⚔"), MONTH("Treasury", "◆"), FIND("Find", "⌕"), HERO("Hero", "★") }

@Composable
fun App(vm: AppViewModel, share: (String, String) -> Unit, pickFile: () -> Unit = {}, pickFolder: () -> Unit = {}) {
    if (vm.needsSetup) {
        Onboarding({ cents, start, accounts -> vm.finishSetup(cents, start, accounts) }, notice = vm.brokenNotice != null)
        // a backup opened with the app on a fresh install can be restored right away; other imports wait for the plan
        (vm.pendingImport as? ImportResult.Backup)?.let { b -> ImportDialog(vm, b) { } }
        return
    }
    val pal = LocalPal.current
    var tab by rememberSaveable { mutableStateOf(Tab.WEEK) }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val today = LocalDate.now()
    val missing = remember(vm.settings, vm.entries) { Budget.unloggedDays(vm.settings, vm.entries, today) }
    var dayDialog by remember { mutableStateOf<LocalDate?>(null) }
    LaunchedEffect(vm.quickAdd) {
        if (vm.quickAdd > 0) {
            tab = Tab.WEEK
            val target = mondayOf(vm.formDate ?: LocalDate.now())
            vm.viewMonday = target
            // hero strip, week nav, quest card, (catch-up card), → entry form
            list.animateScrollToItem(if (target == mondayOf(LocalDate.now()) && missing.isNotEmpty()) 4 else 3)
        }
    }
    val hero = remember(vm.settings, vm.entries) { Game.hero(vm.settings, vm.entries, today) }

    val vault = remember(vm.settings, vm.entries) { Budget.vault(vm.settings, vm.entries, today) }
    LaunchedEffect(vm.deleteTick) {
        val gone = vm.deleted
        if (vm.deleteTick == 0 || gone.isEmpty()) return@LaunchedEffect
        snack.currentSnackbarData?.dismiss()
        val text = if (gone.size == 1) "${gone[0].note.ifBlank { gone[0].cat }} deleted" else "${gone.size} entries deleted"
        val r = snack.showSnackbar(text, "Undo", duration = if (gone.size > 1) SnackbarDuration.Long else SnackbarDuration.Short)
        if (r == SnackbarResult.ActionPerformed) vm.undoDelete()
    }
    Scaffold(
        containerColor = pal.bg,
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            NavigationBar(containerColor = pal.panel, tonalElevation = 0.dp) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Text(t.glyph, fontSize = 20.sp) },
                        label = { Text(t.label, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 14.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = pal.edge, indicatorColor = pal.gold, selectedTextColor = pal.gold,
                            unselectedIconColor = pal.mute, unselectedTextColor = pal.mute,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        val onDelete: (Entry) -> Unit = { e -> vm.delete(e) }
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(pal.bgTop, pal.bg, pal.bg))).padding(pad),
            contentPadding = PaddingValues(14.dp, 12.dp, 14.dp, 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (tab != Tab.HERO) item { HeroStrip(hero, vault) { tab = Tab.HERO } }
            when (tab) {
                Tab.WEEK -> questScreen(vm, onDelete, missing) { dayDialog = it }
                Tab.MONTH -> treasuryScreen(vm, vault)
                Tab.FIND -> findScreen(vm, onDelete)
                Tab.HERO -> item { HeroScreen(vm, hero, share, pickFile, pickFolder) }
            }
        }
    }
    dayDialog?.let { d -> DayDialog(vm, d) { dayDialog = null } }
    vm.pendingImport?.let { r ->
        ImportDialog(vm, r) { added ->
            if (added > 0) scope.launch {
                snack.currentSnackbarData?.dismiss()
                val res = snack.showSnackbar("$added ${if (added == 1) "entry" else "entries"} imported", "Undo", duration = SnackbarDuration.Long)
                if (res == SnackbarResult.ActionPerformed) vm.undoImport()
            }
        }
    }
}

/* ---------------- Building blocks ---------------- */

fun px(text: String): AnnotatedString = AnnotatedString(text)

/** A game card: rounded panel with a dark "3D" edge underneath. */
@Composable
fun Panel(glow: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val pal = LocalPal.current
    val shape = CardShape
    Box(Modifier.fillMaxWidth()) {
        // soft glow behind glowing cards, hard black drop below every card
        if (glow != null) Box(Modifier.matchParentSize().padding(horizontal = 2.dp).offset(y = 2.dp).clip(shape).background(glow.copy(alpha = .18f)))
        Box(Modifier.matchParentSize().offset(y = 5.dp).clip(shape).background(pal.edge))
        Column(
            Modifier.fillMaxWidth().clip(shape)
                .background(Brush.verticalGradient(listOf(pal.raised, pal.panel)))
                .border(2.dp, glow ?: pal.line, shape).padding(18.dp),
            content = content,
        )
    }
}

@Composable fun Label(t: String, color: Color = LocalPal.current.mute) = Text(t, fontSize = 13.sp, color = color)

@Composable
fun Heading(t: String) = Text(t, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = LocalPal.current.ink, modifier = Modifier.padding(bottom = 8.dp))

@Composable
fun Big(cents: Long, size: Int = 56) = Text(
    px(euro(cents)), maxLines = 1,
    style = TextStyle(fontFamily = Mono, fontSize = size.sp, fontWeight = FontWeight.Bold, lineHeight = (size + 4).sp),
    color = if (cents < 0) LocalPal.current.hp else LocalPal.current.ink,
)

/** Segmented game bar (HP / XP style). */
@Composable
fun GameBar(fraction: Float, color: Color, height: Dp = 16.dp) {
    val pal = LocalPal.current
    val f by animateFloatAsState(fraction.coerceIn(0f, 1f), label = "bar")
    Box(Modifier.fillMaxWidth().height(height).background(pal.edge).border(1.dp, pal.line).padding(3.dp)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(Brush.verticalGradient(listOf(color, color.copy(alpha = .7f)))))
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly) {
            repeat(9) { Box(Modifier.fillMaxHeight().width(2.dp).background(pal.edge.copy(alpha = 0.55f))) }
        }
    }
}

@Composable
fun Tag(text: String, bg: Color, fg: Color) =
    Text(px(text), Modifier.clip(ChipShape).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
        color = fg, fontSize = 13.sp, fontFamily = Mono, fontWeight = FontWeight.Bold, maxLines = 1)

@Composable
fun Medal(level: Int, size: Dp) {
    val pal = LocalPal.current
    Box(Modifier.size(size).clip(CircleShape).background(pal.gold).border(3.dp, pal.edge.copy(alpha = .35f), CircleShape),
        contentAlignment = Alignment.Center) {
        Text("$level", color = pal.edge, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.46f).sp)
    }
}

@Composable
fun NavRow(title: String, sub: String, prev: () -> Unit, next: () -> Unit) {
    val pal = LocalPal.current
    @Composable fun Btn(t: String, desc: String, f: () -> Unit) = FilledTonalButton(
        onClick = f, modifier = Modifier.size(48.dp), contentPadding = PaddingValues(0.dp), shape = ChipShape,
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = pal.raised, contentColor = pal.ink),
    ) { Text(t, fontSize = 22.sp) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Btn("‹", "Previous", prev)
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Label(sub)
        }
        Btn("›", "Next", next)
    }
}

@Composable
fun BarRow(label: String, fraction: Float, color: Color, value: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(92.dp), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.weight(1f)) { GameBar(fraction, color, 12.dp) }
        Box(Modifier.padding(start = 10.dp)) { value() }
    }
}

@Composable
fun goldButtonColors() = ButtonDefaults.buttonColors(containerColor = LocalPal.current.gold, contentColor = LocalPal.current.edge)

fun hpColor(p: Pal, f: Float) = when { f > .5f -> p.good; f > .2f -> p.gold; else -> p.hp }

/* ---------------- Hero strip (top of Quest + Treasury) ---------------- */

@Composable
fun HeroStrip(h: Hero, vault: Long, open: () -> Unit) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().clip(CardShape).clickable(onClick = open).background(pal.panel).border(2.dp, pal.line, CardShape).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Medal(h.level, 46.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text("Lv ${h.level} · ${h.title}", fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(5.dp))
            GameBar(h.levelProgress, pal.gold, 12.dp)
            Spacer(Modifier.height(3.dp))
            Label("${h.xp - h.levelStartXp} / ${h.nextLevelXp - h.levelStartXp} XP to level ${h.level + 1}")
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("★ ${h.streak}", color = if (h.streak > 0) pal.gold else pal.mute, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(px("◆ ${euro(vault)}"), color = pal.gold, fontFamily = Mono, fontSize = 14.sp, maxLines = 1)
        }
    }
}

/* ---------------- Quest (week) ---------------- */

private fun LazyListScope.questScreen(vm: AppViewModel, onDelete: (Entry) -> Unit, missing: List<LocalDate>, onDay: (LocalDate) -> Unit) {
    val mon = vm.viewMonday
    val w = Budget.week(vm.settings, vm.entries, mon)
    item {
        NavRow("Week ${isoWeek(mon)}", "${shortDate(mon)} – ${shortDate(mon.plusDays(6))} ${mon.year}",
            { vm.formDate = null; vm.viewMonday = mon.minusWeeks(1) }, { vm.formDate = null; vm.viewMonday = mon.plusWeeks(1) })
    }
    item { QuestCard(w, vm.settings.zeroDays, vm.entries.any { it.date == LocalDate.now() }, vm::toggleZero, onDay) }
    if (mon == mondayOf(LocalDate.now()) && missing.isNotEmpty()) item { CatchUpCard(missing, onDay) }
    item { EntryForm(vm, onDelete) }
    item {
        val pal = LocalPal.current
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Heading("Battle log") }
                if (w.entries.isNotEmpty()) TextButton(onClick = { if (vm.selecting) vm.stopSelecting() else vm.selecting = true }) {
                    Text(if (vm.selecting) "Done" else "Select", color = pal.gold, fontFamily = Mono, fontWeight = FontWeight.Bold)
                }
            }
            if (w.entries.isEmpty()) Label("No entries yet. Log your first spending above.")
            else if (!vm.selecting) Label("Tap an entry to change it, × to delete it.")
            w.entries.forEachIndexed { i, e ->
                if (i > 0) HorizontalDivider(color = pal.line)
                if (vm.selecting) SelectRow(e, e.id in vm.selected) { vm.toggleSelected(e.id) }
                else EntryRow(e, onEdit = { vm.editing = e }, onDelete = { onDelete(e) })
            }
            if (vm.selecting) {
                val ids = w.entries.map { it.id }
                val n = vm.selected.count { it in ids }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { vm.selected = if (n == ids.size) emptySet() else ids.toSet() }, Modifier.weight(1f).height(50.dp), shape = ChipShape) {
                        Text(if (n == ids.size) "None" else "All", color = pal.ink, fontFamily = Mono)
                    }
                    Button(onClick = { vm.deleteMany(vm.selected.filter { it in ids }) }, Modifier.weight(2f).height(50.dp), enabled = n > 0, shape = ChipShape,
                        colors = ButtonDefaults.buttonColors(containerColor = pal.hp, contentColor = Color.White)) {
                        Text("Delete $n", fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun QuestCard(w: WeekStats, zeroDays: Set<LocalDate>, loggedToday: Boolean, toggleZero: (LocalDate) -> Unit, onDay: (LocalDate) -> Unit) {
    val pal = LocalPal.current
    val today = LocalDate.now()
    val nowMon = mondayOf(today)
    val current = w.monday == nowMon
    val hpFrac = if (w.available > 0) w.left.toFloat() / w.available else 0f
    Panel(glow = if (w.left < 0) pal.hp else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label(when { current -> "Gold left this week"; w.monday > nowMon -> "Upcoming quest"; else -> "Gold left over" }, Modifier.weight(1f))
            when {
                w.unset -> Tag("AMOUNT OPEN", pal.gold, pal.edge)
                w.base + w.extra == 0L && w.spent == 0L -> {}
                current -> Tag("IN PROGRESS", pal.raised, pal.ink)
                w.monday > nowMon -> Tag("UPCOMING", pal.raised, pal.mute)
                w.left >= 0 -> Tag("VICTORY +${Game.xpFor(w.left)} XP", pal.good, pal.edge)
                else -> Tag("DEFEAT", pal.hp, pal.edge)
            }
        }
        Big(w.left)
        val sub = when {
            w.unset -> "The allowance for this week isn't set yet. Set it in the Hero tab once you know it."
            w.monday < LocalDate.now().let { mondayOf(it) } && w.base + w.extra == 0L && w.spent == 0L -> "This week is before your budget start."
            current && w.left >= 0 -> {
                val rest = 7 - (today.dayOfWeek.value - 1)
                "≈ ${euro(w.left / rest)} per day for ${if (rest == 1) "today" else "the next $rest days"}"
            }
            current -> "You're ${euro(-w.left)} over. It will be taken from next week, and this week gives no XP."
            w.monday > nowMon -> "Planned allowance: ${euro(w.base)}" + if (w.carry < 0) ", minus ${euro(-w.carry)} carried over." else ""
            w.left >= 0 -> "${euro(w.left)} went into your vault."
            else -> "Overspent by ${euro(-w.left)}, taken from the next week."
        }
        Text(sub, color = pal.mute, fontSize = 15.sp)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("HP", fontWeight = FontWeight.Black, color = pal.hp, fontSize = 14.sp, modifier = Modifier.width(30.dp))
            Box(Modifier.weight(1f)) { GameBar(hpFrac, hpColor(pal, hpFrac), 18.dp) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Label("${euro(w.spent)} spent")
            Label("of ${euro(w.available)}" + if (w.extra > 0) " (incl. ${euro(w.extra)} bonus)" else "")
        }
        if (w.carry < 0) {
            Spacer(Modifier.height(8.dp))
            Text("${euro(w.base)} allowance − ${euro(-w.carry)} overspent last week", color = pal.hp, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        if (current && w.left >= 0) {
            Spacer(Modifier.height(10.dp))
            Text("Finish at €0 or more → +${Game.xpFor(w.left)} XP, and what's left goes to your vault.", color = pal.gold, fontWeight = FontWeight.Bold, fontSize = 14.sp)
        }
        Spacer(Modifier.height(18.dp))
        Label("Spending per day  ·  ★ no-spend day confirmed  ·  tap a day to log it or confirm it")
        val daily = w.available / 7f
        val max = maxOf(daily, w.perDay.maxOrNull()?.toFloat() ?: 0f).coerceAtLeast(1f)
        Row(Modifier.fillMaxWidth().height(124.dp).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
            w.perDay.forEachIndexed { i, v ->
                val d = w.monday.plusDays(i.toLong())
                val isToday = d == today
                val open = v == 0L && !d.isAfter(today) && d >= w.monday && (w.base > 0 || w.extra > 0)
                val star = open && d in zeroDays
                Column(Modifier.weight(1f).fillMaxHeight().clickable(enabled = !d.isAfter(today)) { onDay(d) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                    Text(when { star -> "★"; open -> "?"; v > 0 -> "${(v + 50) / 100}"; else -> "" },
                        fontSize = if (open) 16.sp else 11.sp, fontFamily = Mono, fontWeight = FontWeight.Bold,
                        color = if (star) pal.gold else pal.mute, maxLines = 1)
                    Box(Modifier.padding(vertical = 4.dp).widthIn(max = 28.dp).fillMaxWidth()
                        .fillMaxHeight((v / max * 0.7f).coerceAtLeast(0.03f))
                        .background(if (daily > 0 && v > daily) pal.hp else pal.accent))
                    Text(WEEKDAYS[i].take(2), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (isToday) pal.gold else pal.ink)
                }
            }
        }
        if (current && !loggedToday && !w.unset && today !in zeroDays) {
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { toggleZero(today) }, Modifier.fillMaxWidth().height(48.dp), shape = ChipShape) {
                Text("Nothing spent today ★", fontFamily = Mono, fontWeight = FontWeight.Bold, color = pal.gold)
            }
        }
    }
}

@Composable
private fun Label(t: String, modifier: Modifier) = Text(t, modifier, fontSize = 13.sp, color = LocalPal.current.mute)

@Composable
fun EntryRow(e: Entry, onEdit: () -> Unit, onDelete: () -> Unit, info: String = entryInfo(e)) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(onClick = onEdit).padding(vertical = 4.dp)) {
            Text(e.note.ifBlank { e.cat }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Label(info)
        }
        Text(px((if (e.kind == Kind.IN) "+" else "−") + euro(e.cents)), fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 17.sp,
            color = if (e.kind == Kind.IN) pal.good else pal.hp, modifier = Modifier.padding(horizontal = 10.dp))
        FilledTonalButton(onClick = onDelete, Modifier.size(44.dp), contentPadding = PaddingValues(0.dp), shape = ChipShape,
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = pal.raised, contentColor = pal.hp)) { Text("×", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
fun SelectRow(e: Entry, checked: Boolean, onToggle: () -> Unit) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, { onToggle() }, colors = CheckboxDefaults.colors(checkedColor = pal.hp, uncheckedColor = pal.mute, checkmarkColor = Color.White))
        Column(Modifier.weight(1f)) {
            Text(e.note.ifBlank { e.cat }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Label(entryInfo(e))
        }
        Text((if (e.kind == Kind.IN) "+" else "−") + euro(e.cents), fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 17.sp,
            color = if (e.kind == Kind.IN) pal.good else pal.hp, modifier = Modifier.padding(start = 10.dp))
    }
}

@Composable
fun EntryForm(vm: AppViewModel, onDelete: (Entry) -> Unit = {}) {
    val pal = LocalPal.current
    val editing = vm.editing
    var kind by remember(editing) { mutableStateOf(editing?.kind ?: Kind.OUT) }
    var amount by remember(editing) { mutableStateOf(editing?.let { "%.2f".format(java.util.Locale.UK, it.cents / 100.0) } ?: "") }
    var cat by remember(editing) { mutableStateOf(editing?.cat?.takeIf { it in CATEGORIES } ?: CATEGORIES.first()) }
    var note by remember(editing) { mutableStateOf(editing?.note ?: "") }
    val defaultDate = vm.formDate ?: defaultEntryDate(vm.viewMonday)
    var date by remember(editing, defaultDate) { mutableStateOf(editing?.date ?: defaultDate) }
    var error by remember(editing) { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var acct by remember(editing) { mutableStateOf(editing?.acct?.takeIf { it.isNotEmpty() } ?: vm.settings.defaultAcct) }
    var split by remember(editing) { mutableStateOf(false) }
    var parts by remember(editing) { mutableStateOf(listOf(PartDraft())) }
    val splitting = split && editing == null && kind == Kind.OUT
    val total = parseCents(amount) ?: 0L
    val partCents = parts.sumOf { parseCents(it.amount) ?: 0L }
    val rest = total - partCents
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(vm.quickAdd) {
        if (vm.quickAdd > 0) {
            kotlinx.coroutines.delay(350)
            runCatching { focus.requestFocus(); keyboard?.show() }
        }
    }

    Panel(glow = if (editing != null) pal.gold else null) {
        val backfill = editing == null && date < LocalDate.now()
        Heading(when { editing != null -> "Edit entry"; backfill -> "Catch up: ${WEEKDAYS[date.dayOfWeek.value - 1]}, ${shortDate(date)}"; else -> "New entry" })
        if (backfill) {
            Text("Backdated entry: counts for week ${isoWeek(date)}. Carry-over, XP and the vault are recalculated.",
                color = pal.gold, fontSize = 13.sp, modifier = Modifier.padding(bottom = 10.dp))
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(Kind.OUT to "Spending", Kind.IN to "Bonus gold").forEachIndexed { i, (k, l) ->
                SegmentedButton(selected = kind == k, onClick = { kind = k }, shape = SegmentedButtonDefaults.itemShape(i, 2),
                    colors = SegmentedButtonDefaults.colors(activeContainerColor = pal.gold, activeContentColor = pal.edge,
                        inactiveContainerColor = pal.raised, inactiveContentColor = pal.ink, activeBorderColor = pal.gold, inactiveBorderColor = pal.line)) {
                    Text(l, fontWeight = FontWeight.Bold)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        if (splitting) Label("Receipt total")
        OutlinedTextField(
            value = amount, onValueChange = { amount = it; error = false },
            modifier = Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, isError = error,
            prefix = { Text("€ ", fontSize = 28.sp, fontWeight = FontWeight.Black, color = pal.gold) },
            placeholder = { Text("0.00", fontSize = 28.sp, fontWeight = FontWeight.Black) },
            textStyle = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Black, color = pal.ink),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            supportingText = if (error) {{ Text(if (splitting && rest < 0) "The parts are more than the total." else "Enter an amount above 0.") }} else null,
            shape = ChipShape,
        )
        if (kind == Kind.OUT && editing == null) {
            TextButton(onClick = { split = !split; error = false }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text(if (split) "▾ Split receipt: on" else "▸ Split receipt (several categories)", color = pal.gold, fontFamily = Mono, fontSize = 14.sp)
            }
        }
        if (splitting) {
            Label("Parts. Whatever is left goes to the category below.")
            parts.forEachIndexed { i, p ->
                PartEditor(p, onChange = { np -> parts = parts.toMutableList().also { it[i] = np }; error = false },
                    onRemove = if (parts.size > 1) ({ parts = parts.filterIndexed { j, _ -> j != i } }) else null)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { parts = parts + PartDraft() }) { Text("+ Add part", color = pal.gold, fontFamily = Mono) }
                Spacer(Modifier.weight(1f))
                Text(if (rest >= 0) "Rest ${euro(rest)} → $cat" else "${euro(-rest)} too much",
                    color = if (rest >= 0) pal.mute else pal.hp, fontFamily = Mono, fontSize = 13.sp)
            }
        }
        if (kind == Kind.OUT) {
            if (splitting) Label("Rest goes to")
            FlowRow(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CATEGORIES.forEach { c ->
                    FilterChip(selected = cat == c, onClick = { cat = c }, label = { Text(c) },
                        colors = FilterChipDefaults.filterChipColors(containerColor = pal.raised, labelColor = pal.ink,
                            selectedContainerColor = pal.accent, selectedLabelColor = Color.White))
                }
            }
        } else {
            Label("Bonus gold (gifts, extra cash) is added to this week's budget.")
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(note, { note = it.take(60) }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text(if (splitting) "Shop, e.g. Lidl" else "Note (optional)") }, shape = ChipShape)
            OutlinedButton(onClick = { pickDate = true }, Modifier.height(56.dp), shape = ChipShape) {
                Text(if (date == LocalDate.now()) "Today" else "${WEEKDAYS[date.dayOfWeek.value - 1]}, ${shortDate(date)}", color = pal.ink)
            }
        }
        Spacer(Modifier.height(8.dp))
        Label("Paid with")
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            vm.settings.accounts.forEach { a ->
                FilterChip(selected = acct == a, onClick = { acct = a }, label = { Text(acctLabel(a), fontFamily = Mono) }, shape = ChipShape,
                    colors = FilterChipDefaults.filterChipColors(containerColor = pal.raised, labelColor = pal.ink,
                        selectedContainerColor = pal.gold, selectedLabelColor = pal.edge))
            }
            if (acct.isNotEmpty() && acct !in vm.settings.accounts) FilterChip(selected = true, onClick = {}, label = { Text(acct, fontFamily = Mono) }, shape = ChipShape)
        }
        Spacer(Modifier.height(12.dp))
        val usedParts = parts.mapNotNull { d -> parseCents(d.amount)?.takeIf { it > 0 }?.let { Part(it, d.cat, d.item) } }
        val saveParts = if (rest > 0) usedParts + Part(rest, cat) else usedParts
        Button(
            onClick = {
                val c = parseCents(amount)
                if (c == null || c <= 0) { error = true; return@Button }
                if (splitting) {
                    if (rest < 0) { error = true; return@Button }
                    vm.saveReceipt(note, saveParts, date, acct)
                    parts = listOf(PartDraft()); split = false
                } else vm.save(editing?.id, c, kind, cat, note, date, acct)
                vm.editing = null
                vm.formDate = null
                amount = ""; note = ""; date = defaultEntryDate(vm.viewMonday)
            },
            modifier = Modifier.fillMaxWidth().height(54.dp), shape = ChipShape, colors = goldButtonColors(),
        ) {
            Text(when {
                editing != null -> "Save changes"
                kind == Kind.IN -> "Add bonus gold"
                splitting -> "Save receipt · ${saveParts.size} ${if (saveParts.size == 1) "part" else "parts"}"
                else -> "Log spending"
            }, fontSize = 18.sp, fontFamily = Mono, fontWeight = FontWeight.Bold)
        }
        if (editing != null) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { onDelete(editing) }, Modifier.weight(1f), shape = ChipShape,
                    border = androidx.compose.foundation.BorderStroke(1.dp, pal.hp)) { Text("Delete entry", color = pal.hp, fontFamily = Mono) }
                TextButton(onClick = { vm.editing = null; vm.formDate = null }, Modifier.weight(1f)) { Text("Cancel", color = pal.mute, fontFamily = Mono) }
            }
        }
    }
    if (pickDate) DateDialog(date, { date = it; pickDate = false }, { pickDate = false })
}

@Composable
fun DateDialog(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val state = rememberDatePickerState(initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = {
            state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) } ?: onDismiss()
        }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state) }
}

/* ---------------- Treasury (month) ---------------- */

private fun LazyListScope.treasuryScreen(vm: AppViewModel, vault: Long) {
    val m = vm.viewMonth
    val ms = Budget.month(vm.settings, vm.entries, m)
    val nowMon = mondayOf(LocalDate.now())
    item { NavRow("${MONTHS[m.monthValue - 1]} ${m.year}", "Sum of your weekly allowances", { vm.viewMonth = m.minusMonths(1) }, { vm.viewMonth = m.plusMonths(1) }) }
    item {
        val pal = LocalPal.current
        Panel(glow = if (ms.left < 0) pal.hp else null) {
            Label("Monthly treasury left")
            Big(ms.left)
            Text(when {
                ms.paidWeeks > 0 -> "${ms.paidWeeks} ${if (ms.paidWeeks == 1) "week" else "weeks"} of allowance = ${euro(ms.budget)}"
                ms.unsetWeeks > 0 -> "Allowance for this month isn't set yet."
                else -> "No budget this month."
            }, color = pal.mute, fontSize = 15.sp)
            if (ms.carryIn < 0) Text("− ${euro(-ms.carryIn)} overspent at the end of last month", color = pal.hp, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            if (ms.paidWeeks > 0 && ms.unsetWeeks > 0) Text("${ms.unsetWeeks} more ${if (ms.unsetWeeks == 1) "week" else "weeks"} still open", color = pal.gold, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(14.dp))
            val total = ms.budget + ms.extra
            val f = if (total > 0) ms.left.toFloat() / total else 0f
            GameBar(f, hpColor(pal, f), 18.dp)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Allowance" to ms.budget, "Spent" to ms.spent, "Bonus" to ms.extra).forEach { (l, v) ->
                    Column(Modifier.weight(1f).clip(ChipShape).background(pal.raised).padding(10.dp)) {
                        val t = euro(v)
                        // three tiles side by side: smaller digits for longer amounts so they fit narrow phones
                        Text(px(t), fontFamily = Mono, fontWeight = FontWeight.Bold, maxLines = 1,
                            fontSize = when { t.length >= 9 -> 12.sp; t.length >= 7 -> 14.sp; else -> 17.sp })
                        Label(l)
                    }
                }
            }
        }
    }
    item {
        val pal = LocalPal.current
        Panel {
            Heading("Weekly quests")
            ms.weeks.forEach { w ->
                val f = if (w.available > 0) w.left.toFloat() / w.available else 0f
                BarRow("Week ${isoWeek(w.monday)}", f.coerceAtLeast(0f), hpColor(pal, f)) {
                    when {
                        w.unset -> Tag("OPEN", pal.gold, pal.edge)
                        w.base + w.extra == 0L && w.spent == 0L -> Label("–")
                        w.monday == nowMon -> Tag(euro(w.left), pal.raised, if (w.left < 0) pal.hp else pal.ink)
                        w.monday > nowMon -> Tag("SOON", pal.raised, pal.mute)
                        w.left >= 0 -> Tag("+${Game.xpFor(w.left)} XP", pal.good, pal.edge)
                        else -> Tag("LOST", pal.hp, pal.edge)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Label("A week counts for the month its Monday falls in, so every week is counted exactly once.")
        }
    }
    item {
        val pal = LocalPal.current
        Panel {
            Heading("Where the gold went")
            val cats = ms.byCategory
            if (cats.isEmpty()) Label("No spending this month.")
            val top = cats.firstOrNull()?.second?.toFloat() ?: 1f
            cats.forEach { (c, v) -> BarRow(c, v / top, pal.accent) { Text(euro(v), fontWeight = FontWeight.Bold, fontSize = 14.sp) } }
            val accts = Insights.byAccount(vm.entries, m)
            if (accts.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Label("Paid with: " + accts.joinToString(" · ") { (a, v) -> "${if (a.isEmpty()) "not set" else acctLabel(a)} ${euro(v)}" })
            }
        }
    }
    item { TrendCard(Insights.trend(vm.entries, m)) }
    item { VaultCard(vm, vault) }
}

@Composable
fun VaultCard(vm: AppViewModel, vault: Long) {
    val pal = LocalPal.current
    var amount by remember { mutableStateOf("") }
    var goalName by remember(vm.settings.goalName) { mutableStateOf(vm.settings.goalName) }
    var goalAmt by remember(vm.settings.goalCents) { mutableStateOf(if (vm.settings.goalCents > 0) "%.2f".format(java.util.Locale.UK, vm.settings.goalCents / 100.0) else "") }
    var msg by remember { mutableStateOf("") }
    var editGoal by remember { mutableStateOf(false) }
    Panel(glow = pal.gold) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("◆", color = pal.gold, fontSize = 30.sp, fontFamily = Mono, modifier = Modifier.padding(end = 10.dp))
            Column {
                Heading("The Vault")
                Label("Whatever is left at the end of a week lands here.")
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(px(euro(vault)), fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 46.sp, color = if (vault < 0) pal.hp else pal.gold)
        val g = vm.settings
        if (g.goalCents > 0) {
            Spacer(Modifier.height(8.dp))
            Row { Label("Goal: ${g.goalName.ifBlank { "Savings goal" }}", Modifier.weight(1f)); Label("${euro(vault.coerceAtLeast(0))} / ${euro(g.goalCents)}") }
            Spacer(Modifier.height(4.dp))
            GameBar(vault.toFloat() / g.goalCents, pal.gold, 16.dp)
            if (vault >= g.goalCents) Text("Goal reached! Loot unlocked.", color = pal.good, fontFamily = Mono, fontSize = 16.sp, modifier = Modifier.padding(top = 6.dp))
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(amount, { amount = it; msg = "" }, Modifier.weight(1f), singleLine = true, shape = ChipShape,
                label = { Text("Take out") }, prefix = { Text("€ ") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Button(onClick = {
                val c = parseCents(amount)
                msg = when {
                    c == null || c <= 0 -> "Enter an amount."
                    c > vault -> "Only ${euro(vault)} in the vault."
                    else -> { vm.withdraw(c); amount = ""; "${euro(c)} added to this week." }
                }
            }, Modifier.height(56.dp), shape = ChipShape, colors = goldButtonColors()) { Text("Use", fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 18.sp) }
        }
        if (msg.isNotEmpty()) Text(msg, Modifier.padding(top = 6.dp), fontSize = 14.sp, color = pal.mute)
        Spacer(Modifier.height(6.dp))
        Label("Taking gold out adds it to this week's budget. Overspending is still taken from next week, not from the vault.")
        TextButton(onClick = { editGoal = !editGoal }) { Text(if (g.goalCents > 0) "Change goal" else "Set a savings goal", color = pal.gold) }
        if (editGoal) {
            OutlinedTextField(goalName, { goalName = it }, Modifier.fillMaxWidth(), singleLine = true, shape = ChipShape, label = { Text("What are you saving for?") })
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(goalAmt, { goalAmt = it }, Modifier.weight(1f), singleLine = true, shape = ChipShape, label = { Text("Goal") },
                    prefix = { Text("€ ") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Button(onClick = { vm.setGoal(goalName, parseCents(goalAmt) ?: 0); editGoal = false }, Modifier.height(56.dp), shape = ChipShape,
                    colors = goldButtonColors()) { Text("Save", fontFamily = Mono, fontWeight = FontWeight.Bold) }
            }
        }
    }
}

/* ---------------- Hero (profile + settings) ---------------- */

@Composable
fun HeroScreen(vm: AppViewModel, h: Hero, share: (String, String) -> Unit, pickFile: () -> Unit, pickFolder: () -> Unit = {}) {
    val pal = LocalPal.current
    val firstOpen = vm.settings.sorted.firstOrNull { it.weeklyCents == UNSET }?.from
    var weekly by remember(vm.settings) { mutableStateOf("") }
    var start by remember(vm.settings) { mutableStateOf(firstOpen ?: mondayOf(LocalDate.now())) }
    var pick by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var backup by remember { mutableStateOf("") }
    var wipe by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Panel(glow = pal.gold) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Medal(h.level, 72.dp)
                Column(Modifier.padding(start = 16.dp)) {
                    Label("Level ${h.level}")
                    Text(h.title, fontSize = 32.sp, fontFamily = Mono, fontWeight = FontWeight.Bold, lineHeight = 34.sp)
                }
            }
            Spacer(Modifier.height(14.dp))
            GameBar(h.levelProgress, pal.gold, 18.dp)
            Spacer(Modifier.height(4.dp))
            Label("${h.nextLevelXp - h.xp} XP to level ${h.level + 1} (${Game.title(h.level + 1)})")
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Total XP" to "${h.xp}", "Streak" to "★ ${h.streak}", "Best" to "★ ${h.bestStreak}", "Won/Lost" to "${h.won}/${h.lost}").forEach { (l, v) ->
                    Column(Modifier.weight(1f).clip(ChipShape).background(pal.raised).padding(8.dp)) {
                        Text(v, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1)
                        Label(l)
                    }
                }
            }
        }
        Panel {
            Heading("Badges · ${h.badges.count { it.unlocked }}/${h.badges.size}")
            h.badges.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { b ->
                        Row(Modifier.weight(1f).clip(ChipShape).background(pal.raised)
                            .border(2.dp, if (b.unlocked) pal.gold else pal.raised, ChipShape)
                            .padding(10.dp).alpha(if (b.unlocked) 1f else .45f), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (b.unlocked) "★" else "☆", color = pal.gold, fontSize = 22.sp, modifier = Modifier.padding(end = 8.dp))
                            Column {
                                Text(b.name, fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(b.desc, fontSize = 12.sp, color = pal.mute, maxLines = 2)
                            }
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            Label("How XP works: finish a week at €0 or more → +50 XP, plus 10 XP for every euro left. Overspend → 0 XP, your streak resets and the gap is taken from next week.")
        }
        Panel(glow = if (firstOpen != null && firstOpen <= mondayOf(LocalDate.now()).plusWeeks(1)) pal.gold else null) {
            Heading("Allowance plan")
            val plan = vm.settings.sorted
            plan.forEachIndexed { i, c ->
                val until = plan.getOrNull(i + 1)?.from?.minusDays(1)
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(if (until != null) "${shortDate(c.from)} – ${shortDate(until)} ${until.year}" else "From ${shortDate(c.from)} ${c.from.year}",
                            fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Label(if (c.weeklyCents == UNSET) "Amount still open" else "${euro(c.weeklyCents)} per week")
                    }
                    if (c.weeklyCents == UNSET) Tag("OPEN", pal.gold, pal.edge)
                    if (i > 0) TextButton(onClick = { vm.removeChange(c.from) }) { Text("Remove", color = pal.mute) }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = pal.line)
            Label("Set an amount from a week on (e.g. a raise from next month on):")
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(weekly, { weekly = it; msg = "" }, Modifier.weight(1f), singleLine = true,
                    label = { Text("Per week") }, prefix = { Text("€ ") }, shape = ChipShape,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedButton(onClick = { pick = true }, Modifier.height(56.dp), shape = ChipShape) {
                    Text("from ${shortDate(mondayOf(start))}", color = pal.ink)
                }
            }
            Spacer(Modifier.height(12.dp))
            Button(onClick = {
                val c = parseCents(weekly)
                if (c == null) { msg = "Please enter a valid amount."; return@Button }
                vm.setAllowance(c, start); msg = "Saved: ${euro(c)} per week from ${shortDate(mondayOf(start))}."
            }, Modifier.fillMaxWidth().height(52.dp), shape = ChipShape, colors = goldButtonColors()) {
                Text("Save amount", fontSize = 18.sp, fontFamily = Mono, fontWeight = FontWeight.Bold)
            }
            if (msg.isNotEmpty()) Text(msg, Modifier.padding(top = 8.dp), fontSize = 14.sp, color = pal.good)
            Spacer(Modifier.height(8.dp))
            Label("Need more in one week? Just spend it: whatever you overspend is taken from the next week automatically.")
        }
        Panel {
            Heading("Evening check")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Daily reminder", fontWeight = FontWeight.SemiBold)
                    Label("Only on days without an entry. Also warns you when HP gets low.")
                }
                Switch(checked = vm.settings.reminderOn, onCheckedChange = { vm.setReminder(it, vm.settings.reminderHour) },
                    colors = SwitchDefaults.colors(checkedThumbColor = pal.edge, checkedTrackColor = pal.gold))
            }
            if (vm.settings.reminderOn) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(19, 20, 21, 22).forEach { h ->
                        FilterChip(selected = vm.settings.reminderHour == h, onClick = { vm.setReminder(true, h) },
                            label = { Text("$h:00", fontFamily = Mono) }, shape = ChipShape,
                            colors = FilterChipDefaults.filterChipColors(containerColor = pal.raised, labelColor = pal.ink,
                                selectedContainerColor = pal.accent, selectedLabelColor = Color.White))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Label("Tip: add the Pocket Quest widget to your home screen (long-press the home screen → Widgets) for one-tap logging.")
        }
        AccountsPanel(vm)
        SheetPanel(vm, share)
        Panel {
            Heading("Import")
            Label("Bring in bookings you didn't log: rows copied from your spreadsheet, a Sparkasse CSV export of your pocket-money account, a Pocket Quest CSV or backup, or any CSV with a date and an amount column. You review every line before anything is saved.")
            Spacer(Modifier.height(10.dp))
            Button(onClick = pickFile, Modifier.fillMaxWidth().height(52.dp), shape = ChipShape, colors = goldButtonColors()) {
                Text("Import file", fontSize = 18.sp, fontFamily = Mono, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(4.dp))
            Label("Tip: in your banking app or Files, share the CSV to Pocket Quest. It opens right here.")
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(backup, { backup = it }, Modifier.fillMaxWidth(), maxLines = 4, shape = ChipShape,
                label = { Text("…or paste spreadsheet rows, CSV or backup") })
            OutlinedButton(onClick = { vm.startImport(backup); backup = "" }, Modifier.fillMaxWidth(), enabled = backup.isNotBlank(), shape = ChipShape) {
                Text("Review pasted text", color = pal.ink)
            }
            if (vm.lastImport.isNotEmpty()) {
                TextButton(onClick = { vm.undoImport() }, Modifier.fillMaxWidth()) {
                    Text("Undo last import (${vm.lastImport.size} ${if (vm.lastImport.size == 1) "entry" else "entries"})", color = pal.hp)
                }
            }
        }
        Panel {
            Heading("Backup")
            val bi = vm.backupInfo
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Auto backup", fontWeight = FontWeight.SemiBold)
                    if (bi.folder == null) Label("Once a day into a folder you choose, e.g. Documents or a folder your cloud app syncs. Keeps the last ${AutoBackup.KEEP} weeks.")
                    else Label("Folder: ${bi.folder} · ${AutoBackup.lastText(bi)}")
                }
                Switch(checked = bi.folder != null, onCheckedChange = { on -> if (on) pickFolder() else vm.disableBackup() },
                    colors = SwitchDefaults.colors(checkedThumbColor = pal.edge, checkedTrackColor = pal.gold))
            }
            if (bi.error.isNotEmpty()) Text(bi.error, color = pal.hp, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            if (bi.folder != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = { vm.backupNow() }, Modifier.weight(1f), shape = ChipShape) { Text("Back up now", color = pal.ink, fontFamily = Mono) }
                OutlinedButton(onClick = pickFolder, Modifier.weight(1f), shape = ChipShape) { Text("Change folder", color = pal.ink, fontFamily = Mono) }
            }
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = pal.line)
            Label("${vm.entries.size} ${if (vm.entries.size == 1) "entry" else "entries"}, stored on this phone. You can also share a backup by hand. To restore one, use Import → Import file.")
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = { share("Pocket Quest backup", vm.backup()) }, Modifier.fillMaxWidth(), shape = ChipShape) { Text("Share backup", color = pal.ink) }
            OutlinedButton(onClick = { share("Pocket Quest entries (CSV)", vm.csv()) }, Modifier.fillMaxWidth(), shape = ChipShape) { Text("Share entries as CSV", color = pal.ink) }
            if (vm.entries.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 10.dp), color = pal.line)
                TextButton(onClick = { wipe = true }, Modifier.fillMaxWidth()) { Text("Delete all entries…", color = pal.hp, fontFamily = Mono) }
            }
        }
    }
    if (pick) DateDialog(start, { start = it; pick = false }, { pick = false })
    if (wipe) AlertDialog(
        onDismissRequest = { wipe = false },
        containerColor = pal.panel,
        title = { Text("Delete all ${vm.entries.size} entries?", fontFamily = Mono) },
        text = { Text("Your allowance plan, goal and reminder stay. XP, streak and vault are recalculated from what's left. You can undo right afterwards.") },
        confirmButton = { TextButton(onClick = { wipe = false; vm.deleteAllEntries() }) { Text("Delete all", color = pal.hp, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = { wipe = false }) { Text("Keep", color = pal.ink) } },
    )
}

/* ---------------- Spreadsheet exchange ---------------- */

@Composable
fun SheetPanel(vm: AppViewModel, share: (String, String) -> Unit) {
    val pal = LocalPal.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var scope by rememberSaveable { mutableStateOf(Sheet.Scope.NEW) }
    var msg by remember { mutableStateOf("") }
    var names by rememberSaveable { mutableStateOf(false) }
    val rows = vm.sheetRows(scope)

    Panel {
        Heading("Spreadsheet")
        Label("Keep your own budget spreadsheet? Copy your entries as tab-separated rows, one per entry, 11 columns: A Date · B Description · C Category · D Amount · E–H empty · I Account (from \"Paid with\", see Accounts) · J Note (split receipts: \"Beleg … aufgeteilt\") · K empty.")
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Sheet.Scope.entries.forEach { sc ->
                FilterChip(selected = scope == sc, onClick = { scope = sc; msg = "" },
                    label = { Text("${sc.label} ${vm.sheetRows(sc).size}", fontFamily = Mono, maxLines = 1) }, shape = ChipShape,
                    colors = FilterChipDefaults.filterChipColors(containerColor = pal.raised, labelColor = pal.ink,
                        selectedContainerColor = pal.accent, selectedLabelColor = Color.White))
            }
        }
        if (scope == Sheet.Scope.NEW) Label(if (vm.settings.exportedTs == 0L) "Nothing exported yet: \"New\" is everything." else "Logged since your last export.")
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                clipboard.setText(AnnotatedString(vm.sheetText(scope)))
                msg = "Copied ${rows.size} ${if (rows.size == 1) "row" else "rows"}."
                vm.markExported()
            }, Modifier.weight(1f).height(52.dp), enabled = rows.isNotEmpty(), shape = ChipShape, colors = goldButtonColors()) {
                Text("Copy rows", fontSize = 17.sp, fontFamily = Mono, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(onClick = {
                share("Pocket Quest → spreadsheet", vm.sheetText(scope))
                msg = "Shared ${rows.size} ${if (rows.size == 1) "row" else "rows"}."
                vm.markExported()
            }, Modifier.weight(1f).height(52.dp), enabled = rows.isNotEmpty(), shape = ChipShape) {
                Text("Share", color = pal.ink, fontFamily = Mono)
            }
        }
        if (msg.isNotEmpty()) Text(msg, Modifier.padding(top = 8.dp), fontSize = 14.sp, color = pal.good)
        Spacer(Modifier.height(8.dp))
        Label("Paste: click column A of the first empty row of your sheet and paste as unformatted text (LibreOffice: Ctrl+Shift+V → Unformatted text → tick \"Skip empty cells\", so formulas in E–H stay). Then sort by column A.")
        Spacer(Modifier.height(6.dp))
        val pocketRows = if (vm.settings.sheetAccount.isBlank()) "" else ", plus all rows with account \"${vm.settings.sheetAccount}\" (your pocket-money account, see Accounts)"
        Label("Back into the app: select rows in the same layout (a whole month is fine), copy, paste them under Import. Taken: everything since your plan start in your categories (${CATEGORIES.take(3).joinToString(", ") { Sheet.sheetCat(vm.settings, it) }}, …) from any account$pocketRows. Left out: refundable expenses (E = Ja), transfers, top-ups, rent and the like. What's already here is unticked.")
        TextButton(onClick = { names = !names }, contentPadding = PaddingValues(0.dp)) {
            Text(if (names) "▾ Names in your sheet" else "▸ Names in your sheet", color = pal.gold, fontFamily = Mono)
        }
        if (names) {
            Label("Only change what is called differently in your spreadsheet.")
            Spacer(Modifier.height(6.dp))
            Label("Account names are set per account under Accounts above.")
            Spacer(Modifier.height(6.dp))
            Sheet.MAPPABLE.forEach { c ->
                SheetName(if (c == "Bonus") "Bonus / money in" else c, Sheet.sheetCat(vm.settings, c), Sheet.defaultName(c)) { vm.setSheetCat(c, it) }
            }
        }
    }
}

@Composable
private fun SheetName(label: String, value: String, default: String, onDone: (String) -> Unit) {
    val pal = LocalPal.current
    var t by remember(value) { mutableStateOf(value) }
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(.9f), fontFamily = Mono, fontSize = 14.sp, color = pal.mute)
        OutlinedTextField(t, { t = it }, Modifier.weight(1.1f), singleLine = true, shape = ChipShape,
            placeholder = { Text(default) }, textStyle = TextStyle(fontFamily = Mono, fontSize = 14.sp, color = pal.ink),
            trailingIcon = if (t.trim() != value) ({ TextButton(onClick = { onDone(t) }) { Text("OK", color = pal.gold) } }) else null)
    }
}

/** "Tue, 15 Dec · Groceries · Cash · split" */
fun entryInfo(e: Entry, year: Boolean = false): String = buildString {
    append("${WEEKDAYS[e.date.dayOfWeek.value - 1]}, ${shortDate(e.date)}")
    if (year) append(" ${e.date.year}")
    append(" · ${e.cat}")
    if (e.acct.isNotEmpty()) append(" · ${acctLabel(e.acct)}")
    if (e.receipt.isNotEmpty()) append(" · split")
}

fun acctLabel(a: String) = a

/** Unsaved part of a split receipt. */
data class PartDraft(val amount: String = "", val cat: String = CATEGORIES.first(), val item: String = "")

@Composable
private fun PartEditor(p: PartDraft, onChange: (PartDraft) -> Unit, onRemove: (() -> Unit)?) {
    val pal = LocalPal.current
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(ChipShape).background(pal.raised).padding(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(p.amount, { onChange(p.copy(amount = it)) }, Modifier.weight(1f), singleLine = true,
                prefix = { Text("€ ") }, placeholder = { Text("0.00") }, shape = ChipShape,
                textStyle = TextStyle(fontFamily = Mono, fontSize = 16.sp, color = pal.ink),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            Box(Modifier.weight(1.1f)) {
                OutlinedButton(onClick = { menu = true }, Modifier.fillMaxWidth().height(56.dp), shape = ChipShape,
                    contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text(p.cat + " ▾", color = pal.accent, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    CATEGORIES.forEach { c -> DropdownMenuItem(text = { Text(c) }, onClick = { onChange(p.copy(cat = c)); menu = false }) }
                }
            }
            if (onRemove != null) TextButton(onClick = onRemove, Modifier.size(44.dp), contentPadding = PaddingValues(0.dp)) {
                Text("×", color = pal.hp, fontSize = 22.sp)
            }
        }
        OutlinedTextField(p.item, { onChange(p.copy(item = it.take(40))) }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true,
            placeholder = { Text("What, e.g. Socks (optional)") }, shape = ChipShape)
    }
}

/* ---------------- Trend ---------------- */

@Composable
fun TrendCard(t: Insights.Trend) {
    val pal = LocalPal.current
    Panel {
        Heading("Trend · ${MONTHS[t.months.first().monthValue - 1].take(3)}–${MONTHS[t.months.last().monthValue - 1].take(3)}")
        if (t.total.values.all { it == 0L }) { Label("No spending in these months yet."); return@Panel }
        Label(if (t.avgMonths > 0) "Ø = average of ${t.avgMonths} ${if (t.avgMonths == 1) "month" else "months"} with data${if (t.avgMonths == 1) " (so far)" else ""}. Per week = Ø × 12 ÷ 52."
            else "Not enough data for an average yet.")
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.width(96.dp))
            t.months.forEach { m -> Text(MONTHS[m.monthValue - 1].take(1), Modifier.weight(1f), color = pal.mute, fontSize = 11.sp, textAlign = TextAlign.Center) }
            Text("Ø month", Modifier.width(74.dp), color = pal.mute, fontSize = 11.sp, textAlign = TextAlign.End)
        }
        TrendRowView(t.total, t.total.values.max(), pal.gold, bold = true)
        HorizontalDivider(Modifier.padding(vertical = 4.dp), color = pal.line)
        val top = t.rows.maxOfOrNull { r -> r.values.max() } ?: 1L
        t.rows.forEach { TrendRowView(it, top, pal.accent) }
    }
}

@Composable
private fun TrendRowView(r: Insights.Row, top: Long, color: Color, bold: Boolean = false) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Bottom) {
        Text(r.name, Modifier.width(96.dp), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal)
        r.values.forEach { v ->
            Box(Modifier.weight(1f).height(26.dp).padding(horizontal = 2.dp), contentAlignment = Alignment.BottomCenter) {
                val f = if (top > 0) (v.toFloat() / top).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().fillMaxHeight(if (v > 0) f.coerceAtLeast(.06f) else .04f).clip(RoundedCornerShape(2.dp))
                    .background(if (v > 0) color else pal.line))
            }
        }
        Column(Modifier.width(74.dp), horizontalAlignment = Alignment.End) {
            Text(euro(r.avg), fontFamily = Mono, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text("${euro(r.perWeek)}/wk", fontSize = 10.sp, color = pal.mute, maxLines = 1)
        }
    }
}

/* ---------------- Find ---------------- */

private fun LazyListScope.findScreen(vm: AppViewModel, onDelete: (Entry) -> Unit) {
    val found = Insights.find(vm.entries, vm.findQuery, vm.findCat, vm.findAcct, vm.findPeriod)
    item {
        val pal = LocalPal.current
        Panel {
            Heading("Find entries")
            OutlinedTextField(vm.findQuery, { vm.findQuery = it }, Modifier.fillMaxWidth(), singleLine = true, shape = ChipShape,
                placeholder = { Text("Shop, note or amount, e.g. Lidl or 47,33") },
                trailingIcon = if (vm.findQuery.isNotEmpty()) ({ TextButton(onClick = { vm.findQuery = "" }) { Text("×", color = pal.mute, fontSize = 20.sp) } }) else null)
            Spacer(Modifier.height(8.dp))
            ChipLine(Insights.Period.entries.map { it.label }, vm.findPeriod.label) { l -> vm.findPeriod = Insights.Period.entries.first { it.label == l } }
            ChipLine(listOf("All categories") + CATEGORIES + "Bonus", vm.findCat ?: "All categories") { vm.findCat = it.takeIf { c -> c != "All categories" } }
            ChipLine(listOf("All accounts") + vm.settings.accounts, vm.findAcct ?: "All accounts") { vm.findAcct = it.takeIf { a -> a != "All accounts" } }
            Spacer(Modifier.height(6.dp))
            val out = found.filter { it.kind == Kind.OUT }.sumOf { it.cents }
            val inn = found.filter { it.kind == Kind.IN }.sumOf { it.cents }
            Text("${found.size} ${if (found.size == 1) "entry" else "entries"} · spent ${euro(out)}" + (if (inn > 0) " · in ${euro(inn)}" else ""),
                fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
    if (found.isNotEmpty()) item {
        val pal = LocalPal.current
        var confirm by remember { mutableStateOf(false) }
        Panel {
            found.take(300).forEachIndexed { i, e ->
                if (i > 0) HorizontalDivider(color = pal.line)
                EntryRow(e, onEdit = { vm.editEntry(e) }, onDelete = { onDelete(e) }, info = entryInfo(e, year = true))
            }
            if (found.size > 300) Label("Showing the newest 300. Narrow the search to see the rest.")
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { confirm = true }, Modifier.fillMaxWidth()) {
                Text("Delete these ${found.size}…", color = pal.hp, fontFamily = Mono)
            }
        }
        if (confirm) AlertDialog(
            onDismissRequest = { confirm = false }, containerColor = pal.panel,
            title = { Text("Delete ${found.size} entries?", fontFamily = Mono) },
            text = { Text("All entries of this search. You can undo right afterwards.") },
            confirmButton = { TextButton(onClick = { confirm = false; vm.deleteMany(found.map { it.id }) }) { Text("Delete", color = pal.hp, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep", color = pal.ink) } },
        )
    }
}

@Composable
private fun ChipLine(options: List<String>, selected: String, onPick: (String) -> Unit) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { o ->
            FilterChip(selected = o == selected, onClick = { onPick(o) }, label = { Text(o, fontFamily = Mono, maxLines = 1) }, shape = ChipShape,
                colors = FilterChipDefaults.filterChipColors(containerColor = pal.raised, labelColor = pal.ink,
                    selectedContainerColor = pal.accent, selectedLabelColor = Color.White))
        }
    }
}

/* ---------------- Accounts ---------------- */

@Composable
fun AccountsPanel(vm: AppViewModel) {
    val pal = LocalPal.current
    var edit by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf(false) }
    val pocket = Sheet.pocketAccount(vm.settings)
    Panel {
        Heading("Accounts")
        Label("Where you pay from: cash and your cards. You pick one for every entry. ★ = your pocket-money account, where your weekly allowance goes.")
        Spacer(Modifier.height(6.dp))
        val list = vm.settings.accounts
        list.forEachIndexed { i, a ->
            if (i > 0) HorizontalDivider(color = pal.line)
            Row(Modifier.fillMaxWidth().clickable { edit = a }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(a + if (a == pocket) "  ★" else "", fontFamily = Mono, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = if (a == pocket) pal.gold else pal.ink)
                    val inSheet = Sheet.accountName(vm.settings, a)
                    val info = listOfNotNull(if (inSheet != a) "In your spreadsheet: $inSheet" else null, if (a == pocket) "pocket-money account" else null)
                    if (info.isNotEmpty()) Label(info.joinToString(" · "))
                }
                if (i > 0) TextButton(onClick = { vm.moveAccount(a, up = true) }, Modifier.size(40.dp), contentPadding = PaddingValues(0.dp)) { Text("↑", color = pal.mute, fontSize = 18.sp) }
                TextButton(onClick = { edit = a }) { Text("Edit", color = pal.gold, fontFamily = Mono) }
            }
        }
        OutlinedButton(onClick = { adding = true }, Modifier.fillMaxWidth().padding(top = 6.dp), shape = ChipShape) { Text("+ Add account", color = pal.ink, fontFamily = Mono) }
    }
    if (adding) AccountDialog(vm, null) { adding = false }
    edit?.let { a -> AccountDialog(vm, a) { edit = null } }
}

@Composable
private fun AccountDialog(vm: AppViewModel, old: String?, onClose: () -> Unit) {
    val pal = LocalPal.current
    var name by remember { mutableStateOf(old ?: "") }
    var konto by remember { mutableStateOf(old?.let { Sheet.accountName(vm.settings, it) } ?: "") }
    var pocket by remember { mutableStateOf(old != null && Sheet.pocketAccount(vm.settings) == old) }
    var error by remember { mutableStateOf<String?>(null) }
    val used = old != null && vm.entries.any { it.acct == old }
    AlertDialog(
        onDismissRequest = onClose, containerColor = pal.panel, shape = CardShape,
        title = { Text(if (old == null) "New account" else "Edit account", fontFamily = Mono, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it; error = null }, Modifier.fillMaxWidth(), singleLine = true, shape = ChipShape,
                    label = { Text("Name in the app") }, placeholder = { Text("e.g. Cash, Visa") }, isError = error != null)
                OutlinedTextField(konto, { konto = it }, Modifier.fillMaxWidth(), singleLine = true, shape = ChipShape,
                    label = { Text("Name in your spreadsheet (optional)") }, placeholder = { Text(Sheet.defaultAccountName(name.trim()).ifBlank { "same as in the app" }) })
                Row(Modifier.fillMaxWidth().clickable { pocket = !pocket }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(pocket, { pocket = it },
                        colors = CheckboxDefaults.colors(checkedColor = pal.gold, checkmarkColor = pal.edge, uncheckedColor = pal.mute))
                    Text("Pocket-money account: your weekly top-up goes here", fontSize = 14.sp)
                }
                if (used) Label("Renaming moves its entries along.")
                error?.let { Text(it, color = pal.hp, fontSize = 13.sp) }
                if (old != null && vm.settings.accounts.size > 1) TextButton(onClick = { vm.removeAccount(old); onClose() }) {
                    Text("Remove account", color = pal.hp, fontFamily = Mono)
                }
                if (old != null && vm.settings.accounts.size > 1 && used) Label("Removing keeps its entries; they still show the old name.")
            }
        },
        confirmButton = {
            TextButton(onClick = { error = vm.saveAccount(old, name, konto, pocket); if (error == null) onClose() }) {
                Text("Save", color = pal.gold, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel", color = pal.mute) } },
    )
}
