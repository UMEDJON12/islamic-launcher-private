package com.islamiclauncher.app

import com.islamiclauncher.app.alarm_audio.PrayerRules
import com.islamiclauncher.app.core.*
import com.islamiclauncher.app.launcher.*
import com.islamiclauncher.app.prayer_engine.*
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

    @Test fun preserveDefaultWhenDeletingEarlierPage() {
        assertEquals(2, defaultAfterDeletion(3,0,3))
        assertEquals(2, defaultAfterDeletion(3,3,3))
        assertEquals(0, defaultAfterDeletion(0,1,1))
    }

    @Test fun widgetCannotDisplaceNeighbors() {
        val widget = JSONObject().put("id","w").put("kind","widget").put("width",1).put("height",1)
        val app = JSONObject().put("id","a").put("kind","app")
        val grid = CellMap(listOf(widget, app), 2, 2)
        assertFalse(grid.fitsResize(widget, 2, 1))
        assertFalse(grid.fitsResize(widget, 1, 3))
        assertTrue(grid.fitsResize(widget, 1, 2))
    }

    @Test fun largeProfileRoundTripPreservesUnicode() {
        val text = "а".repeat(199999) + "🌙" + "б".repeat(300000)
        val parts = splitSection(Section("layoutProfiles", text))
        assertTrue(parts.all { it.json.length <= 200000 })
        assertEquals(text, joinSections(parts.reversed()).getValue("layoutProfiles"))
    }

    @Test fun rejectPartialOrMalformedBackup() {
        val sections = JSONObject()
        val profile = JSONObject().put("version",2).put("settings",JSONObject()).put("sections",sections)
        assertTrue(runCatching { Store.validate(profile) }.isFailure)
        listOf("locations","reminders","home","tabs","widgets","layoutProfiles").forEach { sections.put(it,JSONArray()) }
        Store.validate(profile)
        sections.getJSONArray("home").put(JSONObject().put("kind","app"))
        assertTrue(runCatching { Store.validate(profile) }.isFailure)
    }
}
