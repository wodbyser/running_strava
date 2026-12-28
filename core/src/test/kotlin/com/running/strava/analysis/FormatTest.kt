package com.running.strava.analysis

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Dutch number notation for every user-facing value: comma decimals, dot thousands and a space before the unit. */
class FormatTest {

    @Test
    fun `decimals use a comma, round and group thousands`() {
        assertEquals("3,2", Format.decimal(3.24, 1))
        assertEquals("3,3", Format.decimal(3.26, 1))
        assertEquals("3,25", Format.decimal(3.245, 2))
        assertEquals("1.234,5", Format.decimal(1234.5, 1))
        assertEquals("0,0", Format.decimal(0.0, 1))
        assertEquals("100,0", Format.decimal(100.0, 1))
        assertEquals("3,2 km", Format.decimal(3.24, 1, unit = "km"))
        assertEquals("+3,2", Format.decimal(3.24, 1, signed = true))
        assertEquals("-3,2", Format.decimal(-3.24, 1, signed = true))
    }

    @Test
    fun `trimmed decimals drop trailing zeroes`() {
        assertEquals("2", Format.decimal(2.0, 1, trim = true))
        assertEquals("2,5", Format.decimal(2.54, 1, trim = true))
        assertEquals("2", Format.decimal(2.04, 1, trim = true))
        assertEquals("0", Format.decimal(-0.04, 0, trim = true))
    }

    @Test
    fun `a small negative number rounds to zero without a minus sign`() {
        assertEquals("0", Format.decimal(-0.04, 0))
        assertEquals("0,0", Format.decimal(-0.04, 1))
        assertEquals("+0", Format.decimal(-0.04, 0, signed = true))
        assertEquals("+0,0", Format.decimal(-0.04, 1, signed = true))
    }

    @Test
    fun `missing, NaN and infinite values become a dash`() {
        assertEquals("-", Format.decimal(null, 1))
        assertEquals("-", Format.decimal(Double.NaN, 1))
        assertEquals("-", Format.decimal(Double.POSITIVE_INFINITY, 1))
        assertEquals("-", Format.decimal(Double.NEGATIVE_INFINITY, 1))
        assertEquals("-", Format.integer(null))
    }

    @Test
    fun `whole numbers are grouped in Dutch notation`() {
        assertEquals("1.234", Format.integer(1234))
        assertEquals("-1.234", Format.integer(-1234))
        assertEquals("+1.234", Format.integer(1234, signed = true))
        assertEquals("1.235", Format.integer(1234.6))
        assertEquals("12 bpm", Format.integer(12, unit = "bpm"))
    }

    @Test
    fun `percentages carry the Dutch comma and a space`() {
        assertEquals("3,2 %", Format.percent(3.24, 1))
        assertEquals("+3,2 %", Format.percent(3.24, 1, signed = true))
        assertEquals("-3,2 %", Format.percent(-3.24, 1, signed = true))
        assertEquals("4 %", Format.percent(3.6, 0))
        assertEquals("+3,2%", Format.percent(3.24, 1, signed = true, space = false))
        assertEquals("-", Format.percent(null))
    }

    @Test
    fun `distance, pace, heart rate and temperature use Dutch units`() {
        assertEquals("10,50 km", Format.km(10500))
        assertEquals("10,5 km", Format.km(10500, 1))
        assertEquals("7,0 km", Format.kmValue(7.04))
        assertEquals("7 km", Format.kmValue(7.0, 1, trim = true))
        assertEquals("4:10 /km", Format.paceFromSeconds(250.0))
        assertEquals("152 bpm", Format.hr(152.3))
        assertEquals("-", Format.hr(null))
        assertEquals("12,4 °C", Format.temperature(12.36))
        assertEquals("12 °C", Format.temperature(12.4, 0))
    }

    @Test
    fun `counts use the Dutch singular for one and plural otherwise`() {
        assertEquals("1 nacht", Format.plural(1, "nacht", "nachten"))
        assertEquals("2 nachten", Format.plural(2, "nacht", "nachten"))
        assertEquals("0 nachten", Format.plural(0, "nacht", "nachten"))
        assertEquals("1 run", Format.plural(1L, "run", "runs"))
        assertEquals("3 runs", Format.plural(3L, "run", "runs"))
    }

    @Test
    fun `efficiency factor and training load`() {
        assertEquals("0,0227", Format.ef(0.022727))
        assertEquals("1,364 m", Format.efMetres(0.022727, 3))
        assertEquals("1.234", Format.load(1234.2))
        assertEquals("1.234,5", Format.load(1234.5, 1))
    }

    @Test
    fun `duration keeps seconds and dates stay dd slash MM slash yyyy`() {
        assertEquals("1:02:03", Format.duration(3723))
        assertEquals("12:03", Format.duration(723))
        assertEquals("-", Format.duration(-1.0))
        assertEquals("16/12/2026", Format.date(LocalDate.of(2026, 12, 16)))
        assertEquals("16/12/2026", Format.date("2026-12-16"))
        assertEquals("-", Format.date(null as LocalDate?))
        assertEquals("16/12/2026", Format.date(" 2026-12-16 "))
    }
}
