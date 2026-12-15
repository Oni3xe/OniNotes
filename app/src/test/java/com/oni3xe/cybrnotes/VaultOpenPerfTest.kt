package com.oni3xe.cybrnotes

import com.oni3xe.cybrnotes.vault.FileScanIndex
import com.oni3xe.cybrnotes.vault.JavaVaultFs
import com.oni3xe.cybrnotes.vault.VaultEntry
import com.oni3xe.cybrnotes.vault.VaultFs
import com.oni3xe.cybrnotes.vault.VaultNoteStore
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Opening the vault: a SAF read is one binder round trip, so the cost is files x latency. This fakes
 * that latency over a temp dir to check the parallel reads and the scan index keep the result identical
 * while doing far fewer, and overlapped, reads.
 */
class VaultOpenPerfTest {
    private class SlowFs(private val inner: JavaVaultFs, private val readMs: Long, override val readThreads: Int) : VaultFs by inner {
        val reads = AtomicInteger()

        override fun read(path: String): ByteArray? {
            reads.incrementAndGet()
            Thread.sleep(readMs)
            return inner.read(path)
        }

        override fun readAll(paths: List<String>): Map<String, ByteArray?> =
            com.oni3xe.cybrnotes.vault.Parallel.map(paths, readThreads) { p -> p to read(p) }.toMap()

        override fun scan(): List<VaultEntry> = inner.scan()
    }

    private fun vault(notes: Int): File {
        val root = Files.createTempDirectory("vaultperf").toFile()
        for (i in 0 until notes) {
            val dir = File(root, "folder ${i % 25}").also { it.mkdirs() }
            File(dir, "Note $i.md").writeText("---\nid: id-$i\ntags: [a]\n---\n# Note $i\n" + "lorem ipsum dolor sit amet\n".repeat(20))
        }
        File(root, "pic.png").writeBytes(ByteArray(2000) { 1 })
        return root
    }

    private fun open(root: File, readThreads: Int, index: File? = null): Triple<Int, Long, Int> {
        val fs = SlowFs(JavaVaultFs(root), 8, readThreads)
        val store = VaultNoteStore(fs, newId = { "gen" }, index = index?.let { FileScanIndex(it) })
        val t0 = System.nanoTime()
        store.preload()
        val doc = store.load()
        return Triple(doc.notes.size, (System.nanoTime() - t0) / 1_000_000, fs.reads.get())
    }

    @Test
    fun parallelReadsAndIndexOpenTheSameVaultMuchFaster() {
        val root = vault(300)
        val idx = File(Files.createTempDirectory("idx").toFile(), "index.bin")
        val before = open(root, readThreads = 1)
        val cold = open(root, readThreads = 6, index = idx)
        val warm = open(root, readThreads = 6, index = idx)
        println("OPEN-BENCH notes=${before.first} sequential=${before.second}ms/${before.third} reads, parallel(6)=${cold.second}ms/${cold.third} reads, indexed=${warm.second}ms/${warm.third} reads")
        assertEquals(301, before.first)
        assertEquals(before.first, cold.first)
        assertEquals(before.first, warm.first)
        assertEquals(0, warm.third)
        assertTrue("parallel not faster: ${cold.second} vs ${before.second}", cold.second * 2 < before.second)
        assertTrue("index not faster: ${warm.second} vs ${cold.second}", warm.second * 4 < cold.second)
    }

    @Test
    fun indexIsOnlyTrustedWhileTheFileIsUnchanged() {
        val root = vault(20)
        val idx = File(Files.createTempDirectory("idx").toFile(), "index.bin")
        open(root, 4, idx)
        val f = File(root, "folder 3/Note 3.md")
        val before = f.lastModified()
        f.writeText("---\nid: id-3\n---\nedited elsewhere\n")
        f.setLastModified(before + 10_000)
        File(root, "folder 4/Note 4.md").delete()
        val fs = SlowFs(JavaVaultFs(root), 0, 4)
        val store = VaultNoteStore(fs, newId = { "gen" }, index = FileScanIndex(idx))
        store.preload()
        val doc = store.load()
        assertEquals(20, doc.notes.size) // 20 md + png - 1 deleted
        assertEquals(1, fs.reads.get())
        assertEquals("edited elsewhere\n", doc.notes.first { it.id == "id-3" }.body)
        // A corrupt index is ignored, not fatal.
        idx.writeText("garbage")
        val again = VaultNoteStore(SlowFs(JavaVaultFs(root), 0, 4), newId = { "gen" }, index = FileScanIndex(idx))
        again.preload()
        assertEquals(20, again.load().notes.size)
    }
}
