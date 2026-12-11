package com.running

import com.running.garmin.domain.GarminHeartRateZones
import com.running.garmin.source
import com.running.physiology.ManualValue
import com.running.physiology.ParameterOrigin
import com.running.physiology.Physiology
import com.running.physiology.PhysiologyParameter
import com.running.physiology.PhysiologyZones
import com.running.physiology.Reliability
import com.running.physiology.ZoneMethod
import com.running.strava.analysis.HrZones
import com.running.strava.analysis.performance.CriticalSpeed
import com.running.strava.analysis.performance.Synth
import com.running.strava.analysis.performance.ZoneSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Improvement plan 2.4: one policy for the physiological parameters, and a manual value that really wins. These
 * tests pin the order (manual > Garmin > estimate), the "one spike may not move it" rule and the zone consequences,
 * because every page asks these functions instead of deciding for itself.
 */
class PhysiologyTest {
    private val day = LocalDate.of(2026, 12, 11)
    private val zone = ZoneId.of("Europe/Brussels")
    private val now = ZonedDateTime.of(2026, 12, 11, 9, 0, 0, 0, zone)

    private fun garmin(
        sport: String = "RUNNING",
        maxHr: Int? = null,
        restingHr: Int? = null,
        lthr: Int? = null,
        floors: List<Int>? = null,
    ) = GarminHeartRateZones(
        sport = sport,
        trainingMethod = "%MAX",
        restingHr = restingHr,
        lactateThresholdHr = lthr,
        zone1Floor = floors?.getOrNull(0),
        zone2Floor = floors?.getOrNull(1),
        zone3Floor = floors?.getOrNull(2),
        zone4Floor = floors?.getOrNull(3),
        zone5Floor = floors?.getOrNull(4),
        maxHr = maxHr,
        source = source(),
        syncedAt = Instant.parse("2026-12-01T06:00:00Z"),
    )

    private fun manual(parameter: PhysiologyParameter, value: Double) =
        ManualValue(parameter, value, Instant.parse("2026-12-10T19:00:00Z"))

    private fun runs(count: Int, from: Int = 170) = (1..count).map { i ->
        Synth.activity(id = i.toLong(), avgHr = (from + i - 1).toDouble())
    }

    // ---------------------------------------------------------------- max HR

    @Test
    fun `a manual max HR wins over Garmin and over the estimate`() {
        val value = Physiology.maxHr(
            runs = runs(25),
            garminRows = listOf(garmin(maxHr = 201)),
            manual = manual(PhysiologyParameter.MAX_HR, 199.0),
            now = now,
            zone = zone,
        )
        assertNotNull(value)
        assertEquals(199.0, value!!.value)
        assertEquals(ParameterOrigin.MANUAL, value.origin)
        assertEquals(LocalDate.of(2026, 12, 10), value.asOf)
    }

    @Test
    fun `Garmin's own setting wins over the estimate`() {
        val value = Physiology.maxHr(runs(25), listOf(garmin(maxHr = 201)), null, now, zone)!!
        assertEquals(201.0, value.value)
        assertEquals("Garmin-instelling", value.status)
        assertEquals(ParameterOrigin.AUTOMATIC, value.origin)
        assertEquals(LocalDate.of(2026, 12, 1), value.asOf)
    }

    @Test
    fun `with enough runs one faulty high reading does not move the estimate`() {
        val normal = runs(25, from = 170) // max HR 190..214
        val spike = Synth.activity(id = 99, avgHr = 230.0) // max HR 250, one strap spike
        val value = Physiology.maxHr(normal + spike, emptyList(), null, now, zone)!!
        assertTrue(value.value < 250.0, "the spike must not become the max HR")
        assertEquals("Automatische schatting", value.status)
        assertEquals(Reliability.MEDIUM, value.reliability)
        assertTrue(value.note!!.contains("250 bpm"), "the page names the ignored reading")
    }

    @Test
    fun `with few runs the estimate is provisional and says a spike can still pull it up`() {
        val value = Physiology.maxHr(runs(10, from = 170) + Synth.activity(id = 99, avgHr = 230.0), emptyList(), null, now, zone)!!
        assertEquals(250.0, value.value)
        assertEquals("Voorlopige schatting", value.status)
        assertEquals(Reliability.LOW, value.reliability)
        assertTrue(value.reliabilityText.contains("${HrZones.SPIKE_PROOF_MIN_RUNS} runs"))
    }

    @Test
    fun `an out-of-range manual max HR is ignored instead of corrupting the zones`() {
        val value = Physiology.maxHr(runs(25), emptyList(), manual(PhysiologyParameter.MAX_HR, 999.0), now, zone)!!
        assertEquals(ParameterOrigin.AUTOMATIC, value.origin)
        assertFalse(Physiology.isValid(PhysiologyParameter.MAX_HR, 999.0))
        assertTrue(Physiology.isValid(PhysiologyParameter.MAX_HR, 199.0))
    }

    // ---------------------------------------------------------------- resting HR

    @Test
    fun `resting HR prefers a manual value, then Garmin, then a personal baseline`() {
        val rows = listOf(garmin(restingHr = 48))
        val daily = (1..20).map { day.minusDays(it.toLong()) to 46 }
        val manualValue = Physiology.restingHr(rows, daily, manual(PhysiologyParameter.RESTING_HR, 44.0), 50, day, zone)!!
        assertEquals(44.0, manualValue.value)
        assertEquals(ParameterOrigin.MANUAL, manualValue.origin)

        val garminValue = Physiology.restingHr(rows, daily, null, null, day, zone)!!
        assertEquals(48.0, garminValue.value)
        assertEquals("Garmin-instelling", garminValue.status)

        val baseline = Physiology.restingHr(emptyList(), daily, null, null, day, zone)!!
        assertEquals(46.0, baseline.value)
        assertEquals("Persoonlijke baseline", baseline.status)
        assertEquals(Reliability.HIGH, baseline.reliability)
    }

    @Test
    fun `a baseline needs enough mornings and one bad night does not move the median`() {
        val noisy = (1..20).map { day.minusDays(it.toLong()) to if (it == 3) 75 else 46 }
        val baseline = Physiology.restingHr(emptyList(), noisy, null, null, day, zone)!!
        assertEquals(46.0, baseline.value)
        assertEquals("Persoonlijke baseline", baseline.status)

        val few = (1..4).map { day.minusDays(it.toLong()) to 46 }
        val provisional = Physiology.restingHr(emptyList(), few, null, null, day, zone)!!
        assertEquals("Voorlopige baseline", provisional.status)
    }

    @Test
    fun `without fresh Garmin readings the old profile value is still shown, with its caveat`() {
        val value = Physiology.restingHr(emptyList(), emptyList(), null, 52, day, zone)!!
        assertEquals(52.0, value.value)
        assertEquals(ParameterOrigin.MANUAL, value.origin)
        assertNull(value.asOf)
        assertNotNull(value.note)
    }

    // ---------------------------------------------------------------- lactate threshold and critical speed

    @Test
    fun `lactate threshold HR comes from Garmin but a manual value wins`() {
        val rows = listOf(garmin(lthr = 185))
        val garminValue = Physiology.lactateThresholdHr(rows, null, zone)!!
        assertEquals(185.0, garminValue.value)
        assertEquals("Garmin-meting", garminValue.status)
        assertEquals(Reliability.HIGH, garminValue.reliability)

        val manualValue = Physiology.lactateThresholdHr(rows, manual(PhysiologyParameter.LACTATE_THRESHOLD_HR, 181.0), zone)!!
        assertEquals(181.0, manualValue.value)
        assertEquals(ParameterOrigin.MANUAL, manualValue.origin)
    }

    @Test
    fun `a manual critical speed wins over the validated model fit`() {
        val effort = CriticalSpeed.Effort(1, day.minusDays(30), 5000.0, 1180.0, false, 182.0)
        val fit = CriticalSpeed.Fit(1000.0 / 240.0, 220.0, 0.99, listOf(effort), 4.0 to 4.4)
        val assessment = CriticalSpeed.Assessment(
            CriticalSpeed.Outcome.Ok(fit),
            CriticalSpeed.Validation(0, null),
            CriticalSpeed.Quality(1, 1, 2.0, usable = true, reason = null),
        )
        val model = Physiology.criticalSpeed(assessment, null, zone)!!
        assertEquals(1000.0 / 240.0, model.value, 1e-9)
        assertEquals("Modelschatting", model.status)

        val manualValue = Physiology.criticalSpeed(assessment, manual(PhysiologyParameter.CRITICAL_SPEED, 1000.0 / 300.0), zone)!!
        assertEquals(1000.0 / 300.0, manualValue.value, 1e-9)
        assertEquals(ParameterOrigin.MANUAL, manualValue.origin)
        assertEquals("5:00", manualValue.manualInput())
    }

    @Test
    fun `an unusable fit is never shown as a critical speed`() {
        val assessment = CriticalSpeed.Assessment(
            CriticalSpeed.Outcome.Abstain("te weinig afstanden", emptyList()),
            CriticalSpeed.Validation(0, null),
            CriticalSpeed.Quality(1, 1, 1.1, usable = false, reason = "te weinig afstanden"),
        )
        assertNull(Physiology.criticalSpeed(assessment, null, zone))
    }

    // ---------------------------------------------------------------- zones

    @Test
    fun `the zones follow a manual max HR instead of Garmin's floors`() {
        val rows = listOf(garmin(maxHr = 201, floors = listOf(110, 130, 150, 170, 185)))
        val manualMax = Physiology.maxHr(emptyList(), rows, manual(PhysiologyParameter.MAX_HR, 199.0), now, zone)
        val view = PhysiologyZones.hr(ZoneMethod.AUTO, rows, manualMax, null, manualMaxHr = true)!!
        assertEquals(ZoneMethod.PCT_MAX, view.method)
        assertEquals(5, view.rows.size)
        assertTrue(view.note!!.contains("handmatige max-HR"))
        assertFalse(view.source.contains("Garmin-zones"))
    }

    @Test
    fun `the page and the analyses get the same zone set from one decision`() {
        val rows = listOf(garmin(maxHr = 201, floors = listOf(110, 130, 150, 170, 185)))
        val manualMax = Physiology.maxHr(emptyList(), rows, manual(PhysiologyParameter.MAX_HR, 199.0), now, zone)
        val view = PhysiologyZones.hr(ZoneMethod.AUTO, rows, manualMax, null, manualMaxHr = true)!!
        val set = PhysiologyZones.hrSet(ZoneMethod.AUTO, rows, 199, null, manualMaxHr = true)!!
        assertEquals(ZoneSource.APP, set.source)
        assertEquals(view.rows.map { it.min }, set.floors)

        val garminView = PhysiologyZones.hr(ZoneMethod.GARMIN, rows, manualMax, null, manualMaxHr = true)!!
        val garminSet = PhysiologyZones.hrSet(ZoneMethod.GARMIN, rows, 199, null, manualMaxHr = true)!!
        assertEquals(ZoneSource.GARMIN, garminSet.source)
        assertEquals(garminView.rows.map { it.min }, garminSet.floors)
    }

    @Test
    fun `an explicit Garmin choice keeps Garmin's zones and says the manual max HR is not used`() {
        val rows = listOf(garmin(maxHr = 201, floors = listOf(110, 130, 150, 170, 185)))
        val manualMax = Physiology.maxHr(emptyList(), rows, manual(PhysiologyParameter.MAX_HR, 199.0), now, zone)
        val view = PhysiologyZones.hr(ZoneMethod.GARMIN, rows, manualMax, null, manualMaxHr = true)!!
        assertEquals(ZoneMethod.GARMIN, view.method)
        assertEquals(listOf(110, 130, 150, 170, 185), view.rows.map { it.min })
        assertTrue(view.note!!.contains("niet gebruikt"))
    }

    @Test
    fun `Karvonen needs a resting HR below the max HR`() {
        val rows = emptyList<GarminHeartRateZones>()
        val max = Physiology.maxHr(emptyList(), rows, manual(PhysiologyParameter.MAX_HR, 200.0), now, zone)
        val rest = Physiology.restingHr(emptyList(), emptyList(), manual(PhysiologyParameter.RESTING_HR, 50.0), null, day, zone)
        val view = PhysiologyZones.hr(ZoneMethod.KARVONEN, rows, max, rest, manualMaxHr = true)!!
        assertEquals(ZoneMethod.KARVONEN, view.method)
        assertEquals(5, view.rows.size)
        assertTrue(view.rows.first().min > 50)

        val broken = Physiology.restingHr(emptyList(), emptyList(), manual(PhysiologyParameter.RESTING_HR, 210.0), null, day, zone)
        val fallback = PhysiologyZones.hr(ZoneMethod.KARVONEN, rows, max, broken, manualMaxHr = true)!!
        assertEquals(ZoneMethod.PCT_MAX, fallback.method)
        assertTrue(fallback.note!!.contains("rusthartslag"))
    }

    @Test
    fun `pace zones put 100 percent of critical speed on the threshold`() {
        val cs = Physiology.criticalSpeed(null, manual(PhysiologyParameter.CRITICAL_SPEED, 1000.0 / 240.0), zone)!!
        val view = PhysiologyZones.pace(cs)!!
        assertEquals(6, view.rows.size)
        val threshold = view.rows[3]
        assertEquals("88–100 % CS", threshold.pct)
        assertTrue(threshold.range.startsWith("4:00"), "240 s/km is the top of the threshold zone: ${threshold.range}")
        assertTrue(view.source.contains("handmatige"))
    }

    // ---------------------------------------------------------------- ranges

    @Test
    fun `each parameter has one accepted range`() {
        assertTrue(Physiology.isValid(PhysiologyParameter.RESTING_HR, 30.0))
        assertTrue(Physiology.isValid(PhysiologyParameter.RESTING_HR, 120.0))
        assertFalse(Physiology.isValid(PhysiologyParameter.RESTING_HR, 29.9))
        assertTrue(Physiology.isValid(PhysiologyParameter.CRITICAL_SPEED, 1000.0 / 240.0))
        assertFalse(Physiology.isValid(PhysiologyParameter.CRITICAL_SPEED, 1000.0 / 60.0))
        assertNull(Physiology.secondsPerKm(0.0))
        assertEquals("4:00", Physiology.paceText(240.0))
    }
}
