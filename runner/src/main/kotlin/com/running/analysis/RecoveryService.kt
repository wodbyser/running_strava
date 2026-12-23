package com.running.analysis

import com.running.config.GarminProperties
import com.running.garmin.recovery.PeriodAnalysis
import com.running.garmin.recovery.PeriodKind
import com.running.garmin.recovery.PeriodReport
import com.running.garmin.recovery.RecoveryAnalyzer
import com.running.garmin.recovery.RecoveryInputs
import com.running.garmin.recovery.RecoveryReport
import com.running.garmin.recovery.RecoveryWindows
import com.running.garmin.spi.GarminRepository
import com.running.tenant.TenantKey
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap

/** Loads stored Garmin rows and runs the pure recovery analysis. Nothing derived is stored. Logs counts only. */
@Service
class RecoveryService(
    private val repository: GarminRepository,
    private val overrides: PhysiologyOverrides,
    private val properties: GarminProperties,
    private val clock: Clock,
    private val dataRevision: DataRevision? = null,
) {
    init {
        dataRevision?.register { tenant -> evict(tenant) }
    }

    private val log = LoggerFactory.getLogger(javaClass)

    private data class ReportKey(
        val today: LocalDate,
        val day: LocalDate,
        val windows: RecoveryWindows,
        val sleepTargetMinutes: Int,
        val revision: Long,
    )
    private data class PeriodKey(
        val today: LocalDate,
        val kind: PeriodKind,
        val end: LocalDate,
        val windows: RecoveryWindows,
        val sleepTargetMinutes: Int,
        val revision: Long,
    )

    private val reportCache = ConcurrentHashMap<TenantKey<ReportKey>, RecoveryReport>()
    private val periodCache = ConcurrentHashMap<TenantKey<PeriodKey>, PeriodReport>()

    /** Forgets everything cached for one tenant (reset, delete, data change). */
    fun evict(tenant: String?) {
        reportCache.keys.removeIf { it.tenant == tenant }
        periodCache.keys.removeIf { it.tenant == tenant }
    }

    fun today(): LocalDate = LocalDate.now(clock.withZone(ZONE))

    /** Today, or the latest day with an HRV or sleep row in the last 14 days when today has none yet. Second value: fell back. */
    fun defaultDate(): Pair<LocalDate, Boolean> {
        val today = today()
        val from = today.minusDays(14)
        val dates = (repository.findHrv(from, today).map { it.calendarDate } + repository.findSleep(from, today).map { it.calendarDate }).toSet()
        return when {
            today in dates || dates.isEmpty() -> today to false
            else -> dates.max() to true
        }
    }

    private fun load(from: LocalDate, to: LocalDate) = RecoveryInputs(
        hrv = repository.findHrv(from, to),
        sleep = repository.findSleep(from, to),
        restingHr = repository.findRestingHr(from, to),
        bodyBattery = repository.findBodyBattery(from, to),
        bodyBatterySamples = repository.findBodyBatterySamples(
            from.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            to.plusDays(2).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        ),
        stress = repository.findStress(from, to),
        manualRestingHr = overrides.restingHr(),
    )

    private fun logCounts(version: String, view: String, i: RecoveryInputs) = log.info(
        "Recovery computed {} {}: hrv={} sleep={} restingHr={} bodyBattery={} samples={} stress={}",
        version, view, i.hrv.size, i.sleep.size, i.restingHr.size, i.bodyBattery.size, i.bodyBatterySamples.size, i.stress.size,
    )

    fun report(date: LocalDate? = null, w: RecoveryWindows = RecoveryWindows.DEFAULT): RecoveryReport {
        val today = today()
        val day = date ?: today
        val revision = dataRevision ?: return computeReport(day, today, w)
        val key = TenantKey.of(ReportKey(today, day, w, properties.recovery.sleepTargetMinutes, revision.current()))
        reportCache[key]?.let { return it }
        return computeReport(day, today, w).also { reportCache[key] = it }
    }

    private fun computeReport(day: LocalDate, today: LocalDate, w: RecoveryWindows): RecoveryReport {
        val inputs = load(day.minusDays(w.historyDays.toLong() + 1), day)
        val report = RecoveryAnalyzer.analyze(inputs, day, today, properties.recovery.sleepTargetMinutes, ZONE, w)
        logCounts(report.algorithmVersion, "day", inputs)
        return report
    }

    fun periodReport(kind: PeriodKind, date: LocalDate, w: RecoveryWindows = RecoveryWindows.DEFAULT): PeriodReport {
        val today = today()
        val end = minOf(date, today)
        val revision = dataRevision ?: return computePeriodReport(kind, end, today, w)
        val key = TenantKey.of(PeriodKey(today, kind, end, w, properties.recovery.sleepTargetMinutes, revision.current()))
        periodCache[key]?.let { return it }
        return computePeriodReport(kind, end, today, w).also { periodCache[key] = it }
    }

    private fun computePeriodReport(kind: PeriodKind, end: LocalDate, today: LocalDate, w: RecoveryWindows): PeriodReport {
        val (from, to) = PeriodAnalysis.bounds(kind, end)
        val inputs = load(minOf(PeriodAnalysis.previousStart(kind, from), from.minusDays(w.normDays + 2L)), to)
        val report = PeriodAnalysis.analyze(inputs, kind, end, today, properties.recovery.sleepTargetMinutes, w)
        logCounts(report.algorithmVersion, kind.name.lowercase(), inputs)
        return report
    }

    companion object {
        val ZONE: ZoneId = ZoneId.of("Europe/Brussels")
    }
}
