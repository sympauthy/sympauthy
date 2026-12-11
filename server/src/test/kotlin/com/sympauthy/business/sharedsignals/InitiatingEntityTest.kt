package com.sympauthy.business.sharedsignals

import com.sympauthy.business.audit.AuditActor
import com.sympauthy.business.audit.AuditApplication
import com.sympauthy.business.audit.AuditUser
import com.sympauthy.business.audit.AuditUserType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class InitiatingEntityTest {

    private val person = AuditUser(uid = "person", name = null, type = AuditUserType.USER, hasMfa = false)

    @Test
    fun `of - Reads an administrator as admin`() {
        assertEquals(InitiatingEntity.ADMIN, InitiatingEntity.of(administratorActor()))
    }

    @Test
    fun `of - Reads a person, alone or through a client, as user`() {
        assertEquals(InitiatingEntity.USER, InitiatingEntity.of(AuditActor(user = person, application = null)))
        assertEquals(
            InitiatingEntity.USER,
            InitiatingEntity.of(AuditActor(user = person, application = AuditApplication("my-app", "My app")))
        )
    }

    @Test
    fun `of - Reads the server as policy, and a client alone as system`() {
        assertEquals(InitiatingEntity.POLICY, InitiatingEntity.of(serverActor()))
        assertEquals(
            InitiatingEntity.SYSTEM,
            InitiatingEntity.of(AuditActor(user = null, application = AuditApplication("my-app", "My app")))
        )
    }
}
