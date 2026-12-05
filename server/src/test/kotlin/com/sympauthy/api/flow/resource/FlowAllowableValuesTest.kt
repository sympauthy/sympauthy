package com.sympauthy.api.flow.resource

import com.sympauthy.api.flow.step.claims.ClaimValueResource
import com.sympauthy.api.flow.step.claimsvalidation.ClaimValidationInputResource
import com.sympauthy.api.flow.step.claimsvalidation.ClaimsValidationFlowResource
import com.sympauthy.api.flow.step.claimsvalidation.ResendClaimsValidationCodeResultResource
import com.sympauthy.api.flow.step.claimsvalidation.ResendClaimsValidationInputResource
import com.sympauthy.api.flow.step.claimsvalidation.ValidationCodeResource
import com.sympauthy.api.flow.step.confirm.ConfirmFlowResource
import com.sympauthy.api.resource.allowableValuesOf
import com.sympauthy.api.resource.assertEveryStandardClaimGroupDescribed
import com.sympauthy.business.claim.model.ClaimDataType
import com.sympauthy.business.flow.step.confirm.model.ConfirmActionType
import com.sympauthy.business.mfa.model.MfaMethodType
import com.sympauthy.business.password.model.PasswordRuleType
import com.sympauthy.business.validationcode.model.ValidationCodeMedia
import com.sympauthy.platform.util.wireName
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import kotlin.reflect.KClass

/**
 * Holds the sets the flow resources publish to the enums their mappers publish them from.
 */
class FlowAllowableValuesTest {

    @Test
    fun `Every claim data type the flow can collect is published where a claim's type is`() {
        val types = ClaimDataType.entries.filter { it.canBeCollectedInFlow }.map { it.wireName }
        assertPublished(types, CollectableClaimResource::class, "type")
        assertPublished(types, ClaimValueResource::class, "type")
    }

    @Test
    fun `Every standard claim group is named where a claim's group is`() {
        assertEveryStandardClaimGroupDescribed(CollectableClaimResource::class, ClaimValueResource::class)
    }

    @Test
    fun `Every media is published where a validation code's media is`() {
        val media = ValidationCodeMedia.entries.map { it.wireName }
        assertPublished(media, ClaimsValidationFlowResource::class, "media")
        assertPublished(media, ClaimValidationInputResource::class, "media")
        assertPublished(media, ResendClaimsValidationInputResource::class, "media")
        assertPublished(media, ResendClaimsValidationCodeResultResource::class, "media")
        assertPublished(media, ValidationCodeResource::class, "media")
    }

    @Test
    fun `Every confirmation action is published on the confirmation step`() {
        assertPublished(ConfirmActionType.entries.map { it.wireName }, ConfirmFlowResource::class, "action")
    }

    @Test
    fun `Every MFA method type is published where an MFA method to choose is`() {
        assertPublished(MfaMethodType.entries.map { it.wireName }, MfaMethodResource::class, "method")
    }

    @Test
    fun `Every password rule type is published where a password rule's type is`() {
        assertPublished(PasswordRuleType.entries.map { it.wireName }, PasswordRuleResource::class, "type")
    }

    private fun assertPublished(values: List<String>, resource: KClass<*>, property: String) {
        assertEquals(values.toSet(), allowableValuesOf(resource, property).toSet(), "${resource.simpleName}.$property")
    }
}
