package com.running.analysis

import com.running.analysis.Fixtures.run
import com.running.garmin.recovery.DeviationBand
import com.running.garmin.recovery.HrvBasis
import com.running.load.MorningAfter
import com.running.load.MorningMetric
import com.running.load.MorningVerdict
import com.running.load.ResponseMetric
import com.running.strava.analysis.TrainingAssessment
import com.running.strava.domain.Lap
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZonedDateTime

/** Wording of the training assessment page: the numbers come from core, this checks how they are named. */
class TrainingRatingPageTest {

    private val start = ZonedDateTime.parse("2026-11-15T09:30:00+01:00")

    private fun lap(index: Int, meters: Double, seconds: Double, hr: Double?) = Lap(
        id = index.toLong(), name = "Lap $index", elapsedTime = seconds.toInt(), movingTime = seconds.toInt(),
        startDate = start.plusSeconds((index * seconds).toLong()), startIndex = 0, endIndex = 0,
        distance = meters.toFloat(), averageSpeed = (meters / seconds).toFloat(), maxSpeed = (meters / seconds * 1.1).toFloat(),
        averageHeartrate = hr?.toFloat(), maxHeartrate = hr?.plus(8)?.toFloat(), averageCadence = 84f,
        lapIndex = index, split = index + 1,
    )

    private fun steadyLaps(): List<Lap> {
        val paces = listOf(320.0, 318.0, 322.0, 319.0, 321.0, 325.0, 328.0, 326.0, 329.0, 330.0)
        return paces.mapIndexed { i, s -> lap(i, 1000.0, s, if (i < 5) 145.0 else 152.0) }
    }

    private fun view(activity: com.running.strava.domain.Activity, laps: List<Lap>) =
        TrainingRatingPageBuilder.build(activity, TrainingAssessment.assess(activity, laps, listOf(activity), emptyList()))
    @Test
    fun `an even easy run gets a Dutch conclusion without repeated units`() {
        val activity = run(1, start, 10000.0, 3230, hr = 150.0, maxHr = 190.0)
        val v = view(activity, steadyLaps())

        assertEquals("Uitvoering klopt", v.hero.levelLabel)
        assertEquals("Duurloop van 10.00 km, gelijkmatig", v.hero.headline)
        assertEquals("Datum" to "15 nov 2026", v.hero.facts.first())
        assertEquals(5, v.hero.points.size)
        assertEquals("Gelijkmatigheid", v.hero.points.first().label)

        // The pace helper already carries "/km"; a range must not add it a second time.
        val heroText = v.hero.points.flatMap { listOf(it.value, it.sub ?: "") } + v.hero.conclusion
        assertTrue(heroText.none { it.contains("/km /km") })
        assertFalse(v.hero.conclusion.isEmpty())
        assertEquals(4, v.load.tiles.size)
    }

    @Test
    fun `a treadmill run without laps and heart rate gets no verdict and says why`() {
        val activity = run(2, start, 0.0, 0, hr = null, trainer = true, maxHr = null)
        val v = view(activity, emptyList())

        assertEquals("Geen oordeel", v.hero.levelLabel)
        assertEquals("Loopband: geen oordeel", v.hero.headline)
        assertTrue(v.hero.sub.startsWith("Daarom geeft de app geen oordeel"))
        assertTrue(v.hero.sub.contains("geen rondes"))
        assertTrue(v.caveats.any { it.startsWith("Loopband") })
        assertTrue(v.repRows.isEmpty())
    }

    @Test
    fun `the morning after the training is shown per value, without a verdict about the training`() {
        val activity = run(3, start, 10000.0, 3230, hr = 150.0, maxHr = 190.0)
        val morning = MorningAfter(
            runDate = LocalDate.of(2026, 11, 15),
            morning = LocalDate.of(2026, 11, 16),
            metrics = listOf(
                MorningMetric(ResponseMetric.HRV, 82.0, 70.0, 12.0, 2.0, DeviationBand.DEVIATING, HrvBasis.GARMIN_RANGE),
                MorningMetric(ResponseMetric.RESTING_HR, 47.0, 49.0, -2.0, -2.0, DeviationBand.WITHIN),
                MorningMetric(ResponseMetric.SLEEP, 460.0, 450.0, 10.0, 0.5, DeviationBand.WITHIN),
                MorningMetric(ResponseMetric.BODY_BATTERY, 55.0, 62.0, -7.0, -1.8, DeviationBand.DEVIATING),
            ),
            judged = 4,
            deviating = 2,
            strong = false,
            verdict = MorningVerdict.MULTIPLE,
        )
        val result = TrainingAssessment.assess(
            activity, steadyLaps(), listOf(activity), emptyList(),
            extra = TrainingAssessment.ExtraContext(morning = morning),
        )
        val v = TrainingRatingPageBuilder.build(activity, result)

        assertTrue(v.morning.hasData)
        assertEquals("Meerdere waarden wijken af", v.morning.headline)
        assertEquals(4, v.morning.tiles.size)
        val hrv = v.morning.tiles.first { it.label == "HRV" }
        assertEquals("82 ms", hrv.value)
        assertTrue(hrv.sub?.contains("Garmin-band") == true)
        assertTrue(v.morning.note.contains("geen bewijs"))
        assertTrue(v.analysis.any { it.label == "Herstel" && it.value == "2 van 4" })
    }
}
