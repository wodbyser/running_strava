package com.running.frontend

import com.running.analysis.PainService
import com.running.strava.analysis.ActivityTime
import com.running.strava.analysis.isRun
import com.running.strava.spi.ActivityRepository
import org.springframework.stereotype.Component
import java.time.LocalDate

/**
 * The markers every time chart draws on its axis (improvement plan 3.3): the races marked on Strava and the pain logs.
 * One source, so the same two lists feed the same plugin on every page.
 */
@Component
class ChartMarkers(
    private val activityRepository: ActivityRepository,
    private val painService: PainService,
) {
    fun races(): List<Map<String, String>> = activityRepository.findAll()
        .filter { it.isRun() && it.workoutType == 1 }
        .map { mapOf("date" to ActivityTime.localDate(it).toString(), "label" to it.name) }

    fun pain(today: LocalDate = LocalDate.now()): List<Map<String, Any?>> =
        painService.between(today.minusYears(5), today)
            .map { mapOf("date" to it.date.toString(), "value" to it.severity, "id" to it.id) }
}
