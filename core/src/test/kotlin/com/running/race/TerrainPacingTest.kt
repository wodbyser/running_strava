package com.running.race

import com.running.strava.analysis.performance.ElevationAssessment
import com.running.strava.analysis.performance.ElevationQuality
import com.running.strava.domain.ActivityStream
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TerrainPacingTest {
    private val high = ElevationAssessment(ElevationQuality.HIGH, true, emptyList(), 5.0)

    private fun stream(distanceMeters: Double, profile: (Double) -> Double, noise: (Int) -> Double = { 0.0 }, speed: (Double) -> Double = { 3.0 }): ActivityStream {
        val time = ArrayList<Int>(); val dist = ArrayList<Float>(); val alt = ArrayList<Float>(); val gr = ArrayList<Float>(); val hr = ArrayList<Int>()
        var d = 0.0
        var t = 0
        while (d <= distanceMeters) {
            time += t; dist += d.toFloat(); alt += (profile(d) + noise(t)).toFloat()
            gr += ((profile(d + 15) - profile(d - 15)) / 30.0 * 100).toFloat(); hr += 150
            d += speed(d); t++
        }
        return ActivityStream(time, dist, null, alt, hr, null, null, gr, null)
    }

    private fun profile(distance: Double, f: (Double) -> Double) =
        TerrainPacing.profileFromStream(stream(distance, f), high)!!

    private fun plan(distance: Double, target: Double, f: (Double) -> Double) =
        TerrainPacing.planWithProfile(distance, target, profile(distance, f))

    private fun assertInvariants(p: TerrainPlan, target: Double) {
        assertTrue(p.available, p.reason)
        assertEquals(target, p.splitSecondsSum, 1e-6)
        assertEquals(target, p.cumulativeEnd, 1e-6)
        assertEquals(p.distanceMeters, p.splits.last().toMeters, 1e-9)
        p.splits.zipWithNext().forEach { (a, b) -> assertEquals(a.toMeters, b.fromMeters, 1e-9) }
        p.splits.forEach {
            assertTrue(it.seconds.isFinite() && it.seconds > 0)
            assertTrue(it.secondsPerKm.isFinite() && it.gapSecondsPerKm.isFinite())
        }
    }

    @Test
    fun `a flat course is unavailable because the correction is negligible, and the even plan is unaffected`() {
        val p = plan(10000.0, 2400.0) { 100.0 }
        assertFalse(p.available)
        assertEquals("negligible_gap_effect", p.reason)
        assertEquals(PacePlan.even(2400.0, 10000.0).sumOf { it.seconds }, 2400.0, 1e-6)
    }

    @Test
    fun `a split that climbs and descends with net zero is slower than the flat splits around it`() {
        val p = plan(10000.0, 2700.0) {
            when {
                it in 4000.0..4500.0 -> 100.0 + (it - 4000.0) * 0.08
                it in 4500.0..5000.0 -> 140.0 - (it - 4500.0) * 0.08
                else -> 100.0
            }
        }
        assertInvariants(p, 2700.0)
        val bump = p.splits.first { it.fromMeters == 4000.0 }
        assertEquals(0.0, bump.gradePct, 0.5)
        assertTrue(bump.secondsPerKm > p.splits.first { it.fromMeters == 2000.0 }.secondsPerKm, "bump=${bump.secondsPerKm}")
        assertTrue(bump.secondsPerKm > p.splits.first { it.fromMeters == 7000.0 }.secondsPerKm)
    }

    @Test
    fun `a trail run never gets a terrain plan`() {
        val s = stream(10000.0, { 100.0 + it * 0.02 })
        val p = TerrainPacing.plan(10000.0, 2400.0, s, trail = true)
        assertFalse(p.available)
        assertEquals(com.running.strava.analysis.performance.ElevationGate.TRAIL, p.reason)
        assertTrue(TerrainPacing.plan(10000.0, 2400.0, s).available)
    }

    @Test
    fun `a sustained climb slows the actual pace but keeps one equivalent GAP pace`() {
        val p = plan(10000.0, 3000.0) { 100.0 + it * 0.03 }
        assertInvariants(p, 3000.0)
        val flat = 300.0
        assertTrue(p.splits.all { it.secondsPerKm > 0 })
        // The whole plan is uphill: the target stays 3000 s, so uniform pace; GAP pace is faster than the actual pace
        assertTrue(p.splits.all { it.gapSecondsPerKm < it.secondsPerKm })
        assertEquals(flat, p.splits.map { it.secondsPerKm }.average(), 1.0)
    }

    @Test
    fun `hill then flat moves time to the uphill without changing the total`() {
        val p = plan(10000.0, 3000.0) { if (it < 5000) 100.0 + it * 0.04 else 300.0 }
        assertInvariants(p, 3000.0)
        val first = p.splits.filter { it.toMeters <= 4000 }.map { it.secondsPerKm }.average()
        val last = p.splits.filter { it.fromMeters >= 6000 }.map { it.secondsPerKm }.average()
        assertTrue(first > last, "uphill splits must be slower than flat splits")
    }

    @Test
    fun `a sustained descent is faster but capped`() {
        val p = plan(10000.0, 3000.0) { 600.0 - it * 0.06 } // 6 % descent
        assertInvariants(p, 3000.0)
        val flatPace = 300.0
        p.splits.forEach { assertTrue(it.gapSecondsPerKm >= it.secondsPerKm * 0.8) }
        // uniform terrain keeps the same pace as flat since the total is fixed
        assertEquals(flatPace, p.splits.map { it.secondsPerKm }.average(), 1.0)
    }

    @Test
    fun `a steep descent after a climb never exceeds the downhill cap relative to the flat pace`() {
        val p = plan(10000.0, 3000.0) { if (it < 5000) 100.0 + it * 0.03 else 250.0 - (it - 5000) * 0.1 }
        assertInvariants(p, 3000.0)
        val flatEquivalent = p.targetSeconds / (p.distanceMeters / 1000)
        val fastest = p.splits.minOf { it.secondsPerKm }
        assertTrue(fastest >= flatEquivalent / TerrainPacing.MAX_DOWNHILL_SPEEDUP / 1.3, "fastest=$fastest")
    }

    @Test
    fun `alternating grades give bounded swings between consecutive splits`() {
        val p = plan(10000.0, 2700.0) { 100.0 + 15 * sin(it / 700.0) }
        assertInvariants(p, 2700.0)
        p.splits.zipWithNext().forEach { (a, b) ->
            val ratio = b.secondsPerKm / a.secondsPerKm
            assertTrue(ratio < 1.25 && ratio > 0.8, "ratio $ratio")
        }
    }

    @Test
    fun `noisy altitude does not create split swings`() {
        val base: (Double) -> Double = { 100.0 + 15 * sin(it / 700.0) }
        val clean = plan(10000.0, 2700.0, base)
        val rnd = Random(3)
        val noisyStream = stream(10000.0, base, noise = { rnd.nextDouble(-0.8, 0.8) })
        val noisy = TerrainPacing.planWithProfile(10000.0, 2700.0, TerrainPacing.profileFromStream(noisyStream, high)!!)
        assertInvariants(noisy, 2700.0)
        clean.splits.zip(noisy.splits).forEach { (a, b) -> assertEquals(a.secondsPerKm, b.secondsPerKm, 20.0) }
    }

    @Test
    fun `partial final split and 5 km steps still sum to the target`() {
        val half = plan(21097.5, 5340.0) { 100.0 + it * 0.005 + 20 * sin(it / 500.0) }
        assertInvariants(half, 5340.0)
        assertEquals(PacePlan.boundaries(21097.5).size, half.splits.size)
        val marathon = plan(42195.0, 11160.0) { 100.0 + it * 0.005 + 30 * sin(it / 800.0) }
        assertInvariants(marathon, 11160.0)
        val short = plan(4554.6, 1040.0) { 100.0 + it * 0.01 }
        assertInvariants(short, 1040.0)
    }

    @Test
    fun `missing, unreliable, ignored or misaligned profiles never produce targets`() {
        assertEquals("no_elevation_stream", TerrainPacing.plan(10000.0, 2400.0, null).reason)
        val unknown = TerrainPacing.plan(10000.0, 2400.0, stream(10000.0, { 100.0 }).copy(altitude = null))
        assertFalse(unknown.available)
        val s = stream(10000.0, { 100.0 + it * 0.01 })
        assertTrue(TerrainPacing.plan(10000.0, 2400.0, s).available)
        val ignored = TerrainPacing.plan(10000.0, 2400.0, s, ignored = true)
        assertFalse(ignored.available)
        assertTrue(ignored.splits.isEmpty())
        val medium = ElevationAssessment(ElevationQuality.MEDIUM, false, listOf("noisy_elevation"))
        val p = TerrainPacing.planWithProfile(10000.0, 2400.0, TerrainProfile(profile(10000.0) { 100.0 }.points, ProfileProvenance.COURSE_PROFILE, medium))
        assertFalse(p.available)
        // profile of 5 km used for a 10 km race
        val mismatch = TerrainPacing.planWithProfile(10000.0, 2400.0, profile(5000.0) { 100.0 })
        assertEquals("profile_distance_mismatch", mismatch.reason)
        assertFalse(TerrainPacing.plan(0.0, 2400.0, s).available)
        assertFalse(TerrainPacing.plan(10000.0, Double.NaN, s).available)
    }

    @Test
    fun `GAP halves read a slower hilly second half as equal effort`() {
        val course: (Double) -> Double = { if (it < 5000) 100.0 else 100.0 + (it - 5000) * 0.03 }
        // equal effort: the second half is uphill so its actual pace is slower
        val s = stream(10000.0, course, speed = { if (it < 5000) 3.3 else 2.8 })
        val plan = TerrainPacing.plan(10000.0, s.time!!.last().toDouble(), s)
        assertTrue(plan.available, plan.reason)
        val halves = TerrainPacing.gapHalves(plan)
        assertNotNull(halves)
        val raw = Pacing.halves(s.time, s.distance)!!
        assertTrue(abs(halves!!.splitPct) < raw.splitPct, "raw=${raw.splitPct} gap=${halves.splitPct}")
        assertTrue(halves.firstGapSecondsPerKm.isFinite())
    }

    @Test
    fun `gapHalves is null for an unavailable plan`() {
        assertNull(TerrainPacing.gapHalves(TerrainPacing.plan(10000.0, 2400.0, null)))
    }
}
