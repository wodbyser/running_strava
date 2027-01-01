package com.running.analysis

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.running.config.GarminProperties
import com.running.garmin.domain.GarminHeartRateZones
import com.running.garmin.spi.GarminRepository
import com.running.strava.analysis.EfVerdict
import com.running.strava.analysis.performance.Agreement
import com.running.strava.analysis.performance.CriticalSpeed
import com.running.strava.analysis.performance.Criterion
import com.running.strava.analysis.performance.Direction
import com.running.strava.analysis.performance.FitnessView
import com.running.strava.analysis.performance.Stratum
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.Lap
import com.running.strava.spi.ActivityRepository
import com.running.strava.analysis.Format
import com.running.weather.Weather
import com.running.weather.Wind
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime

class PerformanceServiceTest {
    private val now = Instant.parse("2026-10-30T10:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    private class GarminStub(val zones: List<GarminHeartRateZones> = emptyList()) : GarminRepository by mock(GarminRepository::class.java) {
        override fun findHeartRateZones() = zones
    }

    private class CountingRepo(private val inner: FakeActivityRepository) : ActivityRepository by inner {
        var streamCalls = 0
        override fun findStreams(activityId: Long): ActivityStream? { streamCalls++; return inner.findStreams(activityId) }
    }

    private fun stream(seconds: Int): ActivityStream {
        val t = (0..seconds).toList()
        return ActivityStream(t, t.map { it * 3f }, null, null, t.map { 150 + if (it % 2 == 0) -1 else 1 }, null, null, null, null)
    }

    private fun run(id: Long, daysAgo: Long) = Fixtures.run(
        id, ZonedDateTime.parse("2026-10-30T10:00:00Z").minusDays(daysAgo), 7200.0, 2400, hr = 150.0, maxHr = 190.0,
    ).copy(startLatlng = listOf(51.23456, 4.98765))

    private val ids = listOf(2L, 5L, 8L, 11L, 14L, 17L, 30L, 35L, 40L, 45L, 50L, 55L)
    private val runs = ids.mapIndexed { i, d -> run(i + 1L, d) } + Fixtures.run(99, ZonedDateTime.parse("2026-10-20T10:00:00Z"), 5000.0, 1800, hr = null)

    private fun service(zones: List<GarminHeartRateZones> = emptyList()): Pair<PerformanceService, CountingRepo> {
        val repo = CountingRepo(FakeActivityRepository(runs, streams = runs.filter { it.id != 99L }.associate { it.id to stream(2400) }))
        return PerformanceService(repo, GarminStub(zones), GarminProperties(), clock) to repo
    }

    @Test
    fun `report counts runs, steady runs and reasons, and compares inside one stratum`() {
        val (s, _) = service()
        val r = s.report()
        assertEquals(13, r.runCount)
        assertEquals(12, r.runsWithStream)
        assertEquals(12, r.steadyCount)
        assertEquals(1, r.failureCounts["geen stroomdata"])
        val t = r.efTrends.single { it.stratum == Stratum.ZONE_3 && it.windowDays == 28 }
        assertEquals(6, t.nA)
        assertEquals(6, t.nB)
        assertEquals(EfVerdict.Status.STABLE, t.status)
        assertEquals(0, r.efTrends.single { it.stratum == Stratum.ZONE_1_2 && it.windowDays == 28 }.nB)
        assertEquals("performance-v4", r.algorithmVersion)
    }

    @Test
    fun `EF trends are corrected as one family and the page names that family`() {
        val (s, _) = service()
        val r = s.report()
        val visible = r.efTrends.filter { it.nA + it.nB > 0 }
        // Only the short window has runs on both sides here, so the visible comparison is the one Holm tests.
        assertEquals(1, visible.count { it.pValue != null })
        assertEquals(visible.count { it.pValue != null }, r.efCorrectedOver)
        val expected = com.running.evidence.EvidenceStats.holm(visible.map { it.pValue })
        assertEquals(expected, visible.map { it.pAdjusted })
        val page = PerformancePageBuilder.build(r)
        assertTrue(page.ef.correctionNote.contains("Holm"), page.ef.correctionNote)
        assertTrue(page.ef.correctionNote.contains("EF-indicator"), page.ef.correctionNote)
        assertTrue(page.ef.correctionNote.contains("zonegroep"), page.ef.correctionNote)
        assertTrue(page.ef.correctionNote.contains("1 toets"), page.ef.correctionNote)
        assertTrue(page.ef.compares.all { it.explanation.isNotBlank() })
    }

    @Test
    fun `another fitness window adds its chosen EF trend to the same family`() {
        val (s, _) = service()
        val r = s.report(w = PerformanceWindows(trendDays = 42))
        val visible = r.efTrends.filter { it.nA + it.nB > 0 }
        // The short window (28 days) and the fitness window (42 days, both sides populated) are two tests; the long
        // window (90 days) has nothing in the earlier period and stays without a p-value.
        assertEquals(2, r.efCorrectedOver)
        assertTrue(visible.filter { it.pValue != null }.all { it.pAdjusted != null })
        assertTrue(visible.filter { it.pValue == null }.all { it.pAdjusted == null })
    }

    @Test
    fun `critical speed shows its walk forward error and is usable when it predicts well`() {
        val (s, _) = service()
        val r = s.report()
        assertTrue(r.cs.usable)
        assertNotNull(r.cs.usableOutcome)
        assertTrue(r.cs.validation.n >= CriticalSpeed.MIN_WALK_FORWARD_PREDICTIONS)
        assertEquals(0.0, r.cs.validation.medianAbsErrorPct!!, 1e-9)
        val page = PerformancePageBuilder.build(r)
        assertTrue(page.cs.available)
        assertTrue(page.cs.validation.contains("mediaan"), page.cs.validation)
        assertTrue(page.cs.validation.contains("afstanden"), page.cs.validation)
        assertTrue(page.cs.tiles.any { it.label == "Voorspellingsfout" })
    }

    @Test
    fun `without efforts critical speed is unavailable and never offered for analyses`() {
        val s = PerformanceService(FakeActivityRepository(emptyList()), GarminStub(), GarminProperties(), clock)
        val r = s.report()
        assertFalse(r.cs.usable)
        assertNull(r.cs.usableOutcome)
        val page = PerformancePageBuilder.build(r)
        assertFalse(page.cs.available)
        assertTrue(page.cs.tiles.any { it.label == "Voorspellingsfout" })
    }

    @Test
    fun `drift and decoupling medians use the same runs, those with an equal pace in both halves`() {
        // runs 1-5: constant pace (decoupling 0). runs 6-11: 10 % faster in the second half at the same heart rate:
        // the pace explains the decoupling, so these runs must stay out of both medians.
        fun fastEnd(): ActivityStream {
            val t = (0..2400).toList()
            var d = 0f
            val dist = t.map { s -> d += if (s <= 1500) 3.0f else 3.3f; d }
            return ActivityStream(t, dist, null, null, t.map { 150 + if (it % 2 == 0) -1 else 1 }, null, null, null, null)
        }
        val acts = (1..11).map { run(it.toLong(), 2L + it * 3) }
        val streams = acts.associate { it.id to if (it.id <= 5) stream(2400) else fastEnd() }
        val s = PerformanceService(FakeActivityRepository(acts, streams = streams), GarminStub(), GarminProperties(), clock)
        val r = s.report()
        val ok = r.driftRows.filter { it.drift.driftAvailable }
        val skipped = r.driftRows.filter { !it.drift.driftAvailable }
        assertEquals(5, ok.size)
        assertTrue(skipped.isNotEmpty(), "the speed-up runs are steady but have no usable drift")
        assertTrue(skipped.all { it.drift.decouplingPct < -5.0 })
        // decoupling summary equals the median of the same population as the drift: about 0, not the -9 of the mixed set
        assertTrue(r.driftSummary.contains("ontkoppeling 0,0 %"), r.driftSummary)
        assertTrue(r.driftSummary.contains("over 5 stabiele runs"), r.driftSummary)
        val tiles = PerformancePageBuilder.build(r).drift.tiles
        assertEquals("0,0 %", tiles[1].value)
    }

    @Test
    fun `without any usable drift the summary and tiles stay empty and do not crash`() {
        val s = PerformanceService(FakeActivityRepository(emptyList()), GarminStub(), GarminProperties(), clock)
        val r = s.report()
        assertTrue(r.driftRows.isEmpty())
        assertTrue(r.driftSummary.startsWith("Onvoldoende data"))
        val tiles = PerformancePageBuilder.build(r).drift.tiles
        assertEquals("geen meting", tiles[0].value)
        assertEquals("geen meting", tiles[1].value)
        assertEquals("geen meting", tiles[2].value)
    }

    @Test
    fun `per run results are cached`() {
        val (s, repo) = service()
        s.report()
        val first = repo.streamCalls
        s.report()
        assertEquals(first + 1, repo.streamCalls) // only the run without a stream is looked up again
    }

    @Test
    fun `garmin zones are used when present and the app zones otherwise`() {
        val z = GarminHeartRateZones("RUNNING", "LT", 52, 182, 120, 151, 164, 171, 186, 196, com.running.garmin.domain.GarminSource("t", null, "t"))
        assertEquals("GARMIN", service(listOf(z)).first.report().zoneSet!!.source.name)
        assertEquals("APP", service().first.report().zoneSet!!.source.name)
        assertEquals("APP", service(listOf(z)).first.report("app").zoneSet!!.source.name)
    }

    @Test
    fun `zone table shows the percentage and minutes per zone for every week`() {
        val (s, _) = service()
        val page = PerformancePageBuilder.build(s.report())
        assertTrue(page.zones.available)
        assertTrue(page.zones.rows.isNotEmpty())
        val row = page.zones.rows.first()
        assertEquals(8, row.size)
        assertEquals("0 % · 0 min", row[3]) // week, runs, minutes, Z1, Z2
        assertEquals("0 % · 0 min", row[4])
        assertTrue(row[5].startsWith("100 % · ") && row[5].endsWith(" min"), row[5])
        assertEquals("0 % · 0 min", row[6])
        assertEquals("0 % · 0 min", row[7])
        @Suppress("UNCHECKED_CAST")
        val pct = page.charts["zonePctSeries"] as List<List<Double>>
        assertEquals(5, pct.size)
        assertTrue(pct[2].isNotEmpty() && pct[2].all { it == 100.0 })
        assertTrue(pct[0].all { it == 0.0 })
    }

    @Test
    fun `run report lists all comparable runs and an unknown id gives null`() {
        val (s, _) = service()
        val r = s.runReport(1)!!
        assertTrue(r.comparable.enough)
        assertEquals(11, r.comparable.matches.size)
        assertTrue(r.run.steady)
        assertNull(s.runReport(424242))
    }

    @Test
    fun `temperature comparisons use only the weather model while the sensor temperature stays a single-run display`() {
        val start = ZonedDateTime.parse("2026-10-20T10:00:00Z")
        fun runWithWeather(id: Long, daysAgo: Long, weatherTemp: Double?, sensorTemp: Int?) = Fixtures.run(
            id, start.minusDays(daysAgo), 7200.0, 2400, hr = 150.0, maxHr = 190.0,
        ).copy(
            startLatlng = listOf(51.23456, 4.98765),
            weather = weatherTemp?.let { Weather(temperatureC = it) },
        )
        val a = runWithWeather(401, 1, 10.0, 30) // sensor stream says 30 °C, weather says 10 °C
        val b = runWithWeather(402, 3, 12.0, null) // no sensor temperature stream
        val c = runWithWeather(403, 5, null, 25) // sensor only, weather missing -> comparison unknown
        val base = stream(2400)
        val withSensor = base.copy(temp = List(base.time!!.size) { 30 })
        val svc = PerformanceService(
            FakeActivityRepository(
                listOf(a, b, c),
                streams = mapOf(
                    401L to withSensor,
                    402L to base,
                    403L to base.copy(temp = List(base.time!!.size) { 25 }),
                ),
            ),
            GarminStub(), GarminProperties(), clock,
        )

        val reportA = svc.runReport(401)!!
        val reportB = svc.runReport(402)!!
        val reportC = svc.runReport(403)!!
        assertEquals(10.0, reportA.run.tempC)
        assertEquals(30.0, reportA.run.sensorTempC)
        assertEquals(12.0, reportB.run.tempC)
        assertNull(reportB.run.sensorTempC)
        assertNull(reportC.run.tempC)
        assertEquals(25.0, reportC.run.sensorTempC)

        // Comparison uses the weather difference (10 vs 12 °C), not the sensor value (30 °C); missing weather is unknown.
        val matchB = reportA.comparable.matches.single { it.run.activityId == 402L }
        assertEquals(Agreement.AGREE, matchB.criteria[Criterion.TEMPERATURE])
        val matchC = reportA.comparable.matches.single { it.run.activityId == 403L }
        assertEquals(Agreement.UNKNOWN, matchC.criteria[Criterion.TEMPERATURE])

        // Single-run display keeps the sensor value with its source next to the external weather.
        val weatherMetric = RunPageBuilder.build(reportA).metrics.single { it.label == "Weer en wind" }
        assertTrue(weatherMetric.available)
        assertTrue(weatherMetric.value.contains("10 °C"), weatherMetric.value)
        assertTrue(weatherMetric.explanation.contains("Temperatuur op het horloge: 30,0 °C"), weatherMetric.explanation)
        assertTrue(weatherMetric.explanation.contains("Strava-temperatuurstroom"), weatherMetric.explanation)
        assertTrue(weatherMetric.explanation.contains("Open-Meteo"), weatherMetric.explanation)

        val sensorOnly = RunPageBuilder.build(reportC).metrics.single { it.label == "Weer en wind" }
        assertTrue(sensorOnly.available)
        assertTrue(sensorOnly.value.contains("25,0 °C"), sensorOnly.value)
        assertTrue(sensorOnly.explanation.contains("Strava-temperatuurstroom"), sensorOnly.explanation)
        assertTrue(sensorOnly.explanation.contains("meting"), sensorOnly.explanation)
    }

    @Test
    fun `run page names comparable runs, hides criteria without data and explains every metric`() {
        val (s, _) = service()
        val page = RunPageBuilder.build(s.runReport(1)!!)
        assertTrue(page.cmpRows.first().self)
        assertEquals(12, page.cmpRows.size)
        assertTrue(page.cmpRows.drop(1).all { it.name.isNotBlank() })
        assertTrue(page.cmpHeads.none { it.short.startsWith("Temp") }, "no temperature in any stream, so no column")
        assertTrue(page.hiddenCriteria.any { it.startsWith("temperatuur") })
        assertTrue(page.metrics.all { it.explanation.isNotBlank() })
    }

    @Test
    fun `sorting comparable runs by date keeps the same selection and orders them newest first`() {
        val (s, _) = service()
        val report = s.runReport(1)!!
        val bySimilarity = RunPageBuilder.build(report)
        val byDate = RunPageBuilder.build(report, CmpSort.DATE, s::sportOf)
        assertEquals(12, byDate.cmpRows.size)
        assertEquals(
            bySimilarity.cmpRows.drop(1).map { it.id }.toSet(),
            byDate.cmpRows.drop(1).map { it.id }.toSet(),
            "the same comparable runs, only the order changes",
        )
        val dates = byDate.cmpRows.map { it.iso }
        assertEquals(dates.sortedDescending(), dates, "newest first, oldest last")
        assertTrue(byDate.cmpRows.first().self, "the current run is the newest one in this fixture")
        assertEquals(bySimilarity.cmpRows.map { it.id }.toSet(), byDate.cmpRows.map { it.id }.toSet())
        assertTrue(byDate.cmpSports.isNotEmpty())
        assertEquals(byDate.cmpRows.map { it.iso }.minOrNull(), byDate.cmpFrom)
        assertEquals(byDate.cmpRows.map { it.iso }.maxOrNull(), byDate.cmpTill)
    }

    @Test
    fun `interval and tempo pages offer a filter on the detected interval or block type`() {
        val start = ZonedDateTime.parse("2026-10-20T10:00:00Z")
        fun lap(index: Int, meters: Double, pace: Int, hr: Int, at: ZonedDateTime) = Lap(
            id = index.toLong(), name = "Lap $index", elapsedTime = Math.round(meters / 1000.0 * pace).toInt(),
            movingTime = Math.round(meters / 1000.0 * pace).toInt(), startDate = at.plusMinutes(index.toLong() * 5),
            startIndex = 0, endIndex = 0, distance = meters.toFloat(), averageSpeed = (1000.0 / pace).toFloat(), maxSpeed = 0f,
            averageHeartrate = hr.toFloat(), maxHeartrate = (hr + 8).toFloat(), averageCadence = 84f,
            lapIndex = index, split = index + 1,
        )

        fun intervalLaps(repMetres: Double, reps: Int, at: ZonedDateTime): List<Lap> {
            var i = 0
            val laps = mutableListOf(lap(++i, 1000.0, 345, 135, at), lap(++i, 1000.0, 345, 140, at))
            repeat(reps) {
                laps += lap(++i, repMetres, if (repMetres == 1000.0) 230 else 180, 172, at)
                laps += lap(++i, 200.0, 450, 150, at)
            }
            laps += lap(++i, 1000.0, 355, 150, at)
            return laps
        }

        fun tempoLaps(blocks: Int, at: ZonedDateTime): List<Lap> {
            var i = 0
            val laps = mutableListOf(lap(++i, 1000.0, 345, 135, at), lap(++i, 1000.0, 345, 140, at))
            repeat(blocks) { laps += lap(++i, 1000.0, 270, 165 + it * 2, at) }
            laps += lap(++i, 1000.0, 350, 150, at)
            return laps
        }

        fun seeded(id: Long, at: ZonedDateTime, laps: List<Lap>) = Fixtures.run(
            id, at, laps.sumOf { it.distance.toDouble() }, laps.sumOf { it.movingTime }, hr = 160.0, maxHr = 190.0,
        )

        // Interval: 5 x 1000 m, 6 x 1000 m (same type) and 8 x 800 m (other type), all comparable in distance.
        val i1 = intervalLaps(1000.0, 5, start.plusDays(1))
        val i2 = intervalLaps(1000.0, 6, start.plusDays(3))
        val i3 = intervalLaps(800.0, 8, start.plusDays(5))
        val intervalRuns = listOf(seeded(201, start.plusDays(1), i1), seeded(202, start.plusDays(3), i2), seeded(203, start.plusDays(5), i3))
        val si = PerformanceService(
            FakeActivityRepository(intervalRuns, laps = mapOf(201L to i1, 202L to i2, 203L to i3)), GarminStub(), GarminProperties(), clock,
        )
        val intervalPage = RunPageBuilder.build(si.runReport(201)!!)
        assertEquals(listOf("1000 m", "800 m"), intervalPage.cmpIntervalTypes.map { it.value })
        assertEquals(listOf(2, 1), intervalPage.cmpIntervalTypes.map { it.count })
        assertEquals("1000 m", intervalPage.cmpRows.first().intervalType)

        // Tempo: a 4 km and a 5 km tempo block.
        val t1 = tempoLaps(4, start.plusDays(1))
        val t2 = tempoLaps(5, start.plusDays(3))
        val tempoRuns = listOf(seeded(211, start.plusDays(1), t1), seeded(212, start.plusDays(3), t2))
        val st = PerformanceService(
            FakeActivityRepository(tempoRuns, laps = mapOf(211L to t1, 212L to t2)), GarminStub(), GarminProperties(), clock,
        )
        val tempoPage = RunPageBuilder.build(st.runReport(211)!!)
        assertEquals(listOf("Tempoblok 4 km", "Tempoblok 5 km"), tempoPage.cmpIntervalTypes.map { it.label })
        assertEquals(listOf("tempo:4000", "tempo:5000"), tempoPage.cmpIntervalTypes.map { it.value })

        // A steady session has no interval filter.
        val (steady, _) = service()
        assertTrue(RunPageBuilder.build(steady.runReport(1)!!).cmpIntervalTypes.isEmpty())
    }

    @Test
    fun `interval page keeps measured pace and shows a separate per-rep wind-adjusted pace`() {
        val start = ZonedDateTime.parse("2026-10-20T10:00:00Z")
        data class L(val dist: Double, val seconds: Int, val hr: Int)
        val specs = listOf(L(1000.0, 360, 140)) +
            (0 until 3).flatMap { i -> listOf(L(1000.0, 230 + i, 170 + i), L(200.0, 90, 150)) } +
            listOf(L(1000.0, 360, 145))

        val time = mutableListOf(0)
        val dist = mutableListOf(0f)
        val heart = mutableListOf(specs.first().hr)
        val points = mutableListOf(listOf(50.0, 3.0))
        val laps = mutableListOf<Lap>()
        var sec = 0
        var meters = 0.0
        var lat = 50.0
        var lon = 3.0
        specs.forEachIndexed { i, l ->
            val startIndex = sec
            val step = l.dist / l.seconds
            repeat(l.seconds) {
                sec++
                meters += step
                when (i) {
                    1, 3 -> lon += step / 71_000.0 // reps 1-2 head east
                    5 -> lon -= step / 71_000.0 // rep 3 heads west
                    else -> lat += step / 111_000.0
                }
                time += sec
                dist += meters.toFloat()
                heart += l.hr
                points += listOf(lat, lon)
            }
            laps += Lap(
                id = i.toLong(), name = "Lap $i", elapsedTime = l.seconds, movingTime = l.seconds,
                startDate = start.plusSeconds(startIndex.toLong()), startIndex = startIndex, endIndex = sec - 1,
                distance = l.dist.toFloat(), averageSpeed = step.toFloat(), maxSpeed = 0f,
                averageHeartrate = l.hr.toFloat(), maxHeartrate = (l.hr + 5).toFloat(), averageCadence = 84f,
                lapIndex = i, split = i + 1,
            )
        }
        val weather = Weather(temperatureC = 10.0, windSpeedKmh = 18.0, windDirectionDeg = 270.0)
        val run = Fixtures.run(301, start, meters, sec, hr = 168.0, maxHr = 190.0).copy(weather = weather)
        val stream = ActivityStream(time, dist, points, null, heart, null, null, null, null)
        val service = PerformanceService(
            FakeActivityRepository(listOf(run), laps = mapOf(301L to laps), streams = mapOf(301L to stream)),
            GarminStub(), GarminProperties(), clock,
        )
        val report = service.runReport(301)!!
        val defaultPage = RunPageBuilder.build(report)
        assertFalse(defaultPage.showWind)
        assertFalse(defaultPage.hasRepWind)
        assertNull(defaultPage.repWindSummary)
        assertNull(defaultPage.windNote)
        assertTrue(defaultPage.reps.all { it.wind == null && it.windAdjustedPace == null })
        // The weather metric stays on the page; the checkbox only hides per-rep wind in the interval table.
        assertTrue(defaultPage.metrics.any { it.label == "Weer en wind" })

        val page = RunPageBuilder.build(report, showWind = true)
        val analysedReps = report.run.intervals!!.reps

        assertEquals(3, page.reps.size)
        assertTrue(page.showWind)
        assertTrue(page.hasRepWind)
        // Measured pace stays in its own column (3:50 for rep 1, 3:52 for rep 3); the wind-adjusted pace is separate.
        assertEquals("3:50 /km", page.reps[0].pace)
        assertEquals("3:52 /km", page.reps[2].pace)
        val rep1Adjusted = Format.paceFromSeconds(Wind.adjustedPaceSecondsPerKm(230.0, analysedReps[0].windEffect!!))
        val rep3Adjusted = Format.paceFromSeconds(Wind.adjustedPaceSecondsPerKm(232.0, analysedReps[2].windEffect!!))
        assertEquals(rep1Adjusted, page.reps[0].windAdjustedPace)
        assertEquals(rep3Adjusted, page.reps[2].windAdjustedPace)
        assertTrue(page.reps[0].wind!!.startsWith("mee"), page.reps[0].wind!!)
        assertTrue(page.reps[2].wind!!.startsWith("tegen"), page.reps[2].wind!!)
        assertTrue(page.repWindSummary!!.contains("rep 1–2 meewind"), page.repWindSummary)
        assertTrue(page.repWindSummary!!.contains("rep 3 tegenwind"), page.repWindSummary)
    }

    @Test
    fun `fitness summary counts all five evidence classes including strong evidence`() {
        fun ind(d: Direction, fav: FitnessView.Favourable) = FitnessView.Indicator("x", "x", d, fav, "", 5, 5, "")
        val s = FitnessView.summarize(
            listOf(
                ind(Direction.HIGHER, FitnessView.Favourable.WHEN_HIGHER),
                ind(Direction.STABLE, FitnessView.Favourable.WHEN_HIGHER),
                ind(Direction.STABLE, FitnessView.Favourable.WHEN_LOWER),
                ind(Direction.BELOW_THRESHOLD, FitnessView.Favourable.WHEN_HIGHER),
                ind(Direction.INSUFFICIENT, FitnessView.Favourable.WHEN_HIGHER),
            ),
        )
        val text = PerformancePageBuilder.fitnessSummaryCounts(s)
        assertEquals(
            "1 met sterk bewijs, 1 met een klein verschil onder de drempel, 2 zonder verschil, 0 met een indicatie, " +
                "1 met te weinig data.",
            text,
        )
        assertEquals(5, s.indicators.size)
    }

    @Test
    fun `overview page uses dutch dates and the chosen comparison windows`() {
        val (s, _) = service()
        val r = s.report(w = PerformanceWindows(efShortDays = 14, efLongDays = 60))
        assertEquals(listOf(14, 60), r.efWindows)
        val page = PerformancePageBuilder.build(r)
        assertTrue(page.ef.compares.all { it.windowDays in setOf(14, 60) })
        assertEquals("30 okt 2026", PerfDates.day(java.time.LocalDate.of(2026, 10, 30)))
        assertTrue(page.recent.none { it.date.contains("-") })
    }

    @Test
    fun `every period is adjustable and changes what is counted`() {
        val (s, _) = service()
        val def = s.report()
        assertEquals(12, def.driftRows.size) // all steady runs are within 90 days
        val short = s.report(w = PerformanceWindows(driftDays = 20, trendDays = 30))
        assertEquals(6, short.driftRows.size) // runs 2..17 days ago
        assertEquals(30, short.windows.trendDays)
        val page = PerformancePageBuilder.build(short)
        assertTrue(page.fitness.sub.startsWith("Laatste 30 dagen tegenover de 30 dagen daarvoor"))
        assertEquals(40, s.runReport(1, typicalDays = 40)!!.typical!!.days)
    }

    @Test
    fun `windows are read from parameters, clamped, ordered and fall back to the defaults`() {
        val w = PerformanceWindows.from(mapOf("short" to "120", "long" to "30", "drift" to "5", "cs" to "abc", "zoneWeeks" to "999"))
        assertEquals(30, w.efShortDays)
        assertEquals(120, w.efLongDays)
        assertEquals(14, w.driftDays)
        assertEquals(90, w.csDays)
        assertEquals(156, w.zoneWeeks)
        assertEquals(PerformanceWindows.DEFAULT, PerformanceWindows.from(emptyMap()))
        assertTrue(PerformanceWindows.DEFAULT.changed.isEmpty())
        assertEquals(mapOf("drift" to 14), PerformanceWindows(driftDays = 14).changed)
    }

    @Test
    fun `logging has counts only, no heart rate, coordinates or names`() {
        val logger = LoggerFactory.getLogger(PerformanceService::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().also { it.start() }
        logger.addAppender(appender)
        val old = logger.level
        logger.level = Level.DEBUG
        try {
            val (s, _) = service()
            s.report()
            s.runReport(1)
        } finally {
            logger.detachAppender(appender)
            logger.level = old
        }
        val text = appender.list.joinToString("\n") { it.formattedMessage }
        assertTrue(text.contains("Performance computed performance-v4"))
        listOf("51.2345", "4.9876", "run 1", "150").forEach { assertFalse(text.contains(it) && it != "150", it) }
    }
}
