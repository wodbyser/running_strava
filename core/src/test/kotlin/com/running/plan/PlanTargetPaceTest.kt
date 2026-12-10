package com.running.plan

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The one target-pace input on the plan page: "4:00", "4.30" and "4,30" all mean min/km. */
class PlanTargetPaceTest {

    @Test
    fun `minutes and seconds are accepted with a colon, a dot or a comma`() {
        assertEquals(240.0, PlanTargetPace.parse("4:00")!!, 0.001)
        assertEquals(258.0, PlanTargetPace.parse("4.30")!!, 0.001)
        assertEquals(258.0, PlanTargetPace.parse(" 4,30 ")!!, 0.001)
        assertEquals(300.0, PlanTargetPace.parse("5")!!, 0.001)
        assertEquals(268.5, PlanTargetPace.parse("4:28.5")!!, 0.001)
    }

    @Test
    fun `blank or unreadable input means no target, never a made-up pace`() {
        assertNull(PlanTargetPace.parse(null))
        assertNull(PlanTargetPace.parse(""))
        assertNull(PlanTargetPace.parse("   "))
        assertNull(PlanTargetPace.parse("snel"))
        assertNull(PlanTargetPace.parse("4:70"))
        assertNull(PlanTargetPace.parse("4:00:00"))
        assertNull(PlanTargetPace.parse("-4:00"))
    }

    @Test
    fun `a pace outside a running range is refused`() {
        assertNull(PlanTargetPace.parse("1:30"))
        assertNull(PlanTargetPace.parse("20:00"))
    }

    @Test
    fun `the stored pace is shown as minutes and seconds`() {
        assertEquals("4:00", PlanTargetPace.format(240.0))
        assertEquals("4:30", PlanTargetPace.format(270.4))
        assertEquals("4:28", PlanTargetPace.format(268.0))
        assertNull(PlanTargetPace.format(null))
        assertNull(PlanTargetPace.format(0.0))
    }
}
