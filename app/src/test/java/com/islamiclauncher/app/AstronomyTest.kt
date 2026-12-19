package com.islamiclauncher.app

import com.islamiclauncher.app.islamic_tools.LunarEngine
import com.islamiclauncher.app.prayer_engine.*
import java.time.*
import java.time.temporal.ChronoField
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class AstronomyTest {
    private val day = LocalDate.of(2026, 11, 30)
    private val dushanbe = Place("Dushanbe", 38.5598, 68.787, ZoneId.of("Asia/Dushanbe"))
    private val makkah = Place("Makkah", 21.4225, 39.8262, ZoneId.of("Asia/Riyadh"))

    @Test fun dushanbeMatchesPublishedReferenceWithinTwoMinutes() =
        reference(dushanbe, Options(method = Method.KARACHI), "05:48", "07:22", "12:13", "15:25", "17:04", "18:38")

    @Test fun makkahMatchesPublishedReferenceWithinTwoMinutes() =
        reference(makkah, Options(method = Method.MAKKAH), "05:20", "06:41", "12:09", "16:02", "17:37", "19:07")

    private fun reference(place: Place, options: Options, vararg time: String) {
        val schedule = PrayerEngine.schedule(day, place, options)
        val names = listOf(Prayer.FAJR, Prayer.SUNRISE, Prayer.DHUHR, Prayer.ASR, Prayer.MAGHRIB, Prayer.ISHA)
        names.zip(time.toList()).forEach { (prayer, expected) ->
            val actual = schedule.times.getValue(prayer).toLocalTime()
            assertTrue("$place $prayer $actual expected $expected",
                abs(Duration.between(LocalTime.parse(expected), actual).toMinutes()) <= 2)
        }
    }

    @Test fun hanafiAsrIsLaterThanStandard() {
        fun asr(hanafi: Boolean) = PrayerEngine.schedule(day, dushanbe, Options(hanafi = hanafi)).times[Prayer.ASR]!!
        assertTrue(asr(true) > asr(false))
    }

    @Test fun daylightSavingUsesThePlaceInsteadOfProcessZone() {
        val london = Place("London", 51.5074, -0.1278, ZoneId.of("Europe/London"))
        val july = LocalDate.of(2026, 7, 3)
        val auto = PrayerEngine.schedule(july, london, Options()).times.getValue(Prayer.DHUHR)
        val standard = PrayerEngine.schedule(july, london, Options(daylight = Daylight.STANDARD)).times.getValue(Prayer.DHUHR)
        assertEquals(3600, Duration.between(standard, auto).seconds)
    }

    @Test fun customFridayAndAdjustmentsApplyIndependently() {
        val friday = LocalDate.of(2026, 12, 4)
        val on = Options(friday = LocalTime.of(13, 15), offsets = mapOf(Prayer.FAJR to 7))
        val adjusted = PrayerEngine.schedule(friday, dushanbe, on).times
        val original = PrayerEngine.schedule(friday, dushanbe, Options()).times
        assertEquals(LocalTime.of(13, 15), adjusted.getValue(Prayer.DHUHR).toLocalTime())
        assertEquals(7, Duration.between(original.getValue(Prayer.FAJR), adjusted.getValue(Prayer.FAJR)).toMinutes())
        assertEquals(original.getValue(Prayer.ASR), adjusted.getValue(Prayer.ASR))
    }

    @Test fun fixedDhuhrAppliesOutsideFridayAndJumuahTakesPrecedence() {
        val fixed = LocalTime.of(12,45)
        val jumuah = LocalTime.of(13,15)
        val options = Options(dhuhr=fixed, friday=jumuah, daylight=Daylight.ADD_HOUR,
            offsets=mapOf(Prayer.DHUHR to 24))
        val friday = LocalDate.of(2026,12,4)
        val thursday = friday.minusDays(1)
        assertEquals(fixed, PrayerEngine.schedule(thursday,dushanbe,options).times.getValue(Prayer.DHUHR).toLocalTime())
        assertEquals(jumuah.plusHours(1), PrayerEngine.schedule(friday,dushanbe,options).times.getValue(Prayer.DHUHR).toLocalTime())
        assertEquals(jumuah, PrayerEngine.schedule(friday,dushanbe,options.copy(daylight=Daylight.AUTO)).times.getValue(Prayer.DHUHR).toLocalTime())
        assertEquals(fixed, PrayerEngine.schedule(friday,dushanbe,options.copy(friday=null)).times.getValue(Prayer.DHUHR).toLocalTime())
    }

    @Test fun polarLocationHasAllEventsInOrder() {
        val tromso = Place("Tromso", 69.65, 18.96, ZoneId.of("Europe/Oslo"))
        val result = PrayerEngine.schedule(LocalDate.of(2026, 6, 21), tromso, Options())
        assertTrue(result.estimated)
        assertEquals(Prayer.entries.size, result.times.size)
        assertTrue(result.times.getValue(Prayer.FAJR) < result.times.getValue(Prayer.SUNRISE))
        assertTrue(result.times.getValue(Prayer.DHUHR) < result.times.getValue(Prayer.ASR))
        assertTrue(result.times.getValue(Prayer.MAGHRIB) < result.times.getValue(Prayer.ISHA))
        assertTrue(result.times.getValue(Prayer.ISHA) < result.times.getValue(Prayer.QIYAM))
    }

    @Test fun polarNightUsesTheSameReferenceLatitudeForTheSunAndTwilight() {
        val greenland = Place("Northern Greenland", 81.5333, -48.3333, ZoneId.of("America/Godthab"))
        val winter = PrayerEngine.schedule(LocalDate.of(2026,12,21), greenland, Options())
        val time = winter.times
        assertTrue(winter.estimated)
        assertTrue(time.getValue(Prayer.FAJR) < time.getValue(Prayer.SUNRISE))
        assertTrue(time.getValue(Prayer.MAGHRIB) < time.getValue(Prayer.ISHA))
    }

    @Test fun lastThirdUsesSunsetAndTheFollowingFajr() {
        val options = Options()
        val today = PrayerEngine.schedule(day, dushanbe, options).times
        val sunset = today.getValue(Prayer.MAGHRIB)
        val fajr = PrayerEngine.schedule(day.plusDays(1), dushanbe, options).times.getValue(Prayer.FAJR)
        val predicted = sunset.plusSeconds(Duration.between(sunset, fajr).seconds * 2 / 3)
        assertTrue(abs(Duration.between(predicted, today.getValue(Prayer.QIYAM)).seconds) <= 75)
    }

    @Test fun nextCrossesMidnightInTheConfiguredZone() {
        val at = day.atTime(23, 58).atZone(dushanbe.zone).toInstant()
        val next = PrayerEngine.next(dushanbe, Options(), at)!!
        assertEquals(Prayer.FAJR, next.first)
        assertEquals(day.plusDays(1), next.second.toLocalDate())
    }

    @Test fun qiblaPointsSouthwestFromDushanbe() {
        val (azimuth, km) = PrayerEngine.qibla(dushanbe)
        assertTrue(azimuth in 241.0..247.0)
        assertTrue(km in 3250.0..3500.0)
        assertEquals(0.0, PrayerEngine.qibla(makkah).second, 0.1)
    }

    @Test fun hijriCorrectionAppliesBeforeMonthBoundary() {
        val now = PrayerEngine.hijri(day)
        assertEquals(now.plus(2, java.time.temporal.ChronoUnit.DAYS), PrayerEngine.hijri(day, 2))
        assertTrue(now.get(ChronoField.MONTH_OF_YEAR) in 1..12)
    }

    @Test fun lunarPhasesAndObservationAreBounded() {
        val time = day.atTime(12, 0).atZone(dushanbe.zone).toInstant()
        val dayData = LunarEngine.day(day, dushanbe)
        val position = LunarEngine.position(time)
        assertTrue(position.illuminated in 0.0..1.0)
        assertTrue(position.distance in 347000.0..420000.0)
        assertTrue(dayData.age in 0.0..31.0)
        assertTrue(dayData.upcomingNew!! >= time)
        assertTrue(dayData.upcomingFull!! >= time)
        val crescent = LunarEngine.crescent(day, dushanbe)!!
        assertTrue(crescent.score in 'A'..'D')
        assertTrue(crescent.elongation in 0.0..180.0)
        assertTrue(crescent.width >= 0)
    }
}
