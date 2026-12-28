package dev.geeb.wallet.data

import dev.geeb.wallet.model.CardFrontVisibility
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

private const val VISIBILITY_FILE_NAME = "card_visibility.bin"
private const val VISIBILITY_FORMAT_VERSION = 1

/**
 * Persists global card-front visibility switches offline in the app's no-backup directory.
 * Defaults to hiding cardholder name and showing label, network logo, chip, and tags.
 */
class CardVisibilityStore(
    private val storageDir: File,
) {
    private val lock = Any()
    private val visibilityFile = File(storageDir, VISIBILITY_FILE_NAME)

    fun load(): CardFrontVisibility = synchronized(lock) {
        if (!visibilityFile.exists()) return CardFrontVisibility()
        return try {
            decode(visibilityFile.readBytes())
        } catch (_: IOException) {
            CardFrontVisibility()
        } catch (_: IllegalArgumentException) {
            CardFrontVisibility()
        }
    }

    fun save(visibility: CardFrontVisibility) = synchronized(lock) {
        if (!storageDir.exists() && !storageDir.mkdirs()) {
            throw IOException("Could not create wallet settings directory.")
        }
        val content = encode(visibility)
        val tempFile = File(storageDir, "$VISIBILITY_FILE_NAME.tmp")
        try {
            tempFile.outputStream().use { out ->
                out.write(content)
                out.fd.sync()
            }
            if (!tempFile.renameTo(visibilityFile)) {
                if (visibilityFile.exists()) visibilityFile.delete()
                if (!tempFile.renameTo(visibilityFile)) {
                    throw IOException("Failed to persist card visibility settings atomically.")
                }
            }
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }
    }

    private fun encode(visibility: CardFrontVisibility): ByteArray = ByteArrayOutputStream().use { baos ->
        DataOutputStream(baos).use { out ->
            out.writeInt(VISIBILITY_FORMAT_VERSION)
            out.writeBoolean(visibility.showCardLabel)
            out.writeBoolean(visibility.showCardholderName)
            out.writeBoolean(visibility.showNetworkLogo)
            out.writeBoolean(visibility.showChip)
            out.writeBoolean(visibility.showTags)
        }
        baos.toByteArray()
    }

    private fun decode(raw: ByteArray): CardFrontVisibility =
        DataInputStream(ByteArrayInputStream(raw)).use { input ->
            val version = input.readInt()
            require(version == VISIBILITY_FORMAT_VERSION) { "Unsupported visibility version: $version" }
            val result = CardFrontVisibility(
                showCardLabel = input.readBoolean(),
                showCardholderName = input.readBoolean(),
                showNetworkLogo = input.readBoolean(),
                showChip = input.readBoolean(),
                showTags = input.readBoolean(),
            )
            require(input.available() == 0) { "Unexpected trailing bytes in visibility settings" }
            result
        }
}
