package com.dk.enough

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Browser
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import java.time.LocalTime
import java.time.ZoneId

/** Sees which app or site is in front, counts its time, and covers it when a rule says so. */
class GuardService : AccessibilityService() {
    /** Something limited that is on screen now. [browser] is set when it is a website. */
    private data class Target(val group: Group, val label: String, val member: String, val browser: String?, val feed: Boolean = false)

    private val handler = Handler(Looper.getMainLooper())
    private val step = Runnable { evaluate() }
    private val overlay by lazy { Overlay(this) }
    private val lastUrl = mutableMapOf<String, String?>()
    private val lastRemaining = mutableMapOf<String, Long>()
    private val homes by lazy {
        packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet() - "com.android.settings"
    }
    private val visits = Visits()
    private var lastTick = 0L
    private var leavingUntil = 0L
    private var settleUntil = 0L
    private var pausedGroup: String? = null
    private var listening: Listening? = null
    private var knowsWatchPage = false
    private var lastPage: Pair<String, Long>? = null

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = soon()
    }

    override fun onServiceConnected() {
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
        })
        soon()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        settleUntil = SystemClock.elapsedRealtime() + 4000
        soon()
    }
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(screen) }
        overlay.hide()
        Store.save()
        return super.onUnbind(intent)
    }

    private fun soon(delay: Long = 0) {
        handler.removeCallbacks(step)
        handler.postDelayed(step, delay)
    }

    private fun evaluate() {
        if (!Store.now.consent) return
        val day = Store.today()
        if (Store.now.rollTo(day) !== Store.now) Store.update { it.rollTo(day) }

        val screenOn = getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val packages = if (screenOn) visiblePackages() else emptySet()
        val targets = packages.flatMap(::targetsIn)

        val clock = SystemClock.elapsedRealtime()
        val delta = if (lastTick == 0L) 0 else (clock - lastTick).coerceIn(0, 3000)
        lastTick = if (targets.isEmpty()) 0 else clock

        if (targets.isEmpty()) {
            // Going home during a pause is walking away. A popup or a call on top is not.
            if (packages.any { it in homes }) walkedAway()
            pausedGroup = null
            overlay.hide()
            leavingUntil = 0
            // Sound that goes on with the screen off or behind another app is still the same listening.
            listening = listening?.let { if (isPlaying()) it.copy(heardAt = System.currentTimeMillis()) else it }
                ?.takeIf { System.currentTimeMillis() - it.heardAt < Listening.REST }
            // A new app can be unreadable for a moment after its window event, so look again shortly.
            // Browsers change page and apps open their feed without any event, so keep looking while one is open.
            if (screenOn && clock < settleUntil) soon(300)
            else if (packages.any { it in Catalog.browsers || watchesFeedIn(it) }) soon(1000)
            else if (listening != null) soon(20_000)
            return
        }
        if (clock < leavingUntil) return soon(150)
        if (leavingUntil != 0L) { // The app did not go away by itself.
            leavingUntil = 0
            performGlobalAction(GLOBAL_ACTION_HOME)
        }

        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val weekend = Store.isWeekend()
        var covered = false
        for (t in targets.distinctBy { it.group.id }) {
            val g = t.group
            val s = Store.now
            if (needed(t, now)) { countNeeded(t, day, now, if (overlay.showing) 0 else delta); continue }
            val plain = Engine.verdict(g, s.rt(g.id), s.stat(g.id, day), now, zone, weekend, s.focusUntil)
            val held = plain is Verdict.Blocked || (g.straightMin > 0 && s.rt(g.id).sessionMs >= g.straightMin * MIN)
            if (listening == null || listening?.group == g.id)
                listening = Listening.next(listening, g, pageOf(t, clock), isPlaying(), !overlay.showing && plain is Verdict.Allow, held, now)
            when (val v = Engine.verdict(g, s.rt(g.id), s.stat(g.id, day), now, zone, weekend, s.focusUntil, hears(g))) {
                is Verdict.Allow -> count(t, day, now, if (overlay.showing) 0 else delta, weekend)
                is Verdict.Pause -> if (!covered) { covered = true; showPause(t, v, day) }
                is Verdict.Blocked -> if (!covered) { covered = true; showBlocked(t, v, day) }
            }
        }
        if (!covered) overlay.hide()
        // When this second used up the last of a limit, cover the app now rather than a second later.
        val s = Store.now
        val spent = !covered && targets.any {
            !needed(it, now) && Engine.verdict(it.group, s.rt(it.group.id), s.stat(it.group.id, day), now, zone, weekend, s.focusUntil, hears(it.group)) is Verdict.Blocked
        }
        if (spent) Store.save() // A break must survive the app being killed.
        soon(if (spent) 0 else 1000)
    }

    private fun count(t: Target, day: Long, now: Long, delta: Long, weekend: Boolean) {
        val g = t.group
        val starts = visits.starts(g.id + t.member, now)
        Store.updateOften { s ->
            var v = s.rt(g.id) to s.stat(g.id, day)
            if (!Engine.inVisit(v.first, now)) v = Engine.enter(g, v.first, v.second, now)
            val (rt, stat) = Engine.tick(g, v.first, v.second, now, delta, weekend, hears(g))
            s.with(g.id, day, rt to stat.plus(t.member, LocalTime.now().hour, delta).let { if (starts) it.opened(t.member) else it })
        }
        if (hears(g)) return // The limit will wait, so do not warn about it.
        val left = Engine.remaining(g, Store.now.rt(g.id), Store.now.stat(g.id, day), now, weekend) ?: return
        val before = lastRemaining.put(g.id, left)
        if (before != null && before > MIN && left in 1..MIN) overlay.notice("1 minute left in ${g.name}")
    }

    private fun needed(t: Target, now: Long) = Catalog.key(t.member).let { Engine.isNeeded(t.group, it, Store.now.openUntil[it] ?: 0, now) }

    private fun countNeeded(t: Target, day: Long, now: Long, delta: Long) {
        val id = t.group.id
        val starts = visits.starts(id + t.member, now)
        Store.updateOften { s -> s.with(id, day, s.rt(id) to s.stat(id, day).let { it.copy(neededMs = it.neededMs + delta) }.plus(t.member, LocalTime.now().hour, delta).let { if (starts) it.opened(t.member) else it }) }
        val left = Store.now.openUntil.getValue(Catalog.key(t.member)) - now
        if (left <= MIN && left + delta > MIN) overlay.notice("1 minute left in ${t.label}")
    }

    private fun hears(g: Group) = listening?.group == g.id

    private fun isPlaying() = getSystemService(AudioManager::class.java).isMusicActive

    /**
     * What could be playing here, or null while the user is choosing something or is in an endless feed. Windows can be
     * unreadable for a moment, for example while the video turns to full screen, so the last page counts a little longer.
     */
    private fun pageOf(t: Target, clock: Long): String? {
        val page = when {
            t.feed || Catalog.isScrolling(t.member) -> null
            t.browser != null -> lastUrl[t.browser]?.let { if ("/watch" in it) "${t.member}/watch" else it }
            t.member == Catalog.YOUTUBE -> if (feedOpen(t.member) || browsingYouTube()) null else t.member
            else -> t.member
        }
        if (page != null) lastPage = page to clock
        return page ?: lastPage?.takeIf { clock - it.second < 4000 && !feedOpen(t.member) }?.first
    }

    private fun feedOpen(pkg: String) = Catalog.feeds.any { it.app == pkg && isOpen(it) }

    /**
     * True when YouTube shows its lists and not the page of a video. YouTube can rename its views, so their absence means
     * something only after they were seen once. When in doubt, do not interrupt.
     */
    private fun browsingYouTube(): Boolean {
        val watching = watching()
        if (watching) knowsWatchPage = true
        return knowsWatchPage && !watching
    }

    private fun watching() = roots(Catalog.YOUTUBE).any { root ->
        Catalog.watchViews.any { id -> root.findAccessibilityNodeInfosByViewId("${Catalog.YOUTUBE}:id/$id").any { it.isVisibleToUser } }
    }

    private fun seen(t: Target, day: Long) =
        Devices.seen(Catalog.service(this, t.member), t.group, Store.now.stat(t.group.id, day), Store.now.other, day) { Catalog.service(this, it) }

    private fun showPause(t: Target, v: Verdict.Pause, day: Long) {
        pausedGroup = t.group.id
        val g = t.group
        overlay.show(
            Cover.Pause(g, Catalog.service(this, t.member), v.seconds, Store.now.stat(g.id, day), g.limitFor(Store.isWeekend()), seen(t, day)),
            onLeave = { walkedAway(); leave(t) },
            onGo = {
                pausedGroup = null
                Store.update { s ->
                    s.with(g.id, day, Engine.enter(g, s.rt(g.id), s.stat(g.id, day), System.currentTimeMillis()))
                }
                overlay.hide()
                soon()
            },
        )
    }

    private fun showBlocked(t: Target, v: Verdict.Blocked, day: Long) {
        pausedGroup = null
        val g = t.group
        overlay.show(
            Cover.Blocked(g, t.label, v.reason, v.until, Engine.canExtend(g, Store.now.stat(g.id, day)), Store.now.why, Store.now.alternatives,
                Catalog.key(t.member).takeIf { Engine.canNeed(g, it) }?.let { Catalog.service(this, t.member) }, Store.now.stat(g.id, day).neededMs / MIN, seen(t, day)),
            onLeave = { leave(t) },
            onNeed = { m ->
                Store.update { s -> s.copy(openUntil = s.openUntil + (Catalog.key(t.member) to System.currentTimeMillis() + m * MIN)) }
                overlay.hide()
                soon()
            },
            onGo = {
                Store.update { s -> s.with(g.id, day, Engine.extend(s.rt(g.id), s.stat(g.id, day), System.currentTimeMillis())) }
                overlay.hide()
                soon()
            },
        )
    }

    private fun walkedAway() {
        val id = pausedGroup ?: return
        pausedGroup = null
        val day = Store.today()
        Store.update { s -> s.stat(id, day).let { s.with(id, day, s.rt(id) to it.copy(walkedAway = it.walkedAway + 1)) } }
    }

    /** Keeps the cover up until the app behind it is really gone, so it never flashes back. */
    private fun leave(t: Target) {
        leavingUntil = SystemClock.elapsedRealtime() + 2000
        // From a website, open an empty page: the rest of the browser stays usable.
        val opened = t.browser != null && runCatching {
            startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("about:blank")).setPackage(t.browser)
                    .putExtra(Browser.EXTRA_APPLICATION_ID, packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
        // From Reels or Shorts, step back into the rest of the app. Home follows if that was not enough.
        if (!opened) performGlobalAction(if (t.feed) GLOBAL_ACTION_BACK else GLOBAL_ACTION_HOME)
        soon(150)
    }

    /** Apps on screen, including both halves of a split screen. Floating video is not included. */
    private fun visiblePackages(): Set<String> = windows
        .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && !it.isInPictureInPictureMode }
        .mapNotNull { it.root?.packageName?.toString() }.toSet()

    private fun targetsIn(pkg: String): List<Target> {
        val groups = Store.now.groups
        if (pkg in Catalog.browsers) {
            val url = urlIn(pkg)
            val host = Hosts.parse(url) ?: return emptyList()
            return groups.mapNotNull { g ->
                g.sites.find { s -> Catalog.feed(s)?.matchesUrl(url) ?: Hosts.matches(host, s) }?.let { Target(g, Catalog.feed(it)?.name ?: it, it, pkg) }
            }
        }
        val feed = Catalog.feeds.find { it.app == pkg }?.takeIf { watchesFeedIn(pkg) && isOpen(it) }
        val inFeed = groups.filter { feed != null && feed.key in it.sites && pkg !in it.apps }.map { Target(it, feed!!.name, feed.key, null, feed = true) }
        val hits = groups.filter { pkg in it.apps }
        if (hits.isEmpty()) return inFeed
        val label = runCatching { packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)
        return hits.map { Target(it, label, pkg, null) } + inFeed
    }

    private fun watchesFeedIn(pkg: String) = Catalog.feeds.any { f -> f.app == pkg && Store.now.groups.any { f.key in it.sites } }

    private fun roots(pkg: String) = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .mapNotNull { it.root }.filter { it.packageName == pkg }

    /** Looks only for the feed's own view ids, never at what is in them. */
    private fun isOpen(f: Feed): Boolean = roots(f.app!!).any { root ->
        fun has(id: String, selected: Boolean) = root.findAccessibilityNodeInfosByViewId("${f.app}:id/$id")
            .any { it.isVisibleToUser && (!selected || it.isSelected) }
        f.views.any { has(it, false) } || f.tabs.any { has(it, true) }
    }

    /** The text of the address bar. The bar hides while scrolling, so the last one seen is kept. */
    private fun urlIn(pkg: String): String? {
        // A browser popup is a window of its own, so look through all of them.
        val roots = roots(pkg)
        fun find(id: String) = roots.firstNotNullOfOrNull { it.findAccessibilityNodeInfosByViewId("$pkg:id/$id").firstOrNull() }
        val bar = find(Catalog.browsers.getValue(pkg))
        when {
            bar == null -> if (find("search_box_text") != null) lastUrl[pkg] = null
            bar.isFocused -> {} // Being typed in: not a page yet.
            else -> lastUrl[pkg] = bar.text?.toString()
        }
        return lastUrl[pkg]
    }
}
