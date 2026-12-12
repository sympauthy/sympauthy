package com.sympauthy.business.audit

import com.sympauthy.business.claim.CollectedClaim
import com.sympauthy.business.claim.CollectedClaimManager
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.mfa.PasskeyManager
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
    @Inject private val passkeyManagerProvider: Provider<PasskeyManager>,
    @Inject private val clientManager: ClientManager,
    @Inject private val uncheckedAuthConfig: AuthConfig
) {

    /**
     * The account [userId] as [type]: named by the value of the first claim of `auth.identifier-claims` it holds,
     * or by [typedIdentifier] where one is given, and said to have a second factor where it holds one.
     *
     * An account holding none of the identifier claims, and given no [typedIdentifier], has no name. A caller naming
     * the accounts of one event, or of many at once, passes [resolved]: an account read into it is not read again.
     * One named by a [typedIdentifier] is neither taken from it nor kept in it, since that name is the typing's.
     */
    suspend fun resolveUser(
        userId: UUID,
        type: AuditUserType,
        typedIdentifier: String? = null,
        resolved: ResolvedUsers? = null
    ): AuditUser {
        if (typedIdentifier != null) {
            return AuditUser(uid = userId.toString(), name = typedIdentifier, type = type, hasMfa = hasMfa(userId))
        }
        resolved?.get(userId)?.let { return it.copy(type = type) }
        val user = AuditUser(
            uid = userId.toString(),
            name = chooseIdentifierOrNull(collectedClaimManagerProvider.get().findIdentifierByUserId(userId)),
            type = type,
            hasMfa = hasMfa(userId)
        )
        resolved?.put(userId, user)
        return user
    }

    /**
     * Read the accounts [userIds] into [resolved] all at once, as [resolveUser] would read each, leaving out those
     * it holds already.
     */
    suspend fun resolveUsers(userIds: Collection<UUID>, resolved: ResolvedUsers) {
        val missing = userIds.filterNot(resolved::containsKey).distinct()
        if (missing.isEmpty()) return
        val identifiers = collectedClaimManagerProvider.get().listIdentifierByUserIds(missing)
            .groupBy(CollectedClaim::userId)
        val enrolled = totpManagerProvider.get().findEnrolledUserIds(missing) +
            passkeyManagerProvider.get().findEnrolledUserIds(missing)
        missing.forEach { userId ->
            resolved[userId] = AuditUser(
                uid = userId.toString(),
                name = chooseIdentifierOrNull(identifiers[userId].orEmpty()),
                type = AuditUserType.USER,
                hasMfa = userId in enrolled
            )
        }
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
     * The actor [cause] names, its account read through [resolved] as [resolveUser] reads it.
     */
    suspend fun resolveActor(cause: AuditCause, resolved: ResolvedUsers? = null): AuditActor = when (cause) {
        is AuditCause.Person -> AuditActor(
            user = resolveUser(cause.userId, AuditUserType.USER, resolved = resolved),
            application = null
        )
        is AuditCause.PersonThroughClient -> AuditActor(
            user = resolveUser(cause.userId, AuditUserType.USER, resolved = resolved),
            application = resolveApplication(cause.clientId)
        )
        is AuditCause.Administrator -> AuditActor(
            user = resolveUser(cause.userId, AuditUserType.ADMIN, resolved = resolved),
            application = null
        )
        is AuditCause.Client -> AuditActor(user = null, application = resolveApplication(cause.clientId))
        AuditCause.Server -> AuditActor(user = null, application = AuditApplication(uid = null, name = SERVER_NAME))
    }

    private suspend fun hasMfa(userId: UUID): Boolean =
        totpManagerProvider.get().findEnrolledMethodTypes(userId).isNotEmpty() ||
            passkeyManagerProvider.get().isEnrolled(userId)

    /**
     * The value of the first of [identifiers] in the order `auth.identifier-claims` lists their claims in.
     */
    private fun chooseIdentifierOrNull(identifiers: List<CollectedClaim>): String? {
        val order = (uncheckedAuthConfig as? EnabledAuthConfig)?.identifierClaims.orEmpty()
        return identifiers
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
 * The accounts already read while naming one event, or many at once, by their id.
 */
typealias ResolvedUsers = MutableMap<UUID, AuditUser>
