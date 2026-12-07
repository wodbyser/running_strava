package com.running.load

import kotlin.math.ln

/**
 * Suggests the Banister coefficient b that best follows the owner's own Garmin training load.
 *
 * The comparison is scale free: Garmin's unit and formula are unknown, so only the shape of the curve is fitted, not
 * the level. The fit never changes the configured b by itself. Garmin's load is an estimate too, so the suggestion is
 * shown next to the setting and nothing more.
 */
object TrimpCalibration {
    /**
     * One matched activity: the app's own measured intensity distribution and the load Garmin stored for it. The
     * distribution (not an average heart rate) is what makes the fit meaningful: an average flattens the session and
     * pushes the best b to the edge of the search range.
     */
    data class Sample(val minutesByIntensity: Map<Double, Double>, val garminLoad: Double)

    data class Fit(
        /** Best fitting b, or null when there is too little usable history. */
        val b: Double?,
        val n: Int,
        /** How much smaller the spread of the log error is at [b] than at the configured coefficient, in percent. */
        val gainPct: Double?,
        val baseB: Double,
        /**
         * True when the best fit sits against the edge of the searched range. Then [b] is a bound ("at least this
         * steep"), not an estimate, and the page must not present it as a value to copy.
         */
        val atBound: Boolean = false,
    ) {
        val enough: Boolean get() = b != null
    }

    /**
     * Grid search over [low]..[high]. For each candidate the app's load is compared with Garmin's with a free scale and
     * duration term (`log Garmin = a + c · log app`); the loss is what that line cannot explain. So the fit measures the
     * *curvature* against intensity, not the level: Garmin's unit and duration weighting are unknown, and forcing them
     * to 1 would push the best b to the edge of the range. Needs [minN] usable activities.
     */
    fun fit(
        samples: List<Sample>,
        baseB: Double,
        minN: Int = 30,
        low: Double = 1.40,
        high: Double = 2.80,
        step: Double = 0.01,
    ): Fit {
        val usable = samples.filter { it.garminLoad > 0 && it.minutesByIntensity.isNotEmpty() }
        if (usable.size < minN) return Fit(null, usable.size, null, baseB)

        fun loss(b: Double): Double {
            val y = usable.map { ln(Trimp.fromMinutes(it.minutesByIntensity, b)) }
            val z = usable.map { ln(it.garminLoad) }
            val my = y.average()
            val mz = z.average()
            var syy = 0.0
            var syz = 0.0
            var szz = 0.0
            for (i in y.indices) {
                val dy = y[i] - my
                val dz = z[i] - mz
                syy += dy * dy
                syz += dy * dz
                szz += dz * dz
            }
            if (syy <= 1e-12) return Double.MAX_VALUE
            // Residual variance of the best line through the points; a perfect line gives 0.
            return ((szz - syz * syz / syy) / y.size).coerceAtLeast(0.0)
        }

        val base = loss(baseB)
        if (base <= 1e-12) return Fit(null, usable.size, null, baseB)
        var bestB = baseB
        var best = base
        var b = low
        while (b <= high + 1e-9) {
            val l = loss(b)
            if (l < best) {
                best = l
                bestB = b
            }
            b += step
        }
        val atBound = bestB <= low + step || bestB >= high - step
        return Fit(bestB, usable.size, (1 - best / base) * 100, baseB, atBound)
    }
}
