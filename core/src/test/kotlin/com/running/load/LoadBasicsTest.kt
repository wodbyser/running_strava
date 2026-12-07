package com.running.load

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.math.exp

class TrimpTest {
    private val ref = HrReference(200, 60, "test")

    @Test
    fun `60 minutes at x = 0,6 gives 72,9 with b = 1,92`() {
        // HR 144 is x = (144 - 60) / 140 = 0.6
        val r = Trimp.fromStream(T.constantStream(3600, 144), 3600.0, ref, 1.92)!!
        assertEquals(60 * 0.6 * 0.64 * exp(1.92 * 0.6), r.first, 1e-6)
        assertEquals(72.9, r.first, 0.1)
        assertEquals(1.0, r.second, 1e-9)
    }

    @Test
    fun `women's coefficient 1,67 gives a lower value`() {
        val r = Trimp.fromStream(T.constantStream(3600, 144), 3600.0, ref, 1.67)!!
        assertEquals(60 * 0.6 * 0.64 * exp(1.67 * 0.6), r.first, 1e-6)
        assertTrue(r.first < 72.9)
    }

    @Test
    fun `intensity is clamped to 0 and 1`() {
        assertEquals(0.0, ref.intensity(50.0))
        assertEquals(1.0, ref.intensity(230.0))
        assertEquals(0.0, Trimp.perMinute(0.0, 1.92))
        // a minute at the maximum: 1 * 0.64 * e^1.92
        assertEquals(0.64 * exp(1.92), Trimp.perMinute(1.0, 1.92), 1e-9)
        val above = Trimp.fromStream(T.constantStream(60, 230), 60.0, ref, 1.92)!!
        assertEquals(0.64 * exp(1.92), above.first, 1e-6)
    }

    @Test
    fun `a gap of more than 30 s is not interpolated`() {
        val s = T.stream(listOf(0, 10, 20, 100, 110), listOf(144, 144, 144, 144, 144))
        val (trimp, coverage) = Trimp.fromStream(s, 110.0, ref, 1.92)!!
        // valid intervals: 10 + 10 + 10 s (the 80 s gap is dropped)
        assertEquals(30.0 / 60 * Trimp.perMinute(0.6, 1.92), trimp, 1e-9)
        assertEquals(30.0 / 110, coverage, 1e-9)
    }

    @Test
    fun `3 s samples give the same load as 1 s samples`() {
        val a = Trimp.fromStream(T.constantStream(1800, 150, 1), 1800.0, ref, 1.92)!!.first
        val b = Trimp.fromStream(T.constantStream(1800, 150, 3), 1800.0, ref, 1.92)!!.first
        assertEquals(a, b, 1e-6)
    }

    @Test
    fun `heart rate outside 40 to 230 is dropped`() {
        val s = T.stream(listOf(0, 1, 2, 3), listOf(144, 30, 250, 144))
        val (trimp, _) = Trimp.fromStream(s, 3.0, ref, 1.92)!!
        assertEquals(1.0 / 60 * Trimp.perMinute(0.6, 1.92), trimp, 1e-9)
    }

    @Test
    fun `below 80 percent coverage the average heart rate fallback is used and flagged`() {
        // half of the moving time has valid HR
        val s = T.constantStream(1800, 144)
        val r = Trimp.compute(s, 144.0, 3600, ref)
        assertEquals(TrimpSource.AVERAGE, r.source)
        assertEquals(60 * Trimp.perMinute(0.6, 1.92), r.trimp!!, 1e-9)
        assertEquals(0.5, r.coverage, 1e-9)
    }

    @Test
    fun `enough coverage uses the stream`() {
        val r = Trimp.compute(T.constantStream(3600, 144), 144.0, 3600, ref)
        assertEquals(TrimpSource.STREAM, r.source)
    }

    @Test
    fun `an activity without heart rate gives unknown, not 0`() {
        val r = Trimp.compute(null, null, 3600, ref)
        assertNull(r.trimp)
        assertEquals(TrimpSource.NONE, r.source)
    }
}

class DailyLoadTest {
    private val d = T.D0

    @Test
    fun `rest day is 0 and the days before the first heart rate activity are unknown`() {
        val sessions = listOf(T.session(1, d.plusDays(2), trimp = 80.0))
        val first = DailyLoad.firstKnown(sessions)
        assertEquals(d.plusDays(2), first)
        val days = DailyLoad.build(sessions, first, d, d.plusDays(4))
        assertNull(days[0].trimp)
        assertNull(days[1].trimp)
        assertEquals(80.0, days[2].trimp)
        assertEquals(0.0, days[3].trimp)
        assertEquals(0.0, days[4].trimp)
    }

    @Test
    fun `two sessions on one day are summed and flagged`() {
        val sessions = listOf(
            T.session(1, d, SessionClass.EASY, 50.0),
            T.session(2, d, SessionClass.INTERVAL, 70.0),
            T.session(3, d, SessionClass.OTHER, 10.0, isRun = false),
        )
        val day = DailyLoad.build(sessions, d, d, d).single()
        assertEquals(130.0, day.trimp)
        assertEquals(120.0, day.runTrimp)
        assertEquals(10.0, day.otherTrimp)
        assertTrue(day.multiple)
        assertEquals(SessionClass.INTERVAL, day.cls)
        assertEquals(2, day.runCount)
        assertEquals(1, day.otherCount)
    }

    @Test
    fun `a day with only a session without heart rate is unknown`() {
        val sessions = listOf(T.session(1, d, trimp = 60.0), T.session(2, d.plusDays(1), trimp = null))
        val days = DailyLoad.build(sessions, d, d, d.plusDays(1))
        assertEquals(60.0, days[0].trimp)
        assertNull(days[1].trimp)
        assertEquals(1, days[1].withoutHrCount)
    }

    @Test
    fun `without an observation source a day without a session is rest, as before`() {
        val sessions = listOf(T.session(1, d, trimp = 60.0))
        val days = DailyLoad.build(sessions, d, d, d.plusDays(2))
        assertEquals(DayStatus.TRAINING, days[0].status)
        assertEquals(DayStatus.REST, days[1].status)
        assertEquals(0.0, days[1].trimp)
        assertEquals(DayStatus.REST, days[2].status)
    }

    @Test
    fun `a day without a session and without a worn watch is unknown, not rest`() {
        val sessions = listOf(T.session(1, d, trimp = 60.0))
        val evidence = DayEvidence(observedDays = setOf(d, d.plusDays(2)))
        val days = DailyLoad.build(sessions, d, d, d.plusDays(2), evidence)
        assertEquals(DayStatus.TRAINING, days[0].status)
        assertEquals(DayStatus.UNKNOWN, days[1].status)
        assertNull(days[1].trimp) // not a zero: the day may hide a training
        assertEquals(DayStatus.REST, days[2].status)
        assertEquals(0.0, days[2].trimp)
    }

    @Test
    fun `before the first day with watch evidence the old rule stays`() {
        val sessions = listOf(T.session(1, d, trimp = 60.0))
        // Garmin only has rows from day 3 on: the older days keep the fallback instead of becoming unknown
        val evidence = DayEvidence(observedDays = setOf(d.plusDays(3)))
        val days = DailyLoad.build(sessions, d, d, d.plusDays(4), evidence)
        assertEquals(DayStatus.REST, days[1].status)
        assertEquals(0.0, days[1].trimp)
        assertEquals(DayStatus.REST, days[2].status)
        assertEquals(DayStatus.REST, days[3].status)
        assertEquals(DayStatus.UNKNOWN, days[4].status)
    }

    @Test
    fun `an other sport is an other activity, never rest`() {
        val sessions = listOf(T.session(1, d, SessionClass.OTHER, 30.0, isRun = false))
        val day = DailyLoad.build(sessions, d, d, d, DayEvidence(observedDays = emptySet())).single()
        assertEquals(DayStatus.OTHER_ACTIVITY, day.status)
        assertEquals(30.0, day.trimp)

        // an other sport that is switched off for the load is still a known activity with 0 load in the analysis, not a rest day
        val off = DailyLoad.build(emptyList(), d.plusDays(1), d.plusDays(1), d.plusDays(1), DayEvidence(observedDays = emptySet(), otherActivityDays = setOf(d.plusDays(1)))).single()
        assertEquals(DayStatus.OTHER_ACTIVITY, off.status)
        assertEquals(0.0, off.trimp)
    }

    @Test
    fun `coverage counts known, unknown and activity days`() {
        val sessions = listOf(T.session(1, d, trimp = 60.0))
        val evidence = DayEvidence(
            observedDays = setOf(d, d.plusDays(1)),
            otherActivityDays = setOf(d.plusDays(2)),
            unknownActivityDays = setOf(d.plusDays(3)),
        )
        val days = DailyLoad.build(sessions, d, d, d.plusDays(4), evidence)
        val c = DailyLoad.coverage(days, d, d.plusDays(4))
        assertEquals(5, c.days)
        assertEquals(1, c.trainingDays)
        assertEquals(1, c.restDays)
        assertEquals(1, c.otherActivityDays)
        assertEquals(2, c.unknownDays)
        assertEquals(3, c.knownDays)
        assertEquals(0, c.activityWithoutLoadDays)
        assertEquals(60.0, c.coveragePct!!, 1e-9)
    }

    @Test
    fun `a training without heart rate is a known day but not a known load`() {
        val sessions = listOf(T.session(1, d, trimp = null))
        val days = DailyLoad.build(sessions, null, d, d)
        val c = DailyLoad.coverage(days, d, d)
        assertEquals(DayStatus.TRAINING, days.single().status)
        assertEquals(1, c.trainingDays)
        assertEquals(1, c.activityWithoutLoadDays)
        assertEquals(1, c.knownDays)
    }

    @Test
    fun `hard sessions are by class or above the own 90th percentile`() {
        val easy = (0 until 20).map { T.session(it.toLong(), d.plusDays(it.toLong()), trimp = 50.0 + it) }
        val big = T.session(100, d.plusDays(25), trimp = 500.0)
        val tempo = T.session(101, d.plusDays(26), SessionClass.TEMPO, 40.0)
        val ids = HardSessions.ids(easy + big + tempo)
        assertTrue(100L in ids)
        assertTrue(101L in ids)
        assertFalse(5L in ids)
    }

    @Test
    fun `a long calm run with a high load is not hard, a long run with a hard block is`() {
        val history = (0 until 20).map { T.session(it.toLong(), d.plusDays(it.toLong()), trimp = 50.0 + it) }
        val calm = T.session(100, d.plusDays(25), SessionClass.LONG, 500.0).copy(hardShare = 0.05)
        val withBlock = T.session(101, d.plusDays(26), SessionClass.LONG, 500.0).copy(hardShare = 0.30)
        // no zone data: the app cannot see how the time was spent, so the load rule stays on its own
        val unknownZones = T.session(102, d.plusDays(27), SessionClass.LONG, 500.0).copy(hardShare = null)
        val ids = HardSessions.ids(history + calm + withBlock + unknownZones)
        assertFalse(100L in ids)
        assertTrue(101L in ids)
        assertTrue(102L in ids)
    }

    @Test
    fun `the hard share threshold is configurable`() {
        val history = (0 until 20).map { T.session(it.toLong(), d.plusDays(it.toLong()), trimp = 50.0 + it) }
        val run = T.session(100, d.plusDays(25), SessionClass.LONG, 500.0).copy(hardShare = 0.10)
        assertFalse(HardSessions.ids(history + run).contains(100L))
        val strict = LoadConfig(minHardShare = 0.05)
        assertTrue(HardSessions.ids(history + run, strict).contains(100L))
    }
}

class RollingTest {
    private val end = LocalDate.of(2026, 3, 1)

    @Test
    fun `rolling sums by hand`() {
        val daily = (0 until 28).associate { end.minusDays(it.toLong()) to if (it < 7) 10.0 else 5.0 }
        val acute = Rolling.window(daily, end, 7)
        val chronic = Rolling.window(daily, end, 28)
        assertEquals(70.0, acute.sum)
        assertEquals(70.0, acute.perWeek)
        assertEquals(70.0 + 21 * 5.0, chronic.sum)
        assertEquals((70.0 + 105.0) / 4, chronic.perWeek!!, 1e-9)
        // 70 against 43.75 = +60 %
        assertEquals(60.0, Rolling.differencePct(acute, chronic)!!, 1e-9)
    }

    @Test
    fun `the baseline does not overlap the acute window`() {
        val daily = (0 until 35).associate { end.minusDays(it.toLong()) to 10.0 }
        val acute = Rolling.completeWindow(daily, end, 7)
        val base = Rolling.baselineBefore(daily, end, 7, 28)
        assertEquals(70.0, acute.sum)
        assertEquals(280.0, base.sum) // days 8 to 35, not days 1 to 28
        assertEquals(28, base.knownDays)
        assertEquals(0.0, Rolling.differencePct(acute, base)!!, 1e-9)
    }

    @Test
    fun `a heavy week is compared with the weeks before it, not with itself`() {
        // last 7 days 20 a day, the 28 days before that 10 a day
        val daily = (0 until 7).associate { end.minusDays(it.toLong()) to 20.0 } +
            (7 until 35).associate { end.minusDays(it.toLong()) to 10.0 }
        val acute = Rolling.completeWindow(daily, end, 7)
        val base = Rolling.baselineBefore(daily, end, 7, 28)
        // 140 against 70 = +100 %. An overlapping window would say 140 against 87,5 = +60 %.
        assertEquals(100.0, Rolling.differencePct(acute, base)!!, 1e-9)
        assertEquals(60.0, Rolling.differencePct(acute, Rolling.window(daily, end, 28))!!, 1e-9)
    }

    @Test
    fun `70 percent known days rule`() {
        val five = (0 until 5).associate { end.minusDays(it.toLong()) to 10.0 }
        assertEquals(50.0, Rolling.window(five, end, 7).sum) // 5 of 7 = 71 %
        val four = (0 until 4).associate { end.minusDays(it.toLong()) to 10.0 }
        assertNull(Rolling.window(four, end, 7).sum) // 4 of 7 = 57 %
    }

    @Test
    fun `the chronic average divides by the known days, not by the whole window`() {
        val daily = (0 until 24).associate { end.minusDays(it.toLong()) to 10.0 }
        val w = Rolling.window(daily, end, 28)
        assertEquals(240.0, w.sum)
        assertEquals(24, w.knownDays)
        // an unknown day is not a zero: the week comes from the 24 known days, not from 240 / 28 * 7
        assertEquals(240.0 / 24 * 7, w.perWeek!!, 1e-9)
    }

    @Test
    fun `a weekly total needs every day, a missing day is unknown and not zero`() {
        val week = (0 until 7).associate { end.minusDays(it.toLong()) to 10.0 }
        val complete = Rolling.completeWindow(week, end, 7)
        assertEquals(70.0, complete.sum)
        assertEquals(70.0, complete.perWeek)
        assertEquals(7, complete.knownDays)
        assertTrue(complete.ok)

        // 6 of 7 days: the old 70 % rule would report 60 points for a week that is not known
        val six = week - end
        val incomplete = Rolling.completeWindow(six, end, 7)
        assertNull(incomplete.sum)
        assertNull(incomplete.perWeek)
        assertEquals(6, incomplete.knownDays)
        assertFalse(incomplete.ok)

        // rest days that are known (0 points) still count as known days
        val withRest = week + (end to 0.0)
        assertEquals(60.0, Rolling.completeWindow(withRest, end, 7).sum)

        assertNull(Rolling.completeWindow(emptyMap(), end, 7).sum)
        assertEquals(0, Rolling.completeWindow(emptyMap(), end, 7).knownDays)
    }

    @Test
    fun `exponential average with tau 7 by hand`() {
        val from = LocalDate.of(2026, 3, 1)
        val daily = mapOf(from to 100.0, from.plusDays(1) to 0.0, from.plusDays(2) to 0.0)
        val s = Ewma.series(daily, from, from.plusDays(2), 7.0)
        val a = 1 - exp(-1.0 / 7)
        assertEquals(100 * a, s.getValue(from), 1e-9)
        assertEquals(100 * a * exp(-1.0 / 7), s.getValue(from.plusDays(1)), 1e-9)
        assertEquals(100 * a * exp(-2.0 / 7), s.getValue(from.plusDays(2)), 1e-9)
    }

    @Test
    fun `an unknown day holds the value instead of dropping to zero`() {
        val from = LocalDate.of(2026, 3, 1)
        val daily = mapOf(from to 100.0) // the next days have no value at all
        val s = Ewma.series(daily, from, from.plusDays(2), 7.0)
        val a = 1 - exp(-1.0 / 7)
        assertEquals(100 * a, s.getValue(from.plusDays(1)), 1e-9)
        assertEquals(100 * a, s.getValue(from.plusDays(2)), 1e-9)
    }

    @Test
    fun `own band is relative to the own history and needs enough of it`() {
        val history = listOf(100.0, 110.0, 90.0, 105.0, 95.0, 100.0, 120.0, 80.0)
        assertEquals(OwnLevel.HIGH, OwnBand.evaluate(history, 200.0, 8).level)
        assertEquals(OwnLevel.NORMAL, OwnBand.evaluate(history, 101.0, 8).level)
        assertEquals(OwnLevel.LOW, OwnBand.evaluate(history, 10.0, 8).level)
        assertEquals(OwnLevel.UNKNOWN, OwnBand.evaluate(history.take(5), 101.0, 8).level)
    }
}

class MonotonyTest {
    @Test
    fun `monotony and strain by hand`() {
        // days 0, 50, 0, 80, 0, 120, 0: mean 35.714, population SD 45.31
        val (m, note) = Weekly.monotony(listOf(0.0, 50.0, 0.0, 80.0, 0.0, 120.0, 0.0))
        assertNull(note)
        assertEquals(0.788, m!!, 0.001)
        assertEquals(197.1, 250.0 * m, 0.1)
    }

    @Test
    fun `seven identical days give unavailable, not infinite`() {
        val (m, note) = Weekly.monotony(List(7) { 40.0 })
        assertNull(m)
        assertEquals("geen variatie", note)
        assertNull(Weekly.monotony(List(7) { 0.0 }).first)
    }

    @Test
    fun `an incomplete week is excluded`() {
        val d = T.D0
        val sessions = (0 until 7).map { T.session(it.toLong(), d.plusDays(it.toLong()), trimp = 10.0 + it * 10) }
        val days = DailyLoad.build(sessions, d, d, d.plusDays(6))
        val complete = Weekly.build(days, d.plusDays(7)).single()
        assertTrue(complete.complete)
        assertNotNull(complete.monotony)
        // today inside the week: the week is not finished
        val incomplete = Weekly.build(days, d.plusDays(3)).single()
        assertFalse(incomplete.complete)
        assertNull(incomplete.monotony)
        assertNull(incomplete.strain)
    }
}

class ProgressionTest {
    private val d = T.D0

    @Test
    fun `week over week change and change against the mean of 4 weeks`() {
        val weeks = listOf(100.0, 100.0, 100.0, 100.0, 100.0, 150.0).mapIndexed { i, t -> T.week(d.plusWeeks(i.toLong()), t) }
        val rows = Progression.rows(weeks)
        val last = rows.last()
        assertEquals(50.0, last.changePct!!, 1e-9)
        assertEquals(50.0, last.vsMean4Pct!!, 1e-9)
        assertTrue(last.enough)
        assertNull(last.rank) // fewer than 8 earlier changes
        assertFalse(rows.first().enough)
    }

    @Test
    fun `the week after a break is flagged`() {
        val weeks = listOf(100.0, 100.0, 100.0, 100.0, 100.0, 20.0, 100.0).mapIndexed { i, t -> T.week(d.plusWeeks(i.toLong()), t) }
        val rows = Progression.rows(weeks)
        assertTrue(rows.last().afterBreak)
        assertFalse(rows[5].afterBreak)
    }

    @Test
    fun `rank is the share of the owner's own earlier changes at most this one`() {
        val trimps = listOf(100.0, 102.0, 100.0, 104.0, 100.0, 103.0, 100.0, 101.0, 100.0, 102.0, 100.0, 200.0)
        val rows = Progression.rows(trimps.mapIndexed { i, t -> T.week(d.plusWeeks(i.toLong()), t) })
        assertEquals(1.0, rows.last().rank!!, 1e-9)
    }
}

class WeeklyKilojouleTest {
    @Test
    fun `kilojoules are summed over runs with a power meter and null without`() {
        val d = T.D0
        val with = LoadSession(1, d, "a", "Run", true, SessionClass.EASY, 3600, 10000.0, 0.0, null, null, 100.0, TrimpSource.STREAM, 500.0)
        val without = T.session(2, d.plusDays(1))
        val days = DailyLoad.build(listOf(with, without), d, d, d.plusDays(6))
        assertEquals(500.0, Weekly.build(days, d.plusDays(7)).single().kilojoules)
        val none = DailyLoad.build(listOf(without), d, d, d.plusDays(6))
        assertNull(Weekly.build(none, d.plusDays(7)).single().kilojoules)
    }
}

class LoadComponentsTest {
    private val d = T.D0

    private fun run(
        id: Long,
        day: Long,
        minutes: Int = 50,
        km: Double = 10.0,
        elev: Double = 0.0,
        trimp: Double = 100.0,
        hardSeconds: Double? = null,
        cls: SessionClass = SessionClass.EASY,
    ) = T.session(id, d.plusDays(day), cls, trimp, minutes = minutes, km = km).copy(elevationGain = elev, hardSeconds = hardSeconds)

    @Test
    fun `mechanical is distance times speed and hill factors`() {
        assertEquals(10.0, LoadComponents.mechanical(run(1, 0), 300.0), 1e-9)
        // 10 km in 45 min = 270 s/km, so the speed factor is 300 / 270
        assertEquals(10 * (300.0 / 270.0), LoadComponents.mechanical(run(2, 1, minutes = 45), 300.0), 1e-9)
        // 100 m climbing over 10 km adds 10 %
        assertEquals(11.0, LoadComponents.mechanical(run(3, 2, elev = 100.0), 300.0), 1e-9)
        // without a reference pace the speed part stays neutral
        assertEquals(10.0, LoadComponents.mechanical(run(4, 3), null), 1e-9)
        // a cycling activity has no running impact points
        assertEquals(0.0, LoadComponents.mechanical(T.session(5, d, isRun = false), 300.0), 1e-9)
        // one odd downhill sprint cannot dominate: the speed factor is capped
        assertEquals(16.0, LoadComponents.mechanical(run(6, 4, minutes = 10), 300.0), 1e-9)
    }

    @Test
    fun `the reference pace is the median of the recent easy runs`() {
        val easy = (0 until 5).map { run(10L + it, -it.toLong() - 1) }
        val interval = run(20, -10, minutes = 30, cls = SessionClass.INTERVAL)
        assertEquals(300.0, LoadComponents.referencePace(easy + interval, d)!!, 1e-9)
        assertNull(LoadComponents.referencePace(easy.take(4), d))
    }

    @Test
    fun `a period sums the four components`() {
        val sessions = listOf(
            run(1, 0, trimp = 100.0, hardSeconds = 600.0),
            run(2, 1, trimp = 120.0, hardSeconds = 1200.0),
            T.session(3, d.plusDays(2), SessionClass.OTHER, 50.0, isRun = false),
        )
        val p = LoadComponents.of(sessions, d, d.plusDays(2), 300.0)
        assertEquals(220.0, p.cardio, 1e-9) // runs only
        assertEquals(20.0, p.mechanical, 1e-9)
        assertEquals(30.0, p.hardMinutes, 1e-9)
        assertEquals(100.0, p.minutes, 1e-9)
        assertEquals(2, p.runs)
        assertTrue(p.hardKnown)
        assertEquals(0.30, p.hardShare!!, 1e-9)
    }

    @Test
    fun `the usual week is the median of the earlier weeks`() {
        val weeks = (0 until 6).map {
            LoadComponentPeriod(
                from = d.plusWeeks(it.toLong()), to = d.plusWeeks(it.toLong()).plusDays(6),
                cardio = 100.0 + it, mechanical = 10.0, hardMinutes = 20.0, minutes = 300.0,
                km = 50.0, elevation = 100.0, runs = 5, hardKnown = true,
            )
        }
        val usual = LoadComponents.usual(weeks, d.plusWeeks(6), 8)!!
        assertEquals(102.5, usual.cardio, 1e-9)
        assertEquals(10.0, usual.mechanical, 1e-9)
        assertNull(LoadComponents.usual(weeks.take(3), d.plusWeeks(3), 8))
    }
}

class TrimpCalibrationTest {
    private val ref = HrReference(200, 60, "test")

    /** A session of [minutes] at one relative intensity, with a Garmin load made with [trueB]. */
    private fun sample(x: Double, minutes: Double, trueB: Double, noise: Double = 1.0): TrimpCalibration.Sample {
        val minutesByIntensity = mapOf(x to minutes)
        return TrimpCalibration.Sample(minutesByIntensity, noise * 1000 * Trimp.fromMinutes(minutesByIntensity, trueB))
    }

    @Test
    fun `the fit recovers the coefficient the samples were made with`() {
        val trueB = 2.2
        val samples = listOf(0.5, 0.6, 0.7, 0.8, 0.9).flatMap { x ->
            listOf(30.0, 60.0, 90.0).map { sample(x, it, trueB) }
        }
        val fit = TrimpCalibration.fit(samples, 1.92, minN = 12)
        assertEquals(2.2, fit.b!!, 0.02)
        assertEquals(15, fit.n)
        assertTrue(fit.gainPct!! > 0)
        assertEquals(1.92, fit.baseB, 1e-9)
    }

    @Test
    fun `a fit against the edge of the range is reported as a bound`() {
        // Garmin load made with a far steeper coefficient than the searched range allows
        val samples = listOf(0.5, 0.6, 0.7, 0.8, 0.9).flatMap { x ->
            listOf(30.0, 60.0, 90.0).map { sample(x, it, 3.6) }
        }
        val fit = TrimpCalibration.fit(samples, 1.92, minN = 12)
        assertTrue(fit.atBound)
        assertEquals(2.8, fit.b!!, 1e-9)
    }

    @Test
    fun `too few samples give no suggestion`() {
        val fit = TrimpCalibration.fit(listOf(sample(0.6, 60.0, 2.0)), 1.92)
        assertNull(fit.b)
        assertEquals(1, fit.n)
        assertNull(fit.gainPct)
    }
}
