package com.dk.enough

import org.json.JSONObject
import java.security.SecureRandom
import java.time.LocalDate
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// The same format as Devices.cs in the Windows app. Change them in both places.

/** One day of limited apps and sites on one device. [by] uses names like "Instagram", so an app and its website add up. */
data class DayUse(val by: Map<String, Long> = emptyMap(), val hours: Map<Int, Long> = emptyMap(), val opens: Int = 0, val away: Int = 0,
    /** Times each was opened, with the same names. Missing from versions before 0.6. */
    val openBy: Map<String, Int> = emptyMap()) {
    val total get() = by.values.sum()
}

/** What one device shares with the other. */
data class Device(val name: String, val at: Long, val days: Map<Long, DayUse>) {
    fun day(d: Long) = days[d] ?: DayUse()

    fun encode(): JSONObject = JSONObject().put("v", 1).put("name", name).put("at", at).put("days", JSONObject().apply {
        days.forEach { (d, x) ->
            put(LocalDate.ofEpochDay(d).toString(), JSONObject().put("by", JSONObject(x.by))
                .put("hours", JSONObject(x.hours.mapKeys { it.key.toString() })).put("opens", x.opens).put("away", x.away).put("openBy", JSONObject(x.openBy)))
        }
    })

    companion object {
        fun decode(o: JSONObject): Device {
            fun longs(j: JSONObject) = j.keys().asSequence().associateWith { j.getLong(it) }
            val days = o.getJSONObject("days")
            return Device(o.getString("name"), o.getLong("at"), days.keys().asSequence().associate { d ->
                val x = days.getJSONObject(d)
                LocalDate.parse(d).toEpochDay() to DayUse(longs(x.getJSONObject("by")),
                    longs(x.getJSONObject("hours")).mapKeys { it.key.toInt() }, x.getInt("opens"), x.getInt("away"),
                    x.optJSONObject("openBy")?.let(::longs).orEmpty().mapValues { it.value.toInt() })
            })
        }
    }
}

/** Time in one app or website on both devices, and how often it was opened on them together. */
data class Both(val name: String, val phone: Long, val pc: Long, val opens: Int = 0) { val total get() = phone + pc }

/** What the cover says about today: one app, and its whole group, on both devices. [otherAt] is when the other device was last heard, or null. */
data class Seen(val name: String, val opens: Int, val ms: Long, val groupMs: Long, val otherAt: Long?) {
    /** Before 0.6 the time of an app was counted but not its opens. */
    val opened get() = if (opens > 0) times(opens) else if (ms > 0) "at least once" else "first time"
}

object Devices {
    fun seen(name: String, g: Group, stat: DayStat, other: Device?, day: Long, label: (String) -> String): Seen {
        val there = other?.day(day) ?: DayUse()
        val names = (g.apps + g.sites + stat.by.keys).map(label).toSet()
        return Seen(name,
            stat.openBy.filterKeys { label(it) == name }.values.sum() + (there.openBy[name] ?: 0),
            stat.by.filterKeys { label(it) == name }.values.sum() + (there.by[name] ?: 0),
            stat.by.values.sum() + there.by.filterKeys { it in names }.values.sum(), other?.at)
    }

    fun mine(s: State, name: String, now: Long, from: Long, label: (String) -> String): Device {
        val days = s.days.values.flatMap { it.keys }.filter { it >= from }.toSet()
        return Device(name, now, days.associateWith { d ->
            val stats = s.days.values.mapNotNull { it[d] }
            // Something in two groups is counted by both, but it was used once.
            val by = mutableMapOf<String, Long>()
            stats.forEach { x -> x.by.forEach { (m, ms) -> by[m] = maxOf(by[m] ?: 0, ms) } }
            val openBy = mutableMapOf<String, Int>()
            stats.forEach { x -> x.openBy.forEach { (m, n) -> openBy[m] = maxOf(openBy[m] ?: 0, n) } }
            val hours = mutableMapOf<Int, Long>()
            stats.forEach { x -> x.hours.forEach { (h, ms) -> hours.merge(h, ms, Long::plus) } }
            DayUse(by.entries.groupBy({ label(it.key) }, { it.value }).mapValues { it.value.sum() }, hours, stats.sumOf { it.opens }, stats.sumOf { it.walkedAway },
                openBy.entries.groupBy({ label(it.key) }, { it.value }).mapValues { it.value.sum() })
        })
    }

    /** One group's day on this device, app by app: name, time and times opened. */
    fun apps(stat: DayStat, label: (String) -> String): List<Triple<String, Long, Int>> = (stat.by.keys + stat.openBy.keys).groupBy(label)
        .map { (n, m) -> Triple(n, m.sumOf { stat.by[it] ?: 0 }, m.sumOf { stat.openBy[it] ?: 0 }) }
        .filter { it.second >= MIN || it.third > 0 }.sortedByDescending { it.second }

    /** Most used first. Under a minute in all is left out, unless it was opened. */
    fun services(phone: Device?, pc: Device?, days: LongRange): List<Both> {
        fun sum(d: Device?) = days.flatMap { d?.day(it)?.by?.entries.orEmpty() }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
        val a = sum(phone); val b = sum(pc)
        val n = days.flatMap { d -> listOfNotNull(phone, pc).flatMap { it.day(d).openBy.entries } }.groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
        return (a.keys + b.keys + n.keys).map { Both(it, a[it] ?: 0, b[it] ?: 0, n[it] ?: 0) }.filter { it.total >= MIN || it.opens > 0 }.sortedByDescending { it.total }
    }

    /** Change in time a day against the week before, or null with fewer than 3 full days on either side. Today is not finished, so it is left out. */
    fun change(devices: List<Device>, today: Long): Double? {
        // A device that was added this week would look like an increase, so only those with history count.
        val old = devices.filter { d -> d.days.keys.any { it <= today - 10 } }
        val first = old.minOfOrNull { it.days.keys.min() } ?: return null
        fun average(r: LongRange) = r.filter { it >= first }.takeIf { it.size >= 3 }?.let { days -> days.sumOf { d -> old.sumOf { it.day(d).total } } / days.size.toDouble() }
        val before = average(today - 13..today - 7) ?: return null
        val now = average(today - 6..today - 1) ?: return null
        return if (before < MIN) null else now / before - 1
    }
}

/** The locked messages between the phone and the PC. The code shown on the phone is the only key, and it is never sent. */
object Wire {
    const val PORT = 47823
    const val MAX = 2_000_000
    private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789" // No I, O, 0 or 1.
    private val random = SecureRandom()

    fun newCode() = (1..12).map { LETTERS[random.nextInt(LETTERS.length)] }.joinToString("")

    fun key(code: String): ByteArray = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(PBEKeySpec(code.toCharArray(), "enough-link-1".toByteArray(), 200_000, 256)).encoded

    fun seal(key: ByteArray, text: String, about: ByteArray): ByteArray {
        val nonce = ByteArray(12).also(random::nextBytes)
        return nonce + cipher(Cipher.ENCRYPT_MODE, key, nonce, about).doFinal(text.toByteArray())
    }

    /** Throws when the key is wrong or anything was changed on the way. */
    fun open(key: ByteArray, box: ByteArray, about: ByteArray): String =
        String(cipher(Cipher.DECRYPT_MODE, key, box.copyOf(12), about).doFinal(box, 12, box.size - 12))

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, about: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)); updateAAD(about)
    }

    /** Ties an answer to its question, so an old answer cannot be used again. */
    fun answerTo(question: ByteArray) = "phone".toByteArray() + question.copyOf(12)
    val asking = "pc".toByteArray()
}
