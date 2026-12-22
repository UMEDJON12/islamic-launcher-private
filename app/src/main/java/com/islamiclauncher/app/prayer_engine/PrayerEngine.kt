package com.islamiclauncher.app.prayer_engine

import com.islamiclauncher.app.diagnostics.Diagnostics
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField
import kotlin.math.*

enum class Prayer { FAJR, SUNRISE, DUHA, DHUHR, ASR, MAGHRIB, ISHA, MIDNIGHT, QIYAM }
enum class LatitudeRule { MIDDLE, SEVENTH, ANGLE }
enum class Daylight { AUTO, STANDARD, ADD_HOUR }

enum class Method(val dawn: Double, val night: Double, val interval: Int = 0, val sunsetOffset: Int = 0) {
    MWL(18.0, 17.0), MAKKAH(18.5, 0.0, 90), EGYPT(19.5, 17.5), KARACHI(18.0, 18.0),
    ISNA(15.0, 15.0), DIYANET(18.0, 17.0), ALGERIA(18.0, 17.0), MOROCCO(19.0, 17.0),
    TUNISIA(18.0, 18.0), JORDAN(18.0, 18.0, sunsetOffset = 5), OMAN(18.0, 18.0),
    LIBYA(18.0, 18.0), JAKIM(20.0, 18.0), MUIS(20.0, 18.0), UOIF(12.0, 12.0),
    CENTRAL_ASIA(16.0, 15.0), CUSTOM(18.0, 17.0)
}

data class Place(val label: String, val latitude: Double, val longitude: Double, val zone: ZoneId) {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0)
        require(longitude.isFinite() && longitude in -180.0..180.0)
    }
}

data class Options(
    val method: Method = Method.KARACHI,
    val hanafi: Boolean = true,
    val latitudeRule: LatitudeRule = LatitudeRule.ANGLE,
    val daylight: Daylight = Daylight.AUTO,
    val ramadanExtra: Boolean = true,
    val fajrAngle: Double = 18.0,
    val ishaAngle: Double = 17.0,
    val offsets: Map<Prayer, Int> = emptyMap(),
    val hijriOffset: Int = 0,
    val friday: LocalTime? = null,
    val dhuhr: LocalTime? = null
)

data class Schedule(val date: LocalDate, val times: Map<Prayer, ZonedDateTime>, val estimated: Boolean)

internal fun Double.rad() = Math.toRadians(this)
internal fun Double.deg() = Math.toDegrees(this)
internal fun normalize(value: Double, cycle: Double = 360.0) = ((value % cycle) + cycle) % cycle
internal fun julian(time: Instant) = 2440587.5 + time.epochSecond / 86400.0

object PrayerEngine {
    private val obligatory = setOf(Prayer.FAJR, Prayer.DHUHR, Prayer.ASR, Prayer.MAGHRIB, Prayer.ISHA)
    fun obligatory(prayer: Prayer) = prayer in obligatory

    private data class Sun(val declination: Double, val equationMinutes: Double)
    private data class Day(val noon: Double, val rise: Double, val set: Double, val asr: Double, val estimated: Boolean, val latitude: Double)

    private fun sun(date: LocalDate, utcMinutes: Double): Sun {
        val centuries = (date.toEpochDay() + 2440587.5 + utcMinutes / 1440.0 - 2451545.0) / 36525
        val l = normalize(280.46646 + centuries * (36000.76983 + 0.0003032 * centuries))
        val m = normalize(357.52911 + centuries * (35999.05029 - 0.0001537 * centuries)).rad()
        val e = 0.016708634 - centuries * (0.000042037 + 0.0000001267 * centuries)
        val center = (1.914602 - centuries * (0.004817 + 0.000014 * centuries)) * sin(m) +
            (0.019993 - 0.000101 * centuries) * sin(2 * m) + 0.000289 * sin(3 * m)
        val omega = (125.04 - 1934.136 * centuries).rad()
        val longitude = (l + center - 0.00569 - 0.00478 * sin(omega)).rad()
        val eps = (23.439291 - 0.0130042 * centuries + 0.00256 * cos(omega)).rad()
        val y = tan(eps / 2).pow(2)
        val angle = l.rad()
        val equation = y * sin(2 * angle) - 2 * e * sin(m) +
            4 * e * y * sin(m) * cos(2 * angle) - y * y / 2 * sin(4 * angle) -
            1.25 * e * e * sin(2 * m)
        return Sun(asin(sin(eps) * sin(longitude)), 4 * equation.deg())
    }

    private fun solarEvent(date: LocalDate, longitude: Double, latitude: Double,
                           morning: Boolean, altitude: (Double) -> Double): Double {
        val nominalNoon = 720 - longitude * 4
        var minutes = nominalNoon + if (morning) -360 else 360
        val lat = latitude.rad()
        repeat(3) {
            val (declination, correction) = sun(date, minutes)
            val cosine = (sin(altitude(declination)) - sin(lat) * sin(declination)) /
                (cos(lat) * cos(declination))
            if (!cosine.isFinite() || cosine !in -1.0..1.0) return Double.NaN
            val angle = acos(cosine).deg() * 4
            minutes = nominalNoon - correction + if (morning) -angle else angle
        }
        return minutes
    }

    private fun day(date: LocalDate, place: Place, hanafi: Boolean): Day {
        var lat = place.latitude
        var rise = solarEvent(date, place.longitude, lat, true) { (-0.833).rad() }
        var set = solarEvent(date, place.longitude, lat, false) { (-0.833).rad() }
        val estimated = !rise.isFinite() || !set.isFinite()
        if (estimated) {
            lat = if (lat < 0) -48.5 else 48.5
            rise = solarEvent(date, place.longitude, lat, true) { (-0.833).rad() }
            set = solarEvent(date, place.longitude, lat, false) { (-0.833).rad() }
        }
        val approximateNoon = 720 - place.longitude * 4
        val noon = approximateNoon - sun(date, approximateNoon).equationMinutes
        val asr = solarEvent(date, place.longitude, lat, false) { d ->
            atan(1 / ((if (hanafi) 2 else 1) + tan(abs(lat.rad() - d))))
        }
        return Day(noon, rise, set, if (asr.isFinite()) asr else (noon + set) / 2, estimated, lat)
    }

    private fun fraction(rule: LatitudeRule, angle: Double) = when (rule) {
        LatitudeRule.MIDDLE -> 0.5
        LatitudeRule.SEVENTH -> 1.0 / 7
        LatitudeRule.ANGLE -> angle / 60.0
    }

    fun hijri(date: LocalDate, correction: Int = 0): HijrahDate = HijrahDate.from(date.plusDays(correction.toLong()))

    private data class Key(val date: LocalDate, val place: Place, val options: Options)
    private val schedules = linkedMapOf<Key, Schedule>()

    fun schedule(date: LocalDate, place: Place, options: Options): Schedule {
        val key = Key(date, place, options.copy(offsets = options.offsets.toMap()))
        synchronized(schedules) { schedules[key]?.let { return it } }
        val result = calculate(date, place, key.options)
        synchronized(schedules) {
            if (schedules.size >= 96) schedules.remove(schedules.keys.first())
            schedules[key] = result
        }
        return result
    }

    private fun calculate(date: LocalDate, place: Place, options: Options): Schedule {
        val started = System.nanoTime()
        val yesterday = day(date.minusDays(1), place, options.hanafi)
        val today = day(date, place, options.hanafi)
        val tomorrow = day(date.plusDays(1), place, options.hanafi)
        val dawn = if (options.method == Method.CUSTOM) options.fajrAngle else options.method.dawn
        val night = if (options.method == Method.CUSTOM) options.ishaAngle else options.method.night
        fun dawnAt(date: LocalDate, previous: Day, current: Day): Pair<Double, Boolean> {
            val limit = current.rise - (1440 + current.rise - previous.set) * fraction(options.latitudeRule, dawn)
            val actual = solarEvent(date, place.longitude, current.latitude, true) { -dawn.rad() }
            return (if (actual.isFinite()) max(actual, limit) else limit) to !actual.isFinite()
        }
        val (fajr, estimatedDawn) = dawnAt(date, yesterday, today)
        val (tomorrowFajr, _) = dawnAt(date.plusDays(1), today, tomorrow)
        val nightEnd = tomorrow.rise + 1440
        val nightLimit = today.set + (nightEnd - today.set) * fraction(options.latitudeRule, night)
        val rawNight = if (night > 0) {
            solarEvent(date, place.longitude, today.latitude, false) { -night.rad() }
        } else Double.NaN
        val ramadan = options.ramadanExtra && runCatching { hijri(date, options.hijriOffset).get(ChronoField.MONTH_OF_YEAR) == 9 }
            .getOrDefault(false)
        val isha = (if (options.method.interval > 0) today.set + options.method.interval
            else if (rawNight.isFinite()) min(rawNight, nightLimit) else nightLimit) + if (ramadan) 30 else 0
        val values = linkedMapOf(
            Prayer.FAJR to fajr, Prayer.SUNRISE to today.rise, Prayer.DUHA to today.rise + 20,
            Prayer.DHUHR to today.noon, Prayer.ASR to today.asr,
            Prayer.MAGHRIB to today.set + options.method.sunsetOffset, Prayer.ISHA to isha,
            Prayer.MIDNIGHT to (today.set + nightEnd) / 2,
            Prayer.QIYAM to today.set + (tomorrowFajr + 1440 - today.set) * 2 / 3
        )
        val anchor = date.atStartOfDay(ZoneOffset.UTC).toInstant()
        val noonLocalDate = anchor.plusSeconds((today.noon * 60).roundToLong()).atZone(place.zone).toLocalDate()
        val correction = Duration.ofDays(date.toEpochDay() - noonLocalDate.toEpochDay()).seconds
        val times = values.mapValues { (prayer, value) ->
            val instant = anchor.plusSeconds(correction + (value + (options.offsets[prayer] ?: 0)).roundToLong() * 60)
            val friday = options.friday?.takeIf { prayer == Prayer.DHUHR && date.dayOfWeek == java.time.DayOfWeek.FRIDAY }
            val fixedDhuhr = friday ?: options.dhuhr?.takeIf { prayer == Prayer.DHUHR }
            if (fixedDhuhr != null) return@mapValues date.atTime(fixedDhuhr).atZone(place.zone)
            val nominal = instant.atZone(place.zone)
            when (options.daylight) {
                Daylight.AUTO -> nominal
                Daylight.STANDARD -> nominal.minusSeconds(place.zone.rules.getDaylightSavings(nominal.toInstant()).seconds)
                Daylight.ADD_HOUR -> nominal.plusHours(1)
            }
        }
        val estimatedTwilight = estimatedDawn || (options.method.interval == 0 && !rawNight.isFinite())
        Diagnostics.event("PrayerEngine", "Schedule method=${options.method} estimated=${today.estimated || estimatedTwilight} micros=${(System.nanoTime() - started) / 1000}",
            if (Diagnostics.detailed) "$date ${place.latitude}, ${place.longitude} ${place.zone}" else null)
        return Schedule(date, java.util.Collections.unmodifiableMap(times), today.estimated || estimatedTwilight)
    }

    fun next(place: Place, options: Options, now: Instant = Instant.now()): Pair<Prayer, ZonedDateTime>? {
        val date = now.atZone(place.zone).toLocalDate()
        return (-1L..2L).flatMap { schedule(date.plusDays(it), place, options).times.entries }
            .filter { obligatory(it.key) && it.value.toInstant() > now }
            .minByOrNull { it.value.toInstant() }?.toPair()
    }

    fun current(place: Place, options: Options, now: Instant = Instant.now()): Pair<Prayer, ZonedDateTime>? {
        val date = now.atZone(place.zone).toLocalDate()
        return (-2L..1L).flatMap { schedule(date.plusDays(it), place, options).times.entries }
            .filter { obligatory(it.key) && it.value.toInstant() <= now }
            .maxByOrNull { it.value.toInstant() }?.toPair()
    }

    fun qibla(place: Place): Pair<Double, Double> {
        val lat = place.latitude.rad()
        val target = 21.4225.rad()
        val delta = (39.8262 - place.longitude).rad()
        val bearing = normalize(atan2(sin(delta), cos(lat) * tan(target) - sin(lat) * cos(delta)).deg())
        val distance = 6371.0088 * acos((sin(lat) * sin(target) + cos(lat) * cos(target) * cos(delta)).coerceIn(-1.0, 1.0))
        return bearing to distance
    }
}
