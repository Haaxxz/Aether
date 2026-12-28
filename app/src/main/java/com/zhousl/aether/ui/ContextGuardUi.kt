package com.zhousl.aether.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.zhousl.aether.R
import com.zhousl.aether.data.ContextGuard
import com.zhousl.aether.ui.theme.AetherOnSurface
import com.zhousl.aether.ui.theme.AetherOnSurfaceVariant
import com.zhousl.aether.ui.theme.AetherOutlineSoft
import com.zhousl.aether.ui.theme.AetherSurfaceHigh

internal data class ContextUsageSnapshot(
    val usedTokens: Long,
    val windowTokens: Long,
    val estimated: Boolean,
) {
    val percent: Int get() = ContextGuard.percent(usedTokens, windowTokens)
    val meterLabel: String
        get() = ContextGuard.formatMeter(usedTokens, windowTokens, estimated)
}

/**
 * Live context usage for the current segment (messages after the last
 * compaction divider). Prefers the last turn's reported usage; falls
 * back to a chars/4 estimate over text, attachments and tool output.
 */
internal fun contextUsageSnapshot(
    messages: List<ChatMessage>,
    windowTokens: Long,
): ContextUsageSnapshot {
    val window = ContextGuard.resolveWindow(windowTokens)
    val segmentStart = messages.indexOfLast {
        it.displayKind == MessageDisplayKind.CompactStatus
    } + 1
    val segment = messages.drop(segmentStart).filter {
        it.displayKind != MessageDisplayKind.HiddenContext
    }
    val reported = segment.asReversed().firstNotNullOfOrNull { message ->
        val usage = message.usageStatistics ?: return@firstNotNullOfOrNull null
        val total = usage.totalTokens
            ?: listOfNotNull(usage.inputTokens, usage.outputTokens)
                .takeIf { it.isNotEmpty() }?.sum()
        total?.takeIf { it > 0L }?.let { it to usage.tokenUsageSource }
    }
    if (reported != null) {
        return ContextUsageSnapshot(
            usedTokens = reported.first,
            windowTokens = window,
            estimated = reported.second == "estimated",
        )
    }
    val estimatedChars = segment.sumOf { message ->
        message.text.length.toLong() +
            message.attachments.sumOf {
                (it.name.length + it.mimeType.length + it.workspacePath.length).toLong()
            } +
            message.toolInvocations.sumOf {
                (it.toolName.length + it.argumentsJson.length + it.outputJson.length).toLong()
            }
    }
    return ContextUsageSnapshot(
        usedTokens = ContextGuard.estimateTokens(estimatedChars),
        windowTokens = window,
        estimated = true,
    )
}

@Composable
internal fun ContextNudgeCard(
    percent: Int,
    strong: Boolean,
    onCompact: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(AetherSurfaceHigh.copy(alpha = 0.92f))
            .border(1.dp, AetherOutlineSoft, RoundedCornerShape(18.dp))
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Compress,
            contentDescription = null,
            tint = AetherOnSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(
                if (strong) R.string.chat_context_nudge_strong
                else R.string.chat_context_nudge,
                percent,
            ),
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = AetherOnSurface,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCompact) {
            Text(text = stringResource(R.string.chat_compact))
        }
        Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = stringResource(R.string.common_dismiss),
            tint = AetherOnSurfaceVariant,
            modifier = Modifier
                .size(20.dp)
                .clickable(onClick = onDismiss)
                .padding(2.dp),
        )
    }
}

@Composable
internal fun ContextPreflightDialog(
    percent: Int,
    onCompactFirst: () -> Unit,
    onSendAnyway: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.chat_context_preflight_title)) },
        text = {
            Text(text = stringResource(R.string.chat_context_preflight_body, percent))
        },
        confirmButton = {
            TextButton(onClick = onCompactFirst) {
                Text(text = stringResource(R.string.chat_context_compact_first))
            }
        },
        dismissButton = {
            TextButton(onClick = onSendAnyway) {
                Text(text = stringResource(R.string.chat_context_send_anyway))
            }
        },
    )
}
