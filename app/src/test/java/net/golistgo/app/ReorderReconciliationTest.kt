
package net.golistgo.app

import org.junit.Assert.*
import org.junit.Test

class ReorderReconciliationTest {

    private fun queued(
        before: String? = "a",
        after: String? = "b",
        completed: Boolean? = false
    ) = PendingReorderEntity(
        operationId = "operation",
        listId = "list",
        accountId = "account",
        expectedRevision = 1L,
        movedItemId = "moved",
        movedCompleted = completed,
        beforeItemId = before,
        afterItemId = after,
        baseOrderJson = "[]",
        targetOrderJson = "[]",
        createdAt = 0L
    )

    private fun unchecked(vararg ids: String) =
        ids.map { OnlineOrderItem(it, false) }

    private fun checked(vararg ids: String) =
        ids.map { OnlineOrderItem(it, true) }

    @Test
    fun preservesPrecedingAnchor() {
        val remote = unchecked("moved", "a", "b", "c")

        assertEquals(
            listOf("a", "moved", "b", "c"),
            rebaseReorderTarget(queued(), remote)
        )
    }

    @Test
    fun usesFollowingAnchorWhenPrecedingAnchorWasDeleted() {
        val remote = unchecked("moved", "c", "b")

        assertEquals(
            listOf("c", "moved", "b"),
            rebaseReorderTarget(queued(), remote)
        )
    }

    @Test
    fun rejectsMoveWhenBothAnchorsWereDeleted() {
        val remote = unchecked("moved", "c", "d")

        assertNull(
            rebaseReorderTarget(queued(), remote)
        )
    }

    @Test
    fun rejectsMoveWhenMovedItemWasDeleted() {
        val remote = unchecked("a", "b", "c")

        assertNull(
            rebaseReorderTarget(queued(), remote)
        )
    }

    @Test
    fun rejectsMoveWhenCompletionStatusChanged() {
        val remote =
            unchecked("a", "b") +
                checked("moved")

        assertNull(
            rebaseReorderTarget(queued(), remote)
        )
    }

    @Test
    fun rejectsMoveWithoutKnownOriginalCompletionStatus() {
        val remote = unchecked("a", "moved", "b")

        assertNull(
            rebaseReorderTarget(
                queued(completed = null),
                remote
            )
        )
    }

    @Test
    fun preservesRemotelyAddedItems() {
        val remote = unchecked(
            "new-first",
            "a",
            "new-middle",
            "b",
            "moved",
            "new-last"
        )

        assertEquals(
            listOf(
                "new-first",
                "a",
                "moved",
                "new-middle",
                "b",
                "new-last"
            ),
            rebaseReorderTarget(queued(), remote)
        )
    }

    @Test
    fun preservesTopOfUncheckedGroup() {
        val remote =
            unchecked("a", "b", "moved") +
                checked("c", "d")

        assertEquals(
            listOf("moved", "a", "b", "c", "d"),
            rebaseReorderTarget(
                queued(before = null, after = "a"),
                remote
            )
        )
    }

    @Test
    fun preservesBottomOfUncheckedGroup() {
        val remote =
            unchecked("moved", "a", "b") +
                checked("c", "d")

        assertEquals(
            listOf("a", "b", "moved", "c", "d"),
            rebaseReorderTarget(
                queued(before = "b", after = null),
                remote
            )
        )
    }

    @Test
    fun preservesTopOfCheckedGroup() {
        val remote =
            unchecked("a", "b") +
                checked("c", "d", "moved")

        assertEquals(
            listOf("a", "b", "moved", "c", "d"),
            rebaseReorderTarget(
                queued(
                    before = null,
                    after = "c",
                    completed = true
                ),
                remote
            )
        )
    }

    @Test
    fun preservesBottomOfCheckedGroup() {
        val remote =
            unchecked("a", "b") +
                checked("moved", "c", "d")

        assertEquals(
            listOf("a", "b", "c", "d", "moved"),
            rebaseReorderTarget(
                queued(
                    before = "d",
                    after = null,
                    completed = true
                ),
                remote
            )
        )
    }

    @Test
    fun ignoresAnchorThatChangedCompletionGroup() {
        val remote =
            unchecked("b", "moved", "c") +
                checked("a")

        assertEquals(
            listOf("moved", "b", "c", "a"),
            rebaseReorderTarget(queued(), remote)
        )
    }

    @Test
    fun rejectsAnchorsOutsideOriginalCompletionGroup() {
        val remote =
            unchecked("moved", "c") +
                checked("a", "b")

        assertNull(
            rebaseReorderTarget(queued(), remote)
        )
    }

    @Test
    fun preservesOnlyUncheckedItem() {
        val remote =
            unchecked("moved") +
                checked("a", "b")

        assertEquals(
            listOf("moved", "a", "b"),
            rebaseReorderTarget(
                queued(before = null, after = null),
                remote
            )
        )
    }

    @Test
    fun preservesOnlyCheckedItem() {
        val remote =
            unchecked("a", "b") +
                checked("moved")

        assertEquals(
            listOf("a", "b", "moved"),
            rebaseReorderTarget(
                queued(
                    before = null,
                    after = null,
                    completed = true
                ),
                remote
            )
        )
    }

    @Test
    fun rejectsInvalidCompletionPartition() {
        val remote =
            unchecked("a") +
                checked("c") +
                unchecked("b", "moved")

        assertNull(
            rebaseReorderTarget(queued(), remote)
        )
    }

    @Test
    fun preservesSingleItemList() {
        val remote = unchecked("moved")

        assertEquals(
            listOf("moved"),
            rebaseReorderTarget(
                queued(before = null, after = null),
                remote
            )
        )
    }

    @Test
    fun rejectsEmptyRemoteList() {
        assertNull(
            rebaseReorderTarget(
                queued(),
                emptyList()
            )
        )
    }
}
