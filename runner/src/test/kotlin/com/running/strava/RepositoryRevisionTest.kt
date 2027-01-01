package com.running.strava

import com.fasterxml.jackson.databind.ObjectMapper
import com.running.analysis.DataRevision
import com.running.strava.db.ActivityRepositoryImpl
import com.running.strava.domain.ActivityStream
import com.running.strava.domain.Lap
import com.running.tenant.TenantContext
import com.running.weather.Weather
import com.running.weather.WeatherCondition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest
import org.springframework.context.annotation.Import
import java.time.ZonedDateTime

/** IMP-01: every write through the real activity repository bumps the per-tenant data revision. */
@DataJpaTest(properties = ["spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect"])
@Import(ActivityRepositoryImpl::class, ObjectMapper::class, DataRevision::class)
class RepositoryRevisionTest @Autowired constructor(
    private val repo: ActivityRepositoryImpl,
    private val revision: DataRevision,
) {
    private fun activity(id: Long) = com.running.analysis.Fixtures.run(
        id, ZonedDateTime.parse("2026-12-19T10:00:00Z"), 8000.0, 2400,
    )

    @Test
    fun `save, saveAll, saveStreams, saveLaps and terrain updates bump the revision`() {
        val before = revision.current()
        repo.save(activity(1))
        assertEquals(before + 1, revision.current())

        repo.saveAll(listOf(activity(2), activity(3)))
        assertEquals(before + 2, revision.current())

        repo.saveStreams(1, ActivityStream(null, null, null, null, null, null, null, null, null))
        assertEquals(before + 3, revision.current())

        repo.saveLaps(1, emptyList<Lap>())
        assertEquals(before + 4, revision.current())

        repo.updateTerrain(1, null, null, null, null, false)
        assertEquals(before + 5, revision.current())

        val weather = Weather(
            temperatureC = 3.0, apparentTemperatureC = -7.0, humidityPct = 94.0,
            windSpeedKmh = 32.0, windDirectionDeg = 135.0, condition = WeatherCondition.RAIN,
        )
        repo.updateWeather(1, weather)
        assertEquals(before + 6, revision.current())
        assertEquals(weather, repo.findById(1)!!.weather)
        assertEquals(false, repo.updateWeather(999, weather))
        assertEquals(before + 6, revision.current())
    }

    @Test
    fun `a batch weather update bumps the revision once for all updated activities`() {
        repo.saveAll(listOf(activity(20), activity(21), activity(22)))
        val before = revision.current()
        val w1 = Weather(temperatureC = 3.0, windSpeedKmh = 32.0, windDirectionDeg = 135.0)
        val w2 = Weather(temperatureC = 5.0, windDirectionDeg = 90.0)

        val updated = repo.updateWeatherBatch(mapOf(20L to w1, 21L to w2, 999L to w1))

        assertEquals(2, updated)
        assertEquals(before + 1, revision.current())
        assertEquals(w1, repo.findById(20)!!.weather)
        assertEquals(w2, repo.findById(21)!!.weather)
        assertEquals(0, repo.updateWeatherBatch(emptyMap()))
        assertEquals(before + 1, revision.current())
    }

    @Test
    fun `a later save without weather keeps the stored weather and with weather replaces it`() {
        val before = repo.findById(1)?.weather
        val weather = Weather(temperatureC = 3.0, windSpeedKmh = 32.0, windDirectionDeg = 135.0)
        repo.save(activity(5).copy(weather = weather))
        assertEquals(weather, repo.findById(5)!!.weather)

        repo.save(activity(5).copy(weather = null))
        assertEquals(weather, repo.findById(5)!!.weather)

        val newer = Weather(temperatureC = 5.0, windDirectionDeg = 90.0)
        repo.save(activity(5).copy(weather = newer))
        assertEquals(newer, repo.findById(5)!!.weather)
        assertEquals(before, repo.findById(1)?.weather)
    }

    @Test
    fun `a bump is scoped to the current tenant`() {
        val ownerBefore = TenantContext.asTenant("wout") { revision.current() }
        val annaBefore = TenantContext.asTenant("anna") { revision.current() }
        TenantContext.asTenant("wout") { repo.save(activity(10)) }
        assertEquals(ownerBefore + 1, TenantContext.asTenant("wout") { revision.current() })
        assertEquals(annaBefore, TenantContext.asTenant("anna") { revision.current() })
    }
}
