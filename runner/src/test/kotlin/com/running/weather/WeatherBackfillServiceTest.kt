package com.running.weather

import com.running.analysis.FakeActivityRepository
import com.running.analysis.Fixtures
import com.running.strava.domain.Activity
import com.running.strava.spi.ActivityRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime

class WeatherBackfillServiceTest {
    private class RecordingRepository(activities: List<Activity>) : ActivityRepository by FakeActivityRepository(activities) {
        val updated = linkedMapOf<Long, Weather>()

        override fun findAll(after: ZonedDateTime?): List<Activity> = activitiesForTest

        var batchCalls = 0

        override fun updateWeatherBatch(weatherByActivityId: Map<Long, Weather>): Int {
            batchCalls++
            updated.putAll(weatherByActivityId)
            return weatherByActivityId.size
        }

        private val activitiesForTest = activities
    }

    private data class Call(val lat: Double, val lon: Double, val from: LocalDate, val to: LocalDate)

    private class FakeProvider(
        private val failOn: (Call) -> Boolean = { false },
        private val weatherAt: (LocalDateTime) -> Weather? = { null },
    ) : WeatherProvider {
        val calls = mutableListOf<Call>()

        override fun range(latitude: Double, longitude: Double, from: LocalDate, to: LocalDate): Map<LocalDateTime, Weather> {
            val call = Call(latitude, longitude, from, to)
            calls += call
            if (failOn(call)) error("network down")
            val out = linkedMapOf<LocalDateTime, Weather>()
            var d = from
            while (!d.isAfter(to)) {
                for (hour in 0..23) {
                    val time = d.atTime(hour, 0)
                    weatherAt(time)?.let { out[time] = it }
                }
                d = d.plusDays(1)
            }
            return out
        }
    }

    private fun activity(id: Long, day: LocalDate, hour: Int, minute: Int, lat: Double?, lon: Double?, trainer: Boolean = false, weather: Weather? = null): Activity {
        // Fixtures use the Europe/Brussels timezone; build the UTC start instant from the intended local time.
        val local = day.atTime(hour, minute).atZone(java.time.ZoneId.of("Europe/Brussels"))
        return Fixtures.run(id, local.withZoneSameInstant(java.time.ZoneOffset.UTC), 6000.0, 1800)
            .copy(startLatlng = if (lat != null && lon != null) listOf(lat, lon) else null, isTrainer = trainer, weather = weather)
    }

    @Test
    fun `backfill groups by location bucket and month and picks the nearest hour within 90 minutes`() {
        val a1 = activity(1, LocalDate.of(2025, 1, 5), 8, 30, 50.801, 3.201)
        val a2 = activity(2, LocalDate.of(2025, 1, 6), 9, 15, 50.804, 3.204) // same 0.01 degree bucket
        val a3 = activity(3, LocalDate.of(2025, 2, 6), 9, 15, 50.801, 3.201) // same bucket, other month
        val a4 = activity(4, LocalDate.of(2025, 1, 5), 8, 30, 51.0, 4.0) // other location
        val already = Weather(temperatureC = 11.0, windSpeedKmh = 5.0, windDirectionDeg = 90.0)
        val skippedWeather = activity(5, LocalDate.of(2025, 1, 5), 8, 30, 50.801, 3.201, weather = already)
        val skippedTrainer = activity(6, LocalDate.of(2025, 1, 5), 8, 30, 50.801, 3.201, trainer = true)
        val skippedNoLocation = activity(7, LocalDate.of(2025, 1, 5), 8, 30, null, null)

        fun weatherAt(time: LocalDateTime): Weather? = if (time.hour == 9) {
            Weather(temperatureC = 2.9, windSpeedKmh = 18.0, windDirectionDeg = 270.0)
        } else {
            null
        }

        val repo = RecordingRepository(listOf(a1, a2, a3, a4, skippedWeather, skippedTrainer, skippedNoLocation))
        val provider = FakeProvider(weatherAt = ::weatherAt)
        val updated = WeatherBackfillService(repo, provider).backfillMissing()

        assertEquals(4, updated)
        assertEquals(setOf(1L, 2L, 3L, 4L), repo.updated.keys)
        assertEquals(1, repo.batchCalls, "all buckets are written in one batch")
        assertNull(repo.updated[5L])
        // Three distinct bucket/month groups -> three API calls, never one per activity.
        assertEquals(3, provider.calls.size)
        val janBucket = provider.calls.single { it.lat == 50.8 && it.lon == 3.2 && it.from.monthValue == 1 }
        assertEquals(LocalDate.of(2025, 1, 5), janBucket.from)
        assertEquals(LocalDate.of(2025, 1, 6), janBucket.to)
        val febBucket = provider.calls.single { it.lat == 50.8 && it.lon == 3.2 && it.from.monthValue == 2 }
        assertEquals(LocalDate.of(2025, 2, 6), febBucket.from)
        assertEquals(LocalDate.of(2025, 2, 6), febBucket.to)
        // 08:30 has no 08:00 value, so the nearest hour (09:00, 30 minutes away) is used.
        assertEquals(2.9, repo.updated.getValue(1L).temperatureC, 1e-9)
        assertEquals(2.9, repo.updated.getValue(2L).temperatureC, 1e-9)
    }

    @Test
    fun `a failed location bucket is logged and skipped without stopping the other buckets`() {
        val failing = activity(10, LocalDate.of(2025, 3, 5), 8, 30, 51.0, 4.0)
        val ok = activity(11, LocalDate.of(2025, 3, 5), 8, 30, 50.5, 3.5)
        val weather = Weather(temperatureC = 7.0, windSpeedKmh = 12.0, windDirectionDeg = 180.0)
        val provider = FakeProvider(failOn = { it.lat == 51.0 }, weatherAt = { weather })
        val repo = RecordingRepository(listOf(failing, ok))

        val updated = WeatherBackfillService(repo, provider).backfillMissing()

        assertEquals(1, updated)
        assertEquals(setOf(11L), repo.updated.keys)
        assertEquals(1, repo.batchCalls)
        assertNull(repo.updated[10L])
        assertEquals(2, provider.calls.size)
    }

    @Test
    fun `no missing activities means no API call`() {
        val weather = Weather(temperatureC = 4.0)
        val repo = RecordingRepository(listOf(activity(20, LocalDate.of(2025, 4, 1), 9, 0, 50.8, 3.2, weather = weather)))
        val provider = FakeProvider()
        assertEquals(0, WeatherBackfillService(repo, provider).backfillMissing())
        assertEquals(0, provider.calls.size)
        assertEquals(0, repo.batchCalls)
    }
}
