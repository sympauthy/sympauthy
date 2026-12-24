package com.sympauthy.business.invitation

import com.sympauthy.business.consent.ConsentManager
import com.sympauthy.config.ConfigReadiness
import com.sympauthy.config.invitation.BootstrapInvitation
import com.sympauthy.config.invitation.BootstrapInvitationsConfig
import com.sympauthy.config.invitation.EnabledBootstrapInvitationsConfig
import com.sympauthy.config.invitation.orThrow
import com.sympauthy.platform.log.loggerForClass
import io.micronaut.context.event.ApplicationEventListener
import io.micronaut.discovery.event.ServiceReadyEvent
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Creates bootstrap invitations defined in YAML configuration at application startup.
 *
 * Nothing is created on a deployment whose configuration has errors: it asks [ConfigReadiness] first, as
 * `docs/standards/config-layer-code-standard.md` has all startup work do. A token minted there would be
 * revoked by the startup that fixes the configuration, and its audience may not even exist.
 *
 * For each configured bootstrap invitation:
 * - Checks if any user has already consented for the configured audience.
 * - If no consents exist: creates the invitation and logs the raw token (or the URL from `url-template`).
 * - If consents exist: skips — someone already registered, the bootstrap invitation is no longer needed.
 *
 * On each startup where an invitation is (re)created, a new token is generated and the previous invitation of
 * its key is revoked, along with any pending bootstrap invitation of its audience under a key the configuration
 * no longer declares for that audience. Bootstrap invitations declared for one audience under different keys
 * each keep their own token. The operator must use the token from the latest startup log.
 */
@Singleton
class BootstrapInvitationManager(
    @Inject private val bootstrapInvitationsConfig: BootstrapInvitationsConfig,
    @Inject private val configReadiness: ConfigReadiness,
    @Inject private val invitationManager: InvitationManager,
    @Inject private val consentManager: ConsentManager
) : ApplicationEventListener<ServiceReadyEvent> {

    private val logger = loggerForClass()

    /**
     * Whether this deployment configured no bootstrap invitation at all.
     *
     * An empty section, rather than one whose errors readiness is reporting: there is nothing to create,
     * and the skip below would be a line about a feature the operator never asked for.
     */
    private val noInvitationConfigured: Boolean
        get() = (bootstrapInvitationsConfig as? EnabledBootstrapInvitationsConfig)?.invitations?.isEmpty() == true

    override fun onApplicationEvent(event: ServiceReadyEvent) {
        if (noInvitationConfigured) return

        runBlocking {
            launch {
                if (configReadiness.getConfigurationErrors().isNotEmpty()) {
                    logger.warn {
                        "Bootstrap invitations: skipping — the configuration has errors and this server " +
                                "reports itself unready. No invitation was created and none was revoked. " +
                                "Fix the errors reported at startup and restart to obtain a token."
                    }
                    return@launch
                }
                val invitations = bootstrapInvitationsConfig.orThrow().invitations
                invitations.forEach { invitation ->
                    processBootstrapInvitation(invitation, invitations)
                }
            }
        }
    }

    @Suppress("MaxLineLength")
    private suspend fun processBootstrapInvitation(
        bootstrapInvitation: BootstrapInvitation,
        configuredInvitations: List<BootstrapInvitation>
    ) {
        val audience = bootstrapInvitation.audience
        // The audience's own consent alone: a person who consented only to a third-party client of the audience has
        // not consented to it.
        val existingConsents = consentManager.findActiveConsentsByAudience(audience.id)
        if (existingConsents.isNotEmpty()) {
            logger.info {
                "Bootstrap invitation '${bootstrapInvitation.id}': skipping — " +
                        "${existingConsents.size} user(s) already consented for audience '${audience.id}'."
            }
            return
        }

        revokePreviousBootstrapInvitations(bootstrapInvitation, configuredInvitations)

        val (_, rawToken) = invitationManager.createInvitation(
            audience = audience,
            claims = bootstrapInvitation.claims,
            lockedClaims = bootstrapInvitation.lockedClaims,
            note = bootstrapInvitation.note ?: "Bootstrap invitation '${bootstrapInvitation.id}'",
            expiresAt = null,
            createdBy = InvitationActor.Bootstrap(bootstrapInvitation.id)
        )

        // The integration tests read the token back out of the container log, through the testcontainers
        // library's getBootstrapInvitationToken. The format of the two lines below is its contract.
        //
        // An accepted deviation from the logging standard: the line carries a credential, and the console
        // is the only place an operator is handed it. Being INFO, it also goes through the queue, which may
        // drop it under load or at shutdown (`docs/design/logging.md`); the operator who misses it restarts
        // the server, which revokes it and writes a new one.
        val urlTemplate = bootstrapInvitation.urlTemplate
        if (urlTemplate != null) {
            val url = urlTemplate.replace("{token}", rawToken)
            logger.info {
                "Bootstrap invitation '${bootstrapInvitation.id}' created for audience '${audience.id}'. " +
                        "Registration URL: $url"
            }
        } else {
            logger.info {
                "Bootstrap invitation '${bootstrapInvitation.id}' created for audience '${audience.id}'. " +
                        "Token: $rawToken"
            }
        }
    }

    /**
     * Revoke the pending bootstrap invitations of the audience of [bootstrapInvitation] that it replaces, each
     * recorded as revoked by [bootstrapInvitation]: the ones of its own key, and the ones of a key none of
     * [configuredInvitations] declares for that audience any longer.
     *
     * One of another key still declared for the audience is left alone. That key replaces its own, and may have
     * done so earlier in this same startup, its token already logged.
     */
    private suspend fun revokePreviousBootstrapInvitations(
        bootstrapInvitation: BootstrapInvitation,
        configuredInvitations: List<BootstrapInvitation>
    ) {
        val audienceId = bootstrapInvitation.audience.id
        val otherKeys = configuredInvitations
            .filter { it.audience.id == audienceId && it.id != bootstrapInvitation.id }
            .map(BootstrapInvitation::id)
            .toSet()
        val replacedInvitations = invitationManager.findByAudienceId(audienceId).filter {
            val createdBy = it.createdBy
            it.status == InvitationStatus.PENDING &&
                createdBy is InvitationActor.Bootstrap &&
                createdBy.key !in otherKeys
        }
        for (invitation in replacedInvitations) {
            invitationManager.revokeInvitation(invitation, InvitationActor.Bootstrap(bootstrapInvitation.id))
        }
    }
}
