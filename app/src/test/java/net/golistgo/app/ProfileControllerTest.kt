package net.golistgo.app

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class ProfileControllerTest {

    private val accountA = "account-a"
    private val accountB = "account-b"

    @Test
    fun signedOutAccountIsNotReady() {
        val controller = ProfileController(
            loadProfile = { error("Unexpected load") },
            saveDisplayName = { _, _ -> error("Unexpected save") },
            currentAccountId = { null }
        )

        controller.updateAccount(null)

        assertEquals(
            ProfileStatus.SIGNED_OUT,
            controller.state.status
        )

        assertFalse(controller.isReady(null))
        assertFalse(controller.isReady(accountA))
    }

    @Test
    fun existingValidProfileBecomesReady() = runBlocking {
        val controller = ProfileController(
            loadProfile = { Profile(it, "Josh") },
            saveDisplayName = { id, name -> Profile(id, name) },
            currentAccountId = { accountA }
        )

        controller.updateAccount(accountA)

        assertEquals(
            ProfileStatus.LOADING,
            controller.state.status
        )

        controller.refresh(accountA)

        assertTrue(controller.isReady(accountA))
        assertEquals("Josh", controller.state.profile?.displayName)
    }

    @Test
    fun missingProfileRequiresDisplayName() = runBlocking {
        val controller = ProfileController(
            loadProfile = { null },
            saveDisplayName = { id, name -> Profile(id, name) },
            currentAccountId = { accountA }
        )

        controller.updateAccount(accountA)
        controller.refresh(accountA)

        assertEquals(
            ProfileStatus.REQUIRED,
            controller.state.status
        )

        assertFalse(controller.isReady(accountA))

        assertTrue(controller.save(accountA, " Josh "))

        assertTrue(controller.isReady(accountA))
        assertEquals("Josh", controller.state.profile?.displayName)
    }

    @Test
    fun invalidExistingProfileRequiresSetup() = runBlocking {
        val controller = ProfileController(
            loadProfile = { Profile(it, "example@") },
            saveDisplayName = { id, name -> Profile(id, name) },
            currentAccountId = { accountA }
        )

        controller.updateAccount(accountA)
        controller.refresh(accountA)

        assertEquals(
            ProfileStatus.REQUIRED,
            controller.state.status
        )

        assertFalse(controller.isReady(accountA))
    }

    @Test
    fun failedLoadCanBeRetried() = runBlocking {
        var offline = true

        val controller = ProfileController(
            loadProfile = {
                if (offline) error("Offline")
                Profile(it, "Josh")
            },
            saveDisplayName = { id, name -> Profile(id, name) },
            currentAccountId = { accountA }
        )

        controller.updateAccount(accountA)
        controller.refresh(accountA)

        assertEquals(
            ProfileStatus.ERROR,
            controller.state.status
        )

        assertFalse(controller.isReady(accountA))

        offline = false

        controller.refresh(accountA)

        assertTrue(controller.isReady(accountA))
        assertNull(controller.state.error)
    }

    @Test
    fun invalidNameIsNotSubmitted() = runBlocking {
        var submissions = 0

        val controller = ProfileController(
            loadProfile = { null },
            saveDisplayName = { id, name ->
                submissions += 1
                Profile(id, name)
            },
            currentAccountId = { accountA }
        )

        controller.updateAccount(accountA)
        controller.refresh(accountA)

        assertFalse(controller.save(accountA, "   "))
        assertFalse(controller.save(accountA, "example@"))
        assertFalse(controller.save(
            accountA,
            "a".repeat(DISPLAY_NAME_MAX_LENGTH + 1)
        ))

        assertEquals(0, submissions)
    }

    @Test
    fun failedNameSavePreservesExistingProfile() = runBlocking {
        val controller = ProfileController(
            loadProfile = { Profile(it, "Original name") },
            saveDisplayName = { _, _ -> error("Offline") },
            currentAccountId = { accountA }
        )

        controller.updateAccount(accountA)
        controller.refresh(accountA)

        assertFalse(controller.save(accountA, "New name"))

        assertTrue(controller.isReady(accountA))

        assertEquals(
            "Original name",
            controller.state.profile?.displayName
        )

        assertNotNull(controller.state.error)
        assertFalse(controller.state.saving)
    }

    @Test
    fun accountChangeClearsPreviousProfile() = runBlocking {
        var account = accountA

        val controller = ProfileController(
            loadProfile = { Profile(it, "Name for $it") },
            saveDisplayName = { id, name -> Profile(id, name) },
            currentAccountId = { account }
        )

        controller.updateAccount(accountA)
        controller.refresh(accountA)

        assertTrue(controller.isReady(accountA))

        account = accountB
        controller.updateAccount(accountB)

        assertNull(controller.state.profile)
        assertFalse(controller.isReady(accountA))
        assertFalse(controller.isReady(accountB))

        controller.refresh(accountB)

        assertTrue(controller.isReady(accountB))
        assertEquals(accountB, controller.state.profile?.userId)
    }

    @Test
    fun obsoleteLoadCannotReplaceNewAccountProfile() = runBlocking {
        var account = accountA

        val pending = CompletableDeferred<Profile?>()

        val controller = ProfileController(
            loadProfile = {
                if (it == accountA) {
                    pending.await()
                } else {
                    Profile(it, "Account B")
                }
            },
            saveDisplayName = { id, name -> Profile(id, name) },
            currentAccountId = { account }
        )

        controller.updateAccount(accountA)

        val old = launch {
            controller.refresh(accountA)
        }

        yield()

        account = accountB
        controller.updateAccount(accountB)
        controller.refresh(accountB)

        pending.complete(Profile(accountA, "Account A"))
        old.join()

        assertTrue(controller.isReady(accountB))
        assertEquals(
            "Account B",
            controller.state.profile?.displayName
        )
    }

    @Test
    fun obsoleteSaveCannotReplaceNewAccountProfile() = runBlocking {
        var account = accountA

        val pending = CompletableDeferred<Profile>()

        val controller = ProfileController(
            loadProfile = { Profile(it, "Name for $it") },
            saveDisplayName = { _, _ -> pending.await() },
            currentAccountId = { account }
        )

        controller.updateAccount(accountA)
        controller.refresh(accountA)

        val old = launch {
            assertFalse(controller.save(accountA, "Old edit"))
        }

        yield()

        account = accountB
        controller.updateAccount(accountB)
        controller.refresh(accountB)

        pending.complete(Profile(accountA, "Old edit"))
        old.join()

        assertTrue(controller.isReady(accountB))
        assertEquals(accountB, controller.state.profile?.userId)
        assertFalse(controller.state.saving)
    }

    @Test
    fun returningToSameAccountRejectsOldLoad() = runBlocking {
        var account: String? = accountA
        var firstLoad = true

        val pending = CompletableDeferred<Profile?>()

        val controller = ProfileController(
            loadProfile = {
                if (firstLoad) {
                    firstLoad = false
                    pending.await()
                } else {
                    Profile(it, "Current profile")
                }
            },
            saveDisplayName = { id, name -> Profile(id, name) },
            currentAccountId = { account }
        )

        controller.updateAccount(accountA)

        val old = launch {
            controller.refresh(accountA)
        }

        yield()

        account = null
        controller.updateAccount(null)

        account = accountA
        controller.updateAccount(accountA)
        controller.refresh(accountA)

        pending.complete(Profile(accountA, "Obsolete profile"))
        old.join()

        assertTrue(controller.isReady(accountA))
        assertEquals(
            "Current profile",
            controller.state.profile?.displayName
        )
    }

    @Test
    fun wrongAccountProfileIsRejected() = runBlocking {
        val controller = ProfileController(
            loadProfile = { Profile(accountB, "Wrong account") },
            saveDisplayName = { id, name -> Profile(id, name) },
            currentAccountId = { accountA }
        )

        controller.updateAccount(accountA)
        controller.refresh(accountA)

        assertFalse(controller.isReady(accountA))
        assertNull(controller.state.profile)

        assertEquals(
            ProfileStatus.ERROR,
            controller.state.status
        )
    }

    @Test
    fun cancelledLoadCanBeRetried() = runBlocking {
        var firstLoad = true
        val pending = CompletableDeferred<Profile?>()

        val controller = ProfileController(
            loadProfile = {
                if (firstLoad) {
                    firstLoad = false
                    pending.await()
                } else {
                    Profile(it, "Current profile")
                }
            },
            saveDisplayName = { id, name -> Profile(id, name) },
            currentAccountId = { accountA }
        )

        controller.updateAccount(accountA)

        val job = launch {
            controller.refresh(accountA)
        }

        yield()

        job.cancel()
        job.join()

        assertEquals(
            ProfileStatus.ERROR,
            controller.state.status
        )

        assertFalse(controller.isReady(accountA))

        controller.refresh(accountA)

        assertTrue(controller.isReady(accountA))
    }
}
