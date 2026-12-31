package com.dk.enough

import org.json.JSONArray
import org.json.JSONObject

/** A change that takes effect on [fromDay]. A null [group] means the group is deleted. */
data class Pending(val fromDay: Long, val group: Group?)

data class State(
    val onboarded: Boolean = false,
    val consent: Boolean = false,
    val why: String = "",
    val alternatives: List<String> = emptyList(),
    val groups: List<Group> = emptyList(),
    val pending: Map<String, Pending> = emptyMap(),
    val runtime: Map<String, Runtime> = emptyMap(),
    val days: Map<String, Map<Long, DayStat>> = emptyMap(),
    /** A "block now" session covers every group until this time. */
    val focusUntil: Long = 0,
    /** Average daily use before Enough, in ms. Only for groups where the phone had history. */
    val baseline: Map<String, Long> = emptyMap(),
    /** The code that links this phone and the PC, and the last numbers from the PC. */
    val linkCode: String? = null,
    val other: Device? = null,
    /** Until when something blocked is open because it is needed. Keys are from [Catalog.key]. */
    val openUntil: Map<String, Long> = emptyMap(),
) {
    fun rt(id: String) = runtime[id] ?: Runtime()
    fun stat(id: String, day: Long) = days[id]?.get(day) ?: DayStat()

    fun with(id: String, day: Long, v: Pair<Runtime, DayStat>) = copy(
        runtime = runtime + (id to v.first),
        days = days + (id to ((days[id] ?: emptyMap()) + (day to v.second))),
    )

    /** Applies waiting changes whose day has come, and drops history older than 90 days. */
    fun rollTo(day: Long): State {
        val due = pending.filterValues { it.fromDay <= day }
        val old = days.values.any { m -> m.keys.any { it < day - 90 } }
        if (due.isEmpty() && !old) return this
        return copy(
            groups = groups.mapNotNull { g -> due[g.id].let { if (it == null) g else it.group } },
            pending = pending - due.keys,
            days = days.mapValues { (_, m) -> m.filterKeys { it >= day - 90 } },
        )
    }

    fun encode(): String = JSONObject()
        .put("v", 1).put("onboarded", onboarded).put("consent", consent).put("why", why).put("focusUntil", focusUntil)
        .put("alternatives", JSONArray(alternatives))
        .put("groups", JSONArray(groups.map { enc(it) }))
        .put("pending", obj(pending) { p -> JSONObject().put("day", p.fromDay).apply { p.group?.let { put("group", enc(it)) } } })
        .put("runtime", obj(runtime) { JSONArray(listOf(it.sessionMs, it.lastSeenAt, if (it.gateOpen) 1 else 0, it.breakUntil, it.passUntil)) })
        .put("days", obj(days) { m -> obj(m.mapKeys { it.key.toString() }) { JSONArray(listOf(it.usedMs, it.opens, it.walkedAway, it.breaks, it.extensions, it.limitMin))
            .put(obj(it.by) { v -> v }).put(obj(it.hours.mapKeys { h -> h.key.toString() }) { v -> v }).put(it.neededMs).put(obj(it.openBy) { v -> v }) } })
        .put("openUntil", obj(openUntil) { it })
        .put("baseline", obj(baseline) { it }).put("linkCode", linkCode).put("other", other?.encode())
        .toString()

    companion object {
        fun decode(text: String): State {
            val o = JSONObject(text)
            return State(
                onboarded = o.getBoolean("onboarded"),
                consent = o.getBoolean("consent"),
                why = o.getString("why"),
                focusUntil = o.optLong("focusUntil"),
                alternatives = o.getJSONArray("alternatives").strings(),
                groups = o.getJSONArray("groups").let { a -> List(a.length()) { dec(a.getJSONObject(it)) } },
                pending = o.getJSONObject("pending").map { m, k ->
                    m.getJSONObject(k).let { Pending(it.getLong("day"), it.optJSONObject("group")?.let(::dec)) }
                },
                runtime = o.getJSONObject("runtime").map { m, k ->
                    m.getJSONArray(k).let { Runtime(it.getLong(0), it.getLong(1), it.getInt(2) == 1, it.getLong(3), it.getLong(4)) }
                },
                days = o.getJSONObject("days").map { m, k ->
                    m.getJSONObject(k).map { d, day ->
                        d.getJSONArray(day).let { DayStat(
                            it.getLong(0), it.getInt(1), it.getInt(2), it.getInt(3), it.getInt(4), it.getInt(5),
                            // Added in 0.2; days saved by 0.1 do not have them.
                            it.optJSONObject(6)?.map { b, k2 -> b.getLong(k2) }.orEmpty(),
                            it.optJSONObject(7)?.map { b, k2 -> b.getLong(k2) }.orEmpty().mapKeys { h -> h.key.toInt() },
                            it.optLong(8),
                            it.optJSONObject(9)?.map { b, k2 -> b.getInt(k2) }.orEmpty(),
                        ) }
                    }.mapKeys { it.key.toLong() }
                },
                baseline = o.getJSONObject("baseline").map { m, k -> m.getLong(k) },
                linkCode = o.optString("linkCode").ifEmpty { null },
                openUntil = o.optJSONObject("openUntil")?.map { m, k -> m.getLong(k) }.orEmpty(),
                other = o.optJSONObject("other")?.let(Device::decode),
            )
        }

        private fun <V> obj(m: Map<String, V>, f: (V) -> Any) =
            JSONObject().apply { m.forEach { (k, v) -> put(k, f(v)) } }

        private fun <V> JSONObject.map(f: (JSONObject, String) -> V): Map<String, V> =
            keys().asSequence().toList().associateWith { f(this, it) }

        private fun JSONArray.strings() = List(length()) { getString(it) }

        private fun enc(g: Group) = JSONObject()
            .put("id", g.id).put("name", g.name)
            .put("apps", JSONArray(g.apps.toList())).put("sites", JSONArray(g.sites.toList()))
            .put("daily", g.dailyMin).put("weekend", g.weekendMin)
            .put("straight", g.straightMin).put("break", g.breakMin).put("pause", g.pauseSec)
            .put("always", g.always).put("listen", g.listen).put("easy", JSONArray(g.easy.toList())).put("quietOn", g.quietOn).put("quietStart", g.quietStart).put("quietEnd", g.quietEnd)
            .put("quietDays", JSONArray(g.quietDays.toList()))
            .put("strictness", g.strictness.name).put("created", g.createdAt).put("limitChanged", g.limitChangedDay)

        private fun dec(o: JSONObject) = Group(
            id = o.getString("id"), name = o.getString("name"),
            apps = o.getJSONArray("apps").strings().toSet(), sites = o.getJSONArray("sites").strings().toSet(),
            dailyMin = o.getInt("daily"), weekendMin = o.getInt("weekend"),
            straightMin = o.getInt("straight"), breakMin = o.getInt("break"), pauseSec = o.getInt("pause"),
            always = o.optBoolean("always"), listen = o.optBoolean("listen", true), easy = o.optJSONArray("easy")?.strings()?.toSet() ?: setOf("LinkedIn"), quietOn = o.getBoolean("quietOn"), quietStart = o.getInt("quietStart"), quietEnd = o.getInt("quietEnd"),
            quietDays = o.getJSONArray("quietDays").let { a -> List(a.length()) { a.getInt(it) } }.toSet(),
            strictness = Strictness.valueOf(o.getString("strictness")),
            createdAt = o.getLong("created"), limitChangedDay = o.getLong("limitChanged"),
        )
    }
}
