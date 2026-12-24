package com.sympauthy.business.flow.type.oauth2authorize

import com.sympauthy.business.authorization.CodeChallengeMethod
import com.sympauthy.business.consent.ConsentedBy
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.oauth2.OAuth2ErrorCode
import com.sympauthy.business.scope.granting.GrantedBy
import com.sympauthy.data.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2AuthorizeEntity
import io.micronaut.http.HttpStatus.INTERNAL_SERVER_ERROR
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Duration
import java.time.LocalDateTime
import java.util.*

class InteractiveFlowSessionTypeOAuth2AuthorizeMapperTest {

    private val mapper = InteractiveFlowSessionTypeOAuth2AuthorizeMapper()

    @Test
    fun `toInteractiveFlowSessionTypeOAuth2Authorize - map all fields`() {
        val sessionId = UUID.randomUUID()
        val invitationId = UUID.randomUUID()
        val consentedAt = LocalDateTime.now().minusMinutes(2)
        val grantedAt = LocalDateTime.now().minusMinutes(1)
        val entity = InteractiveFlowSessionTypeOAuth2AuthorizeEntity(
            sessionId = sessionId,
            clientId = "client",
            redirectUri = "https://client.test/callback",
            requestedScopes = arrayOf("openid", "profile"),
            requestedIdTokenClaims = arrayOf("loyalty_tier"),
            requestedUserinfoClaims = arrayOf("shoe_size"),
            state = "state",
            nonce = "nonce",
            codeChallenge = "challenge",
            codeChallengeMethod = CodeChallengeMethod.S256.value,
            invitationId = invitationId,
            maxAge = 300,
            loginPrompted = true,
            selectAccountPrompted = true,
            consentedScopes = arrayOf("openid"),
            consentedAt = consentedAt,
            consentedBy = ConsentedBy.USER.name,
            grantedScopes = arrayOf("profile"),
            grantedAt = grantedAt,
            grantedBy = GrantedBy.RULE.name,
        )

        val oauth2 = mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity)

        assertEquals(sessionId, oauth2.sessionId)
        assertEquals("client", oauth2.clientId)
        assertEquals("https://client.test/callback", oauth2.redirectUri)
        assertEquals(listOf("openid", "profile"), oauth2.requestedScopes)
        assertEquals(setOf("loyalty_tier"), oauth2.requestedClaims.idTokenClaimIds)
        assertEquals(setOf("shoe_size"), oauth2.requestedClaims.userInfoClaimIds)
        assertEquals("state", oauth2.state)
        assertEquals("nonce", oauth2.nonce)
        assertEquals("challenge", oauth2.codeChallenge)
        assertEquals(CodeChallengeMethod.S256, oauth2.codeChallengeMethod)
        assertEquals(invitationId, oauth2.invitationId)
        assertEquals(Duration.ofSeconds(300), oauth2.maxAge)
        assertTrue(oauth2.loginPrompted)
        assertTrue(oauth2.selectAccountPrompted)
        assertEquals(listOf("openid"), oauth2.consentedScopes)
        assertEquals(consentedAt, oauth2.consentedAt)
        assertEquals(ConsentedBy.USER, oauth2.consentedBy)
        assertEquals(listOf("profile"), oauth2.grantedScopes)
        assertEquals(grantedAt, oauth2.grantedAt)
        assertEquals(GrantedBy.RULE, oauth2.grantedBy)
    }

    @Test
    fun `toInteractiveFlowSessionTypeOAuth2Authorize - map when both PKCE fields are null`() {
        val entity = entity(
            codeChallenge = null,
            codeChallengeMethod = null,
        )

        val oauth2 = mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity)

        assertNull(oauth2.codeChallenge)
        assertNull(oauth2.codeChallengeMethod)
    }

    @Test
    fun `toInteractiveFlowSessionTypeOAuth2Authorize - throw when code challenge has no method`() {
        val entity = entity(
            codeChallenge = "challenge",
            codeChallengeMethod = null,
        )

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity)
        }
        assertEquals("mapper.interactive_flow_session_type_oauth2_authorize.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSessionTypeOAuth2Authorize - throw when method has no code challenge`() {
        val entity = entity(
            codeChallenge = null,
            codeChallengeMethod = CodeChallengeMethod.S256.value,
        )

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity)
        }
        assertEquals("mapper.interactive_flow_session_type_oauth2_authorize.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSessionTypeOAuth2Authorize - throw when method is unknown`() {
        val entity = entity(
            codeChallenge = "challenge",
            codeChallengeMethod = "plain",
        )

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity)
        }
        assertEquals("mapper.interactive_flow_session_type_oauth2_authorize.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSessionTypeOAuth2Authorize - throw when clientId is null`() {
        val entity = entity(clientId = null)

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity)
        }
        assertEquals("mapper.interactive_flow_session_type_oauth2_authorize.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSessionTypeOAuth2Authorize - throw when redirectUri is null`() {
        val entity = entity(redirectUri = null)

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity)
        }
        assertEquals("mapper.interactive_flow_session_type_oauth2_authorize.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSessionTypeOAuth2Authorize - throw when consentedBy is unknown`() {
        val entity = entity(consentedBy = "UNKNOWN")

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity)
        }
        assertEquals("mapper.interactive_flow_session_type_oauth2_authorize.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSessionTypeOAuth2Authorize - throw when grantedBy is unknown`() {
        val entity = entity(grantedBy = "UNKNOWN")

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity)
        }
        assertEquals("mapper.interactive_flow_session_type_oauth2_authorize.invalid_property", exception.detailsId)
        assertEquals(INTERNAL_SERVER_ERROR, exception.recommendedStatus)
    }

    @Test
    fun `toInteractiveFlowSessionTypeOAuth2Authorize - map the error recorded for a refused request`() {
        val result = mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity(requestError = "invalid_scope"))

        assertEquals(OAuth2ErrorCode.INVALID_SCOPE, result.requestError)
    }

    @Test
    fun `toInteractiveFlowSessionTypeOAuth2Authorize - throw when the recorded request error is unknown`() {
        val entity = entity(requestError = "not_an_error")

        val exception = assertThrows<BusinessException> {
            mapper.toInteractiveFlowSessionTypeOAuth2Authorize(entity)
        }
        assertEquals("mapper.interactive_flow_session_type_oauth2_authorize.invalid_property", exception.detailsId)
        assertEquals(mapOf("property" to "requestError"), exception.values)
    }

    private fun entity(
        sessionId: UUID = UUID.randomUUID(),
        consentedBy: String? = null,
        grantedBy: String? = null,
        clientId: String? = "client",
        redirectUri: String? = "https://client.test/callback",
        requestedScopes: Array<String> = arrayOf("openid"),
        codeChallenge: String? = null,
        codeChallengeMethod: String? = null,
        requestError: String? = null,
    ): InteractiveFlowSessionTypeOAuth2AuthorizeEntity {
        return InteractiveFlowSessionTypeOAuth2AuthorizeEntity(
            sessionId = sessionId,
            clientId = clientId,
            redirectUri = redirectUri,
            requestedScopes = requestedScopes,
            codeChallenge = codeChallenge,
            codeChallengeMethod = codeChallengeMethod,
            consentedBy = consentedBy,
            grantedBy = grantedBy,
            requestError = requestError,
        )
    }
}
