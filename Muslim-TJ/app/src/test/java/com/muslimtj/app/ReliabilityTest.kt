package com.muslimtj.app

import com.muslimtj.app.alarm_audio.PrayerRules
import com.muslimtj.app.alarm_audio.shouldShowFullScreen
import com.muslimtj.app.core.*
import com.muslimtj.app.prayer_engine.*
import java.time.*
import org.json.*
import org.junit.Assert.*
import org.junit.Test

class ReliabilityTest {
    private val place = Place("London", 51.51, -0.12, ZoneId.of("Europe/London"))
    private val day = LocalDate.of(2026, 6, 21)

    @Test fun previousEveningMayStillBeUpcoming() {
        val options = Options(offsets = mapOf(Prayer.ISHA to 150))
        val late = PrayerEngine.schedule(day, place, options).times.getValue(Prayer.ISHA)
        assertEquals(day.plusDays(1), late.toLocalDate())
        assertEquals(Prayer.ISHA to late, PrayerEngine.next(place, options, late.toInstant().minusSeconds(1)))
        assertEquals(Prayer.ISHA to late, PrayerEngine.current(place, options, late.toInstant()))
    }

    @Test fun currentIncludesPreviousDayBeforeDawn() {
        val city = Place("Dushanbe", 38.56, 68.79, ZoneId.of("Asia/Dushanbe"))
        val now = day.atStartOfDay(city.zone).toInstant()
        val current = PrayerEngine.current(city, Options(), now)!!
        assertEquals(Prayer.ISHA, current.first)
        assertEquals(day.minusDays(1), current.second.toLocalDate())
    }

    @Test fun cacheSeparatesOptionsAndCities() {
        val map = mutableMapOf(Prayer.ASR to 0)
        val opts = Options(offsets = map)
        val original = PrayerEngine.schedule(day, place, opts)
        assertSame(original, PrayerEngine.schedule(day, place, opts))
        map[Prayer.ASR] = 10
        val adjusted = PrayerEngine.schedule(day, place, opts)
        assertEquals(original.times.getValue(Prayer.ASR).plusMinutes(10), adjusted.times.getValue(Prayer.ASR))
        assertNotSame(adjusted, PrayerEngine.schedule(day, place.copy(latitude = 49.0), opts))
    }

    @Test fun noVoluntaryFastOnHolidaysOrInRamadan() {
        assertFalse(PrayerRules.voluntaryFast(10,1))
        assertFalse(PrayerRules.voluntaryFast(9,15))
        for (d in 10..13) assertFalse(PrayerRules.voluntaryFast(12,d))
        assertTrue(PrayerRules.voluntaryFast(12,9))
        assertTrue(PrayerRules.voluntaryFast(12,14))
        assertTrue(PrayerRules.voluntaryFast(10,2))
    }

    @Test fun dhikrFollowsIqamah() {
        assertEquals(600L, PrayerRules.afterPrayer(0,10))
        assertEquals(1500L, PrayerRules.afterPrayer(15,10))
        assertTrue(PrayerRules.afterPrayer(0,0) > 0)
    }

    @Test fun onlyUndeliveredPlannedAlarmsGetGrace() {
        assertTrue(PrayerRules.pending(1000,61000,1000,-1))
        assertFalse(PrayerRules.pending(1000,61000,1000,1000))
        assertFalse(PrayerRules.pending(1000,61000,-1,-1))
        assertFalse(PrayerRules.pending(1000,602000,1000,-1))
        assertTrue(PrayerRules.pending(70000,61000,1000,1000))
    }

    @Test fun largeProfileRoundTripPreservesUnicode() {
        val text = "а".repeat(199999) + "🌙" + "б".repeat(300000)
        val parts = splitSection(Section("layoutProfiles", text))
        assertTrue(parts.all { it.json.length <= 200000 })
        assertEquals(text, joinSections(parts.reversed()).getValue("layoutProfiles"))
    }

    @Test fun fullScreenRespectsGlobalAndPerPrayerOverride() {
        assertTrue(shouldShowFullScreen(preview = false, fullScreenAllowed = true, globalEnabled = true, prayerOverride = ""))
        assertFalse(shouldShowFullScreen(preview = false, fullScreenAllowed = true, globalEnabled = false, prayerOverride = ""))
        assertTrue(shouldShowFullScreen(preview = false, fullScreenAllowed = true, globalEnabled = false, prayerOverride = "on"))
        assertFalse(shouldShowFullScreen(preview = false, fullScreenAllowed = true, globalEnabled = true, prayerOverride = "off"))
        assertFalse(shouldShowFullScreen(preview = true, fullScreenAllowed = true, globalEnabled = true, prayerOverride = "on"))
        assertFalse(shouldShowFullScreen(preview = false, fullScreenAllowed = false, globalEnabled = true, prayerOverride = "on"))
    }

    @Test fun rejectPartialOrMalformedBackup() {
        val sections = JSONObject()
        val profile = JSONObject().put("version",2).put("settings",JSONObject()).put("sections",sections)
        assertTrue(runCatching { Store.validate(profile) }.isFailure)
        listOf("locations","reminders","widgets").forEach { sections.put(it,JSONArray()) }
        Store.validate(profile)
    }
}
