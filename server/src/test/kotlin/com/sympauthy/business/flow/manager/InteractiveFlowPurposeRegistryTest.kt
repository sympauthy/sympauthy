package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.model.InteractiveFlowPurpose
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class InteractiveFlowPurposeRegistryTest {

    @Test
    fun `getForPurpose - Returns the handler registered for the purpose`() {
        val handler = mockk<InteractiveFlowPurposeHandler> {
            every { purpose } returns InteractiveFlowPurpose.OAUTH2_AUTHORIZE
        }
        val registry = InteractiveFlowPurposeRegistry(listOf(handler), emptyList())

        assertSame(handler, registry.getForPurpose(InteractiveFlowPurpose.OAUTH2_AUTHORIZE))
    }

    @Test
    fun `getForPurpose - Throws when no handler is registered for the purpose`() {
        val registry = InteractiveFlowPurposeRegistry(emptyList(), emptyList())

        val exception = assertThrows<BusinessException> {
            registry.getForPurpose(InteractiveFlowPurpose.OAUTH2_AUTHORIZE)
        }
        assertEquals("flow.purpose.unsupported", exception.detailsId)
    }

    @Test
    fun `getCredentialApplierForPurpose - Returns the component registered for the purpose`() {
        val applier = mockk<InteractiveFlowCredentialApplier> {
            every { purpose } returns InteractiveFlowPurpose.REAUTHENTICATION
        }
        val registry = InteractiveFlowPurposeRegistry(emptyList(), listOf(applier))

        assertSame(applier, registry.getCredentialApplierForPurpose(InteractiveFlowPurpose.REAUTHENTICATION))
    }

    @Test
    fun `getCredentialApplierForPurpose - Throws when no component is registered for the purpose`() {
        val registry = InteractiveFlowPurposeRegistry(emptyList(), emptyList())

        val exception = assertThrows<BusinessException> {
            registry.getCredentialApplierForPurpose(InteractiveFlowPurpose.LINK_PROVIDER)
        }
        assertEquals("flow.purpose.credential_unsupported", exception.detailsId)
    }
}
