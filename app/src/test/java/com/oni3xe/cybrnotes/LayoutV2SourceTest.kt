package com.oni3xe.cybrnotes

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Layout v2 source rules for OniNotes (ChromeKit 1.5.0, docs/LAYOUT-V2.md). */
class LayoutV2SourceTest {
    private val ui = File("src/main/java/com/oni3xe/cybrnotes/ui")
    private fun all() = ui.listFiles()!!.filter { it.extension == "kt" }.associate { it.name to it.readText() }
    private fun code(text: String) = text.lines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") || it.trimStart().startsWith("/*") }.joinToString("\n")

    @Test
    fun noOldBottomBarMenuOrCustomization() {
        for ((name, text) in all()) {
            val c = code(text)
            for (banned in listOf("HudActionBar(", "HudBottomBar(", "HudBottomActions(", "HudMenuHost(", "ChromekitCustomizationScreen", "NotesCustomizeScreen")) {
                assertFalse("$name uses $banned", c.contains(banned))
            }
        }
    }

    @Test
    fun noPlainButtonsOnlyDockAndWindowButtons() {
        for ((name, text) in all()) {
            assertFalse("$name uses HudButton( (use HudWindowButton)", Regex("""\bHudButton\(""").containsMatchIn(code(text)))
            assertFalse("$name uses HudButtonRow( (use HudWindowButtonRow)", Regex("""\bHudButtonRow\(""").containsMatchIn(code(text)))
        }
    }

    @Test
    fun cancelIsRetired() {
        for ((name, text) in all()) {
            assertFalse("$name still says Cancel", Regex(""""Cancel"""").containsMatchIn(text))
        }
    }

    @Test
    fun docksFollowTheFixedSlots() {
        val screens = code(all().getValue("NotesScreens.kt"))
        assertEquals(1, Regex("""HudMainDock\(""").findAll(screens).count())
        // Dec 10 (Boards): tabs NOTES / BOARDS / SETTINGS, so Settings is the kit tab, not a dock button.
        assertFalse(screens.contains("hudSettingsAction("))
        assertTrue(screens.contains("MainTabs("))
        assertTrue(screens.contains("HudDockAction(\"Create\""))
        assertEquals(1, Regex("""HudEditDock\(""").findAll(screens).count())
        assertTrue(screens.contains("rememberHudBackGuard(dirty = ui.draft?.dirty == true"))
        val chrome = code(all().getValue("Chrome.kt"))
        assertTrue(chrome.contains("ChromekitSettingsContent("))
        val boards = code(all().getValue("BoardScreens.kt"))
        assertTrue(boards.contains("HudNavTabs("))
        assertTrue(boards.contains("end = HudDockEnd.Back(back)"))
        assertEquals(1, Regex("""HudMainDock\(""").findAll(boards).count())
    }

    @Test
    fun moreIsTheKitMenuAndBodyIsInline() {
        val screens = code(all().getValue("NotesScreens.kt"))
        assertTrue(screens.contains("moreItems = listOf(") || screens.contains("moreItems = buildList {"))
        assertFalse(screens.contains("onMore ="))
        assertFalse(code(all().getValue("Chrome.kt")).contains("NotesMenuDialog"))
        assertTrue(screens.contains("minLines = BODY_MIN_LINES"))
        // Dec 10: the body is borderless inline text under its label (NotesInlineBody), not a boxed HudTextField.
        assertTrue(screens.contains("NotesInlineBody("))
        assertFalse(screens.contains("HudFormRow(\"Body\""))
        val chrome = code(all().getValue("Chrome.kt"))
        val inline = chrome.substring(chrome.indexOf("fun NotesInlineBody("))
        assertFalse(inline.contains(".border(") || inline.contains(".background(") || inline.contains(".hudPanel("))
        assertTrue(inline.contains("handleColor = t.colors.red"))
        assertTrue(inline.contains("drawRect(t.colors.cyan"))
        assertTrue(screens.contains("scrollbar = true"))
    }

    @Test
    fun rowsAreQuietLongPressForPinAndDelete() {
        val screens = code(all().getValue("NotesScreens.kt"))
        val row = screens.substring(screens.indexOf("private fun NoteRow("), screens.indexOf("private fun EditorScreen("))
        assertFalse(row.contains("HudRowButton") || row.contains("HudWindowButton"))
        assertTrue(row.contains("onLongClick = onLongPress"))
        assertTrue(row.contains("subtitleEllipsis = true"))
        assertTrue(screens.contains("vm.togglePinned(menuNote.id)"))
        assertTrue(screens.contains("vm.requestDelete(menuNote.id)"))
    }

    @Test
    fun noLintWorkaroundForTheKit() {
        assertFalse(File("build.gradle.kts").readText().contains("NonObservableLocale"))
        assertFalse(File("../build.gradle.kts").exists() && File("../build.gradle.kts").readText().contains("NonObservableLocale"))
    }

    @Test
    fun listsAreSeparatorLists() {
        val c = code(all().values.joinToString("\n"))
        assertFalse(c.contains("LazyColumn("))
        assertTrue(c.contains("HudList("))
        assertTrue(c.contains("HudListRow("))
        assertFalse(c.contains("TextOverflow.Ellipsis"))
    }

    @Test
    fun boardCardLookLivesInOneComposable() {
        val files = all()
        val frame = code(files.getValue("BoardCardFrame.kt"))
        assertTrue(frame.contains("fun BoardCardFrame("))
        assertTrue(frame.contains("OpposingChamferShape("))
        assertTrue(frame.contains("hudScanlines("))
        assertTrue(frame.contains("BoardCardVariant.Group") && frame.contains("fun BoardTaskCheck(") && frame.contains("fun boardColor("))
        assertFalse(code(files.getValue("BoardScreens.kt")).contains("hudScanlines("))
        for ((name, text) in files) {
            if (name == "BoardCardFrame.kt") continue
            val c = code(text)
            assertFalse("$name styles cards outside BoardCardFrame", c.contains("OpposingChamferShape(") || c.contains("BoardCardStyle(cut"))
            assertFalse("$name uses Material rounded shapes", c.contains("RoundedCornerShape"))
            // The note viewer draws markdown ~~strikethrough~~ (not task text); everything else may not strike.
            if (name != "ViewerScreen.kt") assertFalse("$name strikes task text outside BoardCardFrame", c.contains("TextDecoration.LineThrough"))
            assertFalse("$name maps canvas colours outside BoardCardFrame", c.contains("fun boardColor("))
        }
    }
}
