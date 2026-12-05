package net.golistgo.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InvitationLinkTest {

    private val id =
        "550e8400-e29b-41d4-a716-446655440000"

    private val base =
        "https://app.golistgo.net/invite"

    @Test
    fun validInvitationIsRecognised() {
        assertEquals(
            InvitationLink(id),
            readInvitationLink("$base?id=$id")
        )
    }

    @Test
    fun uppercaseIdentifierIsNormalised() {
        assertEquals(
            InvitationLink(id),
            readInvitationLink("$base?id=${id.uppercase()}")
        )
    }

    @Test
    fun trailingSlashIsAccepted() {
        assertEquals(
            InvitationLink(id),
            readInvitationLink("$base/?id=$id")
        )
    }

    @Test
    fun missingIdentifierIsUnavailable() {
        assertEquals(
            InvitationLink(null),
            readInvitationLink(base)
        )
    }

    @Test
    fun invalidIdentifierIsUnavailable() {
        assertEquals(
            InvitationLink(null),
            readInvitationLink("$base?id=invalid")
        )
    }

    @Test
    fun duplicateIdentifiersAreRejected() {
        assertEquals(
            InvitationLink(null),
            readInvitationLink("$base?id=$id&id=$id")
        )
    }

    @Test
    fun encodedDuplicateIdentifierIsRejected() {
        assertEquals(
            InvitationLink(null),
            readInvitationLink("$base?id=$id&%69d=$id")
        )
    }

    @Test
    fun unrelatedDomainIsIgnored() {
        assertNull(
            readInvitationLink(
                "https://example.com/invite?id=$id"
            )
        )
    }

    @Test
    fun unrelatedPathIsIgnored() {
        assertNull(
            readInvitationLink(
                "https://app.golistgo.net/account?id=$id"
            )
        )
    }

    @Test
    fun insecureSchemeIsIgnored() {
        assertNull(
            readInvitationLink(
                "http://app.golistgo.net/invite?id=$id"
            )
        )
    }

    @Test
    fun legacyAuthenticationRouteIsIgnored() {
        assertNull(
            readInvitationLink(
                "https://jslist.jobsheet.com.au/auth/invite?id=$id"
            )
        )
    }

    @Test
    fun authenticationParametersHaveNoAuthority() {
        assertEquals(
            InvitationLink(id),
            readInvitationLink(
                "$base?id=$id&access_token=ignored&email=ignored"
            )
        )
    }

    @Test
    fun fragmentCannotSupplyInvitationIdentity() {
        assertEquals(
            InvitationLink(null),
            readInvitationLink("$base#id=$id")
        )
    }

    @Test
    fun unrelatedPortIsRejected() {
        assertNull(
            readInvitationLink(
                "https://app.golistgo.net:8080/invite?id=$id"
            )
        )
    }

    @Test
    fun userInformationIsRejected() {
        assertNull(
            readInvitationLink(
                "https://user@app.golistgo.net/invite?id=$id"
            )
        )
    }

    @Test
    fun missingUrlIsIgnored() {
        assertNull(readInvitationLink(null))
    }
}
