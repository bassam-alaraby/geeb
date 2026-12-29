package dev.geeb.wallet.data

import java.io.File
import java.io.IOException

internal fun writeFileAtomically(target: File, content: ByteArray) {
    val tempFile = File(target.parentFile, "${target.name}.tmp")
    try {
        tempFile.outputStream().use { out ->
            out.write(content)
            out.fd.sync()
        }
        if (!tempFile.renameTo(target)) {
            // A failed replacement must leave the last good wallet intact.
            throw IOException("Failed to replace file atomically.")
        }
    } catch (e: Throwable) {
        tempFile.delete()
        throw e
    }
}
