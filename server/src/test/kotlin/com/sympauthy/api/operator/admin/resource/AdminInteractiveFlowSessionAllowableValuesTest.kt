package com.sympauthy.api.operator.admin.resource

import com.sympauthy.api.resource.allowableValuesOf
import com.sympauthy.business.flow.model.InteractiveFlowStep
import com.sympauthy.business.flow.model.InteractiveFlowStep.LINK_PROVIDER
import com.sympauthy.business.flow.model.InteractiveFlowStep.MFA_ENROLLMENT
import com.sympauthy.business.flow.model.InteractiveFlowStep.OAUTH2_AUTHORIZE
import com.sympauthy.business.flow.model.InteractiveFlowStepStatus
import com.sympauthy.business.flow.model.InteractiveFlowSessionStatus
import com.sympauthy.business.flow.model.DebugInformationType
import com.sympauthy.platform.util.wireName
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Holds the sets the admin interactive-flow resources publish to the enums they are published from.
 */
class AdminInteractiveFlowSessionAllowableValuesTest {

    @Test
    fun `Every step is published where any step of the session is published`() {
        listOf(
            AdminInteractiveFlowSessionSummaryResource::class to "currentStep",
            AdminInteractiveFlowSessionStepProgressResource::class to "step"
        ).forEach { (resource, property) ->
            assertEquals(
                InteractiveFlowStep.entries.map { it.wireName },
                allowableValuesOf(resource, property),
                "${resource.simpleName}.$property"
            )
        }
    }

    @Test
    fun `Every initiating step is published where the initiating step is published`() {
        listOf(
            AdminInteractiveFlowSessionSummaryResource::class to "initiatingStep",
            AdminInteractiveFlowSessionDetailResource::class to "initiatingStep"
        ).forEach { (resource, property) ->
            assertEquals(
                listOf(OAUTH2_AUTHORIZE, MFA_ENROLLMENT, LINK_PROVIDER).map { it.wireName },
                allowableValuesOf(resource, property),
                "${resource.simpleName}.$property"
            )
        }
    }

    @Test
    fun `Every session status is published on the collection row`() {
        assertEquals(
            InteractiveFlowSessionStatus.entries.map { it.wireName },
            allowableValuesOf(AdminInteractiveFlowSessionSummaryResource::class, "status")
        )
    }

    @Test
    fun `Every session status is published on the detail`() {
        assertEquals(
            InteractiveFlowSessionStatus.entries.map { it.wireName },
            allowableValuesOf(AdminInteractiveFlowSessionDetailResource::class, "status")
        )
    }

    @Test
    fun `Every step status is published on a step entry`() {
        assertEquals(
            InteractiveFlowStepStatus.entries.map { it.wireName },
            allowableValuesOf(AdminInteractiveFlowSessionStepProgressResource::class, "status")
        )
    }

    @Test
    fun `Every debug information type is published on a debug entry`() {
        assertEquals(
            DebugInformationType.entries.map { it.wireName },
            allowableValuesOf(AdminInteractiveFlowSessionDebugInformationResource::class, "type")
        )
    }
}
