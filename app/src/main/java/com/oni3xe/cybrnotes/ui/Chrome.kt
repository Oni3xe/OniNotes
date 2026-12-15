package com.oni3xe.cybrnotes.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.oni3xe.chromekit.LocalReduceMotion
import com.oni3xe.chromekit.HudForm
import com.oni3xe.chromekit.HudFormRow
import com.oni3xe.chromekit.HudList
import com.oni3xe.chromekit.HudListRow
import com.oni3xe.chromekit.HudRowButton
import com.oni3xe.chromekit.HudSeparator
import com.oni3xe.chromekit.HudTextField
import com.oni3xe.chromekit.HudWindowButton
import com.oni3xe.chromekit.HudWindowButtonRow
import com.oni3xe.chromekit.Tokens
import com.oni3xe.chromekit.hudPanel
import com.oni3xe.chromekit.hudPress
import com.oni3xe.chromekit.rememberHudPress
import com.oni3xe.chromekit.theme.BackgroundMode
import com.oni3xe.chromekit.theme.ChromekitSettingsContent
import com.oni3xe.chromekit.theme.ChromekitThemeState
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.chromekit.theme.LauncherThemeContract
import com.oni3xe.chromekit.theme.chromekitGlassBackground
import com.oni3xe.cybrnotes.BuildConfig
import com.oni3xe.cybrnotes.chromekit.Tokens as AppTokens
import com.oni3xe.cybrnotes.data.Folder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val WALLPAPER_MAX_BYTES = 8 * 1024 * 1024

/**
 * Edge-to-edge ground for [com.oni3xe.chromekit.HudWindow]. Same wiring as OpSync and MaxDoc:
 * follow the launcher, resolve DEFAULT with a shared wallpaper URI through
 * [LauncherThemeContract.effectiveBackground], and open the image with
 * [ChromekitThemeState.openSharedWallpaper]. Blur uses [chromekitGlassBackground]; the theme-bg
 * tint stays inside the frame ([com.oni3xe.chromekit.theme.chromekitGlassTint] via HudWindow).
 */
@Composable
fun ThemeBackdrop(state: ChromekitThemeState) {
    val tokens = CybrTheme.tokens
    val following = state.followingLauncher
    val mode = LauncherThemeContract.effectiveBackground(state.background, state.wallpaperUri)
    val wallpaper = produceState<ImageBitmap?>(null, following, mode, state.wallpaperUri) {
        value = null
        if (following && mode == BackgroundMode.IMPORT) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    state.openSharedWallpaper()?.use { stream ->
                        val bytes = readCapped(stream, WALLPAPER_MAX_BYTES) ?: return@use null
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }
                }.getOrNull()
            }
        }
    }
    val fill = if (mode == BackgroundMode.NONE) Color(AppTokens.Color.BG) else tokens.colors.bg
    val layer = Modifier.fillMaxSize().chromekitGlassBackground(tokens)
    val image = wallpaper.value
    if (image != null) {
        Image(image, contentDescription = null, modifier = layer, contentScale = ContentScale.Crop)
    } else {
        Box(layer.background(fill))
    }
}

/**
 * Settings tab (layout v2, tabbed app): the kit's THEME section first (launcher sync row, picker,
 * glass, shadow), then the app's Buttons section. A tab page, so no dock; system back returns to
 * the NOTES tab through the scaffold.
 */
@Composable
fun NotesSettingsScreen(state: ChromekitThemeState, tabs: @Composable () -> Unit, vault: VaultUi? = null) {
    Column(Modifier.fillMaxSize()) {
        GlitchHeader("// CYBR NOTES") { GlitchStatus("SETTINGS") }
        tabs()
        ChromekitSettingsContent(
            state = state,
            appOptions = {
                if (vault != null) VaultSection(vault)
                ButtonStyleSection(state)
            },
            modifier = Modifier.weight(1f),
        )
    }
}

/** HudWindow already pads the system bars and the keyboard, so the dock adds no inset of its own. */
val NoDockInsets = WindowInsets(0.dp)

/** Screen skeleton (layout v2): header, tabs (main screens), page (weight 1, never under the dock), dock. */
@Composable
fun NotesFrame(
    title: String,
    status: String,
    modifier: Modifier = Modifier,
    tabs: (@Composable () -> Unit)? = null,
    dock: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        GlitchHeader(title) { GlitchStatus(status) }
        tabs?.invoke()
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        dock()
    }
}

/**
 * A window over the screen: scrim (tap closes), kit panel, red `// TITLE`. [list] is drawn edge to
 * edge inside the panel so a [HudList]'s separators run full width; [content] and [buttons] sit in
 * the padded part. Buttons in here are in-window buttons ([HudWindowButtonRow]).
 */
@Composable
fun NotesWindow(
    title: String,
    onDismiss: () -> Unit,
    list: (@Composable () -> Unit)? = null,
    buttons: List<HudRowButton> = emptyList(),
    content: @Composable () -> Unit = {},
) {
    val t = CybrTheme.tokens
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(t.colors.scrim)
                .hudPress(rememberHudPress(), role = null, onClick = onDismiss),
        )
        Column(
            Modifier
                .align(Alignment.Center)
                .padding(t.spacing.xl)
                .fillMaxWidth()
                .hudPanel()
                .padding(vertical = t.spacing.l),
            verticalArrangement = Arrangement.spacedBy(t.spacing.m),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = t.spacing.l),
                verticalArrangement = Arrangement.spacedBy(t.spacing.m),
            ) {
                Text(title, style = t.type.header, color = t.colors.red, maxLines = 1, softWrap = false)
                content()
            }
            if (list != null) {
                Column(Modifier.fillMaxWidth()) {
                    HudSeparator()
                    Box(Modifier.fillMaxWidth().heightIn(max = 280.dp)) { list() }
                }
            }
            if (buttons.isNotEmpty()) {
                HudWindowButtonRow(buttons, Modifier.fillMaxWidth().padding(horizontal = t.spacing.l))
            }
        }
    }
}

/** Delete confirmation. Keep (first) dismisses, the confirm button acts. No Cancel (layout v2). */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    detail: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onKeep: () -> Unit,
) {
    val t = CybrTheme.tokens
    NotesWindow(
        title = title,
        onDismiss = onKeep,
        buttons = listOf(HudRowButton("Keep", onClick = onKeep), HudRowButton(confirmLabel, onClick = onConfirm)),
    ) {
        Text(message, style = t.type.body, color = t.colors.text, maxLines = 2)
        Text(detail, style = t.type.caption, color = t.colors.textMuted)
    }
}

@Composable
fun NamePromptDialog(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    placeholder: String = "FOLDER",
) {
    NotesWindow(
        title = title,
        onDismiss = onClose,
        buttons = listOf(HudRowButton("Save", onClick = onConfirm), HudRowButton("Close", onClick = onClose)),
    ) {
        HudForm {
            HudFormRow("Name") {
                HudTextField(
                    value = value,
                    onValueChange = onValueChange,
                    placeholder = placeholder,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/**
 * Folder picker for MOVE (a note, the editor's draft, or a folder): the vault root, then every
 * folder as an indented tree. [exclude] hides folders a folder cannot move into (itself, inside it).
 */
@Composable
fun MovePickerDialog(
    folders: List<Folder>,
    selectedId: String?,
    onPick: (String?) -> Unit,
    onClose: () -> Unit,
    exclude: Set<String> = emptySet(),
) {
    val rows = buildList {
        add(FolderRow("root", "VAULT ROOT", null, selectedId == null) { onPick(null) })
        NoteTree.folderOrder(folders).filter { (f, _) -> f.id !in exclude }.forEach { (folder, depth) ->
            add(FolderRow(folder.id, "  ".repeat(depth) + folder.name, null, selectedId == folder.id) { onPick(folder.id) })
        }
    }
    NotesWindow(
        title = "// MOVE",
        onDismiss = onClose,
        list = { FolderList(rows) },
        buttons = listOf(HudRowButton("Close", onClick = onClose)),
    )
}

private data class FolderRow(val key: String, val label: String, val count: Int?, val selected: Boolean, val onClick: () -> Unit)

@Composable
private fun FolderList(rows: List<FolderRow>) {
    val t = CybrTheme.tokens
    HudList(rows, key = { it.key }) { row ->
        HudListRow(
            title = row.label.uppercase(),
            selected = row.selected,
            trailing = row.count?.let { n -> { Text(n.toString(), style = t.type.data, color = t.colors.cyan, maxLines = 1, softWrap = false) } },
            onClick = row.onClick,
        )
    }
}

@Composable
fun NotesError(message: String, onDismiss: () -> Unit) {
    val t = CybrTheme.tokens
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = t.spacing.gutter, vertical = t.spacing.s),
        horizontalArrangement = Arrangement.spacedBy(t.spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "!! $message",
            style = t.type.caption,
            color = t.colors.error,
            modifier = Modifier.weight(1f),
            maxLines = 2,
        )
        HudWindowButton("Ok", onClick = onDismiss)
    }
}

/** rememberChromekitThemeState is called with the same debug flag as the early get(). */
@Composable
fun rememberNotesTheme(): ChromekitThemeState =
    com.oni3xe.chromekit.theme.rememberChromekitThemeState(allowDebug = BuildConfig.DEBUG || BuildConfig.TRUST_BOX_SIGNED_LAUNCHER)

private fun readCapped(stream: java.io.InputStream, max: Int): ByteArray? {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    while (true) {
        val n = stream.read(buf)
        if (n < 0) break
        total += n
        if (total > max) return null
        out.write(buf, 0, n)
    }
    return out.toByteArray()
}

/**
 * The note body as borderless inline text on the panel (Dec 10, Oni3xe): no box, outline or fill.
 * Same block cursor as the kit's HudTextField (cyan, blinking; hidden system cursor) and a red
 * selection highlight with red handles. Multi-line, grows with the text and scrolls with the form;
 * at least [minLines] lines tall so an empty body is an easy tap target.
 */
@Composable
fun NotesInlineBody(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    minLines: Int = 1,
) {
    val t = CybrTheme.tokens
    var focused by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    val shown = if (state.text == value) state else TextFieldValue(value, TextRange(value.length))
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val textStyle = t.type.body
    val measurer = rememberTextMeasurer()
    val blockW = remember(textStyle) { measurer.measure("0", textStyle).size.width.toFloat() }
    val blink = rememberNotesBlink(focused, shown.selection)
    CompositionLocalProvider(
        LocalTextSelectionColors provides TextSelectionColors(
            handleColor = t.colors.red,
            backgroundColor = t.colors.red.copy(alpha = 0.35f),
        ),
    ) {
        BasicTextField(
            value = shown,
            onValueChange = { state = it; if (it.text != value) onValueChange(it.text) },
            minLines = minLines,
            textStyle = textStyle.copy(color = t.colors.text),
            cursorBrush = SolidColor(Color.Transparent),
            onTextLayout = { layout = it },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth().heightIn(min = Tokens.Layout.BUTTON_TOUCH_HEIGHT_DP.dp)
                        .drawBehind {
                            val l = layout ?: return@drawBehind
                            if (!focused || !blink.value || !shown.selection.collapsed) return@drawBehind
                            // The selection moves before onTextLayout; a stale layout throws from getCursorRect.
                            if (shown.text != l.layoutInput.text.text) return@drawBehind
                            val r = l.getCursorRect(shown.selection.start.coerceIn(0, l.layoutInput.text.length))
                            drawRect(t.colors.cyan, Offset(r.left, r.top), Size(blockW, r.height))
                        },
                    contentAlignment = Alignment.TopStart,
                ) { inner() }
            },
            modifier = modifier.onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = "Body" },
        )
    }
}

/** True / false every cursor blink interval while [active]; always on under reduce motion. */
@Composable
private fun rememberNotesBlink(active: Boolean, key: Any?): State<Boolean> {
    val reduce = LocalReduceMotion.current
    val on = remember { mutableStateOf(true) }
    LaunchedEffect(active, key, reduce) {
        on.value = true
        if (!active || reduce) return@LaunchedEffect
        while (true) {
            delay(Tokens.Motion.CURSOR_BLINK_MS)
            on.value = !on.value
        }
    }
    return on
}
