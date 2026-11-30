package net.golistgo.app

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class SharingWorkflowTest {
    @Test fun cancelDoesNotAuthoriseUpload() {
        val controller = SharingController()
        controller.open("local", true)
        assertEquals(SharingPhase.CONFIRMING, controller.phase)
        controller.close()
        assertNull(controller.listId)
        assertFalse(controller.beginUpload())
    }

    @Test fun authContinuationIsLimitedToSelectedList() {
        val controller = SharingController()
        controller.open("local", true)
        assertTrue(controller.awaitAuthentication())
        assertTrue(controller.beginUpload())
        assertFalse(controller.beginUpload())
        controller.open("other", true)
        controller.close()
        assertEquals("local", controller.listId)
        controller.converted()
        assertEquals(SharingPhase.MANAGING, controller.phase)
        controller.close()
        assertEquals(SharingPhase.IDLE, controller.phase)
    }

    @Test fun failureCanBeRetriedWithoutInvitingAnyone() {
        val controller = SharingController()
        controller.open("local", true)
        assertTrue(controller.beginUpload())
        controller.failed("Offline")
        assertEquals(SharingPhase.FAILED, controller.phase)
        assertTrue(controller.beginUpload())
        assertEquals("", controller.invitationEmail)
        assertFalse(controller.sendingInvitation)
    }

    @Test fun accessManagementPreventsChangingSharingTarget() {
        val controller = SharingController()
        controller.open("online", false)
        controller.managingAccess = true
        assertTrue(controller.busy)
        controller.open("other", false)
        assertEquals("online", controller.listId)
        controller.managingAccess = false
        assertFalse(controller.busy)
        controller.open("other", false)
        assertEquals("other", controller.listId)
    }

    @Test fun existingOnlineListSkipsConversion() {
        val controller = SharingController()
        controller.open("online", false)
        assertEquals(SharingPhase.MANAGING, controller.phase)
        assertFalse(controller.beginUpload())
    }
}
