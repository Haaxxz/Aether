package com.zhousl.aether.ui

import com.zhousl.aether.data.ContextGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextGuardTest {
    @Test
    fun resolveWindowFallsBackOnlyWhenUnknownOrInsane() {
        assertEquals(32_768L, ContextGuard.resolveWindow(32_768))
        assertEquals(128_000L, ContextGuard.resolveWindow(null as Int?))
        assertEquals(128_000L, ContextGuard.resolveWindow(512))
    }

    @Test
    fun autoCompactThresholdIsProportionalToRealWindow() {
        // 32K lane: reserve 3276, compacts past ~90% (29,492).
        assertFalse(ContextGuard.shouldAutoCompact(29_000, 32_768))
        assertTrue(ContextGuard.shouldAutoCompact(29_600, 32_768))
        // 128K fallback: reserve 12,800.
        assertFalse(ContextGuard.shouldAutoCompact(115_200, 128_000))
        assertTrue(ContextGuard.shouldAutoCompact(115_201, 128_000))
        // Huge window: reserve capped at 16K.
        assertEquals(16_384L, ContextGuard.autoCompactionReserve(1_000_000))
    }

    @Test
    fun nudgeLevelsAtSixtyAndEighty() {
        assertEquals(ContextGuard.Nudge.None, ContextGuard.nudgeFor(59))
        assertEquals(ContextGuard.Nudge.Soft, ContextGuard.nudgeFor(60))
        assertEquals(ContextGuard.Nudge.Soft, ContextGuard.nudgeFor(79))
        assertEquals(ContextGuard.Nudge.Strong, ContextGuard.nudgeFor(80))
    }

    @Test
    fun preflightWarnsPast85OrLongToolWorkPast60() {
        assertTrue(
            ContextGuard.shouldWarnBeforeSend(
                usedTokens = 27_000, promptTokens = 2_000,
                windowTokens = 32_768, longToolWork = false,
            ),
        )
        assertTrue(
            ContextGuard.shouldWarnBeforeSend(
                usedTokens = 21_000, promptTokens = 100,
                windowTokens = 32_768, longToolWork = true,
            ),
        )
        assertFalse(
            ContextGuard.shouldWarnBeforeSend(
                usedTokens = 21_000, promptTokens = 100,
                windowTokens = 32_768, longToolWork = false,
            ),
        )
        assertFalse(
            ContextGuard.shouldWarnBeforeSend(
                usedTokens = 5_000, promptTokens = 100,
                windowTokens = 32_768, longToolWork = true,
            ),
        )
    }

    @Test
    fun longToolWorkDetection() {
        assertTrue(ContextGuard.looksLikeLongToolWork("check the logs and read the file"))
        assertTrue(ContextGuard.looksLikeLongToolWork("x".repeat(2_500)))
        assertFalse(ContextGuard.looksLikeLongToolWork("hello, how are you?"))
    }

    @Test
    fun toolOutputTruncationKeepsHeadTailAndMarker() {
        val text = "a".repeat(8_000) + "MIDDLE" + "b".repeat(8_000)
        val capped = ContextGuard.truncateToolOutput(
            text, maxChars = 12_000, savedPath = "/ws/.aether/tool-outputs/x.txt",
        )
        assertTrue(capped.length < text.length)
        assertTrue(capped.startsWith("a".repeat(100)))
        assertTrue(capped.endsWith("b".repeat(100)))
        assertTrue(capped.contains("chars omitted to protect context"))
        assertTrue(capped.contains("/ws/.aether/tool-outputs/x.txt"))
        assertEquals("short", ContextGuard.truncateToolOutput("short"))
    }

    @Test
    fun meterFormatting() {
        assertEquals("42K / 128K · 32%", ContextGuard.formatMeter(42_000, 128_000, false))
        assertEquals("~29.6K / 32.8K · 90%", ContextGuard.formatMeter(29_600, 32_768, true))
    }
}
