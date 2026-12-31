package com.dk.enough

import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** One stretch of using one app. */
data class Visit(val pkg: String, val start: Long, val end: Long) { val ms get() = end - start }

enum class Mark { OPEN, CLOSE, SCREEN_OFF, UNLOCK }
data class PhoneEvent(val at: Long, val mark: Mark, val pkg: String)

/** The last week of the whole phone, from Android's own log. */
data class PhoneWeek(val days: Double, val visits: List<Visit>, val unlocks: Int, val labels: Map<String, String>, val kinds: Map<String, Kind>) {
    fun perDay(pkg: String) = (visits.filter { it.pkg == pkg }.sumOf { it.ms } / days).toLong()
    val totalPerDay get() = (visits.sumOf { it.ms } / days).toLong()
    val top get() = visits.groupBy { it.pkg }.mapValues { (_, v) -> (v.sumOf { it.ms } / days).toLong() }
        
        // System parts without a readable name count toward the total but are not listed.
        .filter { (p, ms) -> ms >= MIN && labels[p] != p }.toList().sortedByDescending { it.second }
}

data class Insight(val title: String, val body: String)

/** Turns raw use into a few plain findings. Pure, so each threshold can be tested. */
object Insights {
    /** Moving between screens of one app is one visit, so gaps under 30 seconds are joined. */
    fun visits(events: List<PhoneEvent>, now: Long): List<Visit> {
        val open = mutableMapOf<String, Long>()
        val raw = mutableListOf<Visit>()
        fun close(pkg: String, at: Long) { open.remove(pkg)?.let { if (at > it) raw += Visit(pkg, it, at) } }
        for (e in events.sortedBy { it.at }) when (e.mark) {
            Mark.OPEN -> { (open.keys - e.pkg).toList().forEach { close(it, e.at) }; open.putIfAbsent(e.pkg, e.at) }
            Mark.CLOSE -> close(e.pkg, e.at)
            Mark.SCREEN_OFF -> open.keys.toList().forEach { close(it, e.at) }
            Mark.UNLOCK -> {}
        }
        open.keys.toList().forEach { close(it, now) }
        val out = mutableListOf<Visit>()
        val last = mutableMapOf<String, Int>()
        for (v in raw.sortedBy { it.start }) {
            val i = last[v.pkg]
            if (i != null && v.start - out[i].end < 30_000) out[i] = out[i].copy(end = v.end)
            else { last[v.pkg] = out.size; out += v }
        }
        return out
    }

    /** Milliseconds in each hour of the day, splitting visits that cross an hour. */
    fun byHour(visits: List<Visit>, zone: ZoneId): LongArray {
        val h = LongArray(24)
        for (v in visits) {
            var t = v.start
            while (t < v.end) {
                val z = Instant.ofEpochMilli(t).atZone(zone)
                val next = minOf(v.end, z.toLocalDate().atTime(z.hour, 0).atZone(zone).plusHours(1).toInstant().toEpochMilli().coerceAtLeast(t + 1))
                h[z.hour] += next - t
                t = next
            }
        }
        return h
    }

    /** First hour of the busiest three in a row, going past midnight if needed, and its share. */
    fun peak(h: LongArray): Pair<Int, Double>? {
        val sum = h.sum().takeIf { it > 0 } ?: return null
        val at = (0..23).maxBy { s -> (0..2).sumOf { h[(s + it) % 24] } }
        return at to (0..2).sumOf { h[(at + it) % 24] } / sum.toDouble()
    }

    fun find(s: State, today: Long, phone: PhoneWeek?, hours: LongArray, services: List<Both> = emptyList(), name: (String) -> String): List<Insight> {
        val out = mutableListOf<Insight>()
        val limited = s.groups.flatMap { it.apps }.toSet()
        val week = s.groups.associateWith { g -> (today - 6..today).map { s.stat(g.id, it) } }
        val all = week.values.flatten()

        week.forEach { (g, d) ->
            val extra = d.sumOf { it.extensions }
            if (extra >= 3) out += Insight("${g.name} may be too tight",
                "You took extra time $extra times this week. A slightly higher limit you keep works better than one you fight.")
        }
        phone?.top?.firstOrNull { (p, ms) -> p !in limited && ms >= 20 * MIN && phone.kinds[p] != Kind.OTHER }?.let { (p, ms) ->
            out += Insight("${name(p)} has no limit", "It takes ${minutes(ms)} a day. You can add it to a group.")
        }
        val total = hours.sum()
        if (total >= 60 * MIN) {
            val late = hours[23] + (0..3).sumOf { hours[it] }
            if (late >= total * 0.2) out += Insight("${percent(late, total)} of it is late at night",
                "That is between 23:00 and 04:00. Quiet hours can protect your sleep.")
            peak(hours)?.let { (at, share) ->
                if (share >= 0.35) out += Insight("Your busiest time is ${clock(at * 60)} to ${clock((at + 3) % 24 * 60)}",
                    "${(share * 100).roundToInt()}% of your limited time falls in these three hours. Plan something else for then.")
            }
        }
        val seen = phone?.visits.orEmpty().filter { it.pkg in limited }
        val short = seen.count { it.ms < MIN }
        if (seen.size >= 20 && short >= seen.size * 0.4) out += Insight("Many quick checks",
            "$short of ${seen.size} visits to your limited apps lasted under a minute. That is usually habit, not need.")
        val pcDays = (today - 6..today).mapNotNull { s.other?.days?.get(it) }
        val away = all.sumOf { it.walkedAway } + pcDays.sumOf { it.away }
        val asked = away + all.sumOf { it.opens } + pcDays.sumOf { it.opens }
        if (asked >= 10 && away >= asked * 0.2) out += Insight("The pause is working",
            "You turned back $away of $asked times when Enough asked what you came for.")
        val sum = services.sumOf { it.total }
        if (sum >= 60 * MIN) {
            services.maxBy { it.total }.let {
                if (services.size >= 2 && it.total >= sum / 2) out += Insight("${it.name} is most of it",
                    "${percent(it.total, sum)} of your limited time. Cutting this one matters most.")
            }
            val pc = services.sumOf { it.pc }
            if (pc > 0 && maxOf(pc, sum - pc) >= sum * 0.65) out += Insight("Most of it is on your ${if (pc * 2 > sum) "PC" else "phone"}",
                "${percent(maxOf(pc, sum - pc), sum)} of your limited time. That is the place to be stricter.")
        }
        return out.take(4)
    }

    private fun percent(a: Long, b: Long) = "${(100.0 * a / b).roundToInt()}%"
}

/** The report for an AI assistant, and the same days as a spreadsheet. */
object Report {
    private val dayName = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd EEE", java.util.Locale.ENGLISH)
    private fun date(day: Long) = java.time.LocalDate.ofEpochDay(day).format(dayName)
    private fun limit(m: Int) = if (m == 0) "none" else "$m min"

    fun text(s: State, today: Long, phone: PhoneWeek?, hours: LongArray, name: (String) -> String) = buildString {
        appendLine("I use an Android app called Enough to spend less time on distracting apps and websites. Below is my data.")
        appendLine("Please: 1) tell me the 3 most important patterns, 2) say what probably triggers my use, 3) suggest one small change for next week, with exact limits I can enter. Be honest where the data is too thin to say, and ask me questions if that helps.")
        if (s.why.isNotBlank()) appendLine("\nWhat I want the time for: ${s.why}")
        appendLine("\n## My limits")
        s.groups.forEach { g ->
            appendLine("- ${g.name}: ${(g.apps + g.sites).joinToString { name(it) }}")
            if (g.always) appendLine("  Always blocked, ${g.strictness.name.lowercase()}") else appendLine("  Daily ${limit(g.dailyMin)}, weekend ${limit(g.weekendMin)}, in one go ${limit(g.straightMin)}" +
                (if (g.straightMin > 0) " then a ${g.breakMin} min break" else "") + ", pause ${g.pauseSec} s, ${g.strictness.name.lowercase()}" +
                if (g.quietOn) ", blocked ${clock(g.quietStart)} to ${clock(g.quietEnd)}" else "")
            s.days[g.id].orEmpty().filterKeys { it >= today - 29 }.values.sumOf { it.neededMs }.takeIf { it >= MIN }?.let { appendLine("  Opened when needed during a block (${g.easy.joinToString()}): ${it / MIN} min, not in the minutes per day below") }
            s.baseline[g.id]?.let { appendLine("  Before Enough: ${it / MIN} min a day (apps only)") }
        }
        val rows = rows(s, today - 29)
        if (rows.isNotEmpty()) {
            appendLine("\n## Per day, last 30 days (a day starts at 04:00; today is not finished)")
            appendLine("date | group | minutes | opened | turned back at the pause | forced breaks | extra time taken | limit")
            rows.forEach { (d, g, x) -> appendLine("${date(d)} | ${g.name} | ${x.usedMs / MIN} | ${x.opens} | ${x.walkedAway} | ${x.breaks} | ${x.extensions} | ${limit(x.limitMin)}") }
            val by = rows.flatMap { it.third.by.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }.filterValues { it >= MIN }
            if (by.isNotEmpty()) {
                appendLine("\n## Minutes per limited app or website, same days")
                val opened = rows.flatMap { it.third.openBy.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
                by.toList().sortedByDescending { it.second }.forEach { (m, ms) -> appendLine("- ${name(m)}: ${ms / MIN}" + (opened[m]?.let { ", opened $it times" } ?: "")) }
            }
        }
        if (hours.sum() >= MIN) {
            appendLine("\n## Limited apps by hour of day, total minutes, last 7 days")
            appendLine(hours.withIndex().filter { it.value >= MIN }.joinToString { "${clock(it.index * 60)}=${it.value / MIN}" })
        }
        s.other?.let { pc ->
            val rows = pc.days.filter { it.key >= today - 29 && it.value.total >= MIN }.toSortedMap()
            if (rows.isNotEmpty()) appendLine("\n## On my PC as well, minutes per day (not included above)")
            rows.forEach { (d, x) -> appendLine("${date(d)}: ${x.total / MIN}, of which ${x.by.filterValues { it >= MIN }.toList().sortedByDescending { it.second }.joinToString { "${it.first} ${it.second / MIN}" + (x.openBy[it.first]?.let { n -> " (opened $n times)" } ?: "") }}") }
        }
        phone?.let { p ->
            appendLine("\n## Whole phone, average per day over ${"%.1f".format(java.util.Locale.ENGLISH, p.days)} days")
            appendLine("Screen time ${p.totalPerDay / MIN} min, ${(p.unlocks / p.days).roundToInt()} unlocks")
            p.top.take(10).forEach { (a, ms) -> appendLine("- ${name(a)}: ${ms / MIN} min") }
        }
    }.trim()

    fun csv(s: State): String = (listOf("date,group,minutes,opened,turned_back,breaks,extensions,limit_min") + rows(s, 0).map { (d, g, x) ->
        // A leading = + - or @ would run as a formula in a spreadsheet.
        val safe = if (g.name.firstOrNull() in setOf('=', '+', '-', '@')) "'${g.name}" else g.name
        "${java.time.LocalDate.ofEpochDay(d)},\"${safe.replace("\"", "\"\"")}\",${x.usedMs / MIN},${x.opens},${x.walkedAway},${x.breaks},${x.extensions},${x.limitMin}"
    }).joinToString("\n")

    private fun rows(s: State, from: Long) = s.groups.flatMap { g -> s.days[g.id].orEmpty().filterKeys { it >= from }.map { (d, x) -> Triple(d, g, x) } }
        .sortedWith(compareBy({ it.first }, { it.second.name }))
}
