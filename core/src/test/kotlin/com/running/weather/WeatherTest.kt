package com.running.weather

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WeatherTest {
    private val storm = Weather(
        temperatureC = 3.0,
        apparentTemperatureC = -7.0,
        humidityPct = 94.0,
        windSpeedKmh = 32.0,
        windDirectionDeg = 135.0,
        condition = WeatherCondition.RAIN,
        source = "OPEN_METEO",
    )

    @Test
    fun `wmo weather codes map to plain Dutch conditions`() {
        assertEquals(WeatherCondition.CLEAR, WeatherCondition.fromWmo(0))
        assertEquals(WeatherCondition.PARTLY_CLOUDY, WeatherCondition.fromWmo(2))
        assertEquals(WeatherCondition.RAIN, WeatherCondition.fromWmo(63))
        assertEquals(WeatherCondition.SNOW, WeatherCondition.fromWmo(75))
        assertEquals(WeatherCondition.THUNDERSTORM, WeatherCondition.fromWmo(95))
        assertEquals(WeatherCondition.UNKNOWN, WeatherCondition.fromWmo(null))
        assertEquals(WeatherCondition.UNKNOWN, WeatherCondition.fromWmo(999))
    }

    @Test
    fun `summary reads like the Strava weather line`() {
        assertEquals(
            "Regenachtig, 3 °C. Gevoelstemperatuur: -7 °C. Luchtvochtigheid: 94 %. Wind: 32,0 km/u vanuit ZO.",
            WeatherText.summary(storm),
        )
    }

    @Test
    fun `summary omits fields the weather model did not return`() {
        val minimal = Weather(temperatureC = 12.4)
        assertEquals("12 °C.", WeatherText.summary(minimal))
        assertEquals("12 °C", WeatherText.short(minimal))
    }

    @Test
    fun `compass labels use eight Dutch directions`() {
        assertEquals("N", Wind.compassLabel(0.0))
        assertEquals("NO", Wind.compassLabel(45.0))
        assertEquals("O", Wind.compassLabel(90.0))
        assertEquals("ZO", Wind.compassLabel(135.0))
        assertEquals("Z", Wind.compassLabel(180.0))
        assertEquals("ZW", Wind.compassLabel(225.0))
        assertEquals("W", Wind.compassLabel(270.0))
        assertEquals("NW", Wind.compassLabel(315.0))
        assertEquals("N", Wind.compassLabel(359.0))
        assertEquals("N", Wind.compassLabel(-1.0))
    }

    @Test
    fun `initial bearing points north, east, south and west`() {
        assertEquals(0.0, Wind.bearingDegrees(0.0, 0.0, 1.0, 0.0), 1e-6)
        assertEquals(90.0, Wind.bearingDegrees(0.0, 0.0, 0.0, 1.0), 1e-6)
        assertEquals(180.0, Wind.bearingDegrees(1.0, 0.0, 0.0, 0.0), 1e-6)
        assertEquals(270.0, Wind.bearingDegrees(0.0, 1.0, 0.0, 0.0), 1e-6)
    }

    @Test
    fun `headwind is positive into the wind and negative with the wind in the back`() {
        // Wind from the west (270); heading west means running straight into it.
        assertEquals(36.0, Wind.headwindKmh(270.0, 36.0, 270.0), 1e-9)
        assertEquals(-36.0, Wind.headwindKmh(270.0, 36.0, 90.0), 1e-9)
        assertEquals(0.0, Wind.headwindKmh(270.0, 36.0, 0.0), 1e-9)
    }

    @Test
    fun `pace penalty is asymmetric, linear and an app proposal`() {
        // 1 m/s = 3,6 km/h headwind costs 3 s/km; the same tailwind saves only 1,5 s/km.
        assertEquals(3.0, Wind.pacePenaltySecondsPerKm(3.6), 1e-9)
        assertEquals(-1.5, Wind.pacePenaltySecondsPerKm(-3.6), 1e-9)
        assertEquals(0.0, Wind.pacePenaltySecondsPerKm(0.0), 1e-9)
    }

    @Test
    fun `straight effect is null without wind speed, direction or heading`() {
        assertNull(Wind.straightEffect(null, 270.0, 270.0))
        assertNull(Wind.straightEffect(20.0, null, 270.0))
        assertNull(Wind.straightEffect(20.0, 270.0, null))
        val effect = Wind.straightEffect(20.0, 270.0, 270.0)!!
        assertEquals(20.0, effect.headwindKmh, 1e-9)
        assertEquals(WindKind.HEADWIND, effect.kind)
    }

    @Test
    fun `route effect averages per gps segment with distance weighting and keeps the headwind penalty`() {
        // Out and back east/west, wind from the west at 18 km/h (5 m/s). The stretch into the wind costs
        // 15 s/km, the stretch with the wind in the back saves 7,5 s/km; equal distances -> 3,75 s/km on average.
        val latlng = listOf(
            listOf(50.0, 3.0),
            listOf(50.0, 3.001),
            listOf(50.0, 3.0),
        )
        val effect = Wind.routeEffect(storm.copy(windSpeedKmh = 18.0, windDirectionDeg = 270.0), latlng)!!
        assertEquals(0.0, effect.headwindKmh, 0.1)
        assertEquals(3.75, effect.paceEffectSecondsPerKm, 0.05)
        assertEquals(2, effect.segments)
        assertTrue(effect.routeMeters!! > 100.0)
        assertEquals(WindKind.NEGLIGIBLE, effect.kind) // average effect below the naming threshold
    }

    @Test
    fun `route effect uses a straight start-to-end line when no gps route is present`() {
        // 1 km north, wind from the north at 12 km/h: full headwind of 12 km/h -> 10 s/km.
        val effect = Wind.routeEffect(
            storm.copy(windSpeedKmh = 12.0, windDirectionDeg = 0.0),
            latlng = null,
            startLatlng = listOf(50.0, 3.0),
            endLatlng = listOf(50.009, 3.0),
        )!!
        assertEquals(12.0, effect.headwindKmh, 0.01)
        assertEquals(10.0, effect.paceEffectSecondsPerKm, 0.01)
        assertEquals(1, effect.segments)
        assertEquals(WindKind.HEADWIND, effect.kind)
        // A straight start-to-end line is never presented as an accurate route estimate.
        assertEquals(WindBasis.START_TO_END_LINE, effect.basis)
        assertEquals(WindConfidence.LOW, effect.confidence)
        assertTrue(WindLimit.START_TO_END_FALLBACK in effect.limits)
        val text = WeatherText.windEffect(effect)
        assertTrue(text.contains("rechte lijn"), text)
        assertTrue(text.contains("rondjes of heen-en-terug"), text)
    }

    private fun straightNorthRoute(steps: Int = 30, stepDeg: Double = 0.0002): List<List<Double>> =
        (0 until steps).map { i -> listOf(50.0 + i * stepDeg, 3.0) }

    @Test
    fun `gps route confidence comes from route length, crosswind, gusts and duration`() {
        val goodWeather = storm.copy(windSpeedKmh = 18.0, windDirectionDeg = 0.0, windGustKmh = null)
        val route = straightNorthRoute() // 29 segments, about 640 m, heading north

        val good = Wind.routeEffect(goodWeather, route, durationSeconds = 3600)!!
        assertEquals(WindBasis.GPS_ROUTE, good.basis)
        assertEquals(WindConfidence.GOOD, good.confidence)
        assertTrue(good.limits.isEmpty())
        assertEquals(0.0, good.crosswindKmh, 1e-6)
        assertEquals(15.0, good.paceEffectSecondsPerKm, 0.05)

        // Pure side wind is not converted into a pace penalty, but it limits confidence and is reported separately.
        val side = Wind.routeEffect(goodWeather.copy(windDirectionDeg = 270.0), route)!!
        assertEquals(WindConfidence.LIMITED, side.confidence)
        assertTrue(WindLimit.CROSSWIND in side.limits)
        assertEquals(18.0, side.crosswindKmh, 0.05)
        assertEquals(0.0, side.headwindKmh, 1e-6)
        assertEquals(0.0, side.paceEffectSecondsPerKm, 1e-6)

        val gusty = Wind.routeEffect(goodWeather.copy(windGustKmh = 30.0), route)!!
        assertEquals(WindConfidence.LIMITED, gusty.confidence)
        assertTrue(WindLimit.GUSTY in gusty.limits)

        val longRun = Wind.routeEffect(goodWeather, route, durationSeconds = Wind.SINGLE_HOUR_AFTER_SECONDS + 60)!!
        assertEquals(WindConfidence.LIMITED, longRun.confidence)
        assertTrue(WindLimit.START_HOUR_ONLY in longRun.limits)

        val short = Wind.routeEffect(goodWeather, listOf(listOf(50.0, 3.0), listOf(50.0004, 3.0)))!!
        assertEquals(WindConfidence.LOW, short.confidence)
        assertTrue(WindLimit.SHORT_OR_FEW_SEGMENTS in short.limits)
        assertTrue(WeatherText.windEffect(short).contains("Onzekere schatting."))
    }

    @Test
    fun `irregular gps jumps limit confidence and a gps route without usable segments gives no fallback`() {
        val weather = storm.copy(windSpeedKmh = 18.0, windDirectionDeg = 0.0, windGustKmh = null)
        val route = ArrayList(straightNorthRoute())
        // Add large jumps that cannot be GPS segments; the valid segments are still enough for a route estimate.
        route += listOf(51.0, 3.0)
        route += listOf(51.0002, 3.0)
        route += listOf(52.0, 3.0)
        route += listOf(52.0002, 3.0)
        route += listOf(53.0, 3.0)
        val effect = Wind.routeEffect(weather, route)!!
        assertTrue(WindLimit.IRREGULAR_GPS in effect.limits)
        assertEquals(WindConfidence.LIMITED, effect.confidence)

        // A stream that exists but has no usable movement must not be replaced by a straight start-to-end guess.
        assertNull(
            Wind.routeEffect(
                weather, latlng = listOf(listOf(50.0, 3.0), listOf(50.0, 3.0)),
                startLatlng = listOf(50.0, 3.0), endLatlng = listOf(50.009, 3.0),
            ),
        )
        assertNull(
            Wind.routeEffect(
                weather, latlng = listOf(listOf(50.0, 3.0), listOf(50.009, 3.0)),
                startLatlng = listOf(50.0, 3.0), endLatlng = listOf(50.009, 3.0),
            ),
        )
    }

    @Test
    fun `per-rep cell and summary expose low and limited confidence`() {
        val weather = storm.copy(windSpeedKmh = 18.0, windDirectionDeg = 270.0, windGustKmh = null)
        val low = Wind.routeEffect(weather, listOf(listOf(50.0, 3.0), listOf(50.0004, 3.0)))!!
        val good = Wind.straightEffect(18.0, 270.0, 270.0)!!

        assertTrue(WeatherText.repWindCell(low).endsWith("(onzeker)"), WeatherText.repWindCell(low))
        val stats = RepWind.summarize(listOf(low, good))
        assertEquals(1, stats.lowConfidenceReps)
        assertEquals(0, stats.limitedConfidenceReps)
        val summary = WeatherText.repWindSummary(stats)!!
        assertTrue(summary.contains("1 van de 2 reps onzeker"), summary)

        val limited = low.copy(confidence = WindConfidence.LIMITED, limits = listOf(WindLimit.CROSSWIND))
        assertTrue(WeatherText.repWindCell(limited).endsWith("(beperkt)"))
    }


    @Test
    fun `per-rep wind groups consecutive reps and keeps tailwind in the first reps and headwind in the last`() {
        // Wind from the west at 18 km/h: heading east is tailwind (-7,5 s/km), heading west is headwind (+15 s/km).
        val weather = Weather(temperatureC = 10.0, windSpeedKmh = 18.0, windDirectionDeg = 270.0)
        val tail = Wind.straightEffect(weather.windSpeedKmh, weather.windDirectionDeg, 90.0)
        val head = Wind.straightEffect(weather.windSpeedKmh, weather.windDirectionDeg, 270.0)
        val stats = RepWind.summarize(listOf(tail, tail, tail, tail, head, head, head, head, head, head))

        assertEquals(10, stats.totalReps)
        assertEquals(10, stats.measuredReps)
        assertEquals(4, stats.tailwindReps)
        assertEquals(6, stats.headwindReps)
        assertEquals(0, stats.neutralReps)
        assertTrue(stats.variesAcrossReps)
        assertEquals(2, stats.groups.size)
        assertEquals(1 to 4, stats.groups[0].fromRep to stats.groups[0].toRep)
        assertEquals(RepWindKind.TAILWIND, stats.groups[0].kind)
        assertEquals(5 to 10, stats.groups[1].fromRep to stats.groups[1].toRep)
        assertEquals(RepWindKind.HEADWIND, stats.groups[1].kind)
        assertEquals(7.5, stats.avgTailwindBenefitSecondsPerKm!!, 1e-9)
        assertEquals(15.0, stats.avgHeadwindPenaltySecondsPerKm!!, 1e-9)

        val summary = WeatherText.repWindSummary(stats)!!
        assertTrue(summary.startsWith("Wind per rep (geschat uit je GPS-route):"), summary)
        assertTrue(summary.contains("rep 1–4 meewind"), summary)
        assertTrue(summary.contains("rep 5–10 tegenwind"), summary)
        assertEquals("mee 8 s/km", WeatherText.repWindCell(tail!!))
        assertEquals("tegen 15 s/km", WeatherText.repWindCell(head!!))
    }

    @Test
    fun `per-rep wind skips reps without a route and summarises many alternating groups`() {
        val tail = Wind.straightEffect(18.0, 270.0, 90.0)
        val head = Wind.straightEffect(18.0, 270.0, 270.0)
        val neutral = Wind.straightEffect(18.0, 270.0, 0.0)

        val partial = RepWind.summarize(listOf(tail, null, head))
        assertEquals(3, partial.totalReps)
        assertEquals(2, partial.measuredReps)
        assertTrue(WeatherText.repWindSummary(partial)!!.contains("2 van 3 reps bepaald"))

        val uniform = RepWind.summarize(listOf(tail, tail, tail))
        assertTrue(!uniform.variesAcrossReps, "identical wind across reps must not count as varying")

        val alternating = RepWind.summarize(listOf(tail, head, tail, head, tail, neutral))
        val summary = WeatherText.repWindSummary(alternating)!!
        assertTrue(summary.contains("3 van de 6 reps meewind"), summary)
        assertTrue(summary.contains("2 van de 6 reps tegenwind"), summary)
        assertTrue(summary.contains("1 rep nauwelijks tegen of mee"), summary)
    }

    @Test
    fun `a closed loop without gps or a route without usable wind gives no wind effect`() {
        assertNull(Wind.routeEffect(storm, latlng = emptyList(), startLatlng = listOf(50.0, 3.0), endLatlng = listOf(50.0, 3.0)))
        assertNull(Wind.routeEffect(null, listOf(listOf(50.0, 3.0), listOf(50.0, 3.001))))
        assertNull(Wind.routeEffect(storm.copy(windDirectionDeg = null), listOf(listOf(50.0, 3.0), listOf(50.0, 3.001))))
    }

    @Test
    fun `adjusting pace and speed removes the estimated wind effect`() {
        val effect = Wind.straightEffect(18.0, 0.0, 0.0)!! // 5 m/s headwind -> 15 s/km
        assertEquals(285.0, Wind.adjustedPaceSecondsPerKm(300.0, effect), 1e-9)
        // 3,0 m/s = 5:33/km actual; 15 s/km faster is 5:18/km = 3,141 m/s.
        assertEquals(3.141, Wind.adjustedSpeedMs(3.0, effect), 0.002)
    }

    @Test
    fun `wind effect text names the direction, the estimated penalty and the wind-corrected pace`() {
        val effect = Wind.straightEffect(18.0, 135.0, 135.0)!!
        val text = WeatherText.windEffect(effect, 300.0)
        assertTrue(text.contains("Tegenwind uit ZO"), text)
        assertTrue(text.contains("temponadeel"), text)
        assertTrue(text.contains("Windgecorrigeerd tempo"), text)
        assertTrue(text.contains("4:45 /km"), text)
    }

    @Test
    fun `calm and negligible wind are separate from crosswind and share one threshold with the reps`() {
        val calm = Wind.straightEffect(0.0, 270.0, 270.0)!!
        assertEquals(WindKind.CALM, calm.kind)
        val calmText = WeatherText.windEffect(calm, 300.0)
        assertTrue(calmText.startsWith("Windstil"), calmText)
        assertTrue(!calmText.contains("zijwind"), calmText)
        assertTrue(!calmText.contains("tegenwind"), calmText)
        assertTrue(!calmText.contains("langs de route kan dit verschillen"), calmText)

        // A 5 km/h steady headwind is 4,2 s/km: below the 6 s/km naming threshold and not a crosswind.
        val light = Wind.straightEffect(5.0, 0.0, 0.0)!!
        assertEquals(WindKind.NEGLIGIBLE, light.kind)
        val lightText = WeatherText.windEffect(light, 300.0)
        assertTrue(lightText.contains("nauwelijks tegen- of meewind"), lightText)
        assertTrue(!lightText.contains("zijwind"), lightText)
        assertEquals(RepWindKind.NEUTRAL, RepWind.kindOf(light))
        assertEquals("nauwelijks", WeatherText.repWindCell(light))

        // 7,5 km/h headwind is 6,25 s/km: named for both the run summary and the reps.
        val named = Wind.straightEffect(7.5, 0.0, 0.0)!!
        assertEquals(WindKind.HEADWIND, named.kind)
        assertEquals(RepWindKind.HEADWIND, RepWind.kindOf(named))
        assertTrue(WeatherText.repWindCell(named).startsWith("tegen 6 s/km"))

        val side = Wind.straightEffect(18.0, 270.0, 0.0)!!
        assertEquals(WindKind.CROSSWIND, side.kind)
        assertEquals(RepWindKind.NEUTRAL, RepWind.kindOf(side))
        assertEquals("zijwind", WeatherText.repWindCell(side))
        assertTrue(WeatherText.windEffect(side).contains("zijwind"), WeatherText.windEffect(side))
    }

    @Test
    fun `out and back wind never prints a component that contradicts the label`() {
        // East-west out and back, 29 km/h wind from the west: average headwind component 0, net penalty +6,04 s/km.
        val latlng = listOf(listOf(50.0, 3.0), listOf(50.0, 3.001), listOf(50.0, 3.0))
        val effect = Wind.routeEffect(storm.copy(windSpeedKmh = 29.0, windDirectionDeg = 270.0), latlng)!!
        assertEquals(0.0, effect.headwindKmh, 0.1)
        assertEquals(6.04, effect.paceEffectSecondsPerKm, 0.05)
        assertEquals(WindKind.HEADWIND, effect.kind)
        val text = WeatherText.windEffect(effect, 300.0)
        assertTrue(!text.contains("km/u tegen"), text)
        assertTrue(text.contains("Wisselende wind"), text)
        assertTrue(text.contains("temponadeel"), text)

        val contradictoryHead = effect.copy(headwindKmh = -2.0)
        val headText = WeatherText.windEffect(contradictoryHead)
        assertTrue(!headText.contains("km/u tegen"), headText)
        assertTrue(headText.contains("Wisselende wind"), headText)

        val contradictoryTail = effect.copy(paceEffectSecondsPerKm = -6.0, headwindKmh = 2.0)
        assertEquals(WindKind.TAILWIND, contradictoryTail.kind)
        val tailText = WeatherText.windEffect(contradictoryTail)
        assertTrue(!tailText.contains("km/u mee"), tailText)
        assertTrue(tailText.contains("Wisselende wind"), tailText)
    }

    @Test
    fun `sensor temperature is labelled as a watch measurement for a single run only`() {
        val note = WeatherText.sensorTemperature(12.34)
        assertTrue(note.contains("12,3 °C"), note)
        assertTrue(note.contains("Strava-temperatuurstroom"), note)
        assertTrue(note.contains("meting"), note)
        assertTrue(note.contains("niet gebruikt om runs te vergelijken"), note)
        assertTrue(WeatherText.sensorShort(12.34).contains("meting horloge"))
    }

    @Test
    fun `source note says the weather is an external model and not a measurement at the runner`() {
        val note = WeatherText.sourceNote(storm)
        assertTrue(note.contains("Open-Meteo"), note)
        assertTrue(note.contains("geen meting aan de loper"), note)
    }
}
