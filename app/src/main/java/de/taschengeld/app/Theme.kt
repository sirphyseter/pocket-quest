package de.taschengeld.app

import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Dungeon palette: near-black stone, violet magic, gold for XP and the vault, blood red for HP damage. */
data class Pal(
    val bg: Color, val bgTop: Color, val panel: Color, val raised: Color, val edge: Color,
    val ink: Color, val mute: Color, val line: Color,
    val gold: Color, val hp: Color, val good: Color, val accent: Color,
)

val Dungeon = Pal(
    bg = Color(0xFF07060C), bgTop = Color(0xFF140C26), panel = Color(0xFF110E1B), raised = Color(0xFF1C1729), edge = Color(0xFF000000),
    ink = Color(0xFFEDE8FF), mute = Color(0xFF8C84A6), line = Color(0xFF2A2340),
    gold = Color(0xFFFFC23D), hp = Color(0xFFFF3B5C), good = Color(0xFF39E58C), accent = Color(0xFF9B5CFF),
)

/** Monospace (JetBrains Mono, SIL OFL 1.1) for titles, numbers and labels: game-terminal look, easy to read. */
val Mono = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

/** Chamfered RPG-style corners. */
val CardShape = CutCornerShape(10.dp)
val ChipShape = CutCornerShape(6.dp)

val LocalPal = staticCompositionLocalOf { Dungeon }

@Composable
fun TaschengeldTheme(content: @Composable () -> Unit) {
    val p = Dungeon
    val scheme = darkColorScheme(
        primary = p.gold, onPrimary = p.edge, background = p.bg, surface = p.panel,
        onBackground = p.ink, onSurface = p.ink, secondaryContainer = p.raised, onSecondaryContainer = p.ink,
        error = p.hp, surfaceContainer = p.panel, surfaceContainerHigh = p.raised, surfaceContainerHighest = p.raised,
        onSurfaceVariant = p.mute, outline = p.line, outlineVariant = p.line, inverseSurface = p.ink, inverseOnSurface = p.bg,
        surfaceContainerLow = p.panel, surfaceContainerLowest = p.bg,
    )
    val base = Typography()
    val type = base.copy(
        labelLarge = base.labelLarge.copy(fontFamily = Mono, fontWeight = FontWeight.Bold),
        labelMedium = base.labelMedium.copy(fontFamily = Mono, fontWeight = FontWeight.Bold),
        titleLarge = base.titleLarge.copy(fontFamily = Mono),
    )
    CompositionLocalProvider(LocalPal provides p) { MaterialTheme(colorScheme = scheme, typography = type, content = content) }
}
