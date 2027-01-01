package com.running.weather

import com.running.strava.analysis.ActivityTime
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Fills weather for activities that do not have it yet (all old runs after the feature is introduced, and any new
 * run whose weather could not be fetched during sync). Requests are grouped by location bucket and month, so a
 * history of hundreds of runs costs only a few dozen Open-Meteo calls instead of one per run.
 */
@ConditionalOnProperty(prefix = "weather", name = ["enabled"], havingValue = "true", matchIfMissing = true)
@Service
class WeatherBackfillService(
    private val activityRepository: ActivityRepository,
    private val weatherProvider: WeatherProvider,
) {
    private val log = LoggerFactory.getLogger(WeatherBackfillService::class.java)

    /** Returns the number of activities updated. Never throws for one failed location: it logs and continues. */
    fun backfillMissing(): Int {
        val missing = activityRepository.findAll().filter {
            it.weather == null && !it.isTrainer && it.startLatlng?.size == 2
        }
        if (missing.isEmpty()) return 0

        val grouped = missing.groupBy { activity ->
            val localDate = ActivityTime.local(activity).toLocalDate()
            Bucket(bucket(activity.startLatlng!![0]), bucket(activity.startLatlng!![1]), YearMonth.from(localDate))
        }
        val updates = linkedMapOf<Long, Weather>()
        grouped.forEach { (bucket, list) ->
            val localDates = list.associateWith { ActivityTime.local(it).toLocalDate() }
            val from = localDates.values.min()
            val to = localDates.values.max()
            val hourly = runCatching {
                weatherProvider.range(bucket.lat, bucket.lon, from, to)
            }.onFailure {
                log.warn("Weather fetch failed for {},{} ({}..{}): {}", bucket.lat, bucket.lon, from, to, it.message)
            }.getOrNull() ?: return@forEach
            list.forEach { a ->
                val local = ActivityTime.local(a).truncatedTo(ChronoUnit.HOURS).toLocalDateTime()
                val weather = hourly[local] ?: nearestHour(hourly, local)
                if (weather != null) updates[a.id] = weather
            }
        }
        if (updates.isEmpty()) return 0
        return activityRepository.updateWeatherBatch(updates)
    }

    private data class Bucket(val lat: Double, val lon: Double, val month: YearMonth)

    private fun bucket(value: Double): Double = (value * 100.0).roundToLong() / 100.0

    /** Small timezone/clock differences between activity local time and the coordinates' local time: pick within 90 min. */
    private fun nearestHour(hourly: Map<LocalDateTime, Weather>, local: LocalDateTime): Weather? {
        var best: Weather? = null
        var bestMinutes = 90L
        for ((time, weather) in hourly) {
            val minutes = abs(Duration.between(local, time).toMinutes())
            if (minutes < bestMinutes) {
                best = weather
                bestMinutes = minutes
            }
        }
        return best
    }
}
