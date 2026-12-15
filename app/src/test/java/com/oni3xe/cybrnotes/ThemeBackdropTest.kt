package com.oni3xe.cybrnotes

import com.oni3xe.chromekit.theme.BackgroundMode
import com.oni3xe.chromekit.theme.LauncherThemeContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Notes draws the launcher wallpaper when following and
 * [LauncherThemeContract.effectiveBackground] is IMPORT, including a DEFAULT row
 * that carries a valid shared wallpaper URI (chromekit f3c18d7).
 */
class ThemeBackdropTest {
    private val shared =
        "content://${LauncherThemeContract.AUTHORITY}/${LauncherThemeContract.WALLPAPER_PATH}/red"

    @Test
    fun defaultWithSharedUriDrawsAsImport() {
        assertEquals(
            BackgroundMode.IMPORT,
            LauncherThemeContract.effectiveBackground(BackgroundMode.DEFAULT, shared),
        )
    }

    @Test
    fun defaultWithoutUriStaysDefault() {
        assertEquals(
            BackgroundMode.DEFAULT,
            LauncherThemeContract.effectiveBackground(BackgroundMode.DEFAULT, null),
        )
    }

    @Test
    fun themeAndNoneAreUnchanged() {
        assertEquals(
            BackgroundMode.THEME,
            LauncherThemeContract.effectiveBackground(BackgroundMode.THEME, shared),
        )
        assertEquals(
            BackgroundMode.NONE,
            LauncherThemeContract.effectiveBackground(BackgroundMode.NONE, shared),
        )
    }

    @Test
    fun importStaysImport() {
        assertEquals(
            BackgroundMode.IMPORT,
            LauncherThemeContract.effectiveBackground(BackgroundMode.IMPORT, shared),
        )
    }

    @Test
    fun themeBackdropUsesEffectiveBackgroundAndFollowFlag() {
        val text = File("src/main/java/com/oni3xe/cybrnotes/ui/Chrome.kt").readText()
        assertTrue(text.contains("LauncherThemeContract.effectiveBackground"))
        assertTrue(text.contains("followingLauncher"))
        assertTrue(text.contains("openSharedWallpaper()"))
        assertTrue(text.contains("chromekitGlassBackground"))
        assertTrue(text.contains("BackgroundMode.IMPORT"))
    }

    @Test
    fun screensDoNotFillOverTheBackdrop() {
        val root = File("src/main/java/com/oni3xe/cybrnotes/ui/NotesScreens.kt").readText()
        assertFalse(root.contains("fillMaxSize().background(CybrTheme.tokens.colors.bg)"))
        assertFalse(root.contains("ChromekitCustomizationScreen"))
        assertTrue(root.contains("ThemeBackdrop(theme)"))
        assertTrue(root.contains("NotesSettingsScreen"))
        val chrome = File("src/main/java/com/oni3xe/cybrnotes/ui/Chrome.kt").readText()
        assertTrue(chrome.contains("fun NotesSettingsScreen"))
        val customize = chrome.substring(chrome.indexOf("fun NotesSettingsScreen"))
        val block = customize.substring(0, customize.indexOf("fun NotesFrame"))
        assertFalse(block.contains("background(t.colors.bg)"))
        assertFalse(block.contains("background(CybrTheme.tokens.colors.bg)"))
    }

    @Test
    fun windowFrameClipsTheBackdropOnce() {
        val root = File("src/main/java/com/oni3xe/cybrnotes/ui/NotesScreens.kt").readText()
        val rootFn = root.substring(root.indexOf("fun NotesRoot"))
        val rootBody = rootFn.substring(0, rootFn.indexOf("private fun NotesScaffold"))
        assertTrue(rootBody.contains("HudWindow("))
        assertTrue(rootBody.contains("backdrop = { ThemeBackdrop(theme) }"))
        assertTrue(rootBody.indexOf("HudWindow(") < rootBody.indexOf("ThemeBackdrop(theme)"))
        assertFalse(rootBody.contains("AppInsets"))
        assertFalse(root.contains("hudScreenFrame()"))
        val chrome = File("src/main/java/com/oni3xe/cybrnotes/ui/Chrome.kt").readText()
        assertFalse(chrome.contains("hudScreenFrame()"))
        assertFalse(chrome.contains("fun AppInsets"))
        val activity = File("src/main/java/com/oni3xe/cybrnotes/MainActivity.kt").readText()
        assertTrue(activity.contains("SystemBarStyle.dark"))
        assertTrue(activity.contains("android.graphics.Color.TRANSPARENT"))
        assertTrue(activity.contains("enableEdgeToEdge("))
    }
}
