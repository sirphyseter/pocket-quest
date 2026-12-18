package de.taschengeld.app

import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Home-screen widget: gold left this week, HP bar, streak, vault and a "+" quick-add button. */
class PocketWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val today = LocalDate.now()
        val (s, e) = Store(context).load(today)
        val st = Budget.status(s, e, today)
        provideContent { WidgetContent(context, st) }
    }

}

@androidx.compose.runtime.Composable
fun WidgetContent(context: Context, st: Status) {
        val p = Dungeon
        fun c(col: Color) = ColorProvider(col)
        val mono = FontFamily.Monospace
        val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val add = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(Reminder.EXTRA_QUICK_ADD, true)
        val frac = if (st.available > 0) (st.left.toFloat() / st.available).coerceIn(0f, 1f) else 0f
        val hp = when { st.left < 0 || frac <= .2f -> p.hp; frac <= .5f -> p.gold; else -> p.good }

        Column(
            GlanceModifier.fillMaxSize().cornerRadius(18.dp).background(c(p.panel)).padding(14.dp)
                .clickable(actionStartActivity(open)),
        ) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    Text(if (st.unset) "Amount open" else "Gold left · ${st.daysLeft}d",
                        style = TextStyle(color = c(p.mute), fontSize = 12.sp))
                    Text(if (st.unset) "—" else euro(st.left),
                        style = TextStyle(color = c(if (st.left < 0) p.hp else p.ink), fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = mono),
                        maxLines = 1)
                }
                Box(
                    GlanceModifier.size(48.dp).cornerRadius(12.dp).background(c(p.gold)).clickable(actionStartActivity(add)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("+", style = TextStyle(color = c(p.edge), fontSize = 28.sp, fontWeight = FontWeight.Bold, fontFamily = mono))
                }
            }
            Spacer(GlanceModifier.height(8.dp))
            LinearProgressIndicator(progress = frac, modifier = GlanceModifier.fillMaxWidth().height(8.dp),
                color = c(hp), backgroundColor = c(p.edge))
            Spacer(GlanceModifier.height(8.dp))
            Row(GlanceModifier.fillMaxWidth()) {
                Text("★ ${st.streak}", style = TextStyle(color = c(if (st.streak > 0) p.gold else p.mute), fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = mono))
                Spacer(GlanceModifier.width(14.dp))
                Text("◆ ${euro(st.vault)}", style = TextStyle(color = c(p.gold), fontSize = 14.sp, fontFamily = mono))
                Spacer(GlanceModifier.defaultWeight())
                if (!st.loggedToday) Text("log today?", style = TextStyle(color = c(p.accent), fontSize = 12.sp, fontFamily = mono))
            }
        }
}

class PocketWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PocketWidget()
}

object Widget {
    /** Redraws all widgets in the background after data changed. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        CoroutineScope(Dispatchers.Default).launch { refreshNow(app) }
    }

    suspend fun refreshNow(context: Context) {
        runCatching { PocketWidget().updateAll(context) }
    }
}
