package com.zhousl.aether.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.zhousl.aether.data.ToolCallStyle
import com.zhousl.aether.ui.theme.AetherOnSurfaceVariant

/**
 * Visual definition of one [ToolCallStyle] preset. [MinimalMono] keeps
 * [background] transparent so the original uncoloured card is unchanged;
 * every other preset is a terminal window: solid background, accent
 * prompt glyph, monospace text, success/error colours.
 */
data class ToolCallStyleSpec(
    val background: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val success: Color,
    val error: Color,
    val border: Color,
    val prefix: String,
    val cornerRadius: Dp,
    val monospace: Boolean = true,
) {
    val isTerminal: Boolean get() = background != Color.Transparent
}

fun toolCallStyleSpec(style: ToolCallStyle): ToolCallStyleSpec = when (style) {
    ToolCallStyle.MinimalMono -> ToolCallStyleSpec(
        background = Color.Transparent,
        text = Color.Unspecified,
        muted = Color.Unspecified,
        accent = Color.Unspecified,
        success = Color.Unspecified,
        error = Color.Unspecified,
        border = Color.Transparent,
        prefix = "",
        cornerRadius = 16.dp,
        monospace = false,
    )
    ToolCallStyle.ClassicTerminal -> ToolCallStyleSpec(
        background = Color(0xFF0A0F0A),
        text = Color(0xFF33FF66),
        muted = Color(0xFF1E9E46),
        accent = Color(0xFF7DFF9E),
        success = Color(0xFF33FF66),
        error = Color(0xFFFF5555),
        border = Color(0xFF14532D),
        prefix = "$ ",
        cornerRadius = 6.dp,
    )
    ToolCallStyle.AmberCrt -> ToolCallStyleSpec(
        background = Color(0xFF140D02),
        text = Color(0xFFFFB000),
        muted = Color(0xFFB57E14),
        accent = Color(0xFFFFCC55),
        success = Color(0xFFFFB000),
        error = Color(0xFFFF6B4A),
        border = Color(0xFF5C3D05),
        prefix = "> ",
        cornerRadius = 10.dp,
    )
    ToolCallStyle.Matrix -> ToolCallStyleSpec(
        background = Color(0xFF020A02),
        text = Color(0xFF00FF41),
        muted = Color(0xFF008F11),
        accent = Color(0xFFB6FFC8),
        success = Color(0xFF00FF41),
        error = Color(0xFFFF3131),
        border = Color(0xFF003B00),
        prefix = "λ ",
        cornerRadius = 2.dp,
    )
    ToolCallStyle.SolarizedDark -> ToolCallStyleSpec(
        background = Color(0xFF002B36),
        text = Color(0xFF93A1A1),
        muted = Color(0xFF586E75),
        accent = Color(0xFF268BD2),
        success = Color(0xFF859900),
        error = Color(0xFFDC322F),
        border = Color(0xFF073642),
        prefix = "❯ ",
        cornerRadius = 8.dp,
    )
    ToolCallStyle.Dracula -> ToolCallStyleSpec(
        background = Color(0xFF282A36),
        text = Color(0xFFF8F8F2),
        muted = Color(0xFF6272A4),
        accent = Color(0xFFBD93F9),
        success = Color(0xFF50FA7B),
        error = Color(0xFFFF5555),
        border = Color(0xFF44475A),
        prefix = "● ",
        cornerRadius = 12.dp,
    )
    ToolCallStyle.Nord -> ToolCallStyleSpec(
        background = Color(0xFF2E3440),
        text = Color(0xFFD8DEE9),
        muted = Color(0xFF7B88A1),
        accent = Color(0xFF88C0D0),
        success = Color(0xFFA3BE8C),
        error = Color(0xFFBF616A),
        border = Color(0xFF434C5E),
        prefix = "› ",
        cornerRadius = 8.dp,
    )
    ToolCallStyle.Monokai -> ToolCallStyleSpec(
        background = Color(0xFF272822),
        text = Color(0xFFF8F8F2),
        muted = Color(0xFF75715E),
        accent = Color(0xFFF92672),
        success = Color(0xFFA6E22E),
        error = Color(0xFFF92672),
        border = Color(0xFF3E3D32),
        prefix = "» ",
        cornerRadius = 6.dp,
    )
    ToolCallStyle.Blueprint -> ToolCallStyleSpec(
        background = Color(0xFF0B3D91),
        text = Color(0xFFFFFFFF),
        muted = Color(0xFFA9C7F5),
        accent = Color(0xFFFFD166),
        success = Color(0xFF7BF1A8),
        error = Color(0xFFFF8FA3),
        border = Color(0xFF5B8DEF),
        prefix = "▸ ",
        cornerRadius = 4.dp,
    )
    ToolCallStyle.PaperInk -> ToolCallStyleSpec(
        background = Color(0xFFF7F3E8),
        text = Color(0xFF1A1A1A),
        muted = Color(0xFF6B6659),
        accent = Color(0xFF8C2F0E),
        success = Color(0xFF1E6B2E),
        error = Color(0xFFB3261E),
        border = Color(0xFFD8D0BC),
        prefix = "— ",
        cornerRadius = 4.dp,
    )
}

/** Current tool-call style, provided at the app root from settings. */
val LocalToolCallStyle = compositionLocalOf { ToolCallStyle.MinimalMono }

/** Terminal-window chrome for a tool/scan block; no-op for MinimalMono. */
fun Modifier.toolCallStyleChrome(spec: ToolCallStyleSpec): Modifier =
    if (!spec.isTerminal) {
        this
    } else {
        this
            .clip(RoundedCornerShape(spec.cornerRadius))
            .background(spec.background)
            .border(1.dp, spec.border, RoundedCornerShape(spec.cornerRadius))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    }

/** Live sample used by the settings picker. */
@Composable
fun ToolCallStylePreview(
    style: ToolCallStyle,
    modifier: Modifier = Modifier,
) {
    val spec = toolCallStyleSpec(style)
    val fontFamily = if (spec.monospace) FontFamily.Monospace else FontFamily.Default
    Column(
        modifier = modifier
            .fillMaxWidth()
            .toolCallStyleChrome(spec),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "${spec.prefix}bash · ls ~/workspace",
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = fontFamily),
            color = if (spec.isTerminal) spec.accent else AetherOnSurfaceVariant,
        )
        Text(
            text = "aether-import.json  notes.md  build/",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = fontFamily),
            color = if (spec.isTerminal) spec.text else AetherOnSurfaceVariant,
        )
        Text(
            text = "✓ exit 0 · 42ms",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = fontFamily),
            color = if (spec.isTerminal) spec.success else AetherOnSurfaceVariant,
        )
    }
}
