package com.dk.enough

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.time.ZoneId

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            EnoughTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    val s by Store.state.collectAsStateWithLifecycle()
                    if (s.onboarded) Main(s) else Onboarding()
                }
            }
        }
    }
}

fun openAccessibility(c: Context) {
    val me = ComponentName(c, GuardService::class.java).flattenToString()
    c.startActivity(
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).putExtra(":settings:fragment_args_key", me)
            .putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", me) })
    )
}

fun openUsageAccess(c: Context) {
    val i = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
    runCatching { c.startActivity(Intent(i).setData(Uri.fromParts("package", c.packageName, null))) }
        .onFailure { c.startActivity(i) }
}

/** The phone's own Digital Wellbeing screen, or Settings if this phone keeps it somewhere else. */
fun openWellbeing(c: Context) {
    val screens = listOf(
        "com.google.android.apps.wellbeing" to "com.google.android.apps.wellbeing.settings.TopLevelSettingsActivity",
        "com.samsung.android.forest" to "com.samsung.android.forest.launcher.LauncherActivity",
    )
    val opened = screens.any { (p, a) -> runCatching { c.startActivity(Intent().setClassName(p, a)) }.isSuccess }
    if (!opened) c.startActivity(Intent(Settings.ACTION_SETTINGS))
}

/** Re-reads a system setting each time the user comes back to the app. */
@Composable
fun rememberOnResume(read: (Context) -> Boolean): Boolean {
    val c = LocalContext.current
    var value by remember { mutableStateOf(read(c)) }
    LifecycleResumeEffect(Unit) { value = read(c); onPauseOrDispose { } }
    return value
}

private sealed interface Route {
    data object Tabs : Route
    data object Share : Route
    data object Link : Route
    data class Edit(val group: Group, val isNew: Boolean) : Route
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Main(s: State) {
    var route by remember { mutableStateOf<Route>(Route.Tabs) }
    var tab by remember { mutableIntStateOf(0) }
    val snack = remember { SnackbarHostState() }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(message) { message?.let { snack.showSnackbar(it); message = null } }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            if (route == Route.Tabs) TabRow(tab, containerColor = MaterialTheme.colorScheme.background) {
                listOf("Today", "Progress", "You").forEachIndexed { i, t ->
                    Tab(tab == i, { tab = i }, Modifier.height(60.dp),
                        text = { Text(t, fontSize = 15.sp) }, unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad)) {
            when (val r = route) {
                is Route.Edit -> {
                    BackHandler { route = Route.Tabs }
                    EditGroup(r.group, r.isNew, s.pending[r.group.id], onBack = { route = Route.Tabs }) {
                        message = it
                        route = Route.Tabs
                    }
                }
                Route.Share -> {
                    BackHandler { route = Route.Tabs }
                    ShareReport(s) { route = Route.Tabs }
                }
                Route.Link -> {
                    BackHandler { route = Route.Tabs }
                    LinkPc(s) { route = Route.Tabs }
                }
                Route.Tabs -> when (tab) {
                    0 -> Today(s) { g -> route = Route.Edit(g ?: Group(id = "g${System.currentTimeMillis()}", name = ""), g == null) }
                    1 -> Progress(s, onLink = { route = Route.Link }) { route = Route.Share }
                    else -> You(s)
                }
            }
        }
    }
}

@Composable
private fun Today(s: State, open: (Group?) -> Unit) {
    val context = LocalContext.current
    val on = rememberOnResume(Catalog::serviceOn) && s.consent
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val day = Store.today()
    val weekend = Store.isWeekend()
    val zone = ZoneId.systemDefault()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            val used = Link.mine(context, s).day(day).total
            val away = s.groups.sumOf { s.stat(it.id, day).walkedAway }
            Column(Modifier.padding(top = 20.dp, bottom = 12.dp)) {
                val pc = s.other?.day(day)?.total ?: 0
                Text(minutes(used + pc), fontSize = 44.sp, lineHeight = 48.sp, fontWeight = FontWeight.SemiBold)
                if (pc > 0) Text("${minutes(used)} on this phone, ${minutes(pc)} on your PC", fontSize = 16.sp, modifier = Modifier.padding(bottom = 4.dp))
                Text(
                    if (away == 0) "on limited apps and websites today" else "on limited apps and websites today. You chose \"not now\" ${times(away)}.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp,
                )
            }
        }
        if (!on) item {
            Notice("Limits are not working", "Android's accessibility access for Enough is off, so nothing is being counted or blocked.", "Turn on") {
                Store.update { it.copy(consent = true) }
                openAccessibility(context)
            }
        }
        if (on && s.groups.isNotEmpty()) item { FocusCard(s, now) }
        items(s.groups, key = { it.id }) { g -> GroupCard(g, s, day, now, weekend, zone) { open(g) } }
        // One suggestion at a time, below the numbers, and not on a day the limit was already reached.
        s.groups.firstNotNullOfOrNull { g ->
            Engine.lowerLimit(g, s.days[g.id].orEmpty(), day, zone)
                ?.takeIf { g.id !in s.pending && !s.stat(g.id, day).hitLimit }?.let { g to it }
        }?.let { (g, lower) ->
            item(key = "lower") {
                Notice("Ready for a little less?", "${g.dailyMin} minutes of ${g.name} has been comfortable lately.", "Lower to $lower min", calm = true) {
                    Store.saveGroup(g.copy(dailyMin = lower, weekendMin = if (g.weekendMin == g.dailyMin) lower else g.weekendMin))
                }
            }
        }
        item {
            OutlinedButton({ open(null) }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Add a group", fontSize = 16.sp) }
        }
    }
}

/** Blocks every group for a while, for work, study or dinner. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FocusCard(s: State, now: Long) {
    val c = MaterialTheme.colorScheme
    val running = s.focusUntil > now
    var ending by remember(s.focusUntil) { mutableStateOf(0L) }
    Column(Modifier.fillMaxWidth().background(c.surfaceContainer, RoundedCornerShape(20.dp)).padding(20.dp), Arrangement.spacedBy(10.dp)) {
        if (!running) {
            Text("Block everything now", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15, 25, 50, 90).forEach { m ->
                    FilledTonalButton({ Store.startFocus(m) }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 14.dp)) { Text("$m min") }
                }
            }
        } else {
            val left = (s.focusUntil - now + 999) / 1000
            Text("Focus session", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text("%d:%02d".format(left / 60, left % 60), fontSize = 40.sp, color = c.primary)
            if (s.groups.any { it.strictness == Strictness.STRICT }) Text("It cannot be ended early, because one of your groups is Strict.", fontSize = 14.sp, color = c.onSurfaceVariant)
            else {
                val wait = (ending - now + 999) / 1000
                TextButton({ if (ending == 0L) ending = now + 30_000 else Store.endFocus() }, enabled = ending == 0L || wait <= 0, contentPadding = PaddingValues(0.dp)) {
                    Text(if (ending == 0L) "End early" else if (wait > 0) "End early, ready in $wait" else "End it now")
                }
            }
        }
    }
}

fun times(n: Int) = when (n) { 1 -> "once"; 2 -> "twice"; else -> "$n times" }

@Composable
private fun Notice(title: String, body: String, action: String, calm: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().background(if (calm) c.primaryContainer else c.tertiaryContainer, RoundedCornerShape(20.dp)).padding(20.dp),
        Arrangement.spacedBy(6.dp),
    ) {
        val ink = if (calm) c.onPrimaryContainer else c.onTertiaryContainer
        Text(title, color = ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(body, color = ink, fontSize = 15.sp)
        Button(onClick, Modifier.padding(top = 6.dp).heightIn(min = 48.dp)) { Text(action) }
    }
}

@Composable
private fun GroupCard(g: Group, s: State, day: Long, now: Long, weekend: Boolean, zone: ZoneId, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val stat = s.stat(g.id, day)
    val rt = s.rt(g.id)
    val limit = g.limitFor(weekend)
    val v = Engine.verdict(g, rt, stat, now, zone, weekend, s.focusUntil)
    Surface(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = c.surfaceContainer) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(g.name, Modifier.weight(1f), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                AppIcons(g)
            }
            if (limit > 0 && !g.always) {
                LinearProgressIndicator(
                    progress = { (stat.usedMs / (limit * MIN).toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp),
                    color = if (stat.hitLimit) c.tertiary else c.primary, trackColor = c.surfaceVariant,
                )
                Text("${minutes(stat.usedMs)} of ${minutes(limit * MIN)}", fontSize = 16.sp)
            } else if (!g.always) Text("${minutes(stat.usedMs)} today, no daily limit", fontSize = 16.sp)
            val status = when {
                now < rt.passUntil -> "Extra time, ${minutes(rt.passUntil - now)} left"
                v is Verdict.Blocked && v.reason == Reason.BREAK -> "On a break for ${minutes(v.until - now + MIN - 1)}"
                v is Verdict.Blocked && v.reason == Reason.DAILY -> "Done for today. Opens again at 04:00"
                v is Verdict.Blocked && v.reason == Reason.ALWAYS -> "Always blocked"
                v is Verdict.Blocked && v.reason == Reason.FOCUS -> "Blocked during your focus session"
                v is Verdict.Blocked -> "Quiet hours until ${clock(g.quietEnd)}"
                g.straightMin > 0 -> "Up to ${g.straightMin} min straight, then a ${g.breakMin} min break"
                else -> null
            }
            status?.let { Text(it, color = c.onSurfaceVariant, fontSize = 14.sp) }
            val context = LocalContext.current
            Devices.apps(stat) { Catalog.service(context, it) }.forEach { (name, ms, opens) ->
                Row {
                    Text(name, Modifier.weight(1f), fontSize = 15.sp)
                    Text(minutes(ms) + if (opens > 0) ", opened ${times(opens)}" else "", color = c.onSurfaceVariant, fontSize = 15.sp)
                }
            }
            if (stat.neededMs >= MIN) Text("Plus ${minutes(stat.neededMs)} opened when needed", color = c.onSurfaceVariant, fontSize = 14.sp)
            s.pending[g.id]?.let {
                Text(if (it.group == null) "Will be deleted tomorrow at 04:00" else "Your change starts tomorrow at 04:00", color = c.tertiary, fontSize = 14.sp)
            }
        }
    }
}

@Composable
private fun You(s: State) {
    val context = LocalContext.current
    var why by remember { mutableStateOf(s.why) }
    var alt by remember { mutableStateOf(s.alternatives.joinToString("\n")) }
    val on = rememberOnResume(Catalog::serviceOn)
    val usage = rememberOnResume(Catalog::hasUsageAccess)
    val c = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Title("You", "This is what you see when an app is blocked.") }
        item {
            OutlinedTextField(why, { v -> why = v; Store.update { it.copy(why = v.trim()) } }, Modifier.fillMaxWidth(), label = { Text("What the time is for") })
        }
        item {
            OutlinedTextField(alt, { v -> alt = v; Store.update { it.copy(alternatives = lines(v)) } }, Modifier.fillMaxWidth(),
                label = { Text("Things to do instead, one per line") }, minLines = 3)
        }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp), color = c.outlineVariant) }
        item { SettingRow("Accessibility access", if (on) "On. Limits are working." else "Off. Limits are not working.") { openAccessibility(context) } }
        item { SettingRow("Usage access", if (usage) "On. Used to compare with your use before Enough." else "Off. Progress cannot be compared with before.") { openUsageAccess(context) } }
        item { HorizontalDivider(Modifier.padding(vertical = 8.dp), color = c.outlineVariant) }
        item {
            Text("Your phone can help too", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("Android's Digital Wellbeing does some things well already, so Enough leaves them to it: Bedtime mode turns the screen grey at night, and Focus mode silences notifications while you work." +
                if (Catalog.mayHavePausePoint) " If you use its Pause Point, set the pause in your groups to Off so you only wait once." else "",
                color = c.onSurfaceVariant, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 6.dp))
        }
        item { SettingRow("Open Digital Wellbeing", "Set up Bedtime mode and Focus mode") { openWellbeing(context) } }
        item {
            Text("Nothing goes to the internet. Your times leave this phone in two ways only: a report you share yourself, and your own PC if you link it. The PC gets them over your home network, locked with your code.",
                color = c.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

fun lines(v: String) = v.lines().map { it.trim() }.filter { it.isNotEmpty() }

@Composable
private fun SettingRow(title: String, body: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(title, fontSize = 17.sp)
        Text(body, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Title(title: String, body: String? = null) = Column(Modifier.padding(top = 16.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
    Text(title, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold)
    if (body != null) Text(body, fontSize = 16.sp, lineHeight = 23.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
