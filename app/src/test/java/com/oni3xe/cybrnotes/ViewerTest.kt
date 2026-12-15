package com.oni3xe.cybrnotes

import com.oni3xe.cybrnotes.data.IoQueue
import com.oni3xe.cybrnotes.data.Note
import com.oni3xe.cybrnotes.data.NoteRepository
import com.oni3xe.cybrnotes.data.NoteStoreException
import com.oni3xe.cybrnotes.data.NotesDocument
import com.oni3xe.cybrnotes.ui.NotesScreen
import com.oni3xe.cybrnotes.ui.NotesViewModel
import com.oni3xe.cybrnotes.ui.TitleRule
import com.oni3xe.cybrnotes.vault.DraftCache
import com.oni3xe.cybrnotes.vault.FileFormat
import com.oni3xe.cybrnotes.vault.FilePreview
import com.oni3xe.cybrnotes.vault.JavaVaultFs
import com.oni3xe.cybrnotes.vault.RawFiles
import com.oni3xe.cybrnotes.vault.SafeWrite
import com.oni3xe.cybrnotes.vault.VaultNoteStore
import com.oni3xe.cybrnotes.vault.VaultPath
import com.oni3xe.cybrnotes.viewer.Highlight
import com.oni3xe.cybrnotes.viewer.Md
import com.oni3xe.cybrnotes.viewer.MdBlock
import com.oni3xe.cybrnotes.viewer.Tok
import com.oni3xe.cybrnotes.viewer.WikiLinks
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Hardening (safe writes, case renames, IO queue, draft cache) and the note viewer (formats, markdown, highlighting). */
class ViewerTest {
    private fun dir(): File = Files.createTempDirectory("viewer").toFile()
    private var ids = 0
    private fun store(root: File) = VaultNoteStore(JavaVaultFs(root)) { "gen-${++ids}" }

    /** A SAF-like provider in memory: no atomic replace, optional case-insensitive names, injectable failures. */
    private class FakeRaw(val caseInsensitive: Boolean = false) : RawFiles {
        val files = LinkedHashMap<String, ByteArray>()
        var failOverwriteOf: String? = null
        var truncateBeforeFail = false
        var corruptReadOf: String? = null

        private fun find(path: String): String? = files.keys.firstOrNull { if (caseInsensitive) it.equals(path, true) else it == path }
        override fun exists(path: String) = find(path) != null
        override fun create(path: String) {
            if (exists(path)) throw IOException("exists")
            files[path] = ByteArray(0)
        }
        override fun overwrite(path: String, bytes: ByteArray) {
            val key = find(path) ?: throw IOException("missing")
            if (failOverwriteOf != null && VaultPath.name(path).endsWith(failOverwriteOf!!)) {
                if (truncateBeforeFail) files[key] = bytes.copyOf(bytes.size / 2)
                throw IOException("disk full")
            }
            files[key] = bytes.copyOf()
        }
        override fun read(path: String): ByteArray? {
            val b = find(path)?.let { files[it] } ?: return null
            return if (corruptReadOf != null && VaultPath.name(path).endsWith(corruptReadOf!!)) b + 1 else b
        }
        override fun rename(path: String, newName: String): String {
            val key = find(path) ?: throw IOException("missing")
            val dir = VaultPath.parent(path)
            var name = newName
            // A case-insensitive provider sees "Plan.md" as taken by "plan.md" and picks another name.
            var n = 1
            while (find(VaultPath.join(dir, name)) != null && find(VaultPath.join(dir, name)) != key) name = newName.substringBeforeLast('.') + " (${n++})." + newName.substringAfterLast('.')
            if (find(VaultPath.join(dir, name)) == key && !key.endsWith("/$name") && key != name) {
                name = newName.substringBeforeLast('.') + " (${n++})." + newName.substringAfterLast('.')
            }
            val bytes = files.remove(key)!!
            files[VaultPath.join(dir, name)] = bytes
            return name
        }
        override fun delete(path: String) {
            find(path)?.let { files.remove(it) }
        }
    }

    // ---- safe writes ----

    @Test
    fun safeWriteCreatesAndReplacesWithoutLeftovers() {
        val fs = FakeRaw()
        SafeWrite.write(fs, "A.md", "one".toByteArray())
        assertEquals(listOf("A.md"), fs.files.keys.toList())
        SafeWrite.write(fs, "A.md", "two".toByteArray())
        assertEquals("two", String(fs.files.getValue("A.md")))
        assertEquals(listOf("A.md"), fs.files.keys.toList())
    }

    @Test
    fun failedSaveLeavesOriginalIntact() {
        val fs = FakeRaw()
        SafeWrite.write(fs, "Work/A.md", "original".toByteArray())
        // The temp copy cannot be written (disk full): the original is untouched, the temp is gone.
        fs.failOverwriteOf = SafeWrite.TMP
        fs.truncateBeforeFail = true
        try {
            SafeWrite.write(fs, "Work/A.md", "new text".toByteArray())
            fail("expected failure")
        } catch (_: IOException) {
        }
        assertEquals("original", String(fs.files.getValue("Work/A.md")))
        assertEquals(listOf("Work/A.md"), fs.files.keys.toList())
        // The temp reads back wrong (bad write): same.
        fs.failOverwriteOf = null
        fs.corruptReadOf = SafeWrite.TMP
        try {
            SafeWrite.write(fs, "Work/A.md", "new text".toByteArray())
            fail("expected verify failure")
        } catch (_: IOException) {
        }
        assertEquals("original", String(fs.files.getValue("Work/A.md")))
        assertEquals(listOf("Work/A.md"), fs.files.keys.toList())
    }

    @Test
    fun crashWhileReplacingIsFinishedFromTheVerifiedCopy() {
        val fs = FakeRaw()
        SafeWrite.write(fs, "A.md", "original".toByteArray())
        // The original is truncated half way and the write dies: the verified -ok copy is kept.
        fs.failOverwriteOf = "A.md"
        fs.truncateBeforeFail = true
        try {
            SafeWrite.write(fs, "A.md", "the new text".toByteArray())
            fail("expected failure")
        } catch (_: IOException) {
        }
        assertTrue(fs.files.containsKey(SafeWrite.okName("A.md")))
        fs.failOverwriteOf = null
        // Next scan: recover writes the copy over the file and removes it; a stray temp is dropped.
        fs.files[SafeWrite.tmpName("B.md")] = "half".toByteArray()
        assertEquals(2, SafeWrite.recover(fs, "", fs.files.keys.toList()))
        assertEquals("the new text", String(fs.files.getValue("A.md")))
        assertEquals(listOf("A.md"), fs.files.keys.toList())
        assertEquals("A.md", SafeWrite.targetOf(SafeWrite.okName("A.md")))
        assertNull(SafeWrite.targetOf("A.md"))
    }

    @Test
    fun caseOnlyRenameNeverMakesACopyName() {
        val fs = FakeRaw(caseInsensitive = true)
        SafeWrite.write(fs, "Work/plan.md", "x".toByteArray())
        // A direct rename would collide with itself on this provider and come back as "Plan (1).md".
        assertEquals("Plan (1).md", FakeRaw(caseInsensitive = true).apply { files["plan.md"] = ByteArray(0) }.rename("plan.md", "Plan.md"))
        assertEquals("Plan.md", SafeWrite.rename(fs, "Work/plan.md", "Plan.md"))
        assertEquals(listOf("Work/Plan.md"), fs.files.keys.toList())
    }

    @Test
    fun caseOnlyTitleChangeRenamesTheFileInPlace() {
        val root = dir()
        val s = store(root)
        s.save(NotesDocument(emptyList(), listOf(Note("n1", "plan", "body", 1, 1))))
        val doc = s.load()
        s.save(doc.copy(notes = doc.notes.map { it.copy(title = "Plan") }))
        assertEquals(listOf("Plan.md"), root.list()!!.filter { !it.startsWith(".") })
        assertEquals("Plan.md", s.notePaths()["n1"])
    }

    @Test
    fun scanCleansStaleTempsAndHidesFreshOnes() {
        val root = dir()
        File(root, "A.md").writeText("a")
        val stale = File(root, SafeWrite.tmpName("A.md")).apply { writeText("partial"); setLastModified(System.currentTimeMillis() - JavaVaultFs.STALE_MS - 60_000) }
        val fresh = File(root, SafeWrite.tmpName("B.md")).apply { writeText("in flight") }
        val doc = store(root).load()
        assertFalse("stale temp removed", stale.exists())
        assertTrue("a temp another write may still use is kept", fresh.exists())
        assertEquals(listOf("A"), doc.notes.map { it.title })
    }

    // ---- formats ----

    @Test
    fun formatDetectionAndBinaryFallback() {
        assertTrue(FileFormat.detect("fun main() = println(\"hé\")".toByteArray()) is FilePreview.Text)
        assertEquals(FilePreview.Binary(FileFormat.REASON_BINARY), FileFormat.detect(byteArrayOf(65, 0, 66)))
        assertEquals(FilePreview.Binary(FileFormat.REASON_ENCODING), FileFormat.detect(byteArrayOf(0xC3.toByte(), 0x28)))
        assertEquals(FilePreview.Binary(FileFormat.REASON_LARGE), FileFormat.detect(ByteArray((FileFormat.MAX_TEXT_BYTES + 1).toInt()) { 'a'.code.toByte() }))
        assertEquals(FileFormat.REASON_BINARY, FileFormat.skipRead("png", 10)?.reason)
        assertEquals(FileFormat.REASON_LARGE, FileFormat.skipRead("txt", FileFormat.MAX_TEXT_BYTES + 1)?.reason)
        assertNull(FileFormat.skipRead("kt", 100))
        assertEquals("a\nb" to true, FileFormat.splitEol("a\r\nb"))
        assertEquals("a\r\nb\nc" to false, FileFormat.splitEol("a\r\nb\nc"))

        val root = dir()
        File(root, "Pics").mkdirs()
        File(root, "Pics/photo.png").writeBytes(byteArrayOf(-119, 80, 78, 71, 0, 1))
        File(root, "data.bin2").writeBytes(byteArrayOf(1, 0, 2))
        File(root, "latin1.txt").writeBytes(byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte()))
        File(root, "script.py").writeText("print('hi')\n")
        val notes = store(root).load().notes.associateBy { it.displayName }
        assertTrue(notes.getValue("photo.png").binary)
        assertEquals(FileFormat.REASON_BINARY, notes.getValue("photo.png").reason)
        assertTrue(notes.getValue("data.bin2").binary)
        assertEquals(FileFormat.REASON_ENCODING, notes.getValue("latin1.txt").reason)
        assertFalse(notes.getValue("script.py").binary)
        assertEquals("print('hi')\n", notes.getValue("script.py").body)
    }

    @Test
    fun nonMarkdownSavesAreByteExactApartFromTheEdit() {
        val root = dir()
        val crlf = "fun a() {\r\n    return 1\r\n}"
        val mixed = "line1\r\nline2\nline3\r"
        File(root, "A.kt").writeBytes(crlf.toByteArray())
        File(root, "mixed.txt").writeBytes(mixed.toByteArray())
        File(root, "noext").writeText("plain\n")
        File(root, "img.png").writeBytes(byteArrayOf(1, 2, 3, 0))
        val s = store(root)
        val doc = s.load()
        val kt = doc.notes.single { it.ext == "kt" }
        assertTrue(kt.crlf)
        assertEquals("fun a() {\n    return 1\n}", kt.body)
        s.save(doc.copy(notes = doc.notes.map { if (it.id == kt.id) it.copy(body = it.body.replace("1", "2")) else it }))
        assertArrayEquals(crlf.replace("1", "2").toByteArray(), File(root, "A.kt").readBytes())
        assertArrayEquals("untouched files are not rewritten", mixed.toByteArray(), File(root, "mixed.txt").readBytes())
        // Edit the mixed file: everything but the edit stays as it was (no frontmatter, no newline added).
        val d2 = s.load()
        s.save(d2.copy(notes = d2.notes.map { if (it.ext == "txt") it.copy(body = it.body.replace("line2", "LINE2")) else it }))
        assertArrayEquals(mixed.replace("line2", "LINE2").toByteArray(), File(root, "mixed.txt").readBytes())
        // Renaming a binary file moves it, bytes unchanged; its extension stays.
        val d3 = s.load()
        s.save(d3.copy(notes = d3.notes.map { if (it.ext == "png") it.copy(title = "photo") else it }))
        assertArrayEquals(byteArrayOf(1, 2, 3, 0), File(root, "photo.png").readBytes())
        assertEquals("plain\n", File(root, "noext").readText())
    }

    // ---- markdown ----

    @Test
    fun markdownRendersCoreElements() {
        val src = """
            ---
            id: x
            tags: [a]
            ---
            # Title
            Some **bold** and *italic* text with `code`.
            ## Second
            - item one
              - nested
            1. first
            - [ ] todo
            - [x] done
            > quoted
            > lines
            ---
            ```kotlin
            fun main() {}
            ```
            See [[Book list|books]] and [site](https://example.com) or https://oni.dev.
        """.trimIndent()
        val blocks = Md.blocks(src)
        assertEquals(MdBlock.Heading(1, "Title"), blocks[0])
        assertTrue(blocks[1] is MdBlock.Paragraph)
        assertEquals(MdBlock.Heading(2, "Second"), blocks[2])
        assertEquals(MdBlock.Item(0, "•", null, "item one"), blocks[3])
        assertEquals(MdBlock.Item(1, "•", null, "nested"), blocks[4])
        assertEquals(MdBlock.Item(0, "1.", null, "first"), blocks[5])
        assertEquals(MdBlock.Item(0, "•", false, "todo"), blocks[6])
        assertEquals(MdBlock.Item(0, "•", true, "done"), blocks[7])
        assertEquals(MdBlock.Quote("quoted\nlines"), blocks[8])
        assertEquals(MdBlock.Rule, blocks[9])
        assertEquals(MdBlock.Code("kotlin", "fun main() {}"), blocks[10])
        assertTrue("frontmatter is hidden", blocks.none { it is MdBlock.Paragraph && it.text.contains("id: x") })

        val runs = Md.inline((blocks[1] as MdBlock.Paragraph).text)
        assertTrue(runs.any { it.text == "bold" && it.bold })
        assertTrue(runs.any { it.text == "italic" && it.italic })
        assertTrue(runs.any { it.text == "code" && it.code })
        val links = Md.inline((blocks[11] as MdBlock.Paragraph).text)
        assertTrue(links.any { it.text == "books" && it.wiki == "Book list" })
        assertTrue(links.any { it.text == "site" && it.url == "https://example.com" })
        assertTrue("bare URL without the trailing dot", links.any { it.url == "https://oni.dev" })
        assertEquals(listOf("a_b_c"), Md.inline("a_b_c").map { it.text })
        assertTrue(Md.inline("~~gone~~").single().strike)
        assertEquals("*not italic", Md.inline("\\*not italic").joinToString("") { it.text })
    }

    @Test
    fun wikilinksResolveLikeObsidian() {
        val paths = mapOf("a" to "Book list.md", "b" to "Work/Plan.md", "c" to "Home/Plan.md", "d" to "Work/Deep/Plan.md", "e" to "Pics/photo.png")
        assertEquals("a", WikiLinks.resolve("Book list", paths))
        assertEquals("a", WikiLinks.resolve("book list#Heading", paths))
        assertEquals("b", WikiLinks.resolve("Work/Plan", paths))
        assertEquals("c", WikiLinks.resolve("Home/Plan.md", paths))
        assertEquals("from the same folder first", "c", WikiLinks.resolve("Plan", paths, from = "Home/Other.md"))
        assertEquals("else the shortest path", "b", WikiLinks.resolve("Plan", paths.filterKeys { it != "c" }))
        assertEquals("e", WikiLinks.resolve("photo.png", paths))
        assertNull(WikiLinks.resolve("Missing", paths))
    }

    // ---- highlighting ----

    private fun kinds(text: String, ext: String): Map<String, Tok> =
        Highlight.tokens(text, Highlight.languageOf(ext)!!).associate { text.substring(it.start, it.end) to it.kind }

    @Test
    fun highlighterTokensMakeSense() {
        val kt = kinds("fun main() {\n    val n = 42 // count\n    println(\"hi \\\" there\")\n}", "kt")
        assertEquals(Tok.Keyword, kt["fun"])
        assertEquals(Tok.Function, kt["main"])
        assertEquals(Tok.Keyword, kt["val"])
        assertEquals(Tok.Number, kt["42"])
        assertEquals(Tok.Comment, kt["// count"])
        assertEquals(Tok.Function, kt["println"])
        assertEquals(Tok.Str, kt["\"hi \\\" there\""])
        val py = kinds("def f(x):\n    '''doc'''\n    return x # done", "py")
        assertEquals(Tok.Keyword, py["def"])
        assertEquals(Tok.Str, py["'''doc'''"])
        assertEquals(Tok.Comment, py["# done"])
        val json = kinds("{\"name\": \"oni\", \"n\": 3, \"ok\": true}", "json")
        assertEquals(Tok.Key, json["\"name\""])
        assertEquals(Tok.Str, json["\"oni\""])
        assertEquals(Tok.Number, json["3"])
        assertEquals(Tok.Keyword, json["true"])
        val html = kinds("<a href=\"x\">hi</a><!-- c -->", "html")
        assertEquals(Tok.Tag, html["<a"])
        assertEquals(Tok.Key, html["href"])
        assertEquals(Tok.Str, html["\"x\""])
        assertEquals(Tok.Comment, html["<!-- c -->"])
        val yaml = kinds("name: oni\ncount: 3\non: true # c", "yaml")
        assertEquals(Tok.Key, yaml["name"])
        assertEquals(Tok.Number, yaml["3"])
        assertEquals(Tok.Comment, yaml["# c"])
        val sql = kinds("SELECT id FROM t -- x", "sql")
        assertEquals(Tok.Keyword, sql["SELECT"])
        assertEquals(Tok.Comment, sql["-- x"])
        val sh = kinds("echo \$HOME # x", "sh")
        assertEquals(Tok.Key, sh["\$HOME"])
        assertEquals(Tok.Comment, sh["# x"])
        val css = kinds("a { color: #fff; margin: 4px }", "css")
        assertEquals(Tok.Key, css["color"])
        assertEquals(Tok.Number, css["4px"])
        for (ext in listOf("kt", "java", "py", "js", "ts", "html", "xml", "css", "json", "yaml", "yml", "sh", "c", "cpp", "rs", "go", "sql", "ps1", "canvas")) {
            val lang = Highlight.languageOf(ext)
            assertTrue("$ext has a language", lang != null)
            // Tokens never overlap and stay inside the text, whatever the input.
            val junk = "\"unterminated /* x \n 'a' 0x1F 1.5e3 <tag attr='v'> # -- `t`"
            var last = 0
            for (tk in Highlight.tokens(junk, lang!!)) {
                assertTrue("$ext ${tk}", tk.start >= last && tk.end <= junk.length && tk.end > tk.start)
                last = tk.end
            }
        }
        assertNull(Highlight.languageOf("txt"))
    }

    @Test
    fun titleRuleRunsToTheWidestLine() {
        assertEquals(12f + 200f, TitleRule.width(12f, listOf(200f)), 0f)
        assertEquals("a wrapped title uses its widest line", 12f + 310f, TitleRule.width(12f, listOf(310f, 120f)), 0f)
        assertEquals(12f, TitleRule.width(12f, emptyList()), 0f)
    }

    // ---- IO queue and draft cache ----

    /** Holds queued work until [drain] runs it, like the background thread would. */
    private class HeldIo : IoQueue {
        val tasks = ArrayList<() -> Unit>()
        override fun <T> run(work: () -> T, done: (Result<T>) -> Unit) {
            tasks += { done(runCatching(work)) }
        }
        fun drain() {
            while (tasks.isNotEmpty()) tasks.removeAt(0)()
        }
    }

    private class Repo(var doc: NotesDocument) : NoteRepository {
        var fail = false
        var saves = 0
        override fun load() = doc
        override fun save(document: NotesDocument) {
            if (fail) throw NoteStoreException("COULD NOT SAVE NOTES")
            saves++
            doc = document
        }
    }

    @Test
    fun storeCallsRunOnTheQueueAndTypingDuringASaveStaysDirty() {
        val io = HeldIo()
        val repo = Repo(NotesDocument(emptyList(), listOf(Note("n1", "A", "one", 1, 1))))
        val vm = NotesViewModel(repo, clock = { 5 }, io = io)
        assertTrue("nothing loaded before the queue runs", vm.state.notes.isEmpty())
        io.drain()
        assertEquals(1, vm.state.notes.size)
        vm.beginEdit("n1")
        vm.editBody("two")
        vm.closeEditor()
        assertEquals("the editor waits for the write", NotesScreen.Edit, vm.state.screen)
        assertEquals(0, repo.saves)
        io.drain()
        assertEquals(1, repo.saves)
        assertEquals(NotesScreen.List, vm.state.screen)

        vm.beginEdit("n1")
        vm.editBody("three")
        vm.save()
        vm.editBody("three and more") // typed while the write runs
        io.drain()
        assertEquals("three", repo.doc.notes.single().body)
        assertTrue(vm.state.draft!!.dirty)
        assertEquals("three and more", vm.state.draft!!.body)

        // A failed write keeps the editor open with the text and shows the error.
        repo.fail = true
        vm.closeEditor()
        io.drain()
        assertEquals(NotesScreen.Edit, vm.state.screen)
        assertEquals("three and more", vm.state.draft!!.body)
        assertEquals("COULD NOT SAVE NOTES", vm.state.error)
        assertEquals("three", vm.noteById("n1")!!.body)
    }

    @Test
    fun draftCacheRestoresUnsavedTextOnce() {
        val cacheFile = File(dir(), "draft.properties")
        val cache = DraftCache(cacheFile)
        val repo = Repo(NotesDocument(emptyList(), listOf(Note("n1", "A", "saved", 1, 1))))
        val vm = NotesViewModel(repo)
        vm.beginEdit("n1")
        vm.editBody("unsaved = text\nwith: lines")
        cache.write(vm.state.draft!!)
        // Process death: a new model and the cache.
        val next = NotesViewModel(repo)
        next.restoreDraft(cache.read()!!)
        cache.clear()
        assertEquals(NotesScreen.Edit, next.state.screen)
        assertEquals("unsaved = text\nwith: lines", next.state.draft!!.body)
        assertTrue("still unsaved", next.state.draft!!.dirty)
        assertNull(cache.read())
        next.save()
        assertEquals("unsaved = text\nwith: lines", repo.doc.notes.single().body)
    }

    @Test
    fun readModeEditAndBack() {
        val repo = Repo(NotesDocument(emptyList(), listOf(Note("n1", "A", "one", 1, 1), Note("b", "img", "", 1, 1, ext = "png", binary = true))))
        val vm = NotesViewModel(repo)
        vm.openNote("n1")
        assertEquals(NotesScreen.View, vm.state.screen)
        vm.editViewed()
        assertEquals(NotesScreen.Edit, vm.state.screen)
        vm.discardEditor()
        assertEquals("back returns to read mode", NotesScreen.View, vm.state.screen)
        vm.editViewed()
        vm.editBody("two")
        vm.saveAndView()
        assertEquals(NotesScreen.View, vm.state.screen)
        assertEquals("two", repo.doc.notes.first { it.id == "n1" }.body)
        vm.closeView()
        assertEquals(NotesScreen.List, vm.state.screen)
        vm.openNote("b")
        vm.editViewed()
        assertEquals("binary files have no editor", NotesScreen.View, vm.state.screen)
    }
}
