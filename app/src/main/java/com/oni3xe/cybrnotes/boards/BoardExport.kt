package com.oni3xe.cybrnotes.boards

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import com.oni3xe.cybrnotes.data.NoteExport
import java.io.File
import java.io.FileOutputStream

/**
 * Board PNG export: one file in `cacheDir/exports/` (older exports are removed first), shared
 * through the FileProvider. Nothing is written outside the app's cache.
 */
object BoardExport {
    const val DIR = "exports"

    fun fileName(board: String): String = NoteExport.sanitizeStem(board) + ".png"

    /** Writes [bitmap] over an opaque [background] (ARGB; the board itself draws on a transparent layer). */
    fun writePng(bitmap: Bitmap, dir: File, board: String, background: Int): File {
        val flat = createBitmap(bitmap.width, bitmap.height)
        android.graphics.Canvas(flat).apply {
            drawColor(background)
            drawBitmap(bitmap.copy(Bitmap.Config.ARGB_8888, false), 0f, 0f, null)
        }
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, fileName(board))
        FileOutputStream(file).use { out ->
            if (!flat.compress(Bitmap.CompressFormat.PNG, 100, out)) throw BoardStoreException("PNG")
        }
        return file
    }
}
