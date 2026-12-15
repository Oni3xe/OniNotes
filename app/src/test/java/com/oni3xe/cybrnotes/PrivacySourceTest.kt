package com.oni3xe.cybrnotes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PrivacySourceTest {
    @Test
    fun manifestRemovesNetworkAndDisablesBackup() {
        val text = File("src/main/AndroidManifest.xml").readText()
        assertTrue(text.contains("""android:allowBackup="false""""))
        assertTrue(text.contains("""android:fullBackupContent="false""""))
        assertTrue(text.contains("@xml/data_extraction_rules"))
        val perms = Regex("""<uses-permission\b[^>]*>""").findAll(text).map { it.value }.toList()
        assertEquals(2, perms.size)
        assertTrue(perms.all { it.contains("""tools:node="remove"""") })
        assertTrue(text.contains("android.permission.INTERNET"))
        assertTrue(text.contains("android.permission.ACCESS_NETWORK_STATE"))
    }

    @Test
    fun extractionRulesExcludeEveryDomain() {
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        assertTrue(rules.contains("<cloud-backup>"))
        assertTrue(rules.contains("<device-transfer>"))
        for (domain in listOf("root", "file", "database", "sharedpref", "external")) {
            assertTrue(rules.contains("""domain="$domain" path="." """))
        }
    }

    @Test
    fun notesStayInThePickedVaultAndThemeSyncIsEarly() {
        val text = File("src/main/java/com/oni3xe/cybrnotes/MainActivity.kt").readText()
        val getAt = text.indexOf("ChromekitThemeState.get")
        val contentAt = text.indexOf("setContent {")
        assertTrue(getAt >= 0 && contentAt > getAt)
        assertTrue(text.contains("allowDebug = BuildConfig.DEBUG"))
        // Notes live only in the folder the user picked (SAF tree grant); app-only state stays in filesDir.
        assertTrue(text.contains("OpenDocumentTree"))
        val host = File("src/main/java/com/oni3xe/cybrnotes/vault/VaultHost.kt").readText()
        assertTrue(host.contains("takePersistableUriPermission"))
        assertTrue(host.contains("filesDir"))
        for (src in listOf(text, host, File("src/main/java/com/oni3xe/cybrnotes/vault/SafVaultFs.kt").readText())) {
            assertFalse(src.contains("getExternalFilesDir"))
            assertFalse(src.contains("getExternalStorage"))
            assertFalse(src.contains("DocumentFile"))
        }
        val manifest = File("src/main/AndroidManifest.xml").readText()
        for (p in listOf("MANAGE_EXTERNAL_STORAGE", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "READ_MEDIA_")) assertFalse(p, manifest.contains(p))
    }

    @Test
    fun sourcesDoNotLogNoteContentOrPhoneHome() {
        val root = File("src/main")
        assertTrue(root.isDirectory)
        val banned = listOf(
            "android.util.Log",
            "Log.d",
            "Log.e",
            "Log.i",
            "Log.v",
            "Log.w",
            "Log.wtf",
            "println(",
            "Timber",
            "Firebase",
            "Crashlytics",
            "Sentry",
            "http://",
            "https://",
        )
        val hits = root.walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "xml") }
            .flatMap { file ->
                val needles = if (file.extension == "xml") banned.filterNot { it.startsWith("http") } else banned
                file.readLines().mapIndexedNotNull { index, line ->
                    val code = line.substringBefore("//")
                    val hit = needles.firstOrNull { needle -> code.contains(needle) } ?: return@mapIndexedNotNull null
                    "${file.path}:${index + 1}: $hit"
                }
            }
            .toList()
        assertEquals(emptyList<String>(), hits)
    }

    @Test
    fun boardExportSharesFromCacheOnly() {
        val text = File("src/main/AndroidManifest.xml").readText()
        val provider = text.substring(text.indexOf("<provider"), text.indexOf("</provider>"))
        assertTrue(provider.contains("androidx.core.content.FileProvider"))
        assertTrue(provider.contains("""android:exported="false""""))
        assertTrue(provider.contains("""android:grantUriPermissions="true""""))
        val paths = File("src/main/res/xml/export_paths.xml").readText()
        assertTrue(paths.contains("""<cache-path name="exports" path="exports/" />"""))
        assertFalse(paths.contains("files-path") || paths.contains("external") || paths.contains("root-path"))
    }
}
