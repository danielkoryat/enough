package com.dk.enough

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import android.view.inputmethod.InputMethodManager

enum class Kind(val label: String) { SOCIAL("Social"), VIDEO("Video"), GAMES("Games"), OTHER("Other") }

/** A service that exists both as an app and as a website, so both can be limited together. */
data class Known(val name: String, val kind: Kind, val apps: List<String>, val sites: List<String>)

data class InstalledApp(val pkg: String, val label: String, val kind: Kind, val perDayMs: Long)

object Catalog {
    val known = listOf(
        Known("Instagram", Kind.SOCIAL, listOf("com.instagram.android", "com.instagram.lite"), listOf("instagram.com")),
        Known("Facebook", Kind.SOCIAL, listOf("com.facebook.katana", "com.facebook.lite"), listOf("facebook.com", "fb.watch")),
        Known("TikTok", Kind.VIDEO, listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go"), listOf("tiktok.com")),
        Known("LinkedIn", Kind.SOCIAL, listOf("com.linkedin.android"), listOf("linkedin.com")),
        Known("X", Kind.SOCIAL, listOf("com.twitter.android"), listOf("x.com", "twitter.com")),
        Known("YouTube", Kind.VIDEO, listOf("com.google.android.youtube"), listOf("youtube.com")),
        Known("Reddit", Kind.SOCIAL, listOf("com.reddit.frontpage"), listOf("reddit.com")),
        Known("Snapchat", Kind.SOCIAL, listOf("com.snapchat.android"), listOf("snapchat.com")),
        Known("Threads", Kind.SOCIAL, listOf("com.instagram.barcelona"), listOf("threads.net", "threads.com")),
        Known("Pinterest", Kind.SOCIAL, listOf("com.pinterest"), listOf("pinterest.com")),
        Known("Twitch", Kind.VIDEO, listOf("tv.twitch.android.app"), listOf("twitch.tv")),
        Known("Netflix", Kind.VIDEO, listOf("com.netflix.mediaclient"), listOf("netflix.com")),
        Known("Discord", Kind.SOCIAL, listOf("com.discord"), listOf("discord.com")),
    )

    private val reels = Regex("(^|/)reels?(/|$)")
    /** View ids as documented by the open-source blockers sin-shorts and feed-exit (MIT). They can change with app updates. */
    val feeds = listOf(
        Feed("feed:instagram", "Instagram Reels", "Instagram", "com.instagram.android", listOf("clips_viewer_view_pager"), listOf("clips_tab"), "instagram.com", reels),
        Feed("feed:youtube", "YouTube Shorts", "YouTube", "com.google.android.youtube",
            listOf("reel_recycler", "reel_watch_player", "reel_watch_fragment_root"), emptyList(), "youtube.com", Regex("(^|/)shorts(/|$)")),
        Feed("feed:facebook", "Facebook Reels (website)", "Facebook", null, emptyList(), emptyList(), "facebook.com", reels),
    )

    const val YOUTUBE = "com.google.android.youtube"
    /** View ids that are on screen only on the page of a normal YouTube video. */
    val watchViews = listOf("watch_player", "watch_panel")

    private val scrolling = setOf("Facebook", "Instagram", "LinkedIn", "X", "TikTok", "Reddit", "Threads", "Pinterest", "Snapchat")

    /** Places made for scrolling. Their clips have sound too, but that is not listening, so limits never wait there. */
    fun isScrolling(member: String) = feed(member) != null || known.any { it.name in scrolling && (member in it.apps || member in it.sites) }

    fun feed(key: String) = feeds.find { it.key == key }

    /** Which kind of group a website or feed belongs in. */
    fun siteKind(site: String): Kind = known.find { site in it.sites || it.name == feed(site)?.service }?.kind ?: Kind.OTHER

    fun of(pkg: String) = known.find { pkg in it.apps }

    /** Browser package to the view id of its address bar. */
    val browsers = mapOf(
        "com.android.chrome" to "url_bar",
        "com.chrome.beta" to "url_bar",
        "com.brave.browser" to "url_bar",
        "com.microsoft.emmx" to "url_bar",
        "com.vivaldi.browser" to "url_bar",
        "com.sec.android.app.sbrowser" to "location_bar_edit_text",
        "org.mozilla.firefox" to "mozac_browser_toolbar_url_view",
        "com.opera.browser" to "url_field",
        "com.duckduckgo.mobile.android" to "omnibarTextInput",
    )

    /** Things that must never be blocked: phone, messages, settings, launcher, keyboard, browsers. */
    private fun offLimits(c: Context): Set<String> {
        val pm = c.packageManager
        val homes = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
        val keyboards = c.getSystemService(InputMethodManager::class.java).inputMethodList.map { it.packageName }
        return homes.map { it.activityInfo.packageName }.toSet() + keyboards + browsers.keys + listOfNotNull(
            c.packageName, "com.android.settings", "com.android.systemui",
            c.getSystemService(TelecomManager::class.java)?.defaultDialerPackage,
            Telephony.Sms.getDefaultSmsPackage(c),
        )
    }

    fun installed(c: Context): List<InstalledApp> {
        val pm = c.packageManager
        val skip = offLimits(c)
        val use = averageDailyUse(c)
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }
            .filter { it.packageName !in skip }
            .map { InstalledApp(it.packageName, pm.getApplicationLabel(it).toString(), kindOf(it), use[it.packageName] ?: 0) }
            .sortedWith(compareByDescending<InstalledApp> { it.perDayMs / MIN }.thenByDescending { it.kind != Kind.OTHER }.thenBy { it.label.lowercase() })
    }

    private fun kindOf(a: ApplicationInfo) = of(a.packageName)?.kind ?: when (a.category) {
        ApplicationInfo.CATEGORY_GAME -> Kind.GAMES
        ApplicationInfo.CATEGORY_SOCIAL -> Kind.SOCIAL
        ApplicationInfo.CATEGORY_VIDEO -> Kind.VIDEO
        else -> Kind.OTHER
    }

    fun hasUsageAccess(c: Context): Boolean =
        c.getSystemService(AppOpsManager::class.java)
            .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED

    /** Average ms per day over the last 7 days, from Android's own records. Empty without access. */
    fun averageDailyUse(c: Context): Map<String, Long> {
        if (!hasUsageAccess(c)) return emptyMap()
        val end = System.currentTimeMillis()
        val start = end - 7 * 24 * 60 * MIN
        val rows = c.getSystemService(UsageStatsManager::class.java)
            .queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end).orEmpty()
        if (rows.isEmpty()) return emptyMap()
        // A phone with less than a week of history is averaged over the days it has.
        val days = ((end - maxOf(start, rows.minOf { it.firstTimeStamp })) / (24.0 * 60 * MIN)).coerceIn(1.0, 7.0)
        return rows.groupBy { it.packageName }.mapValues { (_, r) -> (r.sumOf { it.totalTimeInForeground } / days).toLong() }
    }

    /** One name for a service's app and its website, so they add up. */
    fun service(c: Context, member: String): String = key(member).let { if (it == member) label(c, it) else it }

    /** The same for an app and its website: the service's name, or the app or site itself when it is not a known service. */
    fun key(member: String): String = known.find { member in it.apps || member in it.sites }?.name ?: member

    fun label(c: Context, member: String): String =
        runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(member, 0)).toString() } }.getOrNull()
            ?: feed(member)?.name ?: of(member)?.name ?: member

    /** The last 7 days of the whole phone. Null without usage access. Slow: call off the main thread. */
    fun phoneWeek(c: Context): PhoneWeek? {
        if (!hasUsageAccess(c)) return null
        val now = System.currentTimeMillis()
        val log = c.getSystemService(UsageStatsManager::class.java).queryEvents(now - 7 * 24 * 60 * MIN, now) ?: return null
        val e = UsageEvents.Event()
        val events = mutableListOf<PhoneEvent>()
        while (log.hasNextEvent()) {
            log.getNextEvent(e)
            val mark = when (e.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> Mark.OPEN
                UsageEvents.Event.ACTIVITY_PAUSED -> Mark.CLOSE
                UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.DEVICE_SHUTDOWN -> Mark.SCREEN_OFF
                UsageEvents.Event.KEYGUARD_HIDDEN -> Mark.UNLOCK
                else -> continue
            }
            events += PhoneEvent(e.timeStamp, mark, e.packageName.orEmpty())
        }
        if (events.isEmpty()) return null
        // The home screen is not something you spend time in.
        val homes = c.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet() - "com.android.settings" + setOf("com.android.systemui", "com.android.intentresolver", "android")
        val visits = Insights.visits(events, now).filter { it.pkg !in homes }
        val pkgs = visits.map { it.pkg }.toSet()
        return PhoneWeek(
            days = ((now - events.minOf { it.at }) / (24.0 * 60 * MIN)).coerceIn(1.0, 7.0), visits = visits,
            unlocks = events.count { it.mark == Mark.UNLOCK }, labels = pkgs.associateWith { label(c, it) },
            kinds = pkgs.associateWith { p -> runCatching { kindOf(c.packageManager.getApplicationInfo(p, 0)) }.getOrDefault(Kind.OTHER) },
        )
    }

    /** Android 17 can have its own pause before opening an app, called Pause Point. */
    val mayHavePausePoint = Build.VERSION.SDK_INT >= 37

    fun serviceOn(c: Context): Boolean =
        Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.any { it.startsWith(c.packageName + "/") } == true
}
