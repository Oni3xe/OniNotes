package com.oni3xe.cybrnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.OpposingChamferShape
import com.oni3xe.chromekit.hudFrameColor
import com.oni3xe.chromekit.hudScanlines
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.cybrnotes.boards.TaskStatus

/** Card (all node kinds but groups) or Group (a labelled frame drawn behind cards). */
enum class BoardCardVariant { Card, Group }

/**
 * Every knob of a board card's look, in one place. Colours left null come from the theme:
 * [border] = the kit frame colour, [selectedBorder] = cyan, [fill] = surface 1.
 */
data class BoardCardStyle(
    /** 45° cut on the top-start and bottom-end corners (the kit panel cut). */
    val cut: Dp = 10.dp,
    val borderWidth: Dp = 1.dp,
    val selectedBorderWidth: Dp = 2.dp,
    val padding: Dp = 10.dp,
    val border: Color? = null,
    val selectedBorder: Color? = null,
    val fill: Color? = null,
    val fillAlpha: Float = 0.92f,
    /** A colour-tagged card tints its fill with the tag colour by this much. */
    val colorFillTint: Float = 0.10f,
    /** Group frames: fill tint of the tag colour (or frame colour) and the label strip tint. */
    val groupFillAlpha: Float = 0.06f,
    val groupLabelAlpha: Float = 0.22f,
    val groupLabelHeight: Dp = GROUP_LABEL_HEIGHT,
    /** Done tasks: the whole card at this alpha (and the title struck through, see [boardTaskTitleStyle]). */
    val doneAlpha: Float = 0.45f,
    /** Kit scanlines over the selected card, plus one bright cyan scan line [scanLineFrom] down from the top. */
    val scanlines: Boolean = true,
    val scanLineFrom: Float = 0.32f,
    val scanLineAlpha: Float = 0.55f,
    /** The small type tag (NOTE / TEXT / LINK / IMAGE / TASK) at the top of the card. */
    val showTag: Boolean = true,
    /** Image cards draw edge to edge (no padding) under the tag. */
    val bleed: Boolean = false,
    /** Task check box size and stroke. */
    val checkSize: Dp = 20.dp,
    val checkStroke: Dp = 2.dp,
)

/** World height of a group's label strip, the part that drags and selects the group. */
val GROUP_LABEL_HEIGHT = 36.dp

/**
 * The one composable that styles a board card (ChromeKit HUD card): chamfered panel, frame-colour
 * border (or the node's [color] tag), cyan border + scanline when [selected], the kind [tag] in
 * [tagColor], [dimmed] for done tasks, and the [BoardCardVariant.Group] frame with its label strip.
 * Tweak the look here or through [style]; the board only passes content. The board draws cards at
 * world size and scales them by [zoom]; borders and the scan line divide by it so they stay crisp.
 */
@Composable
fun BoardCardFrame(
    tag: String,
    tagColor: Color,
    selected: Boolean,
    modifier: Modifier = Modifier,
    zoom: Float = 1f,
    color: Color? = null,
    dimmed: Boolean = false,
    variant: BoardCardVariant = BoardCardVariant.Card,
    style: BoardCardStyle = BoardCardStyle(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val t = CybrTheme.tokens
    val group = variant == BoardCardVariant.Group
    val shape = OpposingChamferShape(style.cut)
    val frame = color ?: style.border ?: hudFrameColor(t)
    val border = if (selected) style.selectedBorder ?: t.colors.cyan else frame
    val k = 1f / zoom.coerceIn(0.1f, 4f)
    val width = (if (selected) style.selectedBorderWidth else style.borderWidth) * k
    val base = style.fill ?: t.colors.surface1
    val fill = when {
        group -> (color ?: hudFrameColor(t)).copy(alpha = style.groupFillAlpha)
        color != null -> lerp(base, color, style.colorFillTint).copy(alpha = style.fillAlpha)
        else -> base.copy(alpha = style.fillAlpha)
    }
    val scanColor = t.colors.cyan.copy(alpha = style.scanLineAlpha)
    val labelFill = (color ?: hudFrameColor(t)).copy(alpha = style.groupLabelAlpha)
    Box(
        modifier
            .alpha(if (dimmed) style.doneAlpha else 1f)
            .clip(shape)
            .background(fill, shape)
            .drawBehind {
                if (group) drawRect(labelFill, size = androidx.compose.ui.geometry.Size(size.width, style.groupLabelHeight.toPx()))
            }
            .hudScanlines(enabled = selected && style.scanlines)
            .drawWithContent {
                drawContent()
                if (selected && style.scanlines) {
                    val y = size.height * style.scanLineFrom
                    drawLine(scanColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx() * k)
                }
            }
            .border(width, border, shape),
    ) {
        if (group) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.padding(horizontal = style.padding + style.cut / 2, vertical = 6.dp)) {
                    Text(tag, style = t.type.title, color = color ?: t.colors.text, maxLines = 1, softWrap = false)
                }
                content()
            }
            return@Box
        }
        Column(Modifier.fillMaxSize().padding(if (style.bleed) 0.dp else style.padding)) {
            if (style.showTag) {
                Text(
                    tag,
                    style = t.type.caption,
                    color = color ?: tagColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = if (style.bleed) Modifier.padding(start = style.padding, top = style.padding / 2) else Modifier,
                )
            }
            content()
        }
    }
}

/** A task card's check box: empty (todo), half (doing), filled with a tick (done). Tap toggles. */
@Composable
fun BoardTaskCheck(status: TaskStatus, color: Color?, onToggle: () -> Unit, style: BoardCardStyle = BoardCardStyle()) {
    val t = CybrTheme.tokens
    val c = color ?: t.colors.cyan
    Box(
        Modifier
            .size(style.checkSize + 12.dp)
            .semantics {
                role = Role.Checkbox
                contentDescription = when (status) {
                    TaskStatus.DONE -> "Task done, mark to do"
                    TaskStatus.DOING -> "Task doing, mark done"
                    TaskStatus.TODO -> "Task to do, mark done"
                }
            }
            .pointerInput(status) { detectTapGestures { onToggle() } },
    ) {
        Box(
            Modifier
                .padding(6.dp)
                .size(style.checkSize)
                .border(style.checkStroke, c)
                .drawBehind {
                    val inset = style.checkStroke.toPx() * 2
                    when (status) {
                        TaskStatus.DOING -> drawRect(c, Offset(inset, inset), androidx.compose.ui.geometry.Size(size.width / 2 - inset, size.height - 2 * inset))
                        TaskStatus.DONE -> {
                            val w = style.checkStroke.toPx() * 1.2f
                            drawLine(c, Offset(size.width * 0.2f, size.height * 0.52f), Offset(size.width * 0.42f, size.height * 0.74f), w)
                            drawLine(c, Offset(size.width * 0.42f, size.height * 0.74f), Offset(size.width * 0.8f, size.height * 0.26f), w)
                        }
                        TaskStatus.TODO -> Unit
                    }
                },
        )
    }
}

/** Task title type: struck through when done. */
@Composable
@ReadOnlyComposable
fun boardTaskTitleStyle(done: Boolean): TextStyle =
    CybrTheme.tokens.type.title.copy(textDecoration = if (done) TextDecoration.LineThrough else TextDecoration.None)

/**
 * JSON Canvas colour -> theme colour. Presets: 1 red, 2 orange, 3 yellow, 4 green, 5 cyan,
 * 6 purple (the kit has no orange or purple: orange is red blended with gold, purple is fixed).
 * Hex `#RRGGBB` draws as written. Unknown values draw as no colour but are kept in the file.
 */
@Composable
@ReadOnlyComposable
fun boardColor(spec: String?): Color? {
    val c = CybrTheme.tokens.colors
    return when (spec?.trim()) {
        null, "" -> null
        "1" -> c.red
        "2" -> lerp(c.red, c.gold, 0.5f)
        "3" -> c.gold
        "4" -> c.green
        "5" -> c.cyan
        "6" -> BoardPurple
        else -> parseHex(spec.trim())
    }
}

private val BoardPurple = Color(0xFFB57BFF)

internal fun parseHex(s: String): Color? {
    val h = s.removePrefix("#")
    if (h.length != 6 || !h.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
    return Color(0xFF000000 or h.toLong(16))
}

/** Picker names for the presets, in order. */
val BOARD_COLOR_NAMES = listOf("1" to "Red", "2" to "Orange", "3" to "Yellow", "4" to "Green", "5" to "Cyan", "6" to "Purple")
