package com.zhousl.aether.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ToolCallStyleTest {
    @Test
    fun presetsStayWithinFiveToTenAndRoundTripStorage() {
        assertTrue(ToolCallStyle.entries.size in 5..10)
        ToolCallStyle.entries.forEach { style ->
            assertEquals(style, ToolCallStyle.fromStorage(style.storageValue))
        }
    }

    @Test
    fun unknownOrMissingValueFallsBackToMinimalMono() {
        assertEquals(ToolCallStyle.MinimalMono, ToolCallStyle.fromStorage(null))
        assertEquals(ToolCallStyle.MinimalMono, ToolCallStyle.fromStorage(""))
        assertEquals(ToolCallStyle.MinimalMono, ToolCallStyle.fromStorage("not_a_style"))
        assertEquals(ToolCallStyle.MinimalMono, AppSettings().toolCallStyle)
    }
}
