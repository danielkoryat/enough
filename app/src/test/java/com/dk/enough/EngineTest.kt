package com.dk.enough

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class EngineTest {
    private val z = ZoneId.of("UTC")
    private fun at(h: Int, m: Int = 0, d: Int = 7) = // 7 Jan 2026 is a Wednesday
        LocalDateTime.of(2026, 1, d, h, m).atZone(z).toInstant().toEpochMilli()
    private val g = Group("s", "Social", apps = setOf("a"), dailyMin = 30, weekendMin = 60, straightMin = 10, breakMin = 5)

    private fun use(g: Group, from: Long, seconds: Int, rt: Runtime = Runtime(), st: DayStat = DayStat()): Pair<Runtime, DayStat> {
        var s = Engine.enter(g, rt, st, from)
        for (i in 1..seconds) {
            if (Engine.verdict(g, s.first, s.second, from + i * 1000, z, false) != Verdict.Allow) break
            s = Engine.tick(g, s.first, s.second, from + i * 1000, 1000, false)
        }
        return s
    }
    private fun v(g: Group, s: Pair<Runtime, DayStat>, now: Long, weekend: Boolean = false) =
        Engine.verdict(g, s.first, s.second, now, z, weekend)

    @Test fun `first open pauses then allows`() {
        assertEquals(Verdict.Pause(6), v(g, Runtime() to DayStat(), at(12)))
        assertEquals(Verdict.Allow, v(g, Engine.enter(g, Runtime(), DayStat(), at(12)), at(12) + 1000))
    }

    @Test fun `ten minutes straight blocks for five`() {
        val s = use(g, at(12), 3600)
        assertEquals(10 * MIN, s.second.usedMs)
        assertEquals(Verdict.Blocked(Reason.BREAK, at(12, 15)), v(g, s, at(12, 14)))
        assertTrue(v(g, s, at(12, 15)) is Verdict.Pause)
    }

    @Test fun `a short trip out does not reset the straight timer but a real rest does`() {
        val s = use(g, at(12), 8 * 60)
        assertEquals(8 * MIN, Engine.enter(g, s.first, s.second, at(12, 12)).first.sessionMs)
        assertEquals(0, Engine.enter(g, s.first, s.second, at(12, 13)).first.sessionMs)
    }

    @Test fun `daily limit blocks until 4 am and weekend limit differs`() {
        val s = Runtime(gateOpen = true, lastSeenAt = at(12)) to DayStat(usedMs = 30 * MIN)
        assertEquals(Verdict.Blocked(Reason.DAILY, at(4, 0, 8)), v(g, s, at(12)))
        assertEquals(Verdict.Allow, v(g, s, at(12), weekend = true))
        assertEquals(Engine.day(at(23, 0, 7), z), Engine.day(at(3, 59, 8), z))
        assertEquals(Engine.day(at(12, 0, 7), z) + 1, Engine.day(at(4, 0, 8), z))
    }

    @Test fun `quiet hours cross midnight and belong to the day they start`() {
        val q = g.copy(quietOn = true, quietStart = 22 * 60, quietEnd = 7 * 60, quietDays = setOf(3))
        assertEquals(at(7, 0, 8), Engine.quietUntil(q, at(23), z))
        assertEquals(at(7, 0, 8), Engine.quietUntil(q, at(6, 59, 8), z))
        assertNull(Engine.quietUntil(q, at(7, 0, 8), z))
        assertNull(Engine.quietUntil(q, at(6), z))
        assertNull(Engine.quietUntil(q, at(23, 0, 8), z))
    }

    @Test fun `extension gives five minutes and pushes the break back`() {
        val s = use(g, at(12), 3600)
        assertTrue(Engine.canExtend(g, s.second))
        val e = Engine.extend(s.first, s.second, at(12, 11))
        assertFalse(Engine.canExtend(g, e.second))
        assertTrue(Engine.canExtend(g.copy(strictness = Strictness.GENTLE), e.second))
        assertFalse(Engine.canExtend(g.copy(strictness = Strictness.STRICT), s.second))
        assertEquals(Verdict.Allow, v(g, e, at(12, 15)))
        assertEquals(Verdict.Blocked(Reason.BREAK, at(12, 20)), v(g, e, at(12, 16)))
    }

    @Test fun `pause grows with repeated opens and is capped`() {
        assertEquals(6, Engine.pauseSeconds(g, DayStat(opens = 5)))
        assertEquals(10, Engine.pauseSeconds(g, DayStat(opens = 7)))
        assertEquals(20, Engine.pauseSeconds(g, DayStat(opens = 99)))
    }

    @Test fun `loosening waits, tightening does not`() {
        val old = g.copy(createdAt = at(1), quietOn = true)
        val now = at(12)
        assertFalse(Engine.mustWait(old, old.copy(dailyMin = 20, breakMin = 10), now))
        assertFalse(Engine.mustWait(old, old.copy(quietStart = 22 * 60), now))
        assertTrue(Engine.mustWait(old, old.copy(dailyMin = 0), now))
        assertTrue(Engine.mustWait(old, old.copy(straightMin = 15), now))
        assertTrue(Engine.mustWait(old, old.copy(apps = emptySet()), now))
        assertTrue(Engine.mustWait(old, old.copy(quietEnd = 6 * 60), now))
        assertTrue(Engine.mustWait(old, old.copy(strictness = Strictness.GENTLE), now))
        assertTrue(Engine.mustWait(old, null, now))
        assertFalse(Engine.mustWait(old.copy(createdAt = now), null, now))
        assertFalse(Engine.mustWait(old.copy(strictness = Strictness.GENTLE), null, now))
    }

    @Test fun `suggests a lower limit only once it is easy`() {
        val today = 1000L
        val old = g.copy(dailyMin = 60)
        val hit = DayStat(usedMs = 60 * MIN, limitMin = 60)
        assertEquals(50, Engine.lowerLimit(old, mapOf(995L to hit, 996L to hit), today, z))
        assertNull(Engine.lowerLimit(old, mapOf(995L to hit, 996L to hit, 997L to hit), today, z))
        assertNull(Engine.lowerLimit(old.copy(limitChangedDay = 997), emptyMap(), today, z))
    }

    @Test fun `always blocked and focus sessions`() {
        val open = Runtime(gateOpen = true, lastSeenAt = at(12)) to DayStat()
        val a = g.copy(always = true, createdAt = 1)
        assertEquals(Verdict.Blocked(Reason.ALWAYS, 0), v(a, open, at(12)))
        assertEquals(Verdict.Blocked(Reason.FOCUS, at(13)), Engine.verdict(g, open.first, open.second, at(12), z, false, at(13)))
        assertEquals(Verdict.Allow, Engine.verdict(g, open.first, open.second, at(12), z, false, at(11)))
        assertTrue(Engine.mustWait(a, a.copy(always = false), at(12)))
        assertFalse(Engine.mustWait(g.copy(createdAt = 1), a.copy(dailyMin = 0), at(12)))
    }

    @Test fun `feeds match only their own pages`() {
        fun hit(url: String) = Catalog.feeds.filter { it.matchesUrl(url) }.map { it.key }
        assertEquals(listOf("feed:youtube"), hit("m.youtube.com/shorts/Dje-CfW"))
        assertEquals(listOf("feed:instagram"), hit("https://www.instagram.com/reels/"))
        assertEquals(listOf("feed:instagram"), hit("instagram.com/someone/reel/abc?x=1"))
        assertEquals(listOf("feed:facebook"), hit("m.facebook.com/reel/123"))
        listOf("m.youtube.com/watch?v=shorts", "instagram.com/direct/inbox", "instagram.com/reelstore", "youtube.com", "Search or type URL")
            .forEach { assertEquals(it, emptyList<String>(), hit(it)) }
    }

    private fun hear(old: Listening?, now: Long, page: String? = "v", playing: Boolean = true, allowed: Boolean = true, blocked: Boolean = false, group: Group = g) =
        Listening.next(old, group, page, playing, allowed, blocked, now)

    @Test fun `listening is never interrupted, and the break comes after it`() {
        val l = hear(null, at(12))!!
        var s = Engine.enter(g, Runtime(), DayStat(), at(12))
        for (i in 1..40 * 60) { // 40 minutes: past the straight limit of 10 and the daily limit of 30
            val now = at(12) + i * 1000
            assertEquals(Verdict.Allow, Engine.verdict(g, s.first, s.second, now, z, false, listening = true))
            s = Engine.tick(g, s.first, s.second, now, 1000, false, listening = true)
        }
        assertEquals(0, s.second.breaks)
        assertEquals(40 * MIN, s.second.usedMs)
        assertTrue(v(g, s, at(12, 40)) is Verdict.Blocked)
        // Without a daily limit, the held break starts with the next second of normal use.
        assertEquals(1, Engine.tick(g, s.first, s.second, at(12, 41), 1000, false).second.breaks)
        assertEquals("v", hear(l, at(12, 1), blocked = true)?.page)
    }

    @Test fun `a short stop or a skip keeps listening, a long stop or browsing past a limit ends it`() {
        val l = hear(null, at(12))
        assertEquals(l, hear(l, at(12, 4), playing = false, blocked = true))
        assertEquals(at(12, 4), hear(l, at(12, 4), blocked = true)!!.heardAt)
        assertNull(hear(l, at(12, 5), playing = false, blocked = true))
        assertNull(hear(l, at(12, 5), allowed = false, blocked = true))
        assertNull(hear(l, at(12, 1), page = null, blocked = true))
        assertNull(hear(l, at(12, 1), page = "other", blocked = true))
        assertEquals("other", hear(l, at(12, 1), page = "other")!!.page)
        assertEquals(l, hear(l, at(12, 1), page = null))
    }

    @Test fun `listening cannot open a block, a feed, focus or an always-blocked group`() {
        assertNull(hear(null, at(12), allowed = false, blocked = true))
        assertNull(hear(null, at(12), page = null))
        assertNull(hear(null, at(12), playing = false))
        assertNull(hear(null, at(12), group = g.copy(listen = false)))
        assertNull(hear(null, at(12), group = g.copy(always = true)))
        assertEquals(Verdict.Blocked(Reason.FOCUS, at(13)), Engine.verdict(g, Runtime(), DayStat(), at(12), z, false, at(13), listening = true))
        assertTrue(Engine.mustWait(g.copy(createdAt = 1, listen = false), g.copy(createdAt = 1), at(12)))
    }

    @Test fun `sound on social sites is not listening`() {
        listOf("instagram.com", "com.facebook.katana", "tiktok.com", "feed:youtube").forEach { assertTrue(it, Catalog.isScrolling(it)) }
        listOf("youtube.com", Catalog.YOUTUBE, "netflix.com", "example.com").forEach { assertFalse(it, Catalog.isScrolling(it)) }
    }

    @Test fun `hosts`() {
        assertEquals("m.facebook.com", Hosts.parse("https://m.facebook.com/x?y=instagram.com"))
        assertEquals("google.com", Hosts.parse("google.com/search?q=instagram.com"))
        assertNull(Hosts.parse("Search or type URL"))
        assertNull(Hosts.parse("about:blank"))
        assertTrue(Hosts.matches("www.x.com", "x.com"))
        assertFalse(Hosts.matches("netflix.com", "x.com"))
    }

    @Test fun `state survives a save and load`() {
        val s = State(
            onboarded = true, consent = true, why = "Sleep \"better\"", alternatives = listOf("Read", "Walk"),
            groups = listOf(g.copy(sites = setOf("x.com"), quietOn = true, strictness = Strictness.STRICT, always = true, listen = false)), focusUntil = 77,
            pending = mapOf("s" to Pending(5, g), "t" to Pending(6, null)),
            runtime = mapOf("s" to Runtime(1, 2, true, 3, 4)),
            days = mapOf("s" to mapOf(9L to DayStat(1, 2, 3, 4, 5, 6, mapOf("x.com" to 7L), mapOf(23 to 8L)))),
            baseline = mapOf("s" to 123L),
        )
        assertEquals(s, State.decode(s.encode()))
    }
}
