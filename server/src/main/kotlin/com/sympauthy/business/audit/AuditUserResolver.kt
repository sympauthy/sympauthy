package com.sympauthy.business.audit

import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.mfa.TotpManager
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.EnabledAuthConfig
import jakarta.inject.Inject
import jakarta.inject.Provider
import jakarta.inject.Singleton
import java.util.*

/**
 * Names the accounts, the clients and the server as a recorded event carries them.
 *
 * The claims and the second factors are read through providers: both of their managers record the changes they
 * make, so each would otherwise need this to be built before itself.
 */
@Singleton
class AuditUserResolver(
    @Inject private val collectedClaimManagerProvider: Provider<CollectedClaimManager>,
    @Inject private val totpManagerProvider: Provider<TotpManager>,
    @Inject private val clientManager: ClientManager,
    @Inject private val uncheckedAuthConfig: AuthConfig
) {

    /**
     * The account [userId] as [type]: named by the value of the first claim of `auth.identifier-claims` it holds,
     * or by [typedIdentifier] where one is given, and said to have a second factor where it holds one.
     *
     * An account holding none of the identifier claims, and given no [typedIdentifier], has no name.
     */
    suspend fun resolveUser(userId: UUID, type: AuditUserType, typedIdentifier: String? = null): AuditUser {
        val name = typedIdentifier ?: findIdentifierOrNull(userId)
        return AuditUser(
            uid = userId.toString(),
            name = name,
            type = type,
            hasMfa = totpManagerProvider.get().findEnrolledMethodTypes(userId).isNotEmpty()
        )
    }

    /**
     * The client [clientId] as it acts, named as the configuration names it where it still declares it.
     */
    suspend fun resolveApplication(clientId: String): AuditApplication =
        AuditApplication(uid = clientId, name = findClientNameOrNull(clientId))

    /**
     * What an Authentication event concerning [clientId] signs into or out of: that client, or the server where the
     * event concerns none.
     */
    suspend fun resolveService(clientId: String?): AuditService = if (clientId == null) {
        AuditService(uid = null, name = SERVER_NAME)
    } else {
        AuditService(uid = clientId, name = findClientNameOrNull(clientId))
    }

    /**
     * The actor [cause] names. A caller naming many events at once passes [resolved], in which each account is
     * read once and kept for the next.
     */
    suspend fun resolveActor(cause: AuditCause, resolved: ResolvedUsers? = null): AuditActor = when (cause) {
        is AuditCause.Person -> AuditActor(
            user = resolveUser(cause.userId, AuditUserType.USER, resolved),
            application = null
        )
        is AuditCause.PersonThroughClient -> AuditActor(
            user = resolveUser(cause.userId, AuditUserType.USER, resolved),
            application = resolveApplication(cause.clientId)
        )
        is AuditCause.Administrator -> AuditActor(
            user = resolveUser(cause.userId, AuditUserType.ADMIN, resolved),
            application = null
        )
        is AuditCause.Client -> AuditActor(user = null, application = resolveApplication(cause.clientId))
        AuditCause.Server -> AuditActor(user = null, application = AuditApplication(uid = null, name = SERVER_NAME))
    }

    /**
     * The account [userId] as [type], read once into [resolved] where one is given.
     */
    suspend fun resolveUser(userId: UUID, type: AuditUserType, resolved: ResolvedUsers?): AuditUser =
        resolved?.getOrPut(userId to type) { resolveUser(userId, type) } ?: resolveUser(userId, type)

    private suspend fun findIdentifierOrNull(userId: UUID): String? {
        val order = (uncheckedAuthConfig as? EnabledAuthConfig)?.identifierClaims.orEmpty()
        return collectedClaimManagerProvider.get().findIdentifierByUserId(userId)
            .filter { it.value != null }
            .minByOrNull { order.indexOf(it.claim.id).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }
            ?.value
            ?.toString()
    }

    private suspend fun findClientNameOrNull(clientId: String): String? =
        clientManager.findClientByIdOrNull(clientId)?.displayName

    companion object {
        /**
         * The name the server goes by where it is the service or the actor of an event.
         */
        const val SERVER_NAME = "sympauthy"
    }
}

/**
 * The accounts already named while naming many events at once, by their id and the type they were named as.
 */
typealias ResolvedUsers = MutableMap<Pair<UUID, AuditUserType>, AuditUser>
