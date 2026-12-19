package com.islamiclauncher.app.islamic_tools

import com.islamiclauncher.app.prayer_engine.*
import java.time.*
import kotlin.math.*

data class LunarPosition(val phase: Double, val illuminated: Double, val distance: Double)
data class LunarDay(val rise: Instant?, val set: Instant?, val upcomingNew: Instant?, val upcomingFull: Instant?, val age: Double)
data class Crescent(val sunset: Instant, val altitude: Double, val best: Instant?, val moonset: Instant?,
                    val elongation: Double, val arc: Double, val azimuthDifference: Double, val width: Double, val score: Char)

object LunarEngine {
    private data class Orbit(val longitude: Double, val latitude: Double, val distance: Double)
    private data class Horizon(val x: Double, val y: Double, val z: Double) {
        val altitude get() = asin(z.coerceIn(-1.0, 1.0)).deg()
        val azimuth get() = normalize(atan2(y, x).deg())
    }

    private fun sinD(x: Double) = sin(x.rad())
    private fun cosD(x: Double) = cos(x.rad())
    private fun eccentric(m: Double, e: Double): Double {
        val angle = normalize(m).rad()
        var root = angle
        repeat(5) { root -= (root - e * sin(root) - angle) / (1 - e * cos(root)) }
        return root
    }

    private fun orbits(time: Instant): Pair<Orbit, Orbit> {
        val d = julian(time) - 2451543.5
        val ms = normalize(356.0470 + 0.9856002585 * d)
        val ws = normalize(282.9404 + 4.70935e-5 * d)
        val es = 0.016709 - 1.151e-9 * d
        val E = eccentric(ms, es)
        val sunX = cos(E) - es
        val sunY = sqrt(1 - es * es) * sin(E)
        val sun = Orbit(normalize(atan2(sunY, sunX).deg() + ws), 0.0, hypot(sunX, sunY) * 23454.8)
        val n = normalize(125.1228 - 0.0529538083 * d)
        val w = normalize(318.0634 + 0.1643573223 * d)
        val m = normalize(115.3654 + 13.0649929509 * d)
        val e = 0.054900
        val i = 5.1454
        val root = eccentric(m, e)
        val mx = 60.2666 * (cos(root) - e)
        val my = 60.2666 * sqrt(1 - e * e) * sin(root)
        val radius = hypot(mx, my)
        val u = atan2(my, mx).deg() + w
        val xx = cosD(n) * cosD(u) - sinD(n) * sinD(u) * cosD(i)
        val yy = sinD(n) * cosD(u) + cosD(n) * sinD(u) * cosD(i)
        val zz = sinD(u) * sinD(i)
        val meanMoon = normalize(n + w + m)
        val elong = meanMoon - normalize(ws + ms)
        val arg = meanMoon - n
        val lonPerturbation = -1.274 * sinD(m - 2 * elong) + 0.658 * sinD(2 * elong) -
            0.186 * sinD(ms) - 0.059 * sinD(2 * m - 2 * elong) - 0.057 * sinD(m - 2 * elong + ms) +
            0.053 * sinD(m + 2 * elong) + 0.046 * sinD(2 * elong - ms) + 0.041 * sinD(m - ms) -
            0.035 * sinD(elong) - 0.031 * sinD(m + ms) - 0.015 * sinD(2 * arg - 2 * elong) + 0.011 * sinD(m - 4 * elong)
        val latPerturbation = -0.173 * sinD(arg - 2 * elong) - 0.055 * sinD(m - arg - 2 * elong) -
            0.046 * sinD(m + arg - 2 * elong) + 0.033 * sinD(arg + 2 * elong) + 0.017 * sinD(2 * m + arg)
        val distPerturbation = -0.58 * cosD(m - 2 * elong) - 0.46 * cosD(2 * elong)
        return sun to Orbit(normalize(atan2(yy, xx).deg() + lonPerturbation),
            atan2(zz, hypot(xx, yy)).deg() + latPerturbation, radius + distPerturbation)
    }

    private fun horizon(time: Instant, place: Place, orbit: Orbit): Horizon {
        val d = julian(time) - 2451545.0
        val eps = (23.439291 - 0.00000036 * d).rad()
        val sidereal = normalize(280.46061837 + 360.98564736629 * d + place.longitude).rad()
        val lon = orbit.longitude.rad()
        val lat = orbit.latitude.rad()
        val x = cos(lon) * cos(lat) * orbit.distance
        val ey = sin(lon) * cos(lat) * orbit.distance
        val ez = sin(lat) * orbit.distance
        val y = ey * cos(eps) - ez * sin(eps)
        val z = ey * sin(eps) + ez * cos(eps)
        val observer = place.latitude.rad()
        val meridian = cos(sidereal) * x + sin(sidereal) * y
        val north = cos(observer) * z - sin(observer) * meridian
        val east = -sin(sidereal) * x + cos(sidereal) * y
        val up = sin(observer) * z + cos(observer) * meridian - 1.0
        val norm = sqrt(north * north + east * east + up * up)
        return Horizon(north / norm, east / norm, up / norm)
    }

    fun position(time: Instant): LunarPosition {
        val (sun, moon) = orbits(time)
        val phase = normalize(moon.longitude - sun.longitude)
        val cosine = cosD(phase) * cosD(moon.latitude)
        return LunarPosition(phase, (1 - cosine) / 2, moon.distance * 6378.14)
    }

    private fun cross(start: Instant, end: Instant, step: Long, rising: Boolean, f: (Instant) -> Double): Instant? {
        var left = start
        var previous = f(left)
        while (left < end) {
            var right = minOf(end, left.plusSeconds(step))
            val next = f(right)
            if (if (rising) previous < 0 && next >= 0 else previous >= 0 && next < 0) {
                while (right.epochSecond - left.epochSecond > 30) {
                    val middle = left.plusSeconds((right.epochSecond - left.epochSecond) / 2)
                    if ((f(middle) < 0) == rising) left = middle else right = middle
                }
                return right
            }
            left = right
            previous = next
        }
        return null
    }

    private fun opposition(start: Instant, angle: Double): Instant? {
        val angular = { time: Instant -> normalize(position(time).phase - angle + 180) - 180 }
        return cross(start, start.plus(Duration.ofDays(31)), 21600, true, angular)
    }

    private fun moonAbove(time: Instant, place: Place) = horizon(time, place, orbits(time).second).altitude + 0.833

    fun day(date: LocalDate, place: Place): LunarDay {
        val start = date.atStartOfDay(place.zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(place.zone).toInstant()
        val noon = date.atTime(12, 0).atZone(place.zone).toInstant()
        val last = opposition(noon.minus(Duration.ofDays(32)), 0.0)?.let { first ->
            opposition(first.plusSeconds(7200), 0.0)?.takeIf { it <= noon } ?: first
        }
        return LunarDay(cross(start, end, 1200, true) { moonAbove(it, place) },
            cross(start, end, 1200, false) { moonAbove(it, place) }, opposition(noon, 0.0), opposition(noon, 180.0),
            last?.let { Duration.between(it, noon).seconds / 86400.0 } ?: position(noon).phase / 360 * 29.5306)
    }

    fun crescent(date: LocalDate, place: Place): Crescent? {
        val noon = date.atTime(12, 0).atZone(place.zone).toInstant()
        val sunset = cross(noon, noon.plusSeconds(54000), 720, false) {
            horizon(it, place, orbits(it).first).altitude + 0.833
        } ?: return null
        val altitude = horizon(sunset, place, orbits(sunset).second).altitude
        val moonset = cross(sunset, sunset.plusSeconds(43200), 600, false) { moonAbove(it, place) }
        val best = moonset?.let { sunset.plusSeconds(Duration.between(sunset, it).seconds * 4 / 9) }
        val time = best ?: sunset
        val (sun, moon) = orbits(time)
        val solar = horizon(time, place, sun)
        val lunar = horizon(time, place, moon)
        val elong = acos((solar.x * lunar.x + solar.y * lunar.y + solar.z * lunar.z).coerceIn(-1.0, 1.0)).deg()
        val arc = lunar.altitude - solar.altitude
        val daz = abs(normalize(lunar.azimuth - solar.azimuth + 180) - 180)
        val width = asin(0.2725076 / moon.distance).deg() * 60 * (1 - cosD(elong))
        val metric = arc - (7.1651 - 6.3226 * width + 0.7319 * width.pow(2) - 0.1018 * width.pow(3))
        val phase = normalize(moon.longitude - sun.longitude)
        val score = when {
            best == null || phase >= 45 || elong < 6.4 -> 'D'
            metric >= 5.65 -> 'A'
            metric >= 2 -> 'B'
            metric >= -0.96 -> 'C'
            else -> 'D'
        }
        return Crescent(sunset, altitude, best, moonset, elong, arc, daz, width, score)
    }
}
