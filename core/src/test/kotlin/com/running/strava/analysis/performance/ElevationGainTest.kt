package com.running.strava.analysis.performance

import com.running.strava.domain.ActivityStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ElevationGainTest {
    /** 1 Hz run at 3 m/s (9.4 km in ~3133 s) with a recorded altitude profile and optional jitter per sample. */
    private fun stream(
        seconds: Int = 3133,
        profile: (Double) -> Double = { 8.0 },
        noise: (Int) -> Double = { 0.0 },
        grade: (Double) -> Float = { 0f },
    ): ActivityStream {
        val time = ArrayList<Int>()
        val dist = ArrayList<Float>()
        val alt = ArrayList<Float>()
        val gr = ArrayList<Float>()
        for (i in 0..seconds) {
            val d = i * 3.0
            time += i
            dist += d.toFloat()
            alt += (profile(d) + noise(i)).toFloat()
            gr += grade(d)
        }
        return ActivityStream(time, dist, null, alt, null, null, null, gr, null)
    }

    @Test
    fun `a flat run with jittery altitude and an inflated Strava gain is classified flat`() {
        // Strava wrote 50 m of climbing for a 9.4 km run (5.3 m/km, "glooiend") while the recorded altitude only
        // jitters half a metre around 8 m.
        val s = stream(noise = { if (it % 2 == 0) 0.0 else 0.5 })
        val a = Synth.activity(distance = 9400.0, movingTime = 3133, elevation = 50.0)
        val v = ElevationGain.verify(a, s)
        assertTrue(v.corrected, "noise should trigger the stream-based correction: ${v.noiseReasons}")
        assertTrue(v.gainMeters < 5.0, "filtered gain ${v.gainMeters}")
        assertEquals(TerrainClass.FLAT, TerrainClass.of(a, s))
        assertTrue(TerrainClass.elevationPerKm(a, s) < 5.0)
    }

    @Test
    fun `a single altitude spike does not turn a flat run into rolling terrain`() {
        val s = stream(noise = { if (it == 1500) 25.0 else 0.0 })
        val a = Synth.activity(distance = 9400.0, movingTime = 3133, elevation = 50.0)
        assertEquals(TerrainClass.FLAT, TerrainClass.of(a, s))
    }

    @Test
    fun `a smooth rolling profile keeps the Strava gain`() {
        val gradePct = 50.0 / 9400.0 * 100.0
        val s = stream(profile = { 8.0 + it * (50.0 / 9400.0) }, grade = { gradePct.toFloat() })
        val a = Synth.activity(distance = 9400.0, movingTime = 3133, elevation = 50.0)
        val v = ElevationGain.verify(a, s)
        assertFalse(v.corrected)
        assertEquals(50.0, v.gainMeters, 1e-9)
        assertEquals(TerrainClass.ROLLING, TerrainClass.of(a, s))
    }

    @Test
    fun `the corrected gain never exceeds the Strava summary`() {
        val s = stream(profile = { 8.0 + it * 0.01 }, noise = { if (it % 2 == 0) 0.0 else 0.5 })
        val a = Synth.activity(distance = 9400.0, movingTime = 3133, elevation = 50.0)
        val v = ElevationGain.verify(a, s)
        assertTrue(v.noiseReasons.isNotEmpty())
        assertEquals(50.0, v.gainMeters, 1e-9)
        assertFalse(v.corrected)
    }

    @Test
    fun `without an altitude stream the Strava summary is used unchanged`() {
        val a = Synth.activity(distance = 9400.0, movingTime = 3133, elevation = 50.0)
        assertEquals(TerrainClass.ROLLING, TerrainClass.of(a, null))
        assertTrue(TerrainClass.elevationPerKm(a, null) > 5.0)
    }
}
