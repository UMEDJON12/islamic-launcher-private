package com.islamiclauncher.app.launcher

import com.islamiclauncher.app.core.PocoLayout
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeGridGeometryTest {
    @Test fun lastRowAndSpanningWidgetsFitAnImportedNineRowPage() {
        val geometry = HomeGridGeometry(1200, 2052, 5, 9, 6, 3)
        assertEquals(2052, geometry.height)
        assertEquals(HomeGridGeometry.Bounds(6, 1827, 234, 2049), geometry.bounds(PocoLayout.Cell(8, 0)))
        assertEquals(HomeGridGeometry.Bounds(6, 687, 954, 1137), geometry.bounds(PocoLayout.Cell(3, 0, 4, 2)))
    }

    @Test fun fitsLastRowInShortViewport() {
        val geometry = HomeGridGeometry(350, 320, 5, 9, 2, 1)
        assertEquals(320, geometry.height)
        assertEquals(HomeGridGeometry.Bounds(282, 285, 348, 319), geometry.bounds(PocoLayout.Cell(8, 4)))
    }
}
