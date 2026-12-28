package com.zhousl.aether.data

/**
 * Context-window guard shared by Android and iOS.
 *
 * Real lanes vary wildly (a 32K local server vs a 1M hosted model), so
 * every threshold is derived from the selected model's reported window.
 * 128K is only the fallback when no provider/catalog limit is known.
 */
object ContextGuard {
    const val FallbackWindowTokens: Long = 128_000L
    const val MinWindowTokens: Long = 4_096L
    const val NudgePercent: Int = 60
    const val StrongNudgePercent: Int = 80
    const val PreflightPercent: Int = 85
    const val ToolOutputMaxChars: Int = 12_000

    /** Reported window when sane, otherwise the 128K fallback. */
    fun resolveWindow(reportedTokens: Long?): Long =
        reportedTokens?.takeIf { it >= MinWindowTokens } ?: FallbackWindowTokens

    fun resolveWindow(reportedTokens: Int?): Long =
        resolveWindow(reportedTokens?.toLong())

    /**
     * Response reserve kept free before auto-compaction: 10% of the
     * window, clamped so tiny windows still compact near 90% and huge
     * windows do not waste more than 16K.
     */
    fun autoCompactionReserve(windowTokens: Long): Long {
        val window = resolveWindow(windowTokens)
        return (window / 10L).coerceIn(2_048L, 16_384L)
            .coerceAtMost(window / 2L)
    }

    fun shouldAutoCompact(usedTokens: Long, windowTokens: Long): Boolean {
        val window = resolveWindow(windowTokens)
        return usedTokens > window - autoCompactionReserve(window)
    }

    fun percent(usedTokens: Long, windowTokens: Long): Int {
        val window = resolveWindow(windowTokens)
        if (usedTokens <= 0L) return 0
        return ((usedTokens * 100L) / window).toInt().coerceIn(0, 999)
    }

    /** Rough chars/4 estimate, consistent with existing usage estimates. */
    fun estimateTokens(chars: Long): Long =
        if (chars <= 0L) 0L else (chars + 3L) / 4L

    enum class Nudge { None, Soft, Strong }

    fun nudgeFor(percent: Int): Nudge = when {
        percent >= StrongNudgePercent -> Nudge.Strong
        percent >= NudgePercent -> Nudge.Soft
        else -> Nudge.None
    }

    /**
     * Warn before sending when history + prompt would cross 85% of the
     * real window, or when usage is already past 60% and the prompt
     * looks like long tool/file/log work that will bloat history.
     */
    fun shouldWarnBeforeSend(
        usedTokens: Long,
        promptTokens: Long,
        windowTokens: Long,
        longToolWork: Boolean,
    ): Boolean {
        val window = resolveWindow(windowTokens)
        if (percent(usedTokens + promptTokens, window) > PreflightPercent) return true
        return longToolWork && percent(usedTokens, window) > NudgePercent
    }

    private val longToolKeywords = listOf(
        "log", "logs", "file", "files", "read", "search", "grep", "find",
        "run", "build", "test", "compile", "dump", "output", "scan",
        "check", "inspect", "debug", "trace", "cat ", "list all",
        "whole", "entire", "full", "every", "all the",
    )

    fun looksLikeLongToolWork(prompt: String): Boolean {
        val text = prompt.trim().lowercase()
        if (text.length >= 2_000) return true
        if (text.isEmpty()) return false
        return longToolKeywords.any { keyword ->
            if (keyword.endsWith(" ")) text.contains(keyword)
            else Regex("\\b" + Regex.escape(keyword) + "\\b").containsMatchIn(text)
        }
    }

    /**
     * Head+tail cap for tool output entering history. The marker states
     * how much was omitted and where the full output was saved, when a
     * saved path is available.
     */
    fun truncateToolOutput(
        text: String,
        maxChars: Int = ToolOutputMaxChars,
        savedPath: String? = null,
    ): String {
        if (text.length <= maxChars) return text
        val headChars = maxChars * 2 / 3
        val tailChars = maxChars - headChars
        val omitted = text.length - headChars - tailChars
        val marker = buildString {
            append("\n\n[tool output truncated: ")
            append(omitted)
            append(" chars omitted to protect context")
            if (!savedPath.isNullOrBlank()) {
                append("; full output saved to ")
                append(savedPath)
            }
            append("]\n\n")
        }
        return text.take(headChars) + marker + text.takeLast(tailChars)
    }

    fun formatTokenCount(tokens: Long): String = when {
        tokens >= 1_000_000L -> trimZero(tokens / 100_000L / 10.0) + "M"
        tokens >= 1_000L -> trimZero(tokens / 100L / 10.0) + "K"
        else -> tokens.toString()
    }

    private fun trimZero(value: Double): String {
        val rounded = (value * 10).toLong()
        return if (rounded % 10L == 0L) (rounded / 10L).toString()
        else "${rounded / 10L}.${rounded % 10L}"
    }

    /** Header meter, e.g. "42K / 128K · 33%" ("~" when estimated). */
    fun formatMeter(usedTokens: Long, windowTokens: Long, estimated: Boolean): String {
        val window = resolveWindow(windowTokens)
        val prefix = if (estimated) "~" else ""
        return prefix + formatTokenCount(usedTokens) + " / " +
            formatTokenCount(window) + " · " + percent(usedTokens, window) + "%"
    }
}
