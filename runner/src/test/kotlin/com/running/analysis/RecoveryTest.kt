package com.running.analysis

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.running.config.GarminProperties
import com.running.garmin.domain.*
import com.running.garmin.recovery.NormSide
import com.running.garmin.recovery.RecoveryAnalyzer
import com.running.garmin.recovery.RecoveryInputs
import com.running.garmin.spi.GarminRepository
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class RecoveryTest {
    private val day = LocalDate.of(2026, 1, 15)
    private val src = GarminSource("test", null, "test")
    private val marker = 4321 // a value that must never appear in a log line

    private class StubRepo(
        val hrv: List<GarminHrvDay> = emptyList(),
        val sleep: List<GarminSleepDay> = emptyList(),
        val rhr: List<GarminRestingHrDay> = emptyList(),
    ) : GarminRepository by mock(GarminRepository::class.java) {
        override fun findHrv(from: LocalDate, to: LocalDate) = hrv.filter { it.calendarDate in from..to }
        override fun findSleep(from: LocalDate, to: LocalDate) = sleep.filter { it.calendarDate in from..to }
        override fun findRestingHr(from: LocalDate, to: LocalDate) = rhr.filter { it.calendarDate in from..to }
        override fun findBodyBattery(from: LocalDate, to: LocalDate) = emptyList<GarminBodyBatteryDay>()
        override fun findBodyBatterySamples(fromMs: Long, toMs: Long) = emptyList<GarminBodyBatterySample>()
        override fun findStress(from: LocalDate, to: LocalDate) = emptyList<GarminStressDay>()
    }

    private fun tokens(manual: Int?): PhysiologyOverrides {
        val m = mock(PhysiologyOverrides::class.java)
        `when`(m.restingHr()).thenReturn(manual)
        return m
    }

    private fun service(repo: GarminRepository, manual: Int? = null) =
        RecoveryService(repo, tokens(manual), GarminProperties(), Clock.fixed(Instant.parse("2026-01-16T10:00:00Z"), ZoneOffset.UTC))

    private fun hrvDays(value: (Int) -> Int) = (0..28).map {
        val v = value(it)
        GarminHrvDay(day.minusDays(it.toLong()), v, v, null, 40, 45, 60, null, "BALANCED", null, src)
    }

    private fun report(repo: GarminRepository = StubRepo(hrv = hrvDays { 50 + it % 2 }), manual: Int? = null) = service(repo, manual).report(day)

    @Test
    fun `service reads the rows, uses Brussels today and returns the version`() {
        val r = report()
        assertEquals(day, r.date)
        assertFalse(r.isToday)
        assertEquals("recovery-v3", r.algorithmVersion)
        assertTrue(r.hrv.hasNight)
        assertEquals(service(StubRepo()).today(), LocalDate.of(2026, 1, 16))
    }

    @Test
    fun `manual resting HR is the fallback`() {
        val r = report(manual = 49)
        assertEquals(49, r.restingHr.value)
        assertEquals(com.running.garmin.recovery.RestingHrSource.MANUAL, r.restingHr.source)
    }

    @Test
    fun `computation logs counts and the version but no health value`() {
        val logger = LoggerFactory.getLogger(RecoveryService::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val old = logger.level
        logger.level = Level.DEBUG
        logger.addAppender(appender)
        try {
            val r = report(StubRepo(hrv = hrvDays { marker }), manual = 4322)
            assertEquals(marker, r.hrv.lastNightAvg)
        } finally {
            logger.detachAppender(appender)
            logger.level = old
        }
        val lines = appender.list.map { it.formattedMessage }
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.any { it.contains("recovery-v3") })
        assertTrue(lines.none { it.contains(marker.toString()) || it.contains("4322") }, lines.toString())
    }

    private val forbidden = listOf("beter", "slechter", "veilig", "klaar om te trainen", "gezond")

    private fun allText(r: com.running.garmin.recovery.RecoveryReport): String {
        val p = RecoveryText.page(r, 450)
        val h = p.hero
        return (listOf(p.summary, p.safety, h.headline) + h.conclusion + h.method + h.components.flatMap { listOf(it.norm, it.deviation, it.aria) } + p.sections.flatMap { s -> s.notes + s.rows.flatMap { listOf(it.label, it.value, it.reference, it.deviation) } } + p.recentNights)
            .joinToString("\n").lowercase()
    }

    @Test
    fun `wording never judges and always carries the safety line`() {
        val high = report(StubRepo(hrv = hrvDays { if (it == 0) 80 else 50 + it % 2 }))
        val low = report(StubRepo(hrv = hrvDays { if (it == 0) 20 else 50 + it % 2 }))
        val textHigh = allText(high)
        val textLow = allText(low)
        // HRV is judged against Garmin's range (45 to 60 ms here), so the direction is stated in ms, not in SD.
        assertTrue("boven garmins bereik" in textHigh)
        assertTrue("onder garmins bereik" in textLow)
        forbidden.forEach { assertFalse(it in textHigh, it); assertFalse(it in textLow, it) }
        assertTrue(RecoveryText.page(high, 450).safety.startsWith("Geen medische beoordeling."))
        assertTrue(RecoveryText.promptBlock(high, 450).contains(RecoveryText.SAFETY))
    }

    @Test
    fun `abstaining metrics say so with counts and use the not-available label`() {
        val r = report(StubRepo())
        val p = RecoveryText.page(r, 450)
        assertTrue(p.summary.startsWith("Onvoldoende data voor een samenvatting"))
        val hrvRows = p.sections.first { it.id == "hrv" }.rows
        assertTrue(hrvRows.any { it.tag == RecoveryTag.NA })
        assertTrue(allText(r).contains("onvoldoende data"))
    }

    @Test
    fun `summary text names the deviating component and direction`() {
        val inputs = RecoveryInputs(
            hrvDays { 50 + it % 2 }, emptyList(),
            (0..28).map { GarminRestingHrDay(day.minusDays(it.toLong()), if (it == 0) 65 else 50 + it % 2, null, null, src) },
            emptyList(), emptyList(), emptyList(), null,
        )
        val sleep = (0..28).map { GarminSleepDay(day.minusDays(it.toLong()), 27000 + it % 2 * 300, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, src) }
        val r = RecoveryAnalyzer.analyze(inputs.copy(sleep = sleep), day, day.plusDays(1), 450, RecoveryService.ZONE)
        // HRV and RHR have data; sleep too: 3 components
        assertTrue(r.readiness.summary.available)
        val text = RecoveryText.summaryText(r)
        assertTrue("rusthartslag hoger dan jouw eigen norm" in text, text)
    }

    @Test
    fun `prompt block carries labels, version and no identifiers`() {
        val block = RecoveryText.promptBlock(report(), 450)
        assertTrue(block.startsWith("<herstel algoritme=\"recovery-v3\""))
        assertTrue(block.contains("[gemeten]"))
        assertTrue(block.contains("[app-schatting]"))
        assertTrue(block.trimEnd().endsWith("</herstel>"))
    }

    @Test
    fun `default date falls back to the latest day with data`() {
        val (d, fellBack) = service(StubRepo(hrv = hrvDays { 50 })).defaultDate() // clock is 2026-01-16, latest row 2026-01-15
        assertEquals(day, d)
        assertTrue(fellBack)
        val (d2, fb2) = service(StubRepo()).defaultDate()
        assertEquals(LocalDate.of(2026, 1, 16), d2)
        assertFalse(fb2)
    }

    @Test
    fun `period page wording is neutral and shows counts`() {
        val page = RecoveryText.periodPage(service(StubRepo(hrv = hrvDays { if (it < 7) 60 else 50 })).periodReport(com.running.garmin.recovery.PeriodKind.WEEK, day), 450)
        val text = (page.rows.flatMap { listOf(it.label, it.value, it.reference, it.deviation) } + page.notes + page.subtitle).joinToString("\n").lowercase()
        assertTrue(page.rows.any { it.reference.contains("n=") })
        forbidden.forEach { assertFalse(it in text, it) }
    }

    private fun withRhr(today: Int?, sleepToo: Boolean = true): com.running.garmin.recovery.RecoveryReport {
        val rhr = (0..28).map { GarminRestingHrDay(day.minusDays(it.toLong()), if (it == 0) today else 50 + it % 2, null, null, src) }.filter { it.restingHr != null }
        val sleep = if (sleepToo) (0..28).map { GarminSleepDay(day.minusDays(it.toLong()), 27000 + it % 2 * 300, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, src) } else emptyList()
        val inputs = RecoveryInputs(hrvDays { 50 + it % 2 }.filter { it.calendarDate != day } + hrvDays { 50 }.first(), sleep, rhr, emptyList(), emptyList(), emptyList(), null)
        return RecoveryAnalyzer.analyze(inputs, day, day.plusDays(1), 450, RecoveryService.ZONE)
    }

    @Test
    fun `sleep card carries the local phase analysis with score and rows`() {
        fun fullSleep(d: LocalDate, minutes: Int, deepPct: Double, lightPct: Double, remPct: Double, awakePct: Double): GarminSleepDay {
            val sleep = minutes * 60
            fun part(p: Double) = Math.round(sleep * p / 100.0).toInt()
            val awake = Math.round(sleep * awakePct / (100.0 - awakePct)).toInt()
            val start = d.minusDays(1).atTime(22, 30).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
            val end = d.atTime(6, 30).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()
            return GarminSleepDay(d, sleep, part(deepPct), part(lightPct), part(remPct), awake, 0, null, start, end, null, null, null, null, null, null, null, src)
        }
        val sleep = (1..28).map { fullSleep(day.minusDays(it.toLong()), 472, 20.0, 55.0, 25.0, 3.0) } +
            fullSleep(day, 486, 25.0, 60.0, 15.0, 2.0)
        val inputs = RecoveryInputs(
            hrvDays { 50 + it % 2 }, sleep,
            (0..28).map { GarminRestingHrDay(day.minusDays(it.toLong()), 50 + it % 2, null, null, src) },
            emptyList(), emptyList(), emptyList(), null,
        )
        val r = RecoveryAnalyzer.analyze(inputs, day, day.plusDays(1), 450, RecoveryService.ZONE)
        val a = RecoveryViewBuilder.day(r, 450).cards.first { it.id == "sleep" }.sleepAnalysis
        assertNotNull(a)
        a!!
        assertEquals("8,5", a.score)
        assertTrue(a.rows.any { it.label == "Diepe slaap" && it.points.contains("/ 10") })
        assertTrue(a.rows.any { it.label == "REM" && it.reference.contains("20–25 %") && it.reference.contains("eigen norm") })
        assertTrue(a.observations.any { "REM 15 %" in it }, a.observations.toString())
        assertTrue(a.generalNote.contains("slaapcyclus"))
        assertTrue(a.method.any { "30 %" in it })
        assertTrue(a.method.any { "30" in it && "regelmaat" in it.lowercase() })

        val block = RecoveryText.sleepPromptBlock(r, 450)
        assertTrue(block.startsWith("<slaap "))
        assertTrue(block.contains("8,5 / 10"), block)
        assertTrue(block.contains("Component REM: 15,0 %; score 4,0 / 10"), block)
        assertTrue(block.contains("eigen mediaan 25,0 % (n=28)"), block)
        assertTrue(block.contains("eigen-normcorrectie -1,0 punt"), block)
        assertTrue(block.contains("Algemene indicatieve ranges voor volwassenen"), block)
        assertTrue(block.contains("Garmin-schatting"), block)
        assertTrue(block.contains(RecoveryText.SAFETY), block)
        assertTrue(RecoveryText.promptBlock(r, 450).contains("Slaapfasen-analyse:"))
    }

    @Test
    fun `hero levels follow the documented rules`() {
        assertEquals(HeroLevel.WITHIN, RecoveryText.heroLevel(withRhr(51)))
        assertEquals(HeroLevel.SLIGHT, RecoveryText.heroLevel(withRhr(52))) // 1.5 SD, one deviating component
        assertEquals(HeroLevel.CLEAR, RecoveryText.heroLevel(withRhr(65))) // strong
        assertEquals(HeroLevel.INSUFFICIENT, RecoveryText.heroLevel(withRhr(51, sleepToo = false))) // 2 of 4 have data
    }

    @Test
    fun `a lower resting heart rate is never deviating on the page`() {
        // Owner decision 2026-11-16: a low resting heart rate is good, only higher counts as deviating.
        val r = withRhr(48)
        assertEquals(HeroLevel.WITHIN, RecoveryText.heroLevel(r))
        val hero = RecoveryText.hero(r, 450)
        assertTrue(hero.conclusion.none { "Afwijkend" in it }, hero.conclusion.toString())
        assertTrue(hero.conclusion.none { "rusthartslag aanhoudend lager" in it }, hero.conclusion.toString())
        val rhr = hero.components.first { it.label == "Rusthartslag" }
        assertEquals("hero-ok", rhr.css)
        assertTrue(rhr.side == NormSide.HIGHER_ONLY)

        val view = RecoveryViewBuilder.day(r, 450)
        val card = view.cards.first { it.id == "rhr" }
        assertEquals("binnen je eigen norm", card.pill!!.text)
        assertTrue(card.note!!.contains("lagere"), card.note)
        assertEquals("cell-ok", view.dayRows.first().cells[2].css) // today's resting heart rate in the day table
        val chart = view.charts["rhr"] as Map<*, *>
        assertEquals("HIGHER_ONLY", chart["side"])
        val lows = chart["fillLow"] as List<*>
        val band = chart["low"] as List<*>
        val i = band.indexOfFirst { it != null }
        assertTrue(i >= 0)
        assertTrue((lows[i] as Double) < (band[i] as Double)) // the green band runs down, not just median minus 1 SD
    }

    /**
     * The shape of the owner's case of 15 November 2026 (73 ms inside a Garmin range of 70 to 79 ms): an HRV value that
     * the own 28-day median (70 ms, robust SD 2.97 ms) would call deviating, while Garmin's balanced range of that night
     * keeps it within the norm. At 75 ms the own norm gives +1.7 SD (deviating under the 1.5 SD band), Garmin's range
     * still says within, and Garmin's range decides.
     */
    private fun ownerHrvCase(): com.running.garmin.recovery.RecoveryReport {
        val last28 = listOf(68, 76, 73, 68, 71, 72, 71, 67, 73, 70, 71, 69, 67, 73, 73, 69, 67, 70, 71, 68, 67, 65, 69, 70, 71, 72, 70, 74)
        val hrv = last28.mapIndexed { i, v -> GarminHrvDay(day.minusDays(i + 1L), v, v, null, 70, 70, 79, null, "BALANCED", null, src) } +
            GarminHrvDay(day, 75, 75, null, 70, 70, 79, null, "BALANCED", null, src)
        val rhr = (0..28).map { GarminRestingHrDay(day.minusDays(it.toLong()), if (it == 0) 51 else 50 + it % 2, null, null, src) }
        val sleep = (0..28).map { GarminSleepDay(day.minusDays(it.toLong()), 27000 + it % 2 * 300, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, src) }
        return RecoveryAnalyzer.analyze(RecoveryInputs(hrv, sleep, rhr, emptyList(), emptyList(), emptyList(), null), day, day.plusDays(1), 450, RecoveryService.ZONE)
    }

    @Test
    fun `HRV is judged against Garmin's range instead of a tight own norm`() {
        val r = ownerHrvCase()
        // The own norm really would have called this day deviating: median 70, robust SD 2.97, deviation +1.69.
        assertEquals(70.0, r.hrv.metric.primary.median)
        assertEquals(1.69, r.hrv.metric.primary.deviation!!, 0.02)
        assertEquals(com.running.garmin.recovery.DeviationBand.DEVIATING, r.hrv.metric.primary.band)

        val hrv = r.readiness.components.first { it.kind == com.running.garmin.recovery.ReadinessKind.HRV }
        assertEquals(com.running.garmin.recovery.ReadinessBasis.GARMIN_RANGE, hrv.basis)
        assertEquals(com.running.garmin.recovery.DeviationBand.WITHIN, hrv.band)
        assertTrue(r.readiness.summary.deviating.isEmpty(), r.readiness.summary.deviating.toString())
        assertEquals(HeroLevel.WITHIN, RecoveryText.heroLevel(r))

        val hero = RecoveryText.hero(r, 450)
        val card = hero.components.first { it.label == "HRV" }
        assertEquals("Garmin-bereik 70 tot 79 ms (Garmin past dit zelf aan)", card.norm)
        assertTrue("75 ms ligt binnen Garmins bereik" in card.deviation, card.deviation)
        assertTrue("eigen mediaan 70 ms" in card.deviation, card.deviation)
        assertTrue(card.position!! > 33.3 && card.position!! < 66.7, "marker sits in the green band: ${card.position}")
        assertEquals("hero-ok", card.css)
        assertTrue(hero.conclusion.any { it.startsWith("Binnen je normen") }, hero.conclusion.toString())
        assertTrue(hero.conclusion.none { "Afwijkend:" in it }, hero.conclusion.toString())
        assertTrue("binnen de norm" in RecoveryText.summaryText(r), RecoveryText.summaryText(r))
        // The HRV detail row tells the same story as the conclusion.
        val rows = RecoveryText.page(r, 450).sections.first { it.id == "hrv" }.rows
        assertTrue(rows.any { "75 ms ligt binnen Garmins bereik" in it.deviation }, rows.toString())
        assertTrue(rows.any { it.label == "HRV: eigen mediaan" && "weegt niet mee" in it.deviation })
    }

    @Test
    fun `HRV outside Garmin's range is still reported as deviating`() {
        val r = ownerHrvCase()
        val outside = r.copy(
            readiness = com.running.garmin.recovery.ReadinessAnalysis.fromComponents(
                r.readiness.components.map {
                    if (it.kind == com.running.garmin.recovery.ReadinessKind.HRV)
                        it.copy(value = 84.0, deviation = 2.11, band = com.running.garmin.recovery.DeviationBand.STRONG)
                    else it
                },
                r.readiness.sleepTarget,
            ),
        )
        assertEquals(HeroLevel.CLEAR, RecoveryText.heroLevel(outside))
        val hero = RecoveryText.hero(outside, 450)
        assertTrue(hero.conclusion.any { "HRV" in it && "boven Garmins bereik" in it }, hero.conclusion.toString())
    }

    @Test
    fun `hero spectrum position is 0 to 100 on minus 3 to plus 3 SD and clamps`() {
        val slight = RecoveryText.hero(withRhr(52), 450).components.first { it.label == "Rusthartslag" }
        assertEquals(75.0, slight.position!!, 1e-9)
        assertEquals("hero-warn", slight.css)
        val strong = RecoveryText.hero(withRhr(90), 450).components.first { it.label == "Rusthartslag" }
        assertEquals(100.0, strong.position!!, 1e-9)
        assertEquals("hero-alert", strong.css)
        val empty = RecoveryText.hero(withRhr(51, sleepToo = false), 450).components.first { it.label == "Slaapduur" }
        assertNull(empty.position)
        assertEquals("hero-na", empty.css)
    }

    @Test
    fun `hero conclusion names the deviating component and carries no numeric score`() {
        val hero = RecoveryText.hero(withRhr(52), 450)
        val text = hero.conclusion.joinToString(" ")
        assertTrue("Afwijkend: rusthartslag hoger dan jouw eigen norm" in text, text)
        assertTrue("Binnen je normen (slaap ook binnen je doel): HRV, slaapduur" in text, text)
        assertTrue("geen diagnose" in text)
        assertTrue(hero.components.none { it.value.matches(Regex("\\d+ ?/ ?100")) })
        forbidden.forEach { assertFalse(it in text.lowercase(), it) }
    }

    @Test
    fun `hero for missing data explains what is missing`() {
        val hero = RecoveryText.hero(report(StubRepo()), 450)
        assertEquals(HeroLevel.INSUFFICIENT, hero.level)
        assertTrue(hero.conclusion.first().startsWith("Er is te weinig data voor een conclusie"))
    }

    private fun structuralSleep(seconds: Int, nights: Int = 29) =
        (0 until nights).map { GarminSleepDay(day.minusDays(it.toLong()), seconds, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, src) }

    @Test
    fun `structural short sleep is within the own norm but outside the target, and the label says so`() {
        val inputs = RecoveryInputs(
            hrvDays { 50 + it % 2 }, structuralSleep(6 * 3600),
            (0..28).map { GarminRestingHrDay(day.minusDays(it.toLong()), 50 + it % 2, null, null, src) }, emptyList(), emptyList(), emptyList(), null,
        )
        val r = RecoveryAnalyzer.analyze(inputs, day, day.plusDays(1), 450, RecoveryService.ZONE)
        val own = r.readiness.components.first { it.kind == com.running.garmin.recovery.ReadinessKind.SLEEP }
        assertEquals(com.running.garmin.recovery.DeviationBand.WITHIN, own.band) // 6 h is her or his own norm
        assertEquals(90.0, r.sleepDebt.target!!.averageShortfallMinutes, 1e-9) // 90 min under 7:30 every night
        assertEquals(com.running.garmin.recovery.DeviationBand.STRONG, r.sleepDebt.target!!.band)
        val dev = r.readiness.summary.deviating.single()
        assertEquals(com.running.garmin.recovery.ReadinessBasis.SLEEP_TARGET, dev.basis)
        assertEquals(HeroLevel.CLEAR, RecoveryText.heroLevel(r))
        val hero = RecoveryText.hero(r, 450)
        assertTrue(hero.conclusion.any { "slaap onder je doel van 7:30 u (gemiddeld 90 min tekort per nacht over 7 nachten" in it }, hero.conclusion.toString())
        assertTrue(hero.components.any { it.label.startsWith("Slaaptekort (doel 7:30 u)") && it.css == "hero-alert" })
        forbidden.forEach { assertFalse(it in hero.conclusion.joinToString(" ").lowercase(), it) }
    }

    @Test
    fun `week hero compares the period median with the 28 days before`() {
        val end = LocalDate.of(2026, 1, 14) // a Wednesday: the window is not a calendar week
        fun series(f: (Int) -> Int?) = (-35..0).mapNotNull { off -> f(off)?.let { end.plusDays(off.toLong()) to it } }
        val hrv = series { if (it >= -6) 70 else 59 + (it % 2 + 2) % 2 * 2 }.map { (d, v) -> GarminHrvDay(d, v, v, null, null, null, null, null, null, null, src) }
        val rhr = series { 50 }.map { (d, v) -> GarminRestingHrDay(d, v, null, null, src) }
        val sleep = series { 27000 }.map { (d, v) -> GarminSleepDay(d, v, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, src) }
        val rep = com.running.garmin.recovery.PeriodAnalysis.analyze(RecoveryInputs(hrv, sleep, rhr, emptyList(), emptyList(), emptyList(), null),
            com.running.garmin.recovery.PeriodKind.WEEK, end, end.plusDays(10), 450)
        val page = RecoveryText.periodPage(rep, 450)
        assertEquals(HeroLevel.CLEAR, page.hero.level) // HRV 70 against a norm of 60, 3 components with data
        assertTrue(page.hero.conclusion.any { "HRV hoger dan jouw eigen norm" in it })
        assertTrue(page.hero.components.any { it.label == "Slaaptekort (doel 7:30 u)" && it.css == "hero-ok" })
        val onlyHrv = com.running.garmin.recovery.PeriodAnalysis.analyze(RecoveryInputs(hrv, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), null),
            com.running.garmin.recovery.PeriodKind.WEEK, end, end.plusDays(10), 450)
        assertEquals(HeroLevel.INSUFFICIENT, RecoveryText.periodPage(onlyHrv, 450).hero.level)
    }
}
