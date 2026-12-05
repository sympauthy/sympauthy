package com.sympauthy.business.flow.provider.manager

import com.sympauthy.business.flow.model.InteractiveFlowSession
import com.sympauthy.business.flow.model.OnGoingInteractiveFlowSession
import com.sympauthy.business.flow.provider.mapper.InteractiveFlowSessionProviderMapper
import com.sympauthy.business.flow.provider.model.InteractiveFlowSessionProvider
import com.sympauthy.business.jwt.manager.JwtManager
import com.sympauthy.data.model.flow.provider.InteractiveFlowSessionProviderEntity
import com.sympauthy.data.repository.flow.provider.InteractiveFlowSessionProviderRepository
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.util.*

/**
 * Manager in charge of the third-party provider authorization state attached to an [InteractiveFlowSession].
 * It provides methods to:
 * - store (upsert) the provider the user is authenticating with, generating the OIDC nonce if needed.
 * - fetch the provider record of a session.
 * - reconstruct the full provider nonce JWT from the stored jti.
 */
@Singleton
class InteractiveFlowSessionProviderManager(
    @Inject private val jwtManager: JwtManager,
    @Inject private val providerRepository: InteractiveFlowSessionProviderRepository,
    @Inject private val providerMapper: InteractiveFlowSessionProviderMapper,
) {

    /**
     * Store the third-party provider [providerId] names as the one the user of [session] is authenticating
     * with, upserting the session's provider record.
     *
     * An OIDC provider needs a nonce and [generateNonce] is what asks for one: it is then generated as a
     * signed JWT bound to the session and returned, and the return is null when no nonce was asked for. Only
     * the random part (jti) is stored in the database; the full JWT is reconstructed on callback via
     * [buildProviderNonceOrNull], so this is the only moment a caller can obtain it.
     */
    suspend fun setProvider(
        session: OnGoingInteractiveFlowSession,
        providerId: String,
        generateNonce: Boolean = false
    ): String? {
        val jti = if (generateNonce) UUID.randomUUID() else null
        val entity = InteractiveFlowSessionProviderEntity(
            sessionId = session.id,
            providerId = providerId,
            providerNonceJsonWebTokenId = jti
        )
        if (providerRepository.findBySessionId(session.id) != null) {
            providerRepository.update(entity)
        } else {
            providerRepository.save(entity)
        }

        return jti?.let { buildProviderNonce(session.id, it) }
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
     * Returns null if there is no [provider] record or it carries no nonce jti.
     *
     * Takes the already-fetched record (rather than re-fetching by session) so a caller that also needs the
     * provider record for other checks fetches it once.
     */
    suspend fun buildProviderNonceOrNull(provider: InteractiveFlowSessionProvider?): String? {
        val jti = provider?.providerNonceJsonWebTokenId ?: return null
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
    }
}
