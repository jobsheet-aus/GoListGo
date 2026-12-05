package net.golistgo.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayNameTest {

    @Test
    fun missingNameRequiresSetup() {
        assertTrue(requiresDisplayName(null))
        assertTrue(requiresDisplayName(""))
        assertTrue(requiresDisplayName("   "))
    }

    @Test
    fun legacyPlaceholderRequiresSetup() {
        assertTrue(requiresDisplayName("example@"))
        assertTrue(requiresDisplayName(" example@ "))
    }

    @Test
    fun ordinaryNameIsAccepted() {
        assertFalse(requiresDisplayName("John Smith"))
        assertFalse(requiresDisplayName(" John Smith "))
    }

    @Test
    fun maximumLengthIsAccepted() {
        assertFalse(
            requiresDisplayName("a".repeat(DISPLAY_NAME_MAX_LENGTH))
        )
    }

    @Test
    fun excessiveLengthRequiresSetup() {
        assertTrue(
            requiresDisplayName("a".repeat(DISPLAY_NAME_MAX_LENGTH + 1))
        )
    }

    @Test
    fun internalAtCharacterDoesNotRequireSetup() {
        assertFalse(requiresDisplayName("John@Work"))
    }
}
