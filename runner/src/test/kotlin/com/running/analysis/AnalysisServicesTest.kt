package com.running.analysis

import com.running.analysis.Fixtures.run
import com.running.analysis.Fixtures.stream
import com.running.strava.analysis.DateRange
import com.running.strava.analysis.EfVerdict
import com.running.strava.domain.Lap
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class AnalysisServicesTest {

    private fun at(date: String) = ZonedDateTime.parse("${date}T08:00:00Z")

    private fun sixBy800(hr: Float?): List<Lap> {
        val rows = listOf(1000 to 350, 1000 to 345) + (1..6).flatMap { listOf(800 to 180, 200 to 90) } + listOf(1000 to 355)
        return rows.mapIndexed { i, (d, t) ->
            val isRep = d == 800
            // Strava stores a maximum per lap too, and the interval evidence rule reads exactly that peak: a rep without
            // one is not provably hard work.
            Lap(i.toLong(), null, t, t, at("2026-01-01"), 0, 0, d.toFloat(), d.toFloat() / t, 0f,
                if (hr == null) null else if (isRep) hr else 140f,
                if (hr == null) null else if (isRep) hr + 8f else 150f,
                84f, i + 1, 0)
        }
    }

    @Test
    fun `period comparison - EF population, exclusions, verdict`() {
        val a = (1..5).map { run(it.toLong(), at("2026-01-0$it"), 10000.0, 3600, 140.0) } + listOf(
            run(10, at("2026-01-10"), 10000.0, 3000, hr = null),               // no HR: excluded
            run(11, at("2026-01-11"), 5000.0, 1200, 175.0, workoutType = 1),   // race: excluded
            run(12, at("2026-01-12"), 10000.0, 4000, 150.0, type = "TrailRun"), // trail: excluded
        )
        val b = (1..5).map { run(100L + it, at("2026-03-0$it"), 10000.0, 3300, 140.0) }
        val service = PeriodComparisonService(FakeActivityRepository(a + b))
        val r = service.compare(
            DateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31)),
            DateRange(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)),
        )
        assertEquals(5, r.periodA.easyRunCount)
        assertEquals(1, r.periodA.easyRunsWithoutHr)
        assertEquals(1, r.periodA.excludedRaces)
        assertEquals(1, r.periodA.excludedTrailOrTreadmill)
        // EF A = 50000 / (140 * 18000) ; EF B = 50000 / (140 * 16500)
        assertEquals(50000.0 / (140 * 18000), r.periodA.easyEf!!, 1e-12)
        assertEquals(50000.0 / (140 * 16500), r.periodB.easyEf!!, 1e-12)
        // pace of the EF population only: 3600 s / 10 km = 6:00 (the fast HR-less run must not pull it to 5:45)
        assertEquals("6:00 /km", r.periodA.easyAvgPace)
        // change = 3600/3300 - 1 = +9.09 %
        assertEquals(9.0909, r.easyEfChangePct!!, 1e-3)
        assertEquals(EfVerdict.Status.IMPROVED, r.easyVerdict.status)
        assertEquals(EfVerdict.Status.INSUFFICIENT_DATA, r.intervalVerdict.status)
        assertTrue(r.verdict.contains("onvoldoende data"))
    }

    @Test
    fun `period comparison - four easy runs is not enough for a verdict`() {
        val a = (1..4).map { run(it.toLong(), at("2026-01-0$it"), 10000.0, 3600, 140.0) }
        val b = (1..5).map { run(100L + it, at("2026-03-0$it"), 10000.0, 3000, 140.0) }
        val r = PeriodComparisonService(FakeActivityRepository(a + b)).compare(
            DateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31)),
            DateRange(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)),
        )
        assertEquals(EfVerdict.Status.INSUFFICIENT_DATA, r.easyVerdict.status)
        assertTrue(r.verdict.contains("onvoldoende data"))
        assertTrue(!r.verdict.contains("verbetering"))
    }

    @Test
    fun `period comparison keeps trail, mixed and unknown runs out of the road easy cohort`() {
        val road = (1..5).map { run(it.toLong(), at("2026-01-0$it"), 10000.0, 3600, 140.0) }
        val trail = (10..12).map {
            run(it.toLong(), at("2026-01-1${it - 10}"), 10000.0, 4200, 150.0, terrain = com.running.strava.analysis.terrain.Terrain.TRAIL,
                technicality = com.running.strava.analysis.terrain.Technicality.NON_TECHNICAL,
                terrainSource = com.running.strava.analysis.terrain.TerrainSource.MANUAL, terrainConfirmed = true)
        }
        val mixed = (20..21).map {
            run(it.toLong(), at("2026-01-2${it - 20}"), 10000.0, 4000, 148.0, terrain = com.running.strava.analysis.terrain.Terrain.MIXED,
                technicality = com.running.strava.analysis.terrain.Technicality.UNKNOWN,
                terrainSource = com.running.strava.analysis.terrain.TerrainSource.MANUAL, terrainConfirmed = true)
        }
        val unknown = listOf(
            run(30, at("2026-01-25"), 10000.0, 3800, 145.0, terrain = com.running.strava.analysis.terrain.Terrain.UNKNOWN,
                technicality = com.running.strava.analysis.terrain.Technicality.UNKNOWN, terrainSource = null, terrainConfidence = null),
        )
        val b = (100..104).map { run(100L + it, at("2026-03-0${it - 99}"), 10000.0, 3300, 140.0) }
        val r = PeriodComparisonService(FakeActivityRepository(road + trail + mixed + unknown + b)).compare(
            DateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31)),
            DateRange(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)),
        )
        assertEquals(5, r.periodA.easyRunCount)
        assertEquals(6, r.periodA.excludedTrailOrTreadmill)
        // EF of period A only from the ROAD runs: 50000 / (140 * 18000), not pulled by the slower trail/mixed groups.
        assertEquals(50000.0 / (140 * 18000), r.periodA.easyEf!!, 1e-12)
        assertEquals(5, r.periodB.easyRunCount)
    }

    @Test
    fun `period comparison with only trail, mixed or unknown runs reports insufficient data instead of comparing`() {
        val a = (1..5).map {
            run(it.toLong(), at("2026-01-0$it"), 10000.0, 3600, 140.0, terrain = com.running.strava.analysis.terrain.Terrain.TRAIL,
                technicality = com.running.strava.analysis.terrain.Technicality.UNKNOWN,
                terrainSource = com.running.strava.analysis.terrain.TerrainSource.STRAVA)
        }
        val b = (100..104).map {
            run(100L + it, at("2026-03-0${it - 99}"), 10000.0, 3300, 140.0, terrain = com.running.strava.analysis.terrain.Terrain.MIXED,
                technicality = com.running.strava.analysis.terrain.Technicality.NON_TECHNICAL,
                terrainSource = com.running.strava.analysis.terrain.TerrainSource.MANUAL, terrainConfirmed = true)
        }
        val r = PeriodComparisonService(FakeActivityRepository(a + b)).compare(
            DateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31)),
            DateRange(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)),
        )
        assertEquals(0, r.periodA.easyRunCount)
        assertEquals(0, r.periodB.easyRunCount)
        assertEquals(EfVerdict.Status.INSUFFICIENT_DATA, r.easyVerdict.status)
        assertTrue(r.verdict.contains("onvoldoende data"))
        assertEquals(null, r.periodA.easyEf)
        assertEquals(null, r.periodB.easyEf)
    }

    @Test
    fun `period comparison - interval EF uses reps with HR only`() {
        val sessions = (1..3).map { run(it.toLong(), at("2026-01-0$it"), 7800.0, 2200, 150.0) }
        val laps = sessions.associate { it.id to sixBy800(170f) }
        val r = PeriodComparisonService(FakeActivityRepository(sessions, laps)).compare(
            DateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31)), DateRange(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)),
        )
        assertEquals(3, r.periodA.intervalSessionCount)
        assertEquals(18, r.periodA.intervalRepCount)
        // 3 x 6 x 800 m in 180 s at 170 bpm: EF = 14400 / (170 * 3240)
        assertEquals(14400.0 / (170 * 3240), r.periodA.intervalEf!!, 1e-12)
        assertEquals("3:45 /km", r.periodA.intervalAvgPace)
        assertEquals(0, r.periodA.easyRunCount)
    }

    @Test
    fun `period comparison - an untagged race-effort run is not an easy run`() {
        // Easy runs: avg HR 140, max 160. One untagged 10 km at avg HR 178 / max 192 (a race not tagged on Strava).
        // Max-HR estimate: 11 values, p95 nearest rank = 11th = 192; 85 % of 192 = 163.2 <= 178 -> hard effort.
        val a = (1..5).map { run(it.toLong(), at("2026-01-0$it"), 10000.0, 3600, 140.0) } +
            run(20, at("2026-01-20"), 10000.0, 2500, 178.0, maxHr = 192.0)
        val b = (1..5).map { run(100L + it, at("2026-03-0$it"), 10000.0, 3600, 140.0) }
        val r = PeriodComparisonService(FakeActivityRepository(a + b)).compare(
            DateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31)),
            DateRange(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)),
        )
        assertEquals(5, r.periodA.easyRunCount)
        assertEquals(1, r.periodA.excludedHardEfforts)
        assertEquals(0, r.periodA.easyRunsWithoutHr)
        // EF only from the 5 easy runs: 50000 / (140 * 18000)
        assertEquals(50000.0 / (140 * 18000), r.periodA.easyEf!!, 1e-12)
        assertEquals(EfVerdict.Status.STABLE, r.easyVerdict.status)
    }

    @Test
    fun `period comparison - auto-lapped reps count once`() {
        // 3 sessions of 3x 2 km (each rep auto-lapped into 2x 1 km) -> 9 reps, not 18.
        fun lap(i: Int, d: Int, t: Int, hr: Float) =
            Lap(i.toLong(), null, t, t, at("2026-01-01"), 0, 0, d.toFloat(), d.toFloat() / t, 0f, hr, hr + 8f, 84f, i + 1, 0)
        val rows = listOf(Triple(1000, 345, 135f), Triple(1000, 345, 140f)) +
            (1..3).flatMap { listOf(Triple(1000, 270, 168f), Triple(1000, 270, 168f), Triple(400, 150, 150f)) } +
            listOf(Triple(1000, 350, 150f))
        val laps = rows.mapIndexed { i, (d, t, hr) -> lap(i, d, t, hr) }
        val sessions = (1..3).map { run(it.toLong(), at("2026-01-0$it"), 10200.0, 2900, 160.0) }
        val r = PeriodComparisonService(FakeActivityRepository(sessions, sessions.associate { it.id to laps })).compare(
            DateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 1, 31)), DateRange(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 3, 31)),
        )
        assertEquals(3, r.periodA.intervalSessionCount)
        assertEquals(9, r.periodA.intervalRepCount)
        assertEquals(540.0, r.periodA.intervalAvgRepSeconds!!, 1e-9)
    }

    @Test
    fun `period comparison uses the same max-HR estimate as every other page`() {
        // No runs in the last 12 months: both fall back to ALL runs (p95 of 12 values = 200).
        // The old "12 months before the newest run" window would only see the 180s.
        val now = ZonedDateTime.now()
        val old = (1..6).map { run(it.toLong(), now.minusYears(3).plusDays(it.toLong()), 10000.0, 3600, 140.0, maxHr = 200.0) }
        val recent = (1..6).map { run(10L + it, now.minusMonths(18).plusDays(it.toLong()), 10000.0, 3600, 140.0, maxHr = 180.0) }
        val tempoish = run(99, now.minusMonths(18).plusDays(10), 10000.0, 3000, 165.0, maxHr = 180.0)
        val runs = old + recent + tempoish
        val repo = FakeActivityRepository(runs)
        assertEquals(200, com.running.strava.analysis.HrZones.estimateMaxHrForRuns(runs, now))
        // avg HR 165 < 85 % of 200 (170): an easy run, not a hard effort.
        val from = DateRange(now.minusMonths(19).toLocalDate(), now.minusMonths(17).toLocalDate())
        val r = PeriodComparisonService(repo).compare(from, from)
        assertEquals(0, r.periodA.excludedHardEfforts)
        assertEquals(7, r.periodA.easyRunCount)
    }

    @Test
    fun `personal records are best efforts over the exact distance`() {
        val now = ZonedDateTime.now()
        val tenK = run(1, now.minusDays(3), 10000.0, 2700)
        val short = run(2, now.minusDays(2), 4900.0, 1089, workoutType = 1)
        val treadmill = run(3, now.minusDays(1), 5000.0, 1000, trainer = true)
        val repo = FakeActivityRepository(
            listOf(tenK, short, treadmill),
            streams = mapOf(
                1L to stream(1500 to 1000.0 / 300, 1200 to 1000.0 / 240), // 5 km @ 5:00 then 5 km @ 4:00
                2L to stream(1089 to 4.5),                                // 4900.5 m @ 4.5 m/s
                3L to stream(1000 to 5.0),
            ),
        )
        val pbs = BestEffortService(repo).personalRecords(listOf(tenK, short, treadmill))
        val byLabel = pbs.records.associateBy { it.label }
        assertEquals("3:42", byLabel.getValue("1 km").time)  // 1000 / 4.5 = 222.2 s, from the 4.9 km race
        assertEquals(2L, byLabel.getValue("1 km").activityId)
        assertEquals("20:00", byLabel.getValue("5 km").time) // fast second half of the 10 km, not the 4.9 km race
        assertEquals(1L, byLabel.getValue("5 km").activityId)
        assertEquals("45:00", byLabel.getValue("10 km").time)
        assertEquals("-", byLabel.getValue("Halve marathon").time)
        assertEquals(1, pbs.treadmillExcluded)
        assertEquals(2, pbs.runsWithStreams)
    }

    @Test
    fun `the running profile gives cadence and volume for the Physiology section`() {
        val now = ZonedDateTime.now()
        val runs = (1..20).map { run(it.toLong(), now.minusDays(it.toLong()), 8000.0, 2800, 145.0, maxHr = 180.0 + it) }
        val profile = CoachService(FakeActivityRepository(runs)).runnerProfile(runs)

        // The fixture records 84 steps per foot per minute, so a full stride is 168 spm.
        assertEquals("168 spm", profile.avgCadence)
        assertEquals(20, profile.totalRuns)
        assertEquals("160,0 km", profile.totalDistance)
        assertTrue(profile.description.isNotBlank())
    }
}
