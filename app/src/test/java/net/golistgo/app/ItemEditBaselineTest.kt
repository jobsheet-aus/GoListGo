package net.golistgo.app

import org.junit.Assert.*
import org.junit.Test

class ItemEditBaselineTest {

    private val baseline =
        ItemEditBaseline(
            description = "Milk",
            quantity = 2
        )

    @Test
    fun unchangedDraftProducesNoMutation() {
        assertTrue(
            baseline.changes("Milk", 2).isEmpty()
        )
    }

    @Test
    fun descriptionEditDoesNotChangeQuantity() {
        val changes = baseline.changes("Bread", 2)

        assertEquals("Bread", changes.description)
        assertFalse(changes.quantityChanged)
        assertNull(changes.completed)
    }

    @Test
    fun quantityEditDoesNotChangeDescription() {
        val changes = baseline.changes("Milk", 4)

        assertNull(changes.description)
        assertTrue(changes.quantityChanged)
        assertEquals(4, changes.quantity)
        assertNull(changes.completed)
    }

    @Test
    fun bothEditedFieldsAreRetained() {
        val changes = baseline.changes("Bread", 4)

        assertEquals("Bread", changes.description)
        assertTrue(changes.quantityChanged)
        assertEquals(4, changes.quantity)
    }

    @Test
    fun explicitQuantityRemovalIsRetained() {
        val changes = baseline.changes("Milk", null)

        assertTrue(changes.quantityChanged)
        assertNull(changes.quantity)
    }

    @Test
    fun unchangedNullQuantityIsNotAMutation() {
        assertTrue(
            ItemEditBaseline("Task", null)
                .changes("Task", null)
                .isEmpty()
        )
    }

    @Test
    fun changingDraftBackToBaselineCancelsMutation() {
        assertFalse(
            baseline.changes("Bread", 5).isEmpty()
        )

        assertTrue(
            baseline.changes("Milk", 2).isEmpty()
        )
    }
}
