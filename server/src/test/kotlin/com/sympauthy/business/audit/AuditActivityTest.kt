package com.sympauthy.business.audit

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AuditActivityTest {

    @Test
    fun `eventName - Join the class and the activity in lower case, words by underscores`() {
        assertEquals("ocsf.authentication.logon", AuditActivity.LOGON.eventName)
        assertEquals("ocsf.user_management.enable_mfa_factors", AuditActivity.ENABLE_MFA_FACTORS.eventName)
        assertEquals("ocsf.entity_management.deactivate", AuditActivity.DEACTIVATE_ENTITY.eventName)
    }

    @Test
    fun `publishedName - Join the class and the activity in lower case, words by underscores`() {
        assertEquals("authentication.logon", AuditActivity.LOGON.publishedName)
        assertEquals("user_management.assign_privileges", AuditActivity.ASSIGN_PRIVILEGES.publishedName)
        assertEquals("entity_management.create", AuditActivity.CREATE_ENTITY.publishedName)
    }

    @Test
    fun `typeUid - Multiply the class by a hundred and add the activity`() {
        assertEquals(300_207L, AuditActivity.ACCOUNT_SWITCH.typeUid)
        assertEquals(300_715L, AuditActivity.REMOVE_PRIVILEGES.typeUid)
    }

    @Test
    fun `typeName - Join the class and the activity`() {
        assertEquals("User Management: Password Reset", AuditActivity.PASSWORD_RESET.typeName)
    }
}
