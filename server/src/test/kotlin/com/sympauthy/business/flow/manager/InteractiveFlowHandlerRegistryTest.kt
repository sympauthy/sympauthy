package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.model.InteractiveFlowStep
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(MockKExtension::class)
class InteractiveFlowHandlerRegistryTest {

    @Test
    fun `getForStep - Returns the handler registered for the purpose`() {
        val handler = mockk<InteractiveFlowStepHandler> {
            every { step } returns InteractiveFlowStep.OAUTH2_AUTHORIZE
        }
        val registry = InteractiveFlowHandlerRegistry(listOf(handler), emptyList())

        assertSame(handler, registry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE))
    }

    @Test
    fun `getForStep - Throws when no handler is registered for the purpose`() {
        val registry = InteractiveFlowHandlerRegistry(emptyList(), emptyList())

        val exception = assertThrows<BusinessException> {
            registry.getForStep(InteractiveFlowStep.OAUTH2_AUTHORIZE)
        }
        assertEquals("flow.step.unsupported", exception.detailsId)
    }

    @Test
    fun `getCredentialApplierForStep - Returns the component registered for the purpose`() {
        val applier = mockk<InteractiveFlowCredentialApplier> {
            every { step } returns InteractiveFlowStep.REAUTHENTICATION
        }
        val registry = InteractiveFlowHandlerRegistry(emptyList(), listOf(applier))

        assertSame(applier, registry.getCredentialApplierForStep(InteractiveFlowStep.REAUTHENTICATION))
    }

    @Test
    fun `getCredentialApplierForStep - Throws when no component is registered for the purpose`() {
        val registry = InteractiveFlowHandlerRegistry(emptyList(), emptyList())

        val exception = assertThrows<BusinessException> {
            registry.getCredentialApplierForStep(InteractiveFlowStep.LINK_PROVIDER)
        }
        assertEquals("flow.step.credential_unsupported", exception.detailsId)
    }
}
