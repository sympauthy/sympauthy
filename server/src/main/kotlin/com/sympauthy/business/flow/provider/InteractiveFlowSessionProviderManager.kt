package com.sympauthy.business.flow.provider

import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.OnGoingInteractiveFlowSession
import com.sympauthy.business.jwt.JwtManager
import com.sympauthy.data.flow.provider.InteractiveFlowSessionProviderEntity
import com.sympauthy.data.flow.provider.InteractiveFlowSessionProviderRepository
import com.sympauthy.platform.random.RandomGenerator
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.time.LocalDateTime
import java.util.*

/**
 * Manager in charge of the third-party provider authorization state attached to an [InteractiveFlowSession].
 * It provides methods to:
 * - store (upsert) the provider the user is authenticating with, generating its PKCE code verifier and the OIDC
 *   nonce if needed.
 * - fetch the provider record of a session.
 * - reconstruct the full provider nonce JWT from the stored jti.
 */
@Singleton
class InteractiveFlowSessionProviderManager(
    @Inject private val jwtManager: JwtManager,
    @Inject private val providerRepository: InteractiveFlowSessionProviderRepository,
    @Inject private val providerMapper: InteractiveFlowSessionProviderMapper,
    @Inject private val randomGenerator: RandomGenerator,
) {

    /**
     * Store the third-party provider [providerId] names as the one the person of [session] is authenticating
     * with, sent to it now, upserting the session's provider record, and return the record.
     *
     * Every record holds a fresh PKCE code verifier, since every provider is sent a challenge. An OIDC provider needs
     * a nonce as well, and [generateNonce] is what asks for one: only its random part (jti) is stored, and the full
     * JWT is rebuilt from the record with [buildProviderNonceOrNull].
     */
    suspend fun setProvider(
        session: OnGoingInteractiveFlowSession,
        providerId: String,
        generateNonce: Boolean = false
    ): InteractiveFlowSessionProvider {
        val entity = InteractiveFlowSessionProviderEntity(
            sessionId = session.id,
            providerId = providerId,
            providerNonceJsonWebTokenId = if (generateNonce) UUID.randomUUID() else null,
            providerCodeVerifier = generateCodeVerifier(),
            redirectDate = LocalDateTime.now()
        )
        val stored = if (providerRepository.findBySessionId(session.id) != null) {
            providerRepository.update(entity)
        } else {
            providerRepository.save(entity)
        }
        return providerMapper.toInteractiveFlowSessionProvider(stored)
    }

    /**
     * Generate a PKCE code verifier of [CODE_VERIFIER_LENGTH] random bytes, base64url-encoded without padding into
     * the 43 characters RFC 7636 §4.1 recommends.
     */
    private fun generateCodeVerifier(): String {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(randomGenerator.generate(CODE_VERIFIER_LENGTH))
    }

    /**
     * Return the [InteractiveFlowSessionProvider] record attached to the [session], or null if the user is
     * not authenticating through a third-party provider.
     */
    suspend fun fetchProviderOrNull(session: InteractiveFlowSession): InteractiveFlowSessionProvider? {
        return providerRepository.findBySessionId(session.id)
            ?.let(providerMapper::toInteractiveFlowSessionProvider)
    }

    /**
     * Reconstruct the full provider nonce JWT from the [provider] record's stored jti.
     * Returns null if the [provider] record carries no nonce jti.
     *
     * Takes the already-fetched record (rather than re-fetching by session) so a caller that also needs the
     * provider record for other checks fetches it once.
     */
    suspend fun buildProviderNonceOrNull(provider: InteractiveFlowSessionProvider): String? {
        val jti = provider.providerNonceJsonWebTokenId ?: return null
        return buildProviderNonce(provider.sessionId, jti)
    }

    private suspend fun buildProviderNonce(sessionId: UUID, jti: UUID): String {
        return jwtManager.create(PROVIDER_NONCE_KEY_NAME) {
            subject(sessionId.toString())
            jwtID(jti.toString())
        }
    }

    companion object {
        /**
         * Name of the cryptographic key used to sign the provider nonce.
         */
        const val PROVIDER_NONCE_KEY_NAME = "provider_nonce"

        /**
         * Number of random bytes a PKCE code verifier is made of.
         */
        const val CODE_VERIFIER_LENGTH = 32
    }
}
