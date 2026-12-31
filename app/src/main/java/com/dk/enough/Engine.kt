package com.dk.enough

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** How hard it is to get more time, or to loosen a rule, in the heat of the moment. */
enum class Strictness { GENTLE, FIRM, STRICT }

/** Apps and websites that share one time budget, so hopping between them does not help. */
data class Group(
    val id: String,
    val name: String,
    val apps: Set<String> = emptySet(),
    val sites: Set<String> = emptySet(),
    val dailyMin: Int = 45,          // 0 = no daily limit
    val weekendMin: Int = 45,        // 0 = no daily limit on weekends
    val straightMin: Int = 10,       // 0 = no straight-use limit
    val breakMin: Int = 10,
    val pauseSec: Int = 6,           // 0 = no pause before opening
    val always: Boolean = false,     // blocked at all times; the time rules do not matter then
    /** Never covered in the middle of something that is playing. See [Listening]. */
    val listen: Boolean = true,
    /** Services or apps that can still be opened for a few minutes while blocked, see [Engine.isNeeded]. */
    val easy: Set<String> = setOf("LinkedIn"),
    val quietOn: Boolean = false,
    val quietStart: Int = 22 * 60 + 30, // minute of day
    val quietEnd: Int = 7 * 60,
    val quietDays: Set<Int> = (1..7).toSet(), // ISO day on which the window starts
    val strictness: Strictness = Strictness.FIRM,
    val createdAt: Long = 0,
    val limitChangedDay: Long = 0,
) {
    fun limitFor(weekend: Boolean) = if (weekend) weekendMin else dailyMin
}

/** Live state of one group. */
data class Runtime(
    val sessionMs: Long = 0,
    val lastSeenAt: Long = 0,
    val gateOpen: Boolean = false,
    val breakUntil: Long = 0,
    val passUntil: Long = 0,
)

data class DayStat(
    val usedMs: Long = 0,
    val opens: Int = 0,
    val walkedAway: Int = 0,
    val breaks: Int = 0,
    val extensions: Int = 0,
    val limitMin: Int = 0,
    /** Time per app package or website, and per hour of the day. */
    val by: Map<String, Long> = emptyMap(),
    val hours: Map<Int, Long> = emptyMap(),
    /** Time opened as needed during a block. It is in [by] and [hours], but not in [usedMs]. */
    val neededMs: Long = 0,
    /** Times each app or website was opened. [opens] is for the whole group and only sets the length of the pause. Counted since 0.6. */
    val openBy: Map<String, Int> = emptyMap(),
) {
    fun opened(member: String) = copy(openBy = openBy + (member to (openBy[member] ?: 0) + 1))

    fun plus(member: String, hour: Int, ms: Long) = copy(
        by = by + (member to (by[member] ?: 0) + ms), hours = hours + (hour to (hours[hour] ?: 0) + ms))

    val hitLimit get() = limitMin > 0 && usedMs >= limitMin * MIN
}

enum class Reason { ALWAYS, FOCUS, QUIET, DAILY, BREAK }

sealed interface Verdict {
    data object Allow : Verdict
    data class Pause(val seconds: Int) : Verdict
    data class Blocked(val reason: Reason, val until: Long) : Verdict
}

const val MIN = 60_000L

/** Tells when an app or website is opened, and not just still open or back after a moment away. */
class Visits {
    private val seen = mutableMapOf<String, Long>()

    fun starts(key: String, now: Long): Boolean {
        val last = seen.put(key, now)
        return last == null || now - last !in 0 until Engine.VISIT_GAP
    }
}

/** All the rules. No Android and no clock in here, so every rule can be tested. */
object Engine {
    /** Leaving for less than this counts as the same visit. */
    const val VISIT_GAP = 60_000L
    const val EXTENSION_MIN = 5
    /** A new day starts at 4:00, so late-night scrolling does not get a fresh budget at midnight. */
    const val DAY_START_HOUR = 4
    /** Mistakes made while first setting a group up can be fixed right away. */
    const val SETUP_GRACE = 60 * MIN

    fun day(now: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(now).atZone(zone).minusHours(DAY_START_HOUR.toLong()).toLocalDate().toEpochDay()

    fun dayStart(day: Long, zone: ZoneId): Long =
        LocalDate.ofEpochDay(day).atTime(DAY_START_HOUR, 0).atZone(zone).toInstant().toEpochMilli()

    /** When the current quiet window ends, or null if it is not quiet time. */
    fun quietUntil(g: Group, now: Long, zone: ZoneId): Long? {
        if (!g.quietOn || g.quietStart == g.quietEnd) return null
        val t = Instant.ofEpochMilli(now).atZone(zone)
        for (back in 0L..1L) {
            val startDay = t.toLocalDate().minusDays(back)
            if (startDay.dayOfWeek.value !in g.quietDays) continue
            val endDay = if (g.quietEnd > g.quietStart) startDay else startDay.plusDays(1)
            val start = startDay.atTime(minute(g.quietStart)).atZone(zone).toInstant().toEpochMilli()
            val end = endDay.atTime(minute(g.quietEnd)).atZone(zone).toInstant().toEpochMilli()
            if (now in start until end) return end
        }
        return null
    }

    private fun minute(m: Int) = LocalTime.of(m / 60, m % 60)

    /** True while the current visit is still going, including short trips out of the app. */
    fun inVisit(rt: Runtime, now: Long) = rt.gateOpen && now - rt.lastSeenAt in 0 until VISIT_GAP

    fun verdict(g: Group, rt: Runtime, stat: DayStat, now: Long, zone: ZoneId, weekend: Boolean, focusUntil: Long = 0, listening: Boolean = false): Verdict {
        if (now < rt.passUntil) return Verdict.Allow
        if (g.always) return Verdict.Blocked(Reason.ALWAYS, 0)
        if (now < focusUntil) return Verdict.Blocked(Reason.FOCUS, focusUntil)
        if (listening) return Verdict.Allow
        quietUntil(g, now, zone)?.let { return Verdict.Blocked(Reason.QUIET, it) }
        val limit = g.limitFor(weekend)
        if (limit > 0 && stat.usedMs >= limit * MIN)
            return Verdict.Blocked(Reason.DAILY, dayStart(day(now, zone) + 1, zone))
        if (now < rt.breakUntil) return Verdict.Blocked(Reason.BREAK, rt.breakUntil)
        if (g.pauseSec > 0 && !inVisit(rt, now)) return Verdict.Pause(pauseSeconds(g, stat))
        return Verdict.Allow
    }

    /** People get used to a fixed wait, so it grows by 2 s for each open after the fifth. */
    fun pauseSeconds(g: Group, stat: DayStat): Int =
        (g.pauseSec + 2 * (stat.opens - 5).coerceAtLeast(0)).coerceAtMost(maxOf(20, g.pauseSec))

    /** A new visit begins. The straight-use timer resets only after a real rest. */
    fun enter(g: Group, rt: Runtime, stat: DayStat, now: Long): Pair<Runtime, DayStat> {
        val away = now - rt.lastSeenAt
        val rested = rt.lastSeenAt == 0L || away >= g.breakMin * MIN
        return rt.copy(gateOpen = true, lastSeenAt = now, sessionMs = if (rested) 0 else rt.sessionMs) to
            stat.copy(opens = stat.opens + 1)
    }

    /** Adds [delta] ms of use, and starts a break when the straight-use limit is reached. While [listening] the break waits. */
    fun tick(g: Group, rt: Runtime, stat: DayStat, now: Long, delta: Long, weekend: Boolean, listening: Boolean = false): Pair<Runtime, DayStat> {
        val used = stat.copy(usedMs = stat.usedMs + delta, limitMin = g.limitFor(weekend))
        if (now < rt.passUntil) return rt.copy(lastSeenAt = now) to used
        val session = rt.sessionMs + delta
        if (!listening && g.straightMin > 0 && session >= g.straightMin * MIN)
            return rt.copy(sessionMs = 0, lastSeenAt = now, gateOpen = false, breakUntil = now + g.breakMin * MIN) to
                used.copy(breaks = used.breaks + 1)
        return rt.copy(sessionMs = session, lastSeenAt = now) to used
    }

    val NEED_MIN = listOf(5, 15, 30)

    fun canNeed(g: Group, key: String) = key in g.easy && !g.always

    /** True while the user has opened this one app or site as needed. The rest of the group stays blocked, and no limit is used. */
    fun isNeeded(g: Group, key: String, until: Long, now: Long) = now < until && canNeed(g, key)

    fun canExtend(g: Group, stat: DayStat) = when (g.strictness) {
        Strictness.GENTLE -> true
        Strictness.FIRM -> stat.extensions < 1
        Strictness.STRICT -> false
    }

    /** Five more minutes. A running break is pushed back by the same amount, not skipped. */
    fun extend(rt: Runtime, stat: DayStat, now: Long): Pair<Runtime, DayStat> {
        val ms = EXTENSION_MIN * MIN
        return rt.copy(
            passUntil = now + ms, gateOpen = true, lastSeenAt = now,
            breakUntil = if (rt.breakUntil > now) rt.breakUntil + ms else rt.breakUntil,
        ) to stat.copy(extensions = stat.extensions + 1)
    }

    /** Time left before something blocks this group, or null if nothing will. */
    fun remaining(g: Group, rt: Runtime, stat: DayStat, now: Long, weekend: Boolean): Long? {
        if (now < rt.passUntil) return rt.passUntil - now
        val limit = g.limitFor(weekend)
        return listOfNotNull(
            if (limit > 0) limit * MIN - stat.usedMs else null,
            if (g.straightMin > 0) g.straightMin * MIN - rt.sessionMs else null,
        ).minOrNull()?.coerceAtLeast(0)
    }

    /** True if any part of [new] gives more room than [old]. */
    fun isLooser(old: Group, new: Group): Boolean {
        if (new.always) return new.strictness < old.strictness || !new.apps.containsAll(old.apps) || !new.sites.containsAll(old.sites)
        if (old.always) return true
        fun limitUp(a: Int, b: Int) = a > 0 && (b == 0 || b > a)
        return limitUp(old.dailyMin, new.dailyMin) ||
            limitUp(old.weekendMin, new.weekendMin) ||
            limitUp(old.straightMin, new.straightMin) ||
            (old.straightMin > 0 && new.breakMin < old.breakMin) ||
            new.pauseSec < old.pauseSec || (new.listen && !old.listen) ||
            !old.easy.containsAll(new.easy) ||
            new.strictness < old.strictness ||
            !new.apps.containsAll(old.apps) || !new.sites.containsAll(old.sites) ||
            quietShrinks(old, new)
    }

    private fun quietShrinks(old: Group, new: Group): Boolean {
        if (!old.quietOn) return false
        val monday = LocalDate.of(2024, 1, 1).atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli()
        return (0 until 7 * 1440).any { m ->
            val t = monday + m * MIN
            quietUntil(old, t, ZoneId.of("UTC")) != null && quietUntil(new, t, ZoneId.of("UTC")) == null
        }
    }

    /** Whether a change has to wait until tomorrow. */
    fun mustWait(old: Group, new: Group?, now: Long): Boolean =
        old.strictness != Strictness.GENTLE && now - old.createdAt > SETUP_GRACE &&
            (new == null || isLooser(old, new))

    /**
     * A slightly lower daily limit once the current one has become easy: at least 5 full days on
     * this limit, with the limit reached on 2 of them at most.
     */
    fun lowerLimit(g: Group, stats: Map<Long, DayStat>, today: Long, zone: ZoneId): Int? {
        if (g.dailyMin < 15 || g.always) return null
        val from = maxOf(today - 7, day(g.createdAt, zone) + 1, g.limitChangedDay + 1)
        val days = (from until today).toList()
        if (days.size < 5 || days.count { stats[it]?.hitLimit == true } > 2) return null
        return ((g.dailyMin * 9 / 10) / 5 * 5).coerceAtLeast(10)
    }
}

/**
 * Something the user is listening to, such as a long video while washing the dishes. It starts only while the group is
 * allowed, so it cannot open a block, and then holds every limit back until the sound has really stopped.
 */
data class Listening(val group: String, val page: String, val heardAt: Long) {
    companion object {
        /** Long enough to pause, skip a part or answer someone. */
        const val REST = 5 * MIN

        /**
         * [allowed]: the group was not covered a moment ago. [page]: what is playing, or null while the user is browsing
         * or in an endless feed. [blocked]: a limit is being held back. Browsing ends the hold only then.
         */
        fun next(old: Listening?, g: Group, page: String?, playing: Boolean, allowed: Boolean, blocked: Boolean, now: Long): Listening? {
            val going = old?.takeIf { it.group == g.id && now - it.heardAt in 0 until REST }
            if (!g.listen || g.always) return null
            if (blocked && (page == null || going == null || page != going.page)) return null
            if (playing && page != null && (going != null || allowed)) return Listening(g.id, page, now)
            return going
        }
    }
}

/** An endless video feed inside an app, which can be limited while the rest of the app stays open. */
data class Feed(
    val key: String, val name: String, val service: String, val app: String?,
    /** View ids that are only on screen in the feed, and tab ids that count when selected. */
    val views: List<String>, val tabs: List<String>, val site: String, val path: Regex,
) {
    fun matchesUrl(url: String?): Boolean {
        val host = Hosts.parse(url) ?: return false
        return Hosts.matches(host, site) && path.containsMatchIn(url!!.lowercase().substringAfter(host, "").substringBefore('?'))
    }
}

object Hosts {
    /** Host from address-bar text, or null when the text is a search or a hint. */
    fun parse(text: String?): String? {
        val s = text?.trim()?.lowercase()?.filter { it != '\u200e' && it != '\u200f' } ?: return null
        val host = s.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').substringBefore(':')
        return host.takeIf { it.matches(Regex("[^\\s.]+(\\.[^\\s.]+)+")) }
    }

    fun matches(host: String, site: String) = host == site || host.endsWith(".$site")
}
