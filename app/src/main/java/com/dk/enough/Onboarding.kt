package com.dk.enough

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ideas = listOf("Read a few pages", "Go for a short walk", "Stretch for two minutes", "Message someone I miss", "Make tea or drink water", "Do nothing for a while")

@Composable
fun Onboarding() {
    val c = LocalContext.current
    var step by rememberSaveable { mutableIntStateOf(0) }
    val usage = rememberOnResume(Catalog::hasUsageAccess)
    val service = rememberOnResume(Catalog::serviceOn)
    val apps = rememberApps(usage)
    var picked by rememberSaveable { mutableStateOf<Set<String>?>(null) }
    var straight by rememberSaveable { mutableIntStateOf(10) }
    var rest by rememberSaveable { mutableIntStateOf(10) }
    var pause by rememberSaveable { mutableIntStateOf(6) }
    var strict by rememberSaveable { mutableStateOf(Strictness.FIRM) }
    var daily by rememberSaveable { mutableStateOf(mapOf<Kind, Int>()) }
    var why by rememberSaveable { mutableStateOf("") }
    var alt by rememberSaveable { mutableStateOf(setOf<String>()) }
    var ownAlt by rememberSaveable { mutableStateOf("") }
    var sites by rememberSaveable { mutableStateOf(setOf<String>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var typed by rememberSaveable { mutableStateOf("") }
    val chosen = apps.orEmpty().filter { it.pkg in picked.orEmpty() }.groupBy { it.kind }
    val chosenSites = sites.groupBy(Catalog::siteKind)
    val kinds = (chosen.keys + chosenSites.keys).sorted().associateWith { chosen[it].orEmpty() }

    LaunchedEffect(apps) {
        if (picked.isNullOrEmpty()) apps?.let { list ->
            val known = list.mapNotNull { a -> Catalog.of(a.pkg)?.let { a.pkg to it.sites } }
            picked = known.map { it.first }.toSet()
            sites = sites + known.flatMap { it.second }
        }
    }
    BackHandler(step > 0) { step-- }

    /** About a quarter less than now: enough to notice, small enough to keep. */
    fun suggested(k: Kind): Int {
        val now = kinds[k].orEmpty().sumOf { it.perDayMs } / MIN
        return if (now < 5) 45 else dailySteps.last { it <= maxOf(10, now * 3 / 4) }
    }

    fun finish(consent: Boolean) {
        val t = System.currentTimeMillis()
        val groups = kinds.map { (k, list) ->
            val d = daily[k] ?: suggested(k)
            Group(id = k.name.lowercase(), name = k.label, apps = list.map { it.pkg }.toSet(),
                sites = chosenSites[k].orEmpty().toSet(),
                dailyMin = d, weekendMin = d, straightMin = straight, breakMin = rest, pauseSec = pause, strictness = strict, createdAt = t)
        }
        Store.update { it.copy(onboarded = true, consent = consent, groups = groups, why = why.trim(), alternatives = alt.toList() + lines(ownAlt)) }
        recordBaseline(c, groups)
    }

    @Composable
    fun Page(next: String, onNext: () -> Unit, enabled: Boolean = true, second: Pair<String, () -> Unit>? = null, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) =
        Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
            Column(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) {
                Button(onNext, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = enabled) { Text(next, fontSize = 17.sp) }
                second?.let { (t, f) -> TextButton(f, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(t) } }
            }
        }

    when (step) {
        0 -> Page("Start", { step = 1 }) {
            item { Title("Decide how much is enough", "Pick the apps and sites that take more time than you want to give them. Enough helps you stop where you planned to.") }
            item { Point("A break after too long in one go", "For example, 10 minutes of use and then 10 minutes off.") }
            item { Point("One limit for apps and websites", "Instagram and instagram.com share the same time, so there is no side door.") }
            item { Point("Limits that hold", "On Firm or Strict, making a rule easier waits until tomorrow, when the urge has passed.") }
            item { Point("A short pause before opening", "Most phone checks are habit. The pause gives you a chance to choose.") }
        }
        1 -> Page(if (usage) "Next" else "Show my usage", { if (usage) step = 2 else openUsageAccess(c) }, second = if (usage) null else "Skip" to { step = 2 }) {
            item { Title("See where your time goes", "Android already keeps a record of your app use. With usage access, Enough can show last week's numbers and suggest limits that fit you.") }
            item { Text(if (usage) "Usage access is on." else "On the next screen, find Enough and allow usage access. The numbers stay on this phone.", fontSize = 16.sp) }
        }
        2 -> Page("Next", { step = 3 }, enabled = kinds.isNotEmpty()) {
            item { Title("What do you want less of?", "Choose only what you regret. Leave out what you need for work or for talking with people.") }
            memberList(apps, picked.orEmpty(), sites, query, { query = it }, typed, { typed = it }) { a, w -> picked = a; sites = w }
        }
        3 -> Page("Next", { step = 4 }) {
            item { Title("Set your limits", "Start with something you can keep. Enough suggests a lower limit when this one gets easy.") }
            kinds.forEach { (k, list) ->
                item(key = k.name) {
                    val now = list.sumOf { it.perDayMs }
                    Stepper("${k.label} per day", daily[k] ?: suggested(k), dailySteps, "min", "No limit",
                        hint = if (now >= MIN) "Now ${minutes(now)} a day" else (list.map { it.label } + chosenSites[k].orEmpty().map { Catalog.feed(it)?.name ?: it }).take(3).joinToString()) { daily = daily + (k to it) }
                }
            }
            item { Stepper("In one go, up to", straight, straightSteps, "min", "No limit") { straight = it } }
            if (straight > 0) item { Stepper("Then block for", rest, breakSteps, "min") { rest = it } }
            item { Stepper("Pause before opening", pause, pauseSteps, "sec", hint = PAUSE_HINT) { pause = it } }
            item { Spacer(Modifier.height(12.dp)); StrictnessPicker(strict) { strict = it } }
        }
        4 -> Page("Next", { step = 5 }) {
            item { Title("What will you do instead?", "The urge passes faster with something ready to replace it. You will see this when an app is blocked.") }
            items(ideas) { i -> CheckRow(i, null, i in alt) { alt = if (it) alt + i else alt - i } }
            item { OutlinedTextField(ownAlt, { ownAlt = it }, Modifier.fillMaxWidth(), label = { Text("Your own idea") }, singleLine = true) }
            item { OutlinedTextField(why, { why = it }, Modifier.fillMaxWidth(), label = { Text("What the time is for, like sleep or family") }, singleLine = true) }
        }
        else -> Page(
            if (service) "Finish" else "Agree and open settings",
            { Store.update { it.copy(consent = true) }; if (service) finish(true) else openAccessibility(c) },
            second = if (service) null else "Not now" to { finish(false) },
        ) {
            item { Title("Let Enough see which app is open", "Enough uses Android's accessibility service to work. Please read what that means.") }
            item { Point("What it sees", "The name of the app in front, the address bar when a browser is open, and whether Reels or Shorts is on screen if you limit those.") }
            item { Point("What it does with it", "Counts your time, and covers the apps and sites you chose when a limit is reached.") }
            item { Point("What it never does", "Read your messages, passwords or page content. Nothing goes to the internet. Your times leave the phone only if you share a report or link your own PC.") }
            item { Text("In settings, tap Enough and turn it on, then come back here. If Android says the setting is restricted, open App info for Enough, tap the menu at the top right, and choose Allow restricted settings.",
                fontSize = 15.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp)) }
        }
    }
}

@Composable
private fun Point(title: String, body: String) = Column(Modifier.padding(vertical = 10.dp)) {
    Text(title, fontSize = 18.sp)
    Text(body, fontSize = 15.sp, lineHeight = 21.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
