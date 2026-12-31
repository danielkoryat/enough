package com.dk.enough

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.util.Base64

class DevicesTest {
    private fun d(vararg use: Triple<Long, String, Int>) = Device("d", 1, use.groupBy { it.first }.mapValues { (_, v) -> DayUse(v.associate { it.second to it.third * MIN }) })

    /** The same message is in DevicesTests.cs, so both apps are proven to speak the same way. */
    @Test fun `reads the shared message`() {
        val box = Base64.getDecoder().decode("AAECAwQFBgcICQoLJXK6JhzVOBJF0tPr8YGWc+3QqgfeYkJm1rFZVh54nziS8I7r+NXMHFR8U7J55Sn0u2IeA8Ey20QdbKe2ljdTjpCDVJX0g7gJL40GQaJmFuQokjZKn0/+QK2OnaUOZl1TTmPNw4U7GKJ2Xyovgx9MUmW75F+42YOftLXgHJkZFyho9gHDfd8=")
        val key = Wire.key("ABCDEFGH2345")
        val d = Device.decode(JSONObject(Wire.open(key, box, Wire.asking)))
        assertEquals("Test", d.name)
        assertEquals(DayUse(mapOf("Instagram" to 2 * MIN), mapOf(8 to 2 * MIN), 2, 1), d.day(LocalDate.of(2026, 1, 7).toEpochDay()))
        assertThrows(javax.crypto.AEADBadTagException::class.java) { Wire.open(Wire.key("ABCDEFGH2346"), box, Wire.asking) }
        assertThrows(javax.crypto.AEADBadTagException::class.java) { Wire.open(key, box, Wire.answerTo(box)) }
        assertEquals(d, Device.decode(JSONObject(Wire.open(key, Wire.seal(key, d.encode().toString(), Wire.asking), Wire.asking))))
    }

    @Test fun `the link is kept in the saved state`() {
        val s = State(linkCode = Wire.newCode(), other = d(Triple(9L, "X", 5)))
        assertEquals(s, State.decode(s.encode()))
        assertEquals(State(), State.decode(State().encode()))
    }

    @Test fun `app and website add up and two groups do not count twice`() {
        val s = State(days = mapOf(
            "a" to mapOf(9L to DayStat().plus("app", 8, 3 * MIN).plus("site", 8, 2 * MIN)), "b" to mapOf(9L to DayStat().plus("site", 8, 2 * MIN))))
        assertEquals(mapOf("LinkedIn" to 5 * MIN), Devices.mine(s, "p", 1, 0) { "LinkedIn" }.day(9).by)
        assertTrue(Devices.mine(s, "p", 1, 10) { it }.days.isEmpty())
    }

    @Test fun `each app or site has its own count of opens`() {
        val v = Visits()
        // Still open, away for a moment, really away.
        assertEquals(listOf(true, false, false, true), listOf(0L, 1000L, 60_000L, 120_000L).map { v.starts("a", it) })
        assertTrue(v.starts("b", 120_500))
        val stat = DayStat(by = mapOf("app" to 3 * MIN)).opened("app").opened("app").opened("site").opened("x")
        val name = { m: String -> if (m == "x") "X" else "LinkedIn" }
        assertEquals(listOf(Triple("LinkedIn", 3 * MIN, 3), Triple("X", 0L, 1)), Devices.apps(stat, name))
        val s = State(days = mapOf("a" to mapOf(9L to stat), "b" to mapOf(9L to DayStat().opened("x"))))
        assertEquals(s, State.decode(s.encode()))
        val phone = Devices.mine(s, "p", 1, 0, name)
        assertEquals(phone, Device.decode(phone.encode()))
        val pc = Device("pc", 1, mapOf(8L to DayUse(openBy = mapOf("X" to 4))))
        assertEquals(listOf(Both("LinkedIn", 3 * MIN, 0, 3), Both("X", 0, 0, 5)), Devices.services(phone, pc, 3L..9L))
    }

    @Test fun `the cover adds both devices`() {
        val g = Group("s", "Social", apps = setOf("li.app"), sites = setOf("linkedin.com", "facebook.com"))
        val name = { m: String -> if (m == "facebook.com") "Facebook" else "LinkedIn" }
        val stat = DayStat(by = mapOf("li.app" to 3 * MIN)).opened("li.app")
        val pc = Device("pc", 77, mapOf(9L to DayUse(mapOf("LinkedIn" to 4 * MIN, "Facebook" to 9 * MIN, "YouTube" to 50 * MIN), openBy = mapOf("LinkedIn" to 2, "YouTube" to 8))))
        assertEquals(Seen("LinkedIn", 3, 7 * MIN, 16 * MIN, 77), Devices.seen("LinkedIn", g, stat, pc, 9, name))
        // Opened only on the PC is not the first time, also when the PC did not count opens yet.
        assertEquals("twice", Devices.seen("LinkedIn", g, DayStat(), pc, 9, name).opened)
        assertEquals("at least once", Devices.seen("Facebook", g, DayStat(), pc, 9, name).opened)
        assertEquals("first time", Devices.seen("LinkedIn", g, DayStat(), pc, 10, name).opened)
        assertEquals(Seen("LinkedIn", 1, 3 * MIN, 3 * MIN, null), Devices.seen("LinkedIn", g, stat, null, 9, name))
    }

    @Test fun `services join both devices`() = assertEquals(listOf(Both("X", 5 * MIN, 6 * MIN), Both("YouTube", 7 * MIN, 0)),
        Devices.services(d(Triple(9L, "X", 5), Triple(9L, "YouTube", 7)), d(Triple(9L, "X", 6), Triple(2L, "Reddit", 50)), 3L..9L))

    @Test fun `change needs two weeks and ignores a device that is new`() {
        val old = d(*((87L..93L).map { Triple(it, "X", 20) } + (94L..99L).map { Triple(it, "X", 10) }).toTypedArray())
        assertEquals(-0.5, Devices.change(listOf(old, d(Triple(99L, "X", 500))), 100)!!, 0.001)
        assertNull(Devices.change(listOf(d(Triple(99L, "X", 5))), 100))
        assertNull(Devices.change(emptyList(), 100))
    }

    @Test fun `only what is on the easy list opens when needed`() {
        val g = Group("s", "Social", sites = setOf("linkedin.com", "x.com"))
        assertTrue(Engine.isNeeded(g, "LinkedIn", 10, 9))
        assertFalse(Engine.isNeeded(g, "LinkedIn", 10, 10))
        assertFalse(Engine.isNeeded(g, "X", 10, 9))
        assertFalse(Engine.isNeeded(g.copy(always = true), "LinkedIn", 10, 9))
        assertTrue(Engine.isLooser(g, g.copy(easy = g.easy + "X")))
        assertFalse(Engine.isLooser(g, g.copy(easy = emptySet())))
        assertEquals("LinkedIn", Catalog.key("com.linkedin.android"))
        assertEquals("LinkedIn", Catalog.key("linkedin.com"))
        val s = State(groups = listOf(g.copy(easy = setOf("X"))), openUntil = mapOf("X" to 7L), days = mapOf("s" to mapOf(1L to DayStat(neededMs = 5))))
        assertEquals(s, State.decode(s.encode()))
        // Groups saved before this existed get LinkedIn too.
        assertEquals(setOf("LinkedIn"), State.decode(s.encode().replace("\"easy\"", "\"old\"")).groups[0].easy)
    }
}
