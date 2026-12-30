package com.dk.enough

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId

class InsightsTest {
    private val z = ZoneId.of("UTC")
    private val h = 60 * MIN
    private val g = Group("s", "Social", apps = setOf("a", "b"), sites = setOf("x.com"))
    private fun titles(s: State, p: PhoneWeek? = null, hours: LongArray = LongArray(24)) = Insights.find(s, 100, p, hours) { it }.map { it.title }

    @Test fun `days saved by version 0_1 still load`() {
        val old = State(groups = listOf(g), days = mapOf("s" to mapOf(9L to DayStat(1, 2, 3, 4, 5, 6)))).encode().replace("6,{},{}", "6")
        assertFalse(old.contains("{},{}]"))
        assertEquals(DayStat(1, 2, 3, 4, 5, 6), State.decode(old).stat("s", 9))
    }

    @Test fun `visits join short gaps and end when the screen goes off`() {
        val e = listOf(
            PhoneEvent(0, Mark.OPEN, "a"), PhoneEvent(10_000, Mark.CLOSE, "a"), PhoneEvent(11_000, Mark.OPEN, "a"),
            PhoneEvent(50_000, Mark.SCREEN_OFF, ""), PhoneEvent(200_000, Mark.OPEN, "a"), PhoneEvent(210_000, Mark.OPEN, "b"))
        assertEquals(listOf(Visit("a", 0, 50_000), Visit("a", 200_000, 210_000), Visit("b", 210_000, 300_000)), Insights.visits(e, 300_000))
    }

    @Test fun `hours split at the hour and the peak can cross midnight`() {
        val x = Insights.byHour(listOf(Visit("a", 23 * h + 30 * MIN, 25 * h)), z)
        assertEquals(30 * MIN, x[23]); assertEquals(h, x[0]); assertEquals(90 * MIN, x.sum())
        val p = LongArray(24).also { it[23] = 9; it[0] = 9; it[1] = 9 }
        assertEquals(23 to 1.0, Insights.peak(p))
        assertNull(Insights.peak(LongArray(24)))
    }

    @Test fun `insights appear only with enough evidence`() {
        assertEquals(emptyList<String>(), titles(State(groups = listOf(g))))
        val s = State(groups = listOf(g), days = mapOf("s" to mapOf(99L to DayStat(opens = 6, walkedAway = 4, extensions = 3))))
        assertEquals(listOf("Social may be too tight", "The pause is working"), titles(s))
        val late = LongArray(24).also { it[23] = h; it[12] = h }
        assertTrue(titles(State(groups = listOf(g)), hours = late).first().startsWith("50% of it is late"))
        val p = PhoneWeek(1.0, listOf(Visit("t", 0, h), Visit("w", 0, 2 * h)), 1, emptyMap(), mapOf("t" to Kind.VIDEO, "w" to Kind.OTHER))
        assertEquals(listOf("t has no limit"), titles(State(groups = listOf(g)), p))
    }

    @Test fun `report and csv contain the days`() {
        val s = State(why = "Sleep", groups = listOf(g.copy(name = "=So\"cial")), days = mapOf("s" to mapOf(100L to DayStat(5 * MIN, 2, 1, 0, 0, 45, mapOf("x.com" to 5 * MIN)))))
        val t = Report.text(s, 100, null, LongArray(24)) { it }
        assertTrue(t.contains("What I want the time for: Sleep")); assertTrue(t.contains("| 5 | 2 | 1 | 0 | 0 | 45 min")); assertTrue(t.contains("- x.com: 5"))
        assertEquals("1970-04-11,\"'=So\"\"cial\",5,2,1,0,0,45", Report.csv(s).lines()[1])
    }
}
