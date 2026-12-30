package com.dk.enough

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

private val card = RoundedCornerShape(20.dp)

@Composable
fun Progress(s: State, onShare: () -> Unit) {
    val context = LocalContext.current
    val today = Store.today()
    val c = MaterialTheme.colorScheme
    val usage = rememberOnResume(Catalog::hasUsageAccess)
    val phone = rememberPhoneWeek(usage)
    val hours = limitedHours(s, phone, today)
    val name = { m: String -> phone?.labels?.get(m) ?: Catalog.label(context, m) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            val saved = s.groups.mapNotNull { savedMs(it, s, today) }
            Title("Last 7 days", if (saved.isEmpty()) "Finish one full day to see how it compares with before."
                else saved.sum().let { if (it > 0) "${minutes(it)} less than you used to spend." else "About the same as you used to spend, or more." })
        }
        item {
            val found = Insights.find(s, today, phone, hours, name)
            Panel("What stands out") {
                if (found.isEmpty()) Text("Nothing clear yet. This fills in after a few days of use.", color = c.onSurfaceVariant, fontSize = 15.sp)
                found.forEach {
                    Column {
                        Text(it.title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text(it.body, fontSize = 15.sp, lineHeight = 21.sp, color = c.onSurfaceVariant)
                    }
                }
            }
        }
        item {
            Panel("Ask an AI about it") {
                Text("Make a report for ChatGPT, Claude, Gemini or another assistant. You see everything in it before you share.",
                    color = c.onSurfaceVariant, fontSize = 15.sp, lineHeight = 21.sp)
                Button(onShare, Modifier.heightIn(min = 48.dp)) { Text("See the report") }
            }
        }
        if (hours.sum() >= MIN) item { Panel("Limited apps by time of day") { HourBars(hours) } }
        if (phone != null) item {
            Panel("Your whole phone") {
                Figure("Screen time a day", minutes(phone.totalPerDay))
                Figure("Unlocks a day", "${(phone.unlocks / phone.days).roundToInt()}")
                HorizontalDivider(color = c.outlineVariant)
                val top = phone.top.take(6)
                top.forEach { (p, ms) -> ShareBar(name(p), ms, top.first().second) }
            }
        } else if (!usage) item {
            Panel("Your whole phone") {
                Text("Allow usage access to see screen time, unlocks and your most used apps.", color = c.onSurfaceVariant, fontSize = 15.sp)
                OutlinedButton({ openUsageAccess(context) }, Modifier.heightIn(min = 48.dp)) { Text("Allow") }
            }
        }
        items(s.groups, key = { it.id }) { g ->
            val week = (today - 6..today).map { it to s.stat(g.id, it) }
            Panel(g.name) {
                WeekBars(week)
                val by = week.flatMap { it.second.by.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
                    .filterValues { it >= MIN }.toList().sortedByDescending { it.second }
                by.take(5).forEach { (m, ms) -> ShareBar(name(m), ms, by.first().second) }
                Figure("Opened", "${week.sumOf { it.second.opens }}")
                Figure("Chose \"not now\"", "${week.sumOf { it.second.walkedAway }}")
                Figure("Breaks taken", "${week.sumOf { it.second.breaks }}")
                Figure("Days the limit was reached", "${week.count { it.second.hitLimit }}")
                Figure("Extra time taken", "${week.sumOf { it.second.extensions }}")
            }
        }
    }
}

@Composable
fun rememberPhoneWeek(usage: Boolean): PhoneWeek? {
    val c = LocalContext.current
    return produceState<PhoneWeek?>(null, usage) { value = withContext(Dispatchers.IO) { Catalog.phoneWeek(c) } }.value
}

/** Android's log knows every limited app, even before Enough. Without access, Enough's own count is used. */
fun limitedHours(s: State, phone: PhoneWeek?, today: Long): LongArray {
    val apps = s.groups.flatMap { it.apps }.toSet()
    if (phone != null && phone.visits.any { it.pkg in apps })
        return Insights.byHour(phone.visits.filter { it.pkg in apps }, ZoneId.systemDefault())
    val h = LongArray(24)
    s.groups.forEach { g -> (today - 6..today).forEach { d -> s.stat(g.id, d).hours.forEach { (k, v) -> h[k] += v } } }
    return h
}

@Composable
private fun Panel(title: String, content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, card).padding(20.dp), Arrangement.spacedBy(12.dp)) {
        Text(title, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        content()
    }

@Composable
private fun Figure(label: String, value: String) = Row {
    Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
    Text(value, fontSize = 15.sp)
}

@Composable
private fun ShareBar(label: String, ms: Long, max: Long) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Figure(label, minutes(ms))
    Box(Modifier.fillMaxWidth((ms / max.toFloat()).coerceIn(0.01f, 1f)).height(6.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)))
}

@Composable
private fun HourBars(h: LongArray) {
    val c = MaterialTheme.colorScheme
    val top = h.max().coerceAtLeast(1)
    val at = h.indexOfFirst { it == h.max() }
    Column(Modifier.clearAndSetSemantics { contentDescription = "Busiest hour: ${clock(at * 60)}, ${minutes(h[at])} in the last 7 days" }) {
        Row(Modifier.fillMaxWidth().height(90.dp), Arrangement.spacedBy(2.dp), Alignment.Bottom) {
            h.forEach { Box(Modifier.weight(1f).height((88 * it / top).toInt().coerceAtLeast(2).dp).background(if (it >= MIN) c.primary else c.surfaceVariant, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            listOf(0, 6, 12, 18).forEach { Text(clock(it * 60), Modifier.weight(1f), fontSize = 12.sp, color = c.onSurfaceVariant) }
        }
    }
    Text("Total over 7 days. Busiest hour: ${clock(at * 60)}, ${minutes(h[at])}.", fontSize = 13.sp, color = c.onSurfaceVariant)
}

/** Shows the exact text before anything leaves the app. */
@Composable
fun ShareReport(s: State, onBack: () -> Unit) {
    val context = LocalContext.current
    val phone = rememberPhoneWeek(rememberOnResume(Catalog::hasUsageAccess))
    val today = Store.today()
    val text = remember(phone, today) {
        Report.text(Store.now, today, phone, limitedHours(s, phone, today)) { phone?.labels?.get(it) ?: Catalog.label(context, it) }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let {
            val ok = runCatching { context.contentResolver.openOutputStream(it)!!.use { o -> o.write(Report.csv(Store.now).toByteArray()) } }.isSuccess
            Toast.makeText(context, if (ok) "Saved" else "Could not save the file", Toast.LENGTH_SHORT).show()
        }
    }
    Column(Modifier.fillMaxSize()) {
        BackBar("Report for an AI", onBack)
        Text("This is everything that will be shared. The AI service you choose will see your app names and times.",
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp), fontSize = 15.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SelectionContainer(Modifier.weight(1f).padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(text, Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainer, card).verticalScroll(rememberScrollState()).padding(16.dp),
                fontSize = 13.sp, lineHeight = 19.sp)
        }
        Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Button({
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share with"))
            }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Share with an AI app", fontSize = 17.sp) }
            Row {
                TextButton({
                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Enough report", text))
                }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Copy text") }
                TextButton({ save.launch("enough-days.csv") }, Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Save as CSV") }
            }
        }
    }
}

/** Time saved on full days in the last week, or null when there is nothing to compare. */
private fun savedMs(g: Group, s: State, today: Long): Long? {
    val before = s.baseline[g.id] ?: return null
    val from = maxOf(today - 6, Engine.day(g.createdAt, ZoneId.systemDefault()) + 1)
    val days = (from until today).toList()
    return if (days.isEmpty()) null else days.sumOf { before - s.stat(g.id, it).usedMs }
}

/** Minutes per day. A bar turns amber when that day's limit was reached. */
@Composable
private fun WeekBars(week: List<Pair<Long, DayStat>>) {
    val c = MaterialTheme.colorScheme
    val top = week.maxOf { it.second.usedMs }.coerceAtLeast(10 * MIN)
    Row(Modifier.fillMaxWidth().height(150.dp), Arrangement.spacedBy(6.dp), Alignment.Bottom) {
        week.forEach { (day, st) ->
            val name = LocalDate.ofEpochDay(day).dayOfWeek
            val spoken = "${name.getDisplayName(TextStyle.FULL, Locale.getDefault())}: ${minutes(st.usedMs)}" + if (st.hitLimit) ", limit reached" else ""
            Column(Modifier.weight(1f).fillMaxHeight().clearAndSetSemantics { contentDescription = spoken },
                Arrangement.Bottom, Alignment.CenterHorizontally) {
                Text("${st.usedMs / MIN}", fontSize = 12.sp, color = c.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Box(Modifier.width(22.dp).height((84 * st.usedMs / top).toInt().coerceAtLeast(2).dp)
                    .background(if (st.hitLimit) c.tertiary else c.primary, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)))
                Spacer(Modifier.height(6.dp))
                Text(name.getDisplayName(TextStyle.SHORT, Locale.getDefault()), fontSize = 12.sp, color = c.onSurfaceVariant)
            }
        }
    }
    Text(if (week.any { it.second.hitLimit }) "Minutes per day. Orange means the limit was reached." else "Minutes per day",
        fontSize = 13.sp, color = c.onSurfaceVariant)
}
