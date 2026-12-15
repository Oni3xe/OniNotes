package com.oni3xe.cybrnotes.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.oni3xe.chromekit.HudBackGuard
import com.oni3xe.chromekit.HudDock
import com.oni3xe.chromekit.HudDockAction
import com.oni3xe.chromekit.HudDockEnd
import com.oni3xe.chromekit.theme.CybrColors
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteText
import com.oni3xe.cybrnotes.viewer.Highlight
import com.oni3xe.cybrnotes.viewer.Lang
import com.oni3xe.cybrnotes.viewer.Md
import com.oni3xe.cybrnotes.viewer.MdBlock
import com.oni3xe.cybrnotes.viewer.MdRun
import com.oni3xe.cybrnotes.viewer.Tok
import com.oni3xe.cybrnotes.viewer.WikiLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The rule under the viewer title: from the screen's left edge to the end of the widest title line. */
object TitleRule {
    /**
     * Width in px: [start] (the gutter before the text) plus the right edge of the widest line.
     * A wrapped title uses its widest line (not the last), so the rule never stops inside the text.
     */
    fun width(start: Float, lineRights: List<Float>): Float = start + (lineRights.maxOrNull() ?: 0f)

    fun lineRights(layout: TextLayoutResult): List<Float> = (0 until layout.lineCount).map { layout.getLineRight(it) }
}

/** Short status for the frame: type and size (`MD 120W`, `KT 34L`, `PNG 12KB`). */
internal fun viewerStatus(note: Note): String {
    val type = note.ext.ifEmpty { "TXT" }.uppercase()
    return when {
        note.binary -> "$type ${kb(note.size)}"
        note.isMarkdown -> "$type ${NoteText.wordCount(note.body)}W"
        else -> "$type ${note.body.count { it == '\n' } + 1}L"
    }
}

private fun kb(size: Long): String = if (size < 1024) "${size}B" else "${(size + 1023) / 1024}KB"

/**
 * Read mode (layout v2): folder path, big title with a rule to the end of the title text, then the
 * file. Markdown is rendered; other text files are shown raw with syntax colours; binary / not
 * UTF-8 / very large files show "can't preview". Dock: `[ DELETE ] [ EDIT ] [ BACK ]`.
 */
@Composable
internal fun ViewerScreen(
    vm: NotesViewModel,
    ui: NotesUi,
    note: Note,
    notePaths: Map<String, String>,
    back: HudBackGuard,
) {
    val t = CybrTheme.tokens
    val context = LocalContext.current
    val path = notePaths[note.id]
    val folder = path?.substringBeforeLast('/', "")?.takeIf { it.isNotEmpty() }
        ?: NoteTree.path(ui.folders, note.folderId)
    val openUrl: (String) -> Unit = { url ->
        val scheme = url.substringBefore(':').lowercase()
        if (scheme == "http" || scheme == "https" || scheme == "mailto") {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (_: ActivityNotFoundException) {
                vm.exportFailed()
            } catch (_: SecurityException) {
                vm.exportFailed()
            }
        }
    }
    val openWiki: (String) -> Unit = { target -> WikiLinks.resolve(target, notePaths, path)?.let(vm::openNote) }
    NotesFrame(
        title = "// VIEW",
        status = viewerStatus(note),
        dock = {
            HudDock(
                end = HudDockEnd.Back(back),
                primary = HudDockAction("Edit", t.colors.green, vm::editViewed, enabled = !note.binary, contentDescription = "Edit file"),
                secondary = HudDockAction("Delete", t.colors.red, { vm.requestDelete(note.id) }, contentDescription = "Delete file"),
                windowInsets = NoDockInsets,
            )
        },
    ) {
        val textBlocks = remember(note.id, note.body, note.ext, note.binary) { if (note.binary || note.isMarkdown) null else note.body }
        // A document, not a list: one scrolling column (no separators between blocks).
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("viewer")) {
            val error = ui.error
            if (error != null) NotesError(error, vm::dismissError)
            ViewerHeader(folder, if (note.isMarkdown) note.title.ifBlank { "UNTITLED" } else note.displayName)
            when {
                note.binary -> CantPreview(note)
                note.isMarkdown -> {
                    val blocks = remember(note.body) { Md.blocks(note.body, hideFrontmatter = false) }
                    for (block in blocks) MdBlockView(block, notePaths, path, openUrl, openWiki)
                }
                textBlocks != null -> CodeText(textBlocks, Highlight.languageOf(note.ext))
            }
            Spacer(Modifier.height(t.spacing.xl))
        }
    }
}

@Composable
private fun ViewerHeader(folder: String?, title: String) {
    val t = CybrTheme.tokens
    val density = LocalDensity.current
    var ruleEnd by remember { mutableFloatStateOf(0f) }
    val gutterPx = with(density) { t.spacing.gutter.toPx() }
    Column(Modifier.fillMaxWidth().padding(top = t.spacing.m)) {
        Text(
            (folder ?: "VAULT ROOT").uppercase(),
            style = t.type.caption,
            color = t.colors.textMuted,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = t.spacing.gutter).semantics { contentDescription = "Folder ${folder ?: "vault root"}" },
        )
        Text(
            title,
            style = t.type.display.copy(fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = 0.5.sp),
            color = t.colors.text,
            modifier = Modifier.padding(start = t.spacing.gutter, end = t.spacing.gutter, top = t.spacing.s).testTag("viewer title"),
            onTextLayout = { layout -> ruleEnd = TitleRule.width(gutterPx, TitleRule.lineRights(layout)) },
        )
        Box(
            Modifier
                .padding(top = t.spacing.s, bottom = t.spacing.l)
                .width(with(density) { ruleEnd.toDp() })
                .height(2.dp)
                .background(t.colors.red)
                .testTag("title rule"),
        )
    }
}

@Composable
private fun CantPreview(note: Note) {
    val t = CybrTheme.tokens
    Column(Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter), verticalArrangement = Arrangement.spacedBy(t.spacing.s)) {
        Text("!! CAN'T PREVIEW THIS FILE", style = t.type.label, color = t.colors.gold)
        Text(note.reason ?: "BINARY FILE", style = t.type.data, color = t.colors.textMuted)
        Text("${note.displayName}  ${kb(note.size)}", style = t.type.data, color = t.colors.textMuted)
        Text("IT STAYS IN THE VAULT AS IT IS; OPEN IT WITH ANOTHER APP.", style = t.type.caption, color = t.colors.textMuted)
    }
}

/** Raw text with syntax colours, in chunks of lines; big chunks are coloured off the main thread. */
@Composable
private fun CodeText(text: String, lang: Lang?) {
    val chunks = remember(text) { text.split('\n').chunked(CHUNK_LINES).map { it.joinToString("\n") } }
    for (i in chunks.indices) {
        val t = CybrTheme.tokens
        val chunk = chunks[i]
        val colors = t.colors
        val styled by produceState(initialValue = if (chunk.length < SYNC_CHARS) highlight(chunk, lang, colors) else AnnotatedString(chunk), chunk, lang) {
            if (chunk.length >= SYNC_CHARS) value = withContext(Dispatchers.Default) { highlight(chunk, lang, colors) }
        }
        Text(
            styled,
            style = t.type.data.copy(fontSize = 13.sp, lineHeight = 19.sp),
            color = t.colors.text,
            modifier = Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter).testTag(if (i == 0) "code text" else "code text $i"),
        )
    }
}

private const val CHUNK_LINES = 120
private const val SYNC_CHARS = 16_000

internal fun tokColor(kind: Tok, c: CybrColors): Color = when (kind) {
    Tok.Keyword -> c.red
    Tok.Function -> c.cyan
    Tok.Str -> c.green
    Tok.Comment -> c.textMuted
    Tok.Number -> c.gold
    Tok.Key -> c.cyan
    Tok.Tag -> c.red
}

/** [text] with token colours ([lang] null = plain). Comments are also italic. */
internal fun highlight(text: String, lang: Lang?, c: CybrColors): AnnotatedString {
    if (lang == null) return AnnotatedString(text)
    val tokens = Highlight.tokens(text, lang)
    return buildAnnotatedString {
        append(text)
        for (tk in tokens) {
            val end = tk.end.coerceAtMost(text.length)
            if (tk.start >= end) continue
            addStyle(
                SpanStyle(color = tokColor(tk.kind, c), fontStyle = if (tk.kind == Tok.Comment) FontStyle.Italic else null),
                tk.start,
                end,
            )
        }
    }
}

/** Inline markdown runs as styled text with tappable links (external URLs and `[[wikilinks]]`). */
internal fun mdInline(
    runs: List<MdRun>,
    c: CybrColors,
    mono: androidx.compose.ui.text.font.FontFamily,
    resolves: (String) -> Boolean,
    openUrl: (String) -> Unit,
    openWiki: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    for (r in runs) {
        val base = SpanStyle(
            fontWeight = if (r.bold) FontWeight.Bold else null,
            fontStyle = if (r.italic) FontStyle.Italic else null,
            textDecoration = if (r.strike) TextDecoration.LineThrough else null,
            fontFamily = if (r.code) mono else null,
            color = if (r.code) c.gold else Color.Unspecified,
            background = if (r.code) c.surface2 else Color.Unspecified,
        )
        val url = r.url
        val wiki = r.wiki
        when {
            url != null -> withLink(
                LinkAnnotation.Clickable("url:$url", TextLinkStyles(base.merge(SpanStyle(color = c.cyan, textDecoration = TextDecoration.Underline)))) { openUrl(url) },
            ) { append(r.text) }
            wiki != null && resolves(wiki) -> withLink(
                LinkAnnotation.Clickable("wiki:$wiki", TextLinkStyles(base.merge(SpanStyle(color = c.cyan)))) { openWiki(wiki) },
            ) { append(r.text) }
            wiki != null -> withStyle(base.merge(SpanStyle(color = c.textMuted, textDecoration = TextDecoration.Underline))) { append(r.text) }
            else -> withStyle(base) { append(r.text) }
        }
    }
}

@Composable
private fun MdBlockView(
    block: MdBlock,
    notePaths: Map<String, String>,
    from: String?,
    openUrl: (String) -> Unit,
    openWiki: (String) -> Unit,
) {
    val t = CybrTheme.tokens
    val c = t.colors
    val resolves: (String) -> Boolean = { WikiLinks.resolve(it, notePaths, from) != null }
    val inline: (String) -> AnnotatedString = { s -> mdInline(Md.inline(s), c, t.type.mono, resolves, openUrl, openWiki) }
    val pad = Modifier.fillMaxWidth().padding(horizontal = t.spacing.gutter, vertical = t.spacing.s)
    when (block) {
        is MdBlock.Heading -> {
            val size = when (block.level) { 1 -> 24; 2 -> 20; 3 -> 18; else -> 16 }
            Text(
                inline(block.text),
                style = t.type.body.copy(fontSize = size.sp, lineHeight = (size + 6).sp, fontWeight = FontWeight.SemiBold),
                color = if (block.level <= 2) c.red else c.cyan,
                modifier = pad.padding(top = t.spacing.s).semantics { contentDescription = "Heading ${block.level}" },
            )
        }
        is MdBlock.Paragraph -> Text(inline(block.text), style = t.type.body, color = c.text, modifier = pad)
        is MdBlock.Item -> Row(pad.padding(start = (block.depth * 16).dp), horizontalArrangement = Arrangement.spacedBy(t.spacing.s)) {
            val task = block.task
            if (task != null) {
                Text(
                    if (task) "[x]" else "[ ]",
                    style = t.type.data,
                    color = if (task) c.green else c.textMuted,
                    modifier = Modifier.semantics { contentDescription = if (task) "Done" else "To do" },
                )
            } else {
                Text(block.marker, style = t.type.data, color = c.cyan)
            }
            // Done items are dimmed (no strike: struck task text is the board card look only).
            Text(inline(block.text), style = t.type.body, color = if (task == true) c.textMuted else c.text)
        }
        is MdBlock.Quote -> Row(pad.height(IntrinsicSize.Min)) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(c.cyanDim))
            Text(inline(block.text), style = t.type.body.copy(fontStyle = FontStyle.Italic), color = c.textMuted, modifier = Modifier.padding(start = t.spacing.m))
        }
        is MdBlock.Code -> Box(
            pad.background(c.surface2).semantics { contentDescription = "Code block ${block.lang}".trim() },
        ) {
            Text(
                highlight(block.text, Highlight.languageOf(block.lang), c),
                style = t.type.data.copy(fontSize = 13.sp, lineHeight = 19.sp),
                color = c.text,
                softWrap = false,
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(t.spacing.m),
            )
        }
        MdBlock.Rule -> Box(pad.padding(vertical = t.spacing.s).height(1.dp).background(c.redDeep))
    }
}
