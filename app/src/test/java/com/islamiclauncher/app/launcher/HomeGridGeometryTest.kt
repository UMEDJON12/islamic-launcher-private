package com.islamiclauncher.app.launcher

import com.islamiclauncher.app.core.PocoLayout
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeGridGeometryTest {
    @Test fun lastRowAndSpanningWidgetsFitAnImportedNineRowPage() {
        val geometry = HomeGridGeometry(1200, 2052, 5, 9, 168, 6, 3)
        assertEquals(2052, geometry.height)
        assertEquals(HomeGridGeometry.Bounds(6, 1827, 234, 2049), geometry.bounds(PocoLayout.Cell(8, 0)))
        assertEquals(HomeGridGeometry.Bounds(6, 687, 954, 1137), geometry.bounds(PocoLayout.Cell(3, 0, 4, 2)))
    }

    @Test fun protectsTouchTargetsWhenTheViewportIsShort() {
        val geometry = HomeGridGeometry(350, 320, 5, 9, 56, 2, 1)
        assertEquals(504, geometry.height)
        assertEquals(HomeGridGeometry.Bounds(282, 449, 348, 503), geometry.bounds(PocoLayout.Cell(8, 4)))
    }
}
