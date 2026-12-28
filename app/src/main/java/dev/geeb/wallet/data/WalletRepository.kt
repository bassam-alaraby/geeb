package dev.geeb.wallet.data

import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.CardPaymentDetails
import dev.geeb.wallet.model.NewCardInput
import dev.geeb.wallet.model.collectUniqueTags
import dev.geeb.wallet.model.normalizeTagList
import dev.geeb.wallet.model.normalizeTagName
import dev.geeb.wallet.model.tagKey
import dev.geeb.wallet.security.EncryptedPaymentEnvelope
import dev.geeb.wallet.security.PAYMENT_ENVELOPE_VERSION
import dev.geeb.wallet.security.PaymentEnvelopeCipher
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.UUID
import javax.crypto.Cipher

private const val FRONTS_FILE_NAME = "wallet_fronts.enc"
private const val PAYMENTS_FILE_NAME = "wallet_payments.enc"
private const val FRONTS_FORMAT_VERSION = 1
private const val PAYMENTS_FORMAT_VERSION = 1
private const val PAYMENT_RECORD_VERSION_V1 = 1
private const val PAYMENT_RECORD_VERSION = 2

data class EncryptedBlob(
    val iv: ByteArray,
    val ciphertext: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedBlob) return false
        return iv.contentEquals(other.iv) && ciphertext.contentEquals(other.ciphertext)
    }

    override fun hashCode(): Int = 31 * iv.contentHashCode() + ciphertext.contentHashCode()
}

interface FrontCipher {
    fun encrypt(plaintext: ByteArray): EncryptedBlob
    fun decrypt(blob: EncryptedBlob): ByteArray
}

interface PaymentKeyProtector {
    fun ensureReadyForEncryption()
    fun wrapDek(dek: ByteArray): ByteArray
    fun prepareDecryptCipher(): Cipher
    fun unwrapDek(wrappedDek: ByteArray, unlockedCipher: Cipher): ByteArray
}

sealed class WalletStorageException(message: String, cause: Throwable? = null) : RuntimeException(message, cause) {
    class SecureAuthUnavailable(cause: Throwable? = null) :
        WalletStorageException("Secure device authentication is unavailable.", cause)

    class KeyInvalidated(cause: Throwable? = null) :
        WalletStorageException("The wallet protection key is no longer valid.", cause)

    class KeyUnavailable(cause: Throwable? = null) :
        WalletStorageException("The wallet encryption key is unavailable.", cause)

    class PaymentRecordMissing(cardId: String) :
        WalletStorageException("Encrypted payment record not found for card.")

    class CorruptedData(cause: Throwable? = null) :
        WalletStorageException("Stored wallet data could not be read.", cause)
}

sealed interface RenameTagResult {
    data class Renamed(
        val oldName: String,
        val newName: String,
        val updatedFronts: List<CardFront>,
    ) : RenameTagResult

    data object InvalidName : RenameTagResult
    data object DuplicateName : RenameTagResult
    data object NotFound : RenameTagResult
}

/**
 * Stores non-sensitive card fronts and encrypted payment envelopes in separate files.
 * Loading or rendering fronts never opens the payment file or touches the auth-bound payment key.
 */
class WalletRepository(
    private val storageDir: File,
    private val frontCipher: FrontCipher,
    private val paymentKeyProtector: PaymentKeyProtector,
) {
    private val lock = Any()
    private val frontsFile = File(storageDir, FRONTS_FILE_NAME)
    private val paymentsFile = File(storageDir, PAYMENTS_FILE_NAME)

    fun loadFronts(): List<CardFront> = synchronized(lock) {
        if (!frontsFile.exists()) return emptyList()
        val blob = try {
            decodeEncryptedBlob(frontsFile.readBytes())
        } catch (e: IOException) {
            throw WalletStorageException.CorruptedData(e)
        }
        val plaintext = try {
            frontCipher.decrypt(blob)
        } catch (e: WalletStorageException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw WalletStorageException.KeyUnavailable(e)
        }
        return try {
            decodeOrCorrupt { decodeFronts(plaintext) }
        } finally {
            plaintext.fill(0)
        }
    }

    fun saveCard(
        input: NewCardInput,
        showCardholderNameOnFront: Boolean = false,
    ): CardFront = synchronized(lock) {
        // Fail closed before touching disk or creating keys.
        paymentKeyProtector.ensureReadyForEncryption()

        val existingFronts = loadFronts()
        val existingPayments = loadPaymentEnvelopes()
        val normalizedTags = normalizeTagList(
            rawTags = input.tags,
            existingTags = collectUniqueTags(existingFronts),
        )
        val normalizedCardholderName = normalizeCardholderName(input.cardholderName)

        val cardId = UUID.randomUUID().toString()
        val front = CardFront(
            id = cardId,
            label = input.label,
            network = input.network,
            colorArgb = input.colorArgb,
            cardholderName = if (showCardholderNameOnFront) normalizedCardholderName else null,
            tags = normalizedTags,
        )

        val envelope = encryptPaymentEnvelope(cardId, input)
        commitWithRollback(
            updatedFronts = existingFronts + front,
            updatedPayments = existingPayments + (cardId to envelope),
        )
        return front
    }

    fun updateCard(
        cardId: String,
        input: NewCardInput,
        showCardholderNameOnFront: Boolean = false,
    ): CardFront? = synchronized(lock) {
        val existingFronts = loadFronts()
        val existingIndex = existingFronts.indexOfFirst { it.id == cardId }
        if (existingIndex < 0) return null

        val existingPayments = loadPaymentEnvelopes()
        if (cardId !in existingPayments) {
            throw WalletStorageException.PaymentRecordMissing(cardId)
        }

        paymentKeyProtector.ensureReadyForEncryption()
        val normalizedTags = normalizeTagList(
            rawTags = input.tags,
            existingTags = collectUniqueTags(existingFronts),
        )
        val normalizedCardholderName = normalizeCardholderName(input.cardholderName)
        val updatedFront = existingFronts[existingIndex].copy(
            label = input.label,
            network = input.network,
            colorArgb = input.colorArgb,
            cardholderName = if (showCardholderNameOnFront) normalizedCardholderName else null,
            tags = normalizedTags,
        )

        val envelope = encryptPaymentEnvelope(cardId, input)
        val updatedFronts = existingFronts.toMutableList().also { it[existingIndex] = updatedFront }
        commitWithRollback(
            updatedFronts = updatedFronts,
            updatedPayments = existingPayments + (cardId to envelope),
        )
        return updatedFront
    }

    private fun encryptPaymentEnvelope(cardId: String, input: NewCardInput): EncryptedPaymentEnvelope {
        val paymentPlaintext = encodePaymentRecord(
            number = input.number,
            expiryMonth = input.expiryMonth,
            expiryYear = input.expiryYear,
            cardholderName = input.cardholderName,
            cvv = input.cvv,
        )
        return try {
            PaymentEnvelopeCipher.encrypt(
                cardId = cardId,
                plaintext = paymentPlaintext,
                wrapDek = paymentKeyProtector::wrapDek,
            )
        } finally {
            paymentPlaintext.fill(0)
        }
    }

    fun deleteCard(cardId: String): Boolean = synchronized(lock) {
        val existingFronts = loadFronts()
        val existingPayments = loadPaymentEnvelopes()
        val updatedFronts = existingFronts.filterNot { it.id == cardId }
        val updatedPayments = existingPayments - cardId

        if (updatedFronts.size == existingFronts.size && updatedPayments.size == existingPayments.size) {
            return false
        }

        commitWithRollback(
            updatedFronts = updatedFronts,
            updatedPayments = updatedPayments,
        )
        return true
    }

    /**
     * Reorders saved card fronts in `wallet_fronts.enc` atomically without opening
     * `wallet_payments.enc` or touching the authentication-bound payment key.
     * Unknown or duplicate IDs are ignored and omitted existing cards stay at the end
     * in their previous order so reordering can never drop or duplicate a card.
     */
    fun reorderCards(orderedIds: List<String>): List<CardFront> = synchronized(lock) {
        val existingFronts = loadFronts()
        if (existingFronts.size <= 1) return existingFronts

        val byId = existingFronts.associateBy { it.id }
        val seen = HashSet<String>(existingFronts.size)
        val reordered = ArrayList<CardFront>(existingFronts.size)
        for (id in orderedIds) {
            if (seen.add(id)) {
                byId[id]?.let(reordered::add)
            }
        }
        for (front in existingFronts) {
            if (seen.add(front.id)) {
                reordered.add(front)
            }
        }

        if (reordered.map { it.id } != existingFronts.map { it.id }) {
            writeFrontsAtomically(reordered)
        }
        return reordered
    }

    /**
     * Renames a shared tag across every card front without touching payment envelopes or the
     * authentication-bound payment key.
     */
    fun renameTag(oldName: String, newName: String): RenameTagResult = synchronized(lock) {
        val oldKey = tagKey(oldName)
        val normalizedNew = normalizeTagName(newName)
        val newKey = tagKey(normalizedNew)
        if (normalizedNew.isEmpty()) return RenameTagResult.InvalidName
        if (oldKey.isEmpty()) return RenameTagResult.NotFound

        val existingFronts = loadFronts()
        val existingTags = collectUniqueTags(existingFronts)
        val canonicalOld = existingTags.firstOrNull { tagKey(it) == oldKey }
            ?: return RenameTagResult.NotFound

        val collidesWithOther = newKey != oldKey && existingTags.any { tagKey(it) == newKey }
        if (collidesWithOther) return RenameTagResult.DuplicateName

        val (changed, updatedFronts) = mutateFrontTags(existingFronts) { tags ->
            normalizeTagList(
                rawTags = tags.map { tag -> if (tagKey(tag) == oldKey) normalizedNew else tag },
            )
        }
        if (changed) {
            writeFrontsAtomically(updatedFronts)
        }
        return RenameTagResult.Renamed(
            oldName = canonicalOld,
            newName = normalizedNew,
            updatedFronts = updatedFronts,
        )
    }

    /**
     * Removes a tag's associations from every card front while keeping all cards, other tags,
     * and encrypted payment envelopes intact.
     */
    fun deleteTag(tagName: String): Boolean = synchronized(lock) {
        val targetKey = tagKey(tagName)
        if (targetKey.isEmpty()) return false

        val (changed, updatedFronts) = mutateFrontTags(loadFronts()) { tags ->
            tags.filterNot { tagKey(it) == targetKey }
        }
        if (!changed) return false
        writeFrontsAtomically(updatedFronts)
        return true
    }

    private fun mutateFrontTags(
        fronts: List<CardFront>,
        transform: (List<String>) -> List<String>,
    ): Pair<Boolean, List<CardFront>> {
        var changed = false
        val updated = fronts.map { front ->
            val nextTags = transform(front.tags)
            if (nextTags != front.tags) {
                changed = true
                front.copy(tags = nextTags)
            } else {
                front
            }
        }
        return changed to updated
    }

    private fun writeFrontsAtomically(updatedFronts: List<CardFront>) {
        ensureStorageDir()
        val frontsPlaintext = encodeFronts(updatedFronts)
        val frontsBlob = try {
            frontCipher.encrypt(frontsPlaintext)
        } finally {
            frontsPlaintext.fill(0)
        }
        writeFileAtomically(frontsFile, encodeEncryptedBlob(frontsBlob))
    }

    private fun commitWithRollback(
        updatedFronts: List<CardFront>,
        updatedPayments: Map<String, EncryptedPaymentEnvelope>,
    ) {
        val hadPaymentsFile = paymentsFile.exists()
        val previousPaymentFileBytes = if (hadPaymentsFile) paymentsFile.readBytes() else null

        ensureStorageDir()
        writeFileAtomically(paymentsFile, encodePaymentEnvelopes(updatedPayments))
        try {
            writeFrontsAtomically(updatedFronts)
        } catch (e: Throwable) {
            // Roll back payment envelopes so fronts and payments never diverge.
            if (hadPaymentsFile && previousPaymentFileBytes != null) {
                runCatching { writeFileAtomically(paymentsFile, previousPaymentFileBytes) }
            } else {
                runCatching { paymentsFile.delete() }
            }
            throw e
        }
    }

    fun prepareRevealCipher(): Cipher = synchronized(lock) {
        paymentKeyProtector.prepareDecryptCipher()
    }

    fun decryptPaymentDetails(cardId: String, unlockedCipher: Cipher): CardPaymentDetails = synchronized(lock) {
        val envelope = loadPaymentEnvelopes()[cardId]
            ?: throw WalletStorageException.PaymentRecordMissing(cardId)

        val plaintext = try {
            PaymentEnvelopeCipher.decrypt(
                cardId = cardId,
                envelope = envelope,
                unwrapDek = { wrappedDek -> paymentKeyProtector.unwrapDek(wrappedDek, unlockedCipher) },
            )
        } catch (e: WalletStorageException) {
            throw e
        } catch (e: GeneralSecurityException) {
            throw WalletStorageException.KeyInvalidated(e)
        }

        return try {
            decodeOrCorrupt { decodePaymentRecord(cardId, plaintext) }
        } finally {
            plaintext.fill(0)
        }
    }

    /**
     * Decrypts only the normalized optional cardholder name for a single card without returning
     * card number, expiry date, or CVV to callers.
     */
    fun decryptCardholderName(cardId: String, unlockedCipher: Cipher): String? =
        normalizeCardholderName(decryptPaymentDetails(cardId, unlockedCipher).cardholderName)

    /**
     * Stores normalized cardholder names in encrypted card fronts after the owner authenticates
     * to enable showing cardholder names on fronts. Payment envelopes remain untouched.
     */
    fun applyCardholderNamesOnFronts(namesByCardId: Map<String, String?>): List<CardFront> = synchronized(lock) {
        val existingFronts = loadFronts()
        var changed = false
        val updatedFronts = existingFronts.map { front ->
            if (!namesByCardId.containsKey(front.id)) {
                front
            } else {
                val normalized = normalizeCardholderName(namesByCardId[front.id])
                if (front.cardholderName != normalized) {
                    changed = true
                    front.copy(cardholderName = normalized)
                } else {
                    front
                }
            }
        }
        if (changed) {
            writeFrontsAtomically(updatedFronts)
        }
        updatedFronts
    }

    /**
     * Removes cardholder names from encrypted card fronts while keeping encrypted payment
     * envelopes intact so saved names remain visible on the authenticated card back.
     */
    fun clearCardholderNamesOnFronts(): List<CardFront> = synchronized(lock) {
        val existingFronts = loadFronts()
        var changed = false
        val updatedFronts = existingFronts.map { front ->
            if (front.cardholderName != null) {
                changed = true
                front.copy(cardholderName = null)
            } else {
                front
            }
        }
        if (changed) {
            writeFrontsAtomically(updatedFronts)
        }
        updatedFronts
    }

    private fun normalizeCardholderName(raw: String?): String? =
        raw?.trim()?.takeIf { it.isNotEmpty() }

    private fun loadPaymentEnvelopes(): Map<String, EncryptedPaymentEnvelope> {
        if (!paymentsFile.exists()) return emptyMap()
        return decodeOrCorrupt { decodePaymentEnvelopes(paymentsFile.readBytes()) }
    }

    private fun <T> decodeOrCorrupt(block: () -> T): T =
        try {
            block()
        } catch (e: IOException) {
            throw WalletStorageException.CorruptedData(e)
        } catch (e: IllegalArgumentException) {
            throw WalletStorageException.CorruptedData(e)
        }

    private fun ensureStorageDir() {
        if (!storageDir.exists() && !storageDir.mkdirs()) {
            throw IOException("Could not create wallet storage directory.")
        }
    }

    private fun writeFileAtomically(target: File, content: ByteArray) {
        val tempFile = File(target.parentFile, "${target.name}.tmp")
        try {
            tempFile.outputStream().use { out ->
                out.write(content)
                out.fd.sync()
            }
            if (!tempFile.renameTo(target)) {
                if (target.exists()) target.delete()
                if (!tempFile.renameTo(target)) {
                    throw IOException("Failed to replace wallet file atomically.")
                }
            }
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }
    }

    private fun encodeEncryptedBlob(blob: EncryptedBlob): ByteArray = ByteArrayOutputStream().use { baos ->
        DataOutputStream(baos).use { out ->
            out.writeInt(FRONTS_FORMAT_VERSION)
            out.writeBytesWithLength(blob.iv)
            out.writeBytesWithLength(blob.ciphertext)
        }
        baos.toByteArray()
    }

    private fun decodeEncryptedBlob(raw: ByteArray): EncryptedBlob =
        DataInputStream(ByteArrayInputStream(raw)).use { input ->
            val version = input.readInt()
            require(version == FRONTS_FORMAT_VERSION) { "Unsupported front blob version: $version" }
            val iv = input.readBytesWithLength(maxLength = 64)
            val ciphertext = input.readBytesWithLength(maxLength = 8 * 1024 * 1024)
            EncryptedBlob(iv = iv, ciphertext = ciphertext)
        }

    private fun encodeFronts(fronts: List<CardFront>): ByteArray = ByteArrayOutputStream().use { baos ->
        DataOutputStream(baos).use { out ->
            out.writeInt(FRONTS_FORMAT_VERSION)
            out.writeInt(fronts.size)
            for (front in fronts) {
                out.writeUTF(front.id)
                out.writeUTF(front.label)
                out.writeUTF(front.network.name)
                out.writeLong(front.colorArgb)
                out.writeNullableUtf(front.cardholderName)
                out.writeInt(front.tags.size)
                for (tag in front.tags) {
                    out.writeUTF(tag)
                }
            }
        }
        baos.toByteArray()
    }

    private fun decodeFronts(raw: ByteArray): List<CardFront> =
        DataInputStream(ByteArrayInputStream(raw)).use { input ->
            val version = input.readInt()
            require(version == FRONTS_FORMAT_VERSION) { "Unsupported fronts version: $version" }
            val count = input.readInt()
            require(count in 0..10_000) { "Invalid card count: $count" }
            List(count) {
                val id = input.readUTF()
                val label = input.readUTF()
                val networkName = input.readUTF()
                val network = CardNetwork.entries.firstOrNull { it.name == networkName } ?: CardNetwork.OTHER
                val colorArgb = input.readLong()
                val cardholderName = input.readNullableUtf()
                val tagCount = input.readInt()
                require(tagCount in 0..1000) { "Invalid tag count: $tagCount" }
                val tags = List(tagCount) { input.readUTF() }
                CardFront(
                    id = id,
                    label = label,
                    network = network,
                    colorArgb = colorArgb,
                    cardholderName = cardholderName,
                    tags = tags,
                )
            }
        }

    private fun encodePaymentRecord(
        number: String,
        expiryMonth: Int,
        expiryYear: Int,
        cardholderName: String?,
        cvv: String?,
    ): ByteArray = ByteArrayOutputStream().use { baos ->
        DataOutputStream(baos).use { out ->
            out.writeInt(PAYMENT_RECORD_VERSION)
            out.writeUTF(number)
            out.writeInt(expiryMonth)
            out.writeInt(expiryYear)
            out.writeNullableUtf(cardholderName)
            out.writeNullableUtf(cvv)
        }
        baos.toByteArray()
    }

    private fun decodePaymentRecord(cardId: String, raw: ByteArray): CardPaymentDetails =
        DataInputStream(ByteArrayInputStream(raw)).use { input ->
            val version = input.readInt()
            require(version == PAYMENT_RECORD_VERSION_V1 || version == PAYMENT_RECORD_VERSION) {
                "Unsupported payment record version: $version"
            }
            val number = input.readUTF()
            val expiryMonth = input.readInt()
            val expiryYear = input.readInt()
            val cardholderName = if (version >= PAYMENT_RECORD_VERSION) input.readNullableUtf() else null
            val cvv = if (version >= PAYMENT_RECORD_VERSION) input.readNullableUtf() else null
            CardPaymentDetails(
                cardId = cardId,
                number = number,
                expiryMonth = expiryMonth,
                expiryYear = expiryYear,
                cardholderName = cardholderName,
                cvv = cvv,
            )
        }

    private fun encodePaymentEnvelopes(
        envelopes: Map<String, EncryptedPaymentEnvelope>,
    ): ByteArray = ByteArrayOutputStream().use { baos ->
        DataOutputStream(baos).use { out ->
            out.writeInt(PAYMENTS_FORMAT_VERSION)
            out.writeInt(envelopes.size)
            for ((cardId, envelope) in envelopes) {
                out.writeUTF(cardId)
                out.writeInt(envelope.version)
                out.writeBytesWithLength(envelope.wrappedDek)
                out.writeBytesWithLength(envelope.iv)
                out.writeBytesWithLength(envelope.ciphertext)
            }
        }
        baos.toByteArray()
    }

    private fun decodePaymentEnvelopes(raw: ByteArray): Map<String, EncryptedPaymentEnvelope> =
        DataInputStream(ByteArrayInputStream(raw)).use { input ->
            val version = input.readInt()
            require(version == PAYMENTS_FORMAT_VERSION) { "Unsupported payments file version: $version" }
            val count = input.readInt()
            require(count in 0..10_000) { "Invalid payment envelope count: $count" }
            val result = LinkedHashMap<String, EncryptedPaymentEnvelope>(count)
            repeat(count) {
                val cardId = input.readUTF()
                val envelopeVersion = input.readInt()
                require(envelopeVersion == PAYMENT_ENVELOPE_VERSION) {
                    "Unsupported envelope version: $envelopeVersion"
                }
                val wrappedDek = input.readBytesWithLength(maxLength = 4096)
                val iv = input.readBytesWithLength(maxLength = 64)
                val ciphertext = input.readBytesWithLength(maxLength = 1024 * 1024)
                result[cardId] = EncryptedPaymentEnvelope(
                    version = envelopeVersion,
                    wrappedDek = wrappedDek,
                    iv = iv,
                    ciphertext = ciphertext,
                )
            }
            result
        }

    private fun DataOutputStream.writeNullableUtf(value: String?) {
        writeBoolean(value != null)
        if (value != null) {
            writeUTF(value)
        }
    }

    private fun DataInputStream.readNullableUtf(): String? =
        if (readBoolean()) readUTF() else null

    private fun DataOutputStream.writeBytesWithLength(bytes: ByteArray) {
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readBytesWithLength(maxLength: Int): ByteArray {
        val length = readInt()
        require(length in 0..maxLength) { "Invalid field length: $length" }
        val bytes = ByteArray(length)
        readFully(bytes)
        return bytes
    }
}
