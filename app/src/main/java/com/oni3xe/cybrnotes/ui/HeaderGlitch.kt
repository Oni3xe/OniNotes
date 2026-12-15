package com.oni3xe.cybrnotes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import com.oni3xe.chromekit.HudWindowButtonRow
import com.oni3xe.chromekit.HudGlitchText
import com.oni3xe.chromekit.HudHeader
import com.oni3xe.chromekit.HudHeaderDivider
import com.oni3xe.chromekit.HudRowButton
import com.oni3xe.chromekit.LocalHudGlitch
import com.oni3xe.chromekit.LocalReduceMotion
import com.oni3xe.chromekit.hudAmbientLine
import com.oni3xe.chromekit.hudGlitchBands
import com.oni3xe.chromekit.hudGlitchTear
import com.oni3xe.chromekit.hudScanlines
import com.oni3xe.chromekit.rememberHudGlitch
import com.oni3xe.chromekit.systemReduceMotion
import com.oni3xe.chromekit.theme.ButtonSize
import com.oni3xe.chromekit.theme.ButtonStyle
import com.oni3xe.chromekit.theme.ChromekitSection
import com.oni3xe.chromekit.theme.ChromekitThemeState
import com.oni3xe.chromekit.theme.CybrTheme

/**
 * One header glitch for the whole window. Kit buttons, tabs and segments, the app's own buttons
 * (`hudPress(..., pulseGlitch = true)`) and a tap on the header title pulse it; rows, list items
 * and scrims don't. Reduced motion provides null: the headers keep their static scanlines only.
 */
@Composable
fun ProvideHudGlitch(content: @Composable () -> Unit) {
    val reduced = systemReduceMotion() || LocalReduceMotion.current
    val glitch = rememberHudGlitch(enabled = !reduced)
    CompositionLocalProvider(LocalHudGlitch provides if (reduced) null else glitch, content = content)
}

/**
 * The kit header (same layers as `HudGlitchHeader`) with a free status slot: static scanlines and
 * the idle secondary scan line over the header only, the 1dp frame-colour divider as its bottom
 * border, and the band burst when [LocalHudGlitch] is pulsed. Everything is clipped to the header.
 */
@Composable
fun GlitchHeader(
    title: String,
    modifier: Modifier = Modifier,
    onTitleClick: (() -> Unit)? = null,
    status: @Composable RowScope.() -> Unit = {},
) {
    val t = CybrTheme.tokens
    val live = LocalHudGlitch.current
    Column(
        modifier.fillMaxWidth()
            .clipToBounds()
            .hudAmbientLine(live)
            .hudScanlines(enabled = true)
            .hudGlitchBands(live),
    ) {
        HudHeader(
            modifier = Modifier.hudGlitchTear(live),
            rule = false,
            onTitleClick = onTitleClick,
            title = { HudGlitchText(title, t.type.header, t.colors.red, bands = false, glitch = live) },
            status = status,
        )
        HudHeaderDivider(glitch = live)
    }
}

/** Header status text with the burst's secondary split (the header slices it with the rest). */
@Composable
fun GlitchStatus(text: String) {
    val t = CybrTheme.tokens
    HudGlitchText(text.uppercase(), t.type.header, t.colors.cyan, bands = false)
}

/** Button style (Classic / Terminal / Segmented) and size, persisted by the kit theme state. */
@Composable
fun ButtonStyleSection(state: ChromekitThemeState) {
    val t = CybrTheme.tokens
    ChromekitSection("Buttons") {
        Column(verticalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            Text("STYLE", style = t.type.caption, color = t.colors.textMuted)
            HudWindowButtonRow(
                ButtonStyle.entries.map { style ->
                    HudRowButton(style.name, selected = state.buttonStyle == style) { state.useButtonStyle(style) }
                },
                Modifier.fillMaxWidth(),
            )
            Text("SIZE", style = t.type.caption, color = t.colors.textMuted)
            HudWindowButtonRow(
                ButtonSize.entries.map { size ->
                    HudRowButton(size.name, selected = state.buttonSize == size) { state.useButtonSize(size) }
                },
                Modifier.fillMaxWidth(),
            )
        }
    }
}
