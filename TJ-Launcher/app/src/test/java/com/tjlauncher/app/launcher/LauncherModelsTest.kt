package com.tjlauncher.app.launcher

import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class LauncherModelsTest {
    private val tg = DrawerAlphabet(Locale.forLanguageTag("tg"))

    @Test fun visibleApplicationsWinAndDuplicatesKeepTheirFirstSlot() {
        assertEquals(listOf("a","b","c","d","e"), priorityIcons(
            listOf("a","b","a",""),listOf("b","c"),listOf("d","a"),listOf("e","c","d")))
        assertEquals(2,previewSide(5,47))
        assertEquals(2,previewSide(4,54))
        assertEquals(3,previewSide(5,48))
    }

    @Test fun symbolsAndEmojiShareOneHeader() {
        listOf("","💼 Work","🧑‍💻 Tools","  21","!Now","#","١٢").forEach { assertEquals("#",tg.section(it)) }
        assertEquals("É",tg.section("e\u0301cole"))
        assertEquals("Ӣ",tg.section("и\u0304"))
        assertEquals("Ӯ",tg.section("у\u0304"))
        assertEquals("А\u0301",tg.section("а\u0301"))
    }

    @Test fun tajikAlphabetAndLocalizedSectionsStayContiguous() {
        val letters = "АБВГҒДЕЁЖЗИӢЙКҚЛМНОПРСТУӮФХҲЧҶШЪЭЮЯ".map { it.toString() }
        val mixed = letters.reversed() + letters.map { it.lowercase() } + listOf("2","😂")
        val sections = tg.sorted(mixed) { it }.map(tg::section)
        assertEquals((listOf("#") + letters).flatMap { listOf(it,it) }, sections)
        val ru = DrawerAlphabet(Locale.forLanguageTag("ru"))
        assertEquals(listOf("#","Е","Ё","Ж"),ru.sorted(listOf("Ж","Ё","Е","#")) { it })
        val en = DrawerAlphabet(Locale.ENGLISH)
        assertEquals(listOf("a","B","z"),en.sorted(listOf("z","B","a")) { it })
    }

    @Test fun exactThenWordStartThenSubstringAndNormalize() {
        val items = listOf("Telegram","My Gram","Instagram gram","Grammar","GRAM","Other")
        assertEquals(listOf("GRAM","My Gram","Instagram gram","Grammar","Telegram"),tg.search(items," gram ") { it })
        assertEquals(listOf("Ӯ"),tg.search(listOf("У","Ӯ"),"у\u0304") { it })
        assertEquals(listOf("Телефон"),tg.search(listOf("Телефон","Телеграм"),"ТЕЛЕФОН") { it })
    }

    @Test fun opticalCenterIgnoresTransparentFringeAndCapsZoom() {
        val pixels = IntArray(100)
        assertNull(opticalFit(pixels,10))
        pixels[0] = 0x10000000
        for (y in 2..5) for (x in 5..6) pixels[y*10+x] = -1
        val fit = requireNotNull(opticalFit(pixels,10))
        assertEquals(6f,fit.centerX,0f)
        assertEquals(4f,fit.centerY,0f)
        assertEquals(1.35f,fit.scale,0.001f)
        assertEquals(.94f,requireNotNull(opticalFit(IntArray(100){-1},10)).scale,0.001f)
    }

    @Test fun cosmeticSettingsDoNotReplaceTheHomeGrid() {
        assertTrue(listOf("labelSize","labelColor","label_x","iconBack","iconShape","badgeSize","badgeColor",
            "badgeNumber","badges","dockColor","folderTitles","folderCorner").none { it in structuralSettings })
        assertTrue(listOf("homeRows","homeColumns","pages","margin","doubleTapEmptyLock","announceEmptyCells").all { it in structuralSettings })
    }
}
