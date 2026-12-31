package com.dk.enough

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

val dailySteps = listOf(0, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 60, 75, 90, 105, 120, 150, 180, 240)
val straightSteps = listOf(0, 1, 2, 3, 5, 7, 10, 15, 20, 25, 30, 45, 60)
val breakSteps = listOf(1, 2, 3, 5, 7, 10, 15, 20, 30, 45, 60, 90, 120)
val PAUSE_HINT = if (Catalog.mayHavePausePoint) "Turn this off if you use Android's Pause Point." else "Grows a little after the fifth open of the day."
val pauseSteps = listOf(0, 3, 6, 10, 15, 20, 30)

@Composable
fun AppIcon(pkg: String, size: Int = 40) {
    val pm = LocalContext.current.packageManager
    val icon by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) { runCatching { pm.getApplicationIcon(pkg).toBitmap(120, 120).asImageBitmap() }.getOrNull() }
    }
    Box(Modifier.size(size.dp)) { icon?.let { Image(it, null, Modifier.fillMaxSize()) } }
}

@Composable
fun AppIcons(g: Group) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
    g.apps.take(4).forEach { AppIcon(it, 24) }
    val more = (g.apps.size - 4).coerceAtLeast(0) + if (g.apps.isEmpty()) g.sites.size else 0
    if (more > 0) Text(if (g.apps.isEmpty()) g.sites.singleOrNull()?.let { Catalog.feed(it)?.name ?: it } ?: "$more sites" else "+$more", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun BackBar(title: String, onBack: () -> Unit) = Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
    IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
    Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
fun Stepper(label: String, value: Int, steps: List<Int>, unit: String, off: String = "Off", hint: String? = null, onChange: (Int) -> Unit) {
    val shown = if (value == 0) off else "$value $unit"
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(label, fontSize = 16.sp)
            hint?.let { Text(it, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        val down = steps.lastOrNull { it < value }
        val up = steps.firstOrNull { it > value }
        FilledTonalIconButton({ down?.let(onChange) }, Modifier.size(48.dp).semantics { contentDescription = "Less: $label" }, enabled = down != null) { Text("−", fontSize = 22.sp) }
        Text(shown, Modifier.width(72.dp), textAlign = TextAlign.Center, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        FilledTonalIconButton({ up?.let(onChange) }, Modifier.size(48.dp).semantics { contentDescription = "More: $label" }, enabled = up != null) { Text("+", fontSize = 22.sp) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StrictnessPicker(value: Strictness, onChange: (Strictness) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        Strictness.entries.forEachIndexed { i, s ->
            SegmentedButton(value == s, { onChange(s) }, SegmentedButtonDefaults.itemShape(i, 3)) {
                Text(s.name.lowercase().replaceFirstChar { it.uppercase() })
            }
        }
    }
    Text(when (value) {
        Strictness.GENTLE -> "You can always take 5 more minutes after a 30 second wait. Changes start right away."
        Strictness.FIRM -> "You can take 5 more minutes once a day. Making a rule easier starts tomorrow."
        Strictness.STRICT -> "No extra time. Making a rule easier starts tomorrow."
    }, fontSize = 14.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun Section(t: String) = Text(t, Modifier.padding(top = 20.dp, bottom = 4.dp), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditGroup(start: Group, isNew: Boolean, pending: Pending?, onBack: () -> Unit, onDone: (String?) -> Unit) {
    // Continue from a change that is still waiting, so saving again does not lose it.
    var g by remember { mutableStateOf(pending?.group ?: start) }
    var picking by remember { mutableStateOf(isNew) }
    var deleting by remember { mutableStateOf(false) }
    val context = LocalContext.current

    if (picking) {
        BackHandler { picking = false }
        Picker(g, onBack = { picking = false }) { g = it; picking = false }
        return
    }
    fun pickTime(m: Int, set: (Int) -> Unit) =
        TimePickerDialog(context, { _, h, min -> set(h * 60 + min) }, m / 60, m % 60, DateFormat.is24HourFormat(context)).show()

    Column(Modifier.fillMaxSize().imePadding()) {
        BackBar(if (isNew) "New group" else start.name, onBack)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 4.dp)) {
            item {
                OutlinedTextField(g.name, { g = g.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text("Group name") }, singleLine = true)
            }
            item {
                Row(Modifier.fillMaxWidth().clickable { picking = true }.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Apps and websites", fontSize = 16.sp)
                        Text("${count(g.apps.size, "app")}, ${g.sites.count { it.startsWith("feed:") }.let { f -> count(g.sites.size - f, "website") + if (f > 0) ", ${count(f, "feed")}" else "" }} sharing one limit", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AppIcons(g)
                }
            }
            item {
                Row(Modifier.fillMaxWidth().toggleable(g.always, role = Role.Switch) { g = g.copy(always = it) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Always blocked", fontSize = 16.sp)
                        Text("No time allowed at all", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(g.always, null)
                }
            }
            if (!g.always) {
            item { Section("Time per day") }
            item { Stepper("Weekdays", g.dailyMin, dailySteps, "min", "No limit") { g = g.copy(dailyMin = it) } }
            item { Stepper("Weekend", g.weekendMin, dailySteps, "min", "No limit") { g = g.copy(weekendMin = it) } }
            item { Section("Time in one go") }
            item { Stepper("Use for up to", g.straightMin, straightSteps, "min", "No limit") { g = g.copy(straightMin = it) } }
            if (g.straightMin > 0) item {
                Stepper("Then block for", g.breakMin, breakSteps, "min", hint = "Leaving for ${g.breakMin} min also resets the timer. Shorter trips out do not.") { g = g.copy(breakMin = it) }
            }
            item {
                Row(Modifier.fillMaxWidth().toggleable(g.listen, role = Role.Switch) { g = g.copy(listen = it) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Don't interrupt while playing", fontSize = 16.sp)
                        Text("If a video or podcast is playing, limits wait until it stops. Skipping is fine. Not on social sites, Shorts or Reels.", fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(g.listen, null)
                }
            }
            val members = (g.apps + g.sites).filterNot { it.startsWith("feed:") }.distinctBy(Catalog::key)
            if (members.isNotEmpty()) {
                item {
                    Section("Easy to open when needed")
                    Text("While blocked, these can still be opened for 5, 15 or 30 minutes. The rest stays blocked, and that time does not use the limit.",
                        fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(members, key = { "easy:$it" }) { m ->
                    val k = Catalog.key(m)
                    CheckRow(Catalog.service(context, m), null, k in g.easy) { on -> g = g.copy(easy = if (on) g.easy + k else g.easy - k) }
                }
            }
            item { Section("Before opening") }
            item { Stepper("Pause for", g.pauseSec, pauseSteps, "sec", hint = PAUSE_HINT) { g = g.copy(pauseSec = it) } }
            item { Section("Quiet hours") }
            item {
                Row(Modifier.fillMaxWidth().toggleable(g.quietOn, role = Role.Switch) { g = g.copy(quietOn = it) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Block at set times", Modifier.weight(1f), fontSize = 16.sp)
                    Switch(g.quietOn, null)
                }
            }
            if (g.quietOn) item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton({ pickTime(g.quietStart) { g = g.copy(quietStart = it) } }) { Text("From ${clock(g.quietStart)}") }
                        OutlinedButton({ pickTime(g.quietEnd) { g = g.copy(quietEnd = it) } }) { Text("Until ${clock(g.quietEnd)}") }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val first = WeekFields.of(Locale.getDefault()).firstDayOfWeek
                        (0L..6L).map { first.plus(it) }.forEach { d: DayOfWeek ->
                            val on = d.value in g.quietDays
                            FilterChip(on, { g = g.copy(quietDays = if (on) g.quietDays - d.value else g.quietDays + d.value) },
                                label = { Text(d.getDisplayName(TextStyle.SHORT, Locale.getDefault())) })
                        }
                    }
                }
            }
            }
            item { Section("How firm") }
            item { StrictnessPicker(g.strictness) { g = g.copy(strictness = it) } }
            if (!isNew) item {
                TextButton({ deleting = true }, Modifier.padding(vertical = 16.dp), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete group") }
            }
        }
        val ready = g.name.isNotBlank() && (g.apps.isNotEmpty() || g.sites.isNotEmpty())
        val waits = !isNew && Engine.mustWait(start, g, System.currentTimeMillis())
        Button({
            val saved = Store.saveGroup(g.copy(name = g.name.trim()))
            if (isNew) recordBaseline(context, listOf(g))
            onDone(if (saved) null else "Saved. It starts tomorrow at 04:00.")
        }, Modifier.fillMaxWidth().padding(20.dp).heightIn(min = 56.dp), enabled = ready) {
            Text(if (waits) "Save, starting tomorrow" else "Save", fontSize = 17.sp)
        }
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete ${start.name}?") },
        text = { Text(if (Engine.mustWait(start, null, System.currentTimeMillis())) "The limits stop tomorrow at 04:00." else "Its limits stop right away.") },
        confirmButton = { TextButton({ onDone(if (Store.deleteGroup(start.id)) null else "${start.name} will be deleted tomorrow at 04:00.") }) { Text("Delete") } },
        dismissButton = { TextButton({ deleting = false }) { Text("Keep") } },
    )
}

/** Remembers how much these apps were used before, so progress has something honest to compare with. */
fun recordBaseline(c: android.content.Context, groups: List<Group>) {
    val use = Catalog.averageDailyUse(c)
    if (use.isEmpty()) return
    Store.update { s -> s.copy(baseline = s.baseline + groups.associate { g -> g.id to g.apps.sumOf { use[it] ?: 0 } }.filterValues { it > 0 }) }
}

@Composable
fun rememberApps(key: Any? = null): List<InstalledApp>? {
    val c = LocalContext.current
    return produceState<List<InstalledApp>?>(null, key) { value = withContext(Dispatchers.IO) { Catalog.installed(c) } }.value
}

@Composable
fun CheckRow(title: String, body: String?, checked: Boolean, icon: String? = null, letter: String? = null, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) AppIcon(icon)
        else if (letter != null) Box(Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape), Alignment.Center) {
            Text(letter, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (icon != null || letter != null) Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp)
            body?.let { Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Checkbox(checked, null)
    }

/**
 * Services that people know by name come first, whether or not the app is installed: ticking one limits
 * the app and its website together. Then any other website, then every other app.
 */
fun LazyListScope.memberList(
    all: List<InstalledApp>?, apps: Set<String>, sites: Set<String>,
    query: String, onQuery: (String) -> Unit, typed: String, onTyped: (String) -> Unit,
    onChange: (Set<String>, Set<String>) -> Unit,
) {
    val here = all.orEmpty().associateBy { it.pkg }
    fun use(k: Known) = k.apps.sumOf { here[it]?.perDayMs ?: 0 }
    item { Section("Popular apps and websites") }
    items(Catalog.known.sortedWith(compareByDescending<Known> { use(it) }.thenByDescending { k -> k.apps.any { it in here } }), key = { "k:${it.name}" }) { k ->
        val mine = k.apps.filter { it in here }
        val what = (if (mine.isEmpty()) "Website: " else "App and ") + k.sites.first()
        val body = if (use(k) >= MIN) "$what, ${minutes(use(k))} a day" else what
        CheckRow(k.name, body, k.apps.any { it in apps } || k.sites.any { it in sites }, mine.firstOrNull(), letter = k.name.take(1)) { on ->
            val feed = Catalog.feeds.filter { it.service == k.name }.map { it.key }.toSet()
            if (on) onChange(apps + mine, sites + k.sites - feed) else onChange(apps - k.apps.toSet(), sites - k.sites.toSet())
        }
    }
    item { Section("Only the endless videos") }
    items(Catalog.feeds, key = { it.key }) { f ->
        val k = Catalog.known.first { it.name == f.service }
        CheckRow(f.name, if (f.service == "Instagram") "Messages, stories and posts stay open" else "The rest of ${f.service} stays open", f.key in sites,
            f.app?.takeIf { it in here }, letter = f.name.take(1)) { on ->
            // Limiting only the feed means the rest of that service is no longer limited.
            if (on) onChange(apps - k.apps.toSet(), sites - k.sites.toSet() + f.key) else onChange(apps, sites - f.key)
        }
    }
    item { Section("Any other website") }
    item {
        val host = Hosts.parse(typed)?.removePrefix("www.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(typed, onTyped, Modifier.weight(1f), label = { Text("Address, like news.com") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            TextButton({ host?.let { onChange(apps, sites + it); onTyped("") } }, enabled = host != null) { Text("Add") }
        }
    }
    items((sites - Catalog.known.flatMap { it.sites }.toSet() - Catalog.feeds.map { it.key }.toSet()).sorted(), key = { "s:$it" }) { site ->
        CheckRow(site, "Website", true, letter = site.take(1).uppercase()) { onChange(apps, sites - site) }
    }
    item { Section("Other apps") }
    item { OutlinedTextField(query, onQuery, Modifier.fillMaxWidth(), label = { Text("Search apps") }, singleLine = true) }
    if (all == null) item { CircularProgressIndicator(Modifier.padding(24.dp)) }
    else items(all.filter { Catalog.of(it.pkg) == null && it.label.contains(query, true) }, key = { it.pkg }) { a ->
        CheckRow(a.label, if (a.perDayMs >= MIN) "${minutes(a.perDayMs)} a day" else null, a.pkg in apps, a.pkg) { on ->
            onChange(if (on) apps + a.pkg else apps - a.pkg, sites)
        }
    }
}

@Composable
private fun Picker(g: Group, onBack: () -> Unit, onDone: (Group) -> Unit) {
    var apps by remember { mutableStateOf(g.apps) }
    var sites by remember { mutableStateOf(g.sites) }
    var query by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    val all = rememberApps()
    Column(Modifier.fillMaxSize().imePadding()) {
        BackBar("Apps and websites", onBack)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp)) {
            memberList(all, apps, sites, query, { query = it }, typed, { typed = it }) { a, s -> apps = a; sites = s }
        }
        Button({ onDone(g.copy(apps = apps, sites = sites)) }, Modifier.fillMaxWidth().padding(20.dp).heightIn(min = 56.dp)) { Text("Done", fontSize = 17.sp) }
    }
}
