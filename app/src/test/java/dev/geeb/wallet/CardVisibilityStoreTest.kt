package dev.geeb.wallet

import dev.geeb.wallet.data.CardVisibilityStore
import dev.geeb.wallet.model.CardFrontVisibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CardVisibilityStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun returnsMvpDefaultsWhenNothingHasBeenSaved() {
        val dir = tempFolder.newFolder("visibility-defaults")
        val store = CardVisibilityStore(dir)

        val defaults = store.load()

        assertTrue(defaults.showCardLabel)
        assertTrue(defaults.showNetworkLogo)
        assertTrue(defaults.showChip)
        assertTrue(defaults.showTags)
        assertFalse(defaults.showCardholderName)
    }

    @Test
    fun persistsAllVisibilityFlagsAcrossColdReload() {
        val dir = tempFolder.newFolder("visibility-persist")
        val firstSession = CardVisibilityStore(dir)
        val custom = CardFrontVisibility(
            showCardLabel = false,
            showCardholderName = true,
            showNetworkLogo = false,
            showChip = false,
            showTags = false,
        )

        firstSession.save(custom)

        val reloaded = CardVisibilityStore(dir).load()
        assertEquals(custom, reloaded)
    }

    @Test
    fun failsClosedToDefaultsWhenStoredFileIsCorrupted() {
        val dir = tempFolder.newFolder("visibility-corrupt")
        val store = CardVisibilityStore(dir)
        dir.resolve("card_visibility.bin").writeBytes(byteArrayOf(0x01, 0x02, 0x03))

        val loaded = store.load()

        assertEquals(CardFrontVisibility(), loaded)
    }
}
