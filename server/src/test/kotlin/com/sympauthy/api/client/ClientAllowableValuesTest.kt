package com.sympauthy.api.client

import com.sympauthy.api.client.invitation.ClientInvitationResource
import com.sympauthy.api.resource.allowableValuesOf
import com.sympauthy.business.invitation.model.InvitationStatus
import com.sympauthy.platform.util.wireName
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Holds the sets the client resources publish to the enums their mappers publish them from.
 */
class ClientAllowableValuesTest {

    @Test
    fun `Every invitation status is published on the invitation`() {
        assertEquals(
            InvitationStatus.entries.map { it.wireName }.toSet(),
            allowableValuesOf(ClientInvitationResource::class, "status").toSet()
        )
    }
}
