package com.sympauthy.api.admin.flow

import com.sympauthy.api.admin.client.AdminClientResourceMapper
import com.sympauthy.api.admin.receiver.AdminReceiverResourceMapper
import com.sympauthy.api.admin.user.AdminUserResourceMapper
import com.sympauthy.business.client.ClientReference
import com.sympauthy.business.collection.InteractiveFlowSessionCollectionManager.InteractiveFlowSessionDetail
import com.sympauthy.business.collection.InteractiveFlowSessionCollectionManager.InteractiveFlowSessionSummary
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.flow.DebugInformation
import com.sympauthy.business.flow.InteractiveFlowSessionStatus
import com.sympauthy.business.flow.InteractiveFlowStep
import com.sympauthy.business.flow.InteractiveFlowStepProgress
import com.sympauthy.business.flow.InteractiveFlowStepStatus
import com.sympauthy.business.flow.InteractiveFlowType
import com.sympauthy.config.features.EnabledFeaturesConfig
import com.sympauthy.exception.LocalizedErrorMapper
import com.sympauthy.platform.DEFAULT_LOCALE
import io.micronaut.context.StaticMessageSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.util.*

/**
 * The messages are the test's own rather than the ones the server ships, because what is under test is
 * that the two keys a row carries are read at all — in the language asked for, with the values
 * interpolated — and a deployment rewording a sentence breaks nothing this asserts. That the codes have
 * messages to be read is the error bundle's own rule, held by [com.sympauthy.platform.server.ErrorMessageBundleTest].
 */
class AdminInteractiveFlowSessionResourceMapperTest {

    private val detailsId = "auth.interactive_flow_session.validate.expired"
    private val descriptionId = "description.oauth2.expired"

    private val messageSource = StaticMessageSource()
        .addMessage(DEFAULT_LOCALE, detailsId, "The session passed its expiration date {expirationDate}.")
        .addMessage(DEFAULT_LOCALE, descriptionId, "That took too long. Please start again.")
        .addMessage(DEFAULT_LOCALE, "description.internal_server_error", "An unexpected error occurred.")
        .addMessage(Locale.FRANCE, detailsId, "La session a expiré le {expirationDate}.")

    /**
     * The flag is off, which is the shipped default and the case the technical message has to survive.
     */
    private val localizedErrorMapper = LocalizedErrorMapper(
        messageSource = messageSource,
        featuresConfig = EnabledFeaturesConfig(
            allowAccessToClientWithoutScope = false,
            emailValidation = false,
            grantUnhandledScopes = false,
            printDetailsInError = false
        )
    )

    private val mapper = AdminInteractiveFlowSessionResourceMapper(
        userMapper = AdminUserResourceMapper(),
        clientMapper = AdminClientResourceMapper(AdminReceiverResourceMapper()),
        localizedErrorMapper = localizedErrorMapper
    )

    private fun detail(
        status: InteractiveFlowSessionStatus,
        errorDetailsId: String? = null,
        errorDescriptionId: String? = null,
        errorValues: Map<String, String>? = null,
        debugInformation: List<DebugInformation> = emptyList(),
        steps: List<InteractiveFlowStepProgress> = emptyList()
    ) = InteractiveFlowSessionDetail(
        id = UUID.randomUUID(),
        status = status,
        flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        initiatingClient = ClientReference(id = "web-app", displayName = "Web app"),
        flowId = "flow-id",
        user = null,
        signedUp = false,
        sessionDate = LocalDateTime.of(2026, 8, 31, 9, 30),
        expirationDate = LocalDateTime.of(2026, 8, 31, 10, 0),
        errorDetailsId = errorDetailsId,
        errorDescriptionId = errorDescriptionId,
        errorValues = errorValues,
        debugInformation = debugInformation,
        steps = steps
    )

    private fun failedDetail(
        errorDetailsId: String? = this.detailsId,
        errorDescriptionId: String? = this.descriptionId,
        errorValues: Map<String, String>? = mapOf("expirationDate" to "2026-08-31T10:00")
    ) = detail(
        status = InteractiveFlowSessionStatus.FAILED,
        errorDetailsId = errorDetailsId,
        errorDescriptionId = errorDescriptionId,
        errorValues = errorValues
    )

    @Test
    fun `toResource - Name the client the session was started for, with its display name`() {
        val resource = mapper.toResource(detail(InteractiveFlowSessionStatus.ONGOING), DEFAULT_LOCALE)

        assertEquals("web-app", resource.client?.id)
        assertEquals("Web app", resource.client?.displayName)
    }

    @Test
    fun `toResource - Read both messages a failure names, and keep the keys naming them`() {
        val resource = mapper.toResource(failedDetail(), DEFAULT_LOCALE)

        assertEquals(detailsId, resource.errorDetailsId)
        assertEquals(descriptionId, resource.errorDescriptionId)
        assertEquals("The session passed its expiration date 2026-08-31T10:00.", resource.errorDetails)
        assertEquals("That took too long. Please start again.", resource.errorDescription)
    }

    @Test
    fun `toResource - Read a message in the language asked for`() {
        val resource = mapper.toResource(failedDetail(), Locale.FRANCE)

        assertEquals("La session a expiré le 2026-08-31T10:00.", resource.errorDetails)
    }

    @Test
    fun `toResource - Publish the values raw as well as inside the sentences they were read into`() {
        val resource = mapper.toResource(failedDetail(), DEFAULT_LOCALE)

        assertEquals(mapOf("expirationDate" to "2026-08-31T10:00"), resource.errorValues)
    }

    @Test
    fun `toResource - Name and read the generic message where the failure names none of its own`() {
        val resource = mapper.toResource(failedDetail(errorDescriptionId = null), DEFAULT_LOCALE)

        assertEquals("description.internal_server_error", resource.errorDescriptionId)
        assertEquals("An unexpected error occurred.", resource.errorDescription)
        assertEquals("The session passed its expiration date 2026-08-31T10:00.", resource.errorDetails)
    }

    @Test
    fun `toResource - Publish the technical message the flag would have hidden`() {
        val failure = failedDetail()
        // The same failure asked for the way every other surface asks, which is where the flag decides:
        // it answers no technical message at all, and this page overrides it and answers one.
        val onTheErrorPage = localizedErrorMapper.toLocalizedError(
            BusinessException(
                recoverable = false,
                detailsId = detailsId,
                descriptionId = descriptionId,
                values = failure.errorValues.orEmpty()
            ),
            DEFAULT_LOCALE
        )

        assertNull(onTheErrorPage.details)
        assertNotNull(mapper.toResource(failure, DEFAULT_LOCALE).errorDetails)
    }

    @Test
    fun `toResource - Leave both sentences out where this deployment holds no message under the keys`() {
        val resource = mapper.toResource(
            failedDetail(errorDetailsId = "auth.renamed_away", errorDescriptionId = "description.renamed_away"),
            DEFAULT_LOCALE
        )

        assertEquals("auth.renamed_away", resource.errorDetailsId)
        assertEquals("description.renamed_away", resource.errorDescriptionId)
        assertNull(resource.errorDetails)
        assertNull(resource.errorDescription)
    }

    @Test
    fun `toResource - Carry none of the five fields for a session that did not fail`() {
        val resource = mapper.toResource(detail(InteractiveFlowSessionStatus.ONGOING), DEFAULT_LOCALE)

        assertNull(resource.errorDetailsId)
        assertNull(resource.errorDetails)
        assertNull(resource.errorDescriptionId)
        assertNull(resource.errorDescription)
        assertNull(resource.errorValues)
    }

    @Test
    fun `toResource - Publish the type of flow the session runs`() {
        val resource = mapper.toResource(detail(InteractiveFlowSessionStatus.ONGOING), DEFAULT_LOCALE)

        assertEquals("oauth2_authorize", resource.flowType)
    }

    @Test
    fun `toResource - Publish each debug entry of the type with its code, the type it renders as and its value`() {
        val consentedAt = LocalDateTime.of(2026, 8, 31, 9, 31)

        val debug = mapper.toResource(
            detail(
                InteractiveFlowSessionStatus.ONGOING,
                debugInformation = listOf(
                    DebugInformation.Text("client_id", "web-app"),
                    DebugInformation.TextList("requested_scopes", listOf("openid", "profile")),
                    DebugInformation.Date("consented_at", consentedAt),
                    DebugInformation.Presence("state", true),
                    DebugInformation.Text("invitation_id", null)
                )
            ),
            DEFAULT_LOCALE
        ).debug

        assertEquals(
            listOf(
                Triple("client_id", "text", "web-app"),
                Triple("requested_scopes", "text_list", listOf("openid", "profile")),
                Triple("consented_at", "date", consentedAt),
                Triple("state", "presence", true),
                Triple("invitation_id", "text", null)
            ),
            debug.map { Triple(it.code, it.type, it.value) }
        )
    }

    @Test
    fun `toResource - Publish each step in order with its status and what its handler has to say`() {
        val steps = listOf(
            InteractiveFlowStepProgress(
                step = InteractiveFlowStep.SIGN_IN,
                status = InteractiveFlowStepStatus.COMPLETED,
                debugInformation = emptyList()
            ),
            InteractiveFlowStepProgress(
                step = InteractiveFlowStep.CLAIMS,
                status = InteractiveFlowStepStatus.CURRENT,
                debugInformation = listOf(DebugInformation.TextList("missing_claims", listOf("email")))
            ),
            InteractiveFlowStepProgress(
                step = InteractiveFlowStep.CLAIMS_VALIDATION,
                status = InteractiveFlowStepStatus.PENDING,
                debugInformation = emptyList()
            )
        )

        val published = mapper.toResource(
            detail(InteractiveFlowSessionStatus.ONGOING, steps = steps),
            DEFAULT_LOCALE
        ).steps

        assertEquals(
            listOf("sign_in" to "completed", "claims" to "current", "claims_validation" to "pending"),
            published.map { it.step to it.status }
        )
        assertEquals(
            listOf(Triple("missing_claims", "text_list", listOf("email"))),
            published[1].debug.map { Triple(it.code, it.type, it.value) }
        )
    }

    @Test
    fun `toResource - Publish the type of flow of a row and the step it stands at`() {
        val resource = mapper.toResource(summary(currentStep = InteractiveFlowStep.MFA_CHALLENGE))

        assertEquals("oauth2_authorize", resource.flowType)
        assertEquals("mfa_challenge", resource.currentStep)
    }

    @Test
    fun `toResource - Publish no current step for a row standing at none`() {
        val resource = mapper.toResource(summary(currentStep = null))

        assertNull(resource.currentStep)
    }

    private fun summary(currentStep: InteractiveFlowStep?) = InteractiveFlowSessionSummary(
        id = UUID.randomUUID(),
        status = InteractiveFlowSessionStatus.ONGOING,
        flowType = InteractiveFlowType.OAUTH2_AUTHORIZE,
        currentStep = currentStep,
        initiatingClient = null,
        signedUp = false,
        user = null,
        securityContext = null,
        sessionDate = LocalDateTime.of(2026, 8, 31, 9, 30),
        expirationDate = LocalDateTime.of(2026, 8, 31, 10, 0)
    )
}
