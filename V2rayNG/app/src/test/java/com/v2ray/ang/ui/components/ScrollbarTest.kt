package com.v2ray.ang.ui.components

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScrollbarTest {
    @Test
    fun screenRailKeepsTheSameTwoDpEdgeInsetAsCompactMenus() {
        assertEquals(2.dp, ScrollbarConfig.Screen.padding)
        assertEquals(ScrollbarConfig.Compact.padding, ScrollbarConfig.Screen.padding)
        assertEquals(8.dp, ScrollbarConfig.Screen.thickness)
        assertEquals(8.dp, ScrollbarConfig.Compact.thickness)
        assertEquals(4.dp, ScrollbarConfig.Dropdown.thickness)
    }

    @Test
    fun onlyDropdownScrollbarsStayVisible() {
        assertTrue(ScrollbarConfig.Screen.isFadeEnabled)
        assertTrue(ScrollbarConfig.Compact.isFadeEnabled)
        assertFalse(ScrollbarConfig.Dropdown.isFadeEnabled)
        assertFalse(ScrollbarConfig.Dropdown.isInteractive)
        assertTrue(ScrollbarConfig.Screen.isInteractive)
        assertTrue(ScrollbarConfig.Compact.isInteractive)
    }

    @Test
    fun scrollDeltaUsesTheScrollableRangeNotTheFullContentSize() {
        assertEquals(0f, scrollbarDelta(0.5f, 5_000, 1_000, 2_000))
        assertEquals(1_000f, scrollbarDelta(0.75f, 5_000, 1_000, 2_000))
        assertEquals(-2_000f, scrollbarDelta(0f, 5_000, 1_000, 2_000))
        assertEquals(2_000f, scrollbarDelta(1.1f, 5_000, 1_000, 2_000))
    }

    @Test
    fun unavailableOrUnscrollableContentDoesNotMove() {
        assertEquals(0f, scrollbarDelta(0.5f, 1_000, 1_000, 0))
        assertEquals(0f, scrollbarDelta(0.5f, 5_000, 0, 0))
        assertEquals(0f, scrollbarDelta(0.5f, Int.MAX_VALUE, 1_000, 0))
        assertEquals(0f, scrollbarDelta(0.5f, 5_000, 1_000, Int.MAX_VALUE))
        assertEquals(0f, scrollbarDelta(Float.NaN, 5_000, 1_000, 0))
    }
}
