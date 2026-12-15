package com.example.ipradio

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.Instant

/** Persistent lookup and artwork trace for diagnosing intermittent metadata failures. */
internal object MetadataDiagnostics {
    private const val FILE_NAME = "metadata-diagnostics.log"

    // About 120 KB a day of listening, so the retained tail covers well over a month.
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val RETAIN_BYTES = 6L * 1024 * 1024

    @Synchronized
    fun record(context: Context, event: String) {
        try {
            val directory = context.getExternalFilesDir(null) ?: return
            val file = File(directory, FILE_NAME)
            val safeEvent = event.replace(Regex("[\\r\\n\\t]+"), " ").take(500)
            file.appendText("${Instant.now()} $safeEvent\n")
            if (file.length() > MAX_BYTES) keepTail(file)
        } catch (_: IOException) {
            // Diagnostics must never interrupt playback.
        } catch (_: SecurityException) {
            // External app storage may be temporarily unavailable.
        }
    }

    /** Keeps the newest [RETAIN_BYTES], starting at a line boundary, without loading the file into memory. */
    private fun keepTail(file: File) {
        val temporary = File(file.parentFile, "$FILE_NAME.tmp")
        RandomAccessFile(file, "r").use { input ->
            input.seek(input.length() - RETAIN_BYTES)
            while (true) {
                val byte = input.read()
                if (byte == -1 || byte == '\n'.code) break
            }
            temporary.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    output.write(buffer, 0, count)
                }
            }
        }
        if (!temporary.renameTo(file)) {
            temporary.delete()
            throw IOException("Could not replace $FILE_NAME")
        }
    }
}
