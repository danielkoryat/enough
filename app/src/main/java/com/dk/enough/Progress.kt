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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val card = RoundedCornerShape(20.dp)

@Composable
fun Progress(s: State, onLink: () -> Unit, onShare: () -> Unit) {
    val context = LocalContext.current
    val today = Store.today()
    val week = today - 6..today
    val c = MaterialTheme.colorScheme
    val usage = rememberOnResume(Catalog::hasUsageAccess)
    val phone = rememberPhoneWeek(usage)
    val hours = limitedHours(s, phone, today)
    val name = { m: String -> phone?.labels?.get(m) ?: Catalog.label(context, m) }
    val mine = remember(s.days, today) { Link.mine(context, s) }
    val pc = s.other
    val services = Devices.services(mine, pc, week)
    val pcHours = LongArray(24).also { h -> week.forEach { d -> pc?.day(d)?.hours?.forEach { (k, v) -> h[k] += v } } }
    val allHours = LongArray(24) { hours[it] + pcHours[it] }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            val total = week.sumOf { mine.day(it).total + (pc?.day(it)?.total ?: 0) }
            val saved = s.groups.mapNotNull { savedMs(it, s, today) }.sum()
            Column(Modifier.padding(top = 20.dp, bottom = 8.dp)) {
                Text(minutes(total), fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.SemiBold)
                Text("on limited apps and websites in the last 7 days" + if (pc != null) ", phone and PC together." else ", on this phone.", color = c.onSurfaceVariant, fontSize = 16.sp)
                Devices.change(listOfNotNull(mine, pc), today)?.let { x ->
                    val p = (abs(x) * 100).roundToInt()
                    Text(if (p < 5) "About the same a day as the week before." else "$p% ${if (x < 0) "less" else "more"} a day than the week before.", fontSize = 16.sp, modifier = Modifier.padding(top = 6.dp))
                }
                if (saved > 0) Text("${minutes(saved)} less in apps on this phone than before Enough.", fontSize = 16.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
        item {
            Panel("Each day") {
                DayBars(week.map { d -> Triple(d, mine.day(d).total, pc?.day(d)?.total ?: 0) }, pc != null)
            }
        }
        if (pc == null) item {
            Panel("Add your PC") {
                Text("See the time on your phone and your PC in one place.", color = c.onSurfaceVariant, fontSize = 15.sp, lineHeight = 21.sp)
                Button(onLink, Modifier.heightIn(min = 48.dp)) { Text("Link my PC") }
            }
        }
        if (services.isNotEmpty()) item {
            Panel("Where the time goes") { services.forEach { ServiceBar(it, services.first().total.coerceAtLeast(1), pc != null) } }
        }
        item {
            val found = Insights.find(s, today, phone, allHours, services, name)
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
        if (allHours.sum() >= MIN) item { Panel("By time of day") { HourBars(hours, pcHours, pc != null) } }
        items(s.groups, key = { it.id }) { g ->
            val days = week.map { it to s.stat(g.id, it) }
            Panel(if (pc == null) g.name else "${g.name} on this phone") {
                WeekBars(days)
                Row {
                    Count("${days.sumOf { it.second.walkedAway }}", "\"not now\"")
                    Count("${days.sumOf { it.second.breaks }}", "breaks")
                    Count("${days.sumOf { it.second.extensions }}", "extra time")
                }
            }
        }
        if (phone != null) item {
            Panel("Your whole phone") {
                Row {
                    Count(minutes(phone.totalPerDay), "screen time a day")
                    Count("${(phone.unlocks / phone.days).roundToInt()}", "unlocks a day")
                }
                val top = phone.top.take(6)
                if (top.isNotEmpty()) Text("Most used, time a day", fontSize = 15.sp, color = c.onSurfaceVariant)
                top.forEach { (p, ms) -> ShareBar(name(p), ms, top.first().second) }
            }
        } else if (!usage) item {
            Panel("Your whole phone") {
                Text("Allow usage access to see screen time, unlocks and your most used apps.", color = c.onSurfaceVariant, fontSize = 15.sp)
                OutlinedButton({ openUsageAccess(context) }, Modifier.heightIn(min = 48.dp)) { Text("Allow") }
            }
        }
        item {
            Panel("Ask an AI about it") {
                Text("Make a report for ChatGPT, Claude, Gemini or another assistant. You see everything in it before you share.",
                    color = c.onSurfaceVariant, fontSize = 15.sp, lineHeight = 21.sp)
                Button(onShare, Modifier.heightIn(min = 48.dp)) { Text("See the report") }
            }
        }
        if (pc != null) item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${pc.name}, updated ${ago(pc.at)}", Modifier.weight(1f), fontSize = 14.sp, color = c.onSurfaceVariant)
                TextButton(onLink) { Text("PC link") }
            }
        }
    }
}

fun ago(at: Long) = (System.currentTimeMillis() - at).let { if (it < 2 * MIN) "just now" else if (it < 24 * 60 * MIN) "${minutes(it)} ago" else "${it / (24 * 60 * MIN)} d ago" }

/** Shows the code to type on the PC, or who is linked. */
@Composable
fun LinkPc(s: State, onBack: () -> Unit) {
    val context = LocalContext.current
    val c = MaterialTheme.colorScheme
    LaunchedEffect(Unit) {
        if (Store.now.linkCode == null) { Store.update { it.copy(linkCode = Wire.newCode()) }; Link.follow(context) }
    }
    val stop = { onBack(); Store.update { it.copy(linkCode = null, other = null) }; Link.follow(context) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackBar("Link your PC", onBack)
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(16.dp)) {
            val pc = s.other
            if (pc != null) {
                Text("Linked with ${pc.name}", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text("Updated ${ago(pc.at)}. The two update each other every minute while both are on your home network.", fontSize = 16.sp, lineHeight = 23.sp, color = c.onSurfaceVariant)
                OutlinedButton(stop, Modifier.heightIn(min = 48.dp)) { Text("Remove the link") }
            } else {
                Text("On your PC, open Enough, choose Progress, and type this code under \"Add your phone\".", fontSize = 17.sp, lineHeight = 24.sp)
                Text(s.linkCode.orEmpty().chunked(4).joinToString(" "), Modifier.fillMaxWidth().background(c.surfaceContainer, card).padding(vertical = 28.dp),
                    fontSize = 28.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
                Text("Waiting for the PC. Both must be on the same home network.", fontSize = 16.sp, lineHeight = 23.sp, color = c.onSurfaceVariant)
                Link.address()?.let { Text("If the PC asks for this phone's address, it is $it", fontSize = 15.sp, color = c.onSurfaceVariant) }
                Text("Only app and website names with their times are sent, straight to your PC and locked with this code. Limits stay separate on each device.", fontSize = 15.sp, lineHeight = 21.sp, color = c.onSurfaceVariant)
                TextButton(stop, Modifier.heightIn(min = 48.dp)) { Text("Cancel") }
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
    // With a PC linked, both devices must be counted the same way, by Enough itself.
    if (s.other == null && phone != null && phone.visits.any { it.pkg in apps })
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
private fun RowScope.Count(value: String, label: String) = Column(Modifier.weight(1f)) {
    Text(value, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
    Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Legend() = Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    listOf(phoneColor to "Phone", pcColor to "PC").forEach { (color, label) ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(color, RoundedCornerShape(3.dp)))
            Text(label, Modifier.padding(start = 6.dp), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The PC part stands on the phone part, with a small gap between them. */
@Composable
private fun Stack(phone: Long, pc: Long, top: Long, height: Int, modifier: Modifier) = Column(modifier) {
    val round = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)
    fun tall(ms: Long) = (height * ms / top.toFloat()).coerceAtLeast(2f).dp
    if (pc >= MIN) Box(Modifier.fillMaxWidth().height(tall(pc)).background(pcColor, round))
    if (pc >= MIN && phone >= MIN) Spacer(Modifier.height(2.dp))
    if (phone >= MIN) Box(Modifier.fillMaxWidth().height(tall(phone)).background(phoneColor, if (pc >= MIN) RectangleShape else round))
    if (phone < MIN && pc < MIN) Box(Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.surfaceVariant))
}

/** Minutes a day on both devices. Tap a day to read it. */
@Composable
private fun DayBars(days: List<Triple<Long, Long, Long>>, both: Boolean) {
    val c = MaterialTheme.colorScheme
    var picked by remember { mutableIntStateOf(days.lastIndex) }
    val top = days.maxOf { it.second + it.third }.coerceAtLeast(10 * MIN)
    fun words(x: Triple<Long, Long, Long>, style: TextStyle) = LocalDate.ofEpochDay(x.first).dayOfWeek.getDisplayName(style, Locale.getDefault())
    if (both) Legend()
    // Room for the bar, plus two lines of text at the user's own text size.
    val tall = 146.dp + with(LocalDensity.current) { 44.sp.toDp() }
    Row(Modifier.fillMaxWidth().height(tall), Arrangement.spacedBy(4.dp)) {
        days.forEachIndexed { i, x ->
            val on = i == picked
            Column(Modifier.weight(1f).fillMaxHeight().background(if (on) c.surfaceVariant.copy(alpha = 0.55f) else Color.Transparent, RoundedCornerShape(10.dp))
                .selectable(on) { picked = i }.semantics { contentDescription = "${words(x, TextStyle.FULL)}: ${minutes(x.second + x.third)}" }.padding(vertical = 8.dp),
                Arrangement.Bottom, Alignment.CenterHorizontally) {
                Text("${(x.second + x.third) / MIN}", fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                Spacer(Modifier.height(4.dp))
                Stack(x.second, x.third, top, 116, Modifier.width(24.dp))
                Spacer(Modifier.height(6.dp))
                Text(words(x, TextStyle.SHORT), fontSize = 13.sp, color = c.onSurfaceVariant)
            }
        }
    }
    val x = days[picked]
    Text((if (picked == days.lastIndex) "Today" else words(x, TextStyle.FULL)) + ": " +
        if (both) "${minutes(x.second)} on the phone, ${minutes(x.third)} on the PC" else minutes(x.second), fontSize = 15.sp, color = c.onSurfaceVariant)
}

@Composable
private fun ServiceBar(x: Both, max: Long, both: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
    Row {
        Text(x.name, Modifier.weight(1f), fontSize = 16.sp)
        Text(minutes(x.total), fontSize = 16.sp, fontWeight = FontWeight.Medium)
    }
    Row(Modifier.fillMaxWidth((x.total / max.toFloat()).coerceIn(0.02f, 1f)).height(8.dp), Arrangement.spacedBy(2.dp)) {
        if (x.phone >= MIN) Box(Modifier.weight(x.phone.toFloat()).fillMaxHeight().background(phoneColor, RoundedCornerShape(3.dp)))
        if (x.pc >= MIN) Box(Modifier.weight(x.pc.toFloat()).fillMaxHeight().background(pcColor, RoundedCornerShape(3.dp)))
    }
    val where = if (!both || x.total < MIN) null else if (x.pc < MIN) "phone only" else if (x.phone < MIN) "PC only" else "phone ${minutes(x.phone)}, PC ${minutes(x.pc)}"
    val words = listOfNotNull(if (x.opens > 0) "opened ${times(x.opens)}" else null, where).joinToString(" · ")
    if (words != "") Text(words.replaceFirstChar { it.uppercase() }, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun HourBars(phone: LongArray, pc: LongArray, both: Boolean) {
    val c = MaterialTheme.colorScheme
    val h = LongArray(24) { phone[it] + pc[it] }
    val top = h.max().coerceAtLeast(1)
    val at = h.indexOfFirst { it == h.max() }
    if (both) Legend()
    Column(Modifier.clearAndSetSemantics { contentDescription = "Busiest hour: ${clock(at * 60)}, ${minutes(h[at])} in the last 7 days" }) {
        Row(Modifier.fillMaxWidth().height(100.dp), Arrangement.spacedBy(2.dp), Alignment.Bottom) {
            h.indices.forEach { Stack(phone[it], pc[it], top, 92, Modifier.weight(1f)) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            listOf(0, 6, 12, 18).forEach { Text(clock(it * 60), Modifier.weight(1f), fontSize = 13.sp, color = c.onSurfaceVariant) }
        }
    }
    Text("Total over 7 days. Busiest hour: ${clock(at * 60)}, ${minutes(h[at])}.", fontSize = 14.sp, color = c.onSurfaceVariant)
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
    // Before Enough only apps were known, so websites are left out of both sides.
    return if (days.isEmpty()) null else days.sumOf { d -> before - s.stat(g.id, d).let { x -> if (x.by.isEmpty()) x.usedMs else x.by.filterKeys { it in g.apps }.values.sum() } }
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
