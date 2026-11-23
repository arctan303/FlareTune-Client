package com.arcinks.flaretune.data

import android.os.Build
import android.system.ErrnoException
import android.system.Os
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Callers serialize writes to each destination. The sibling bounds interrupted writes to one file. */
internal fun File.writeAtomically(bytes: ByteArray) {
    val parent = parentFile ?: throw IOException("Private file directory unavailable")
    if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
        throw IOException("Private file directory unavailable")
    }
    val temporary = parent.resolve(".$name.next")
    try {
        temporary.outputStream().use { output ->
            output.write(bytes)
            output.fd.sync()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Files.move(temporary.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } else {
            try { Os.rename(temporary.path, path) }
            catch (error: ErrnoException) { throw IOException("Private file replacement failed", error) }
        }
    } finally { temporary.delete() }
}
