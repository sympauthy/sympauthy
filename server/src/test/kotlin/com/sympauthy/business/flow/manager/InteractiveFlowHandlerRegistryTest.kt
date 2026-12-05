package com.sympauthy.business.flow.manager

import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowType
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
    fun `getForStep - Returns the handler registered for the step`() {
        val handler = mockk<InteractiveFlowStepHandler> {
            every { step } returns InteractiveFlowStep.SIGN_IN
        }
        val registry = InteractiveFlowHandlerRegistry(listOf(handler), emptyList(), emptyList())

        assertSame(handler, registry.getForStep(InteractiveFlowStep.SIGN_IN))
    }

    @Test
    fun `getForStep - Throws when no handler is registered for the step`() {
        val registry = InteractiveFlowHandlerRegistry(emptyList(), emptyList(), emptyList())

        val exception = assertThrows<BusinessException> {
            registry.getForStep(InteractiveFlowStep.SIGN_IN)
        }
        assertEquals("flow.step.unsupported", exception.detailsId)
    }

    @Test
    fun `getCredentialApplierForStep - Returns the component registered for the step`() {
        val applier = mockk<InteractiveFlowCredentialApplier> {
            every { steps } returns setOf(InteractiveFlowStep.REAUTHENTICATION)
        }
        val registry = InteractiveFlowHandlerRegistry(emptyList(), listOf(applier), emptyList())

        assertSame(applier, registry.getCredentialApplierForStep(InteractiveFlowStep.REAUTHENTICATION))
    }

    @Test
    fun `getCredentialApplierForStep - Returns the component registered under several steps for each of them`() {
        val applier = mockk<InteractiveFlowCredentialApplier> {
            every { steps } returns setOf(InteractiveFlowStep.SIGN_IN, InteractiveFlowStep.SIGN_UP)
        }
        val registry = InteractiveFlowHandlerRegistry(emptyList(), listOf(applier), emptyList())

        assertSame(applier, registry.getCredentialApplierForStep(InteractiveFlowStep.SIGN_IN))
        assertSame(applier, registry.getCredentialApplierForStep(InteractiveFlowStep.SIGN_UP))
    }

    @Test
    fun `getCredentialApplierForStep - Throws when no component is registered for the step`() {
        val registry = InteractiveFlowHandlerRegistry(emptyList(), emptyList(), emptyList())

        val exception = assertThrows<BusinessException> {
            registry.getCredentialApplierForStep(InteractiveFlowStep.LINK_PROVIDER)
        }
        assertEquals("flow.step.credential_unsupported", exception.detailsId)
    }

    @Test
    fun `getForFlowType - Returns the handler registered for the type`() {
        val handler = mockk<InteractiveFlowTypeHandler> {
            every { flowType } returns InteractiveFlowType.OAUTH2_AUTHORIZE
        }
        val registry = InteractiveFlowHandlerRegistry(emptyList(), emptyList(), listOf(handler))

        assertSame(handler, registry.getForFlowType(InteractiveFlowType.OAUTH2_AUTHORIZE))
    }

    @Test
    fun `getForFlowType - Throws when no handler is registered for the type`() {
        val registry = InteractiveFlowHandlerRegistry(emptyList(), emptyList(), emptyList())

        val exception = assertThrows<BusinessException> {
            registry.getForFlowType(InteractiveFlowType.LINK_PROVIDER)
        }
        assertEquals("flow.flow_type.unsupported", exception.detailsId)
    }
}
