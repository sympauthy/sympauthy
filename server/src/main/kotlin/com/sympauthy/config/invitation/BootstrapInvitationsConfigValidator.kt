package com.sympauthy.config.invitation

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.claim.EnabledClaim
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.invitation.BootstrapInvitationConfigurationProperties.Companion.INVITATIONS_KEY
import com.sympauthy.config.resolveAudience
import jakarta.inject.Singleton

@Singleton
class BootstrapInvitationsConfigValidator {

    fun validate(
        ctx: ConfigParsingContext,
        propertiesList: List<BootstrapInvitationConfigurationProperties>,
        audiencesById: Map<String, Audience>,
        enabledClaims: List<EnabledClaim>
    ): List<BootstrapInvitation> {
        return propertiesList.mapNotNull { properties ->
            validateInvitation(ctx, properties, audiencesById, enabledClaims)
        }
    }

    private fun validateInvitation(
        ctx: ConfigParsingContext,
        properties: BootstrapInvitationConfigurationProperties,
        audiencesById: Map<String, Audience>,
        enabledClaims: List<EnabledClaim>
    ): BootstrapInvitation? {
        val subCtx = ctx.child()
        val configKeyPrefix = "$INVITATIONS_KEY.${properties.id}"

        val audienceId = properties.audience
        val audience = if (audienceId.isNullOrBlank()) {
            subCtx.addError(
                configExceptionOf(
                    "$configKeyPrefix.audience",
                    "config.missing"
                )
            )
            null
        } else {
            resolveAudience(
                subCtx, audienceId, audiencesById,
                "$configKeyPrefix.audience",
                "config.bootstrap_invitation.audience.not_found"
            )
        }
        // Asked here rather than left to the manager, which would refuse it inside the listener creating these at
        // service-ready, once the deployment had already reported itself healthy.
        if (audience != null && !audience.invitationEnabled) {
            subCtx.addError(
                configExceptionOf(
                    "$configKeyPrefix.audience",
                    "config.bootstrap_invitation.audience.invitation_disabled",
                    "audience" to audience.id
                )
            )
        }

        val resolvedClaims = resolveClaimKeys(subCtx, configKeyPrefix, properties.claims, enabledClaims, audienceId)
        val lockedClaims = resolveLockedClaims(subCtx, configKeyPrefix, properties.lockedClaims, resolvedClaims)

        ctx.merge(subCtx)
        if (subCtx.hasErrors || audience == null) return null

        return BootstrapInvitation(
            id = properties.id,
            audience = audience,
            urlTemplate = properties.urlTemplate,
            claims = resolvedClaims,
            lockedClaims = lockedClaims,
            note = properties.note
        )
    }

    /**
     * Resolve claim keys from the config map against the actual claim definitions, and refuse a claim
     * [audienceId] does not have.
     *
     * Micronaut normalizes map keys in configuration properties (e.g. `is_sympauthy_admin` becomes
     * `is-sympauthy-admin`), but claim IDs from `@EachProperty("claims")` preserve the raw YAML key.
     * This method matches normalized keys to canonical claim IDs by comparing their normalized forms.
     *
     * The audience is the restriction [com.sympauthy.business.invitation.InvitationManager] holds
     * every invitation to, asked here so that it is a startup error beside the others: left to the manager it
     * would throw inside the listener creating these at service-ready, once the deployment had already
     * reported itself healthy.
     *
     * [audienceId] is absent only when the invitation named none, which is an error of its own; the claims are
     * resolved regardless, so one startup tells the operator about both.
     */
    private fun resolveClaimKeys(
        ctx: ConfigParsingContext,
        configKeyPrefix: String,
        configClaims: Map<String, String>?,
        enabledClaims: List<EnabledClaim>,
        audienceId: String?
    ): Map<String, String>? {
        if (configClaims.isNullOrEmpty()) return configClaims
        val resolved = mutableMapOf<String, String>()
        for ((configKey, value) in configClaims) {
            val normalizedConfigKey = normalize(configKey)
            val matchingClaim = enabledClaims.firstOrNull { normalize(it.id) == normalizedConfigKey }
            if (matchingClaim == null) {
                ctx.addError(
                    configExceptionOf(
                        "$configKeyPrefix.claims.$configKey",
                        "config.bootstrap_invitation.unknown_claim",
                        "claim" to configKey
                    )
                )
            } else if (!audienceId.isNullOrBlank() && !matchingClaim.belongsToAudience(audienceId)) {
                ctx.addError(
                    configExceptionOf(
                        "$configKeyPrefix.claims.$configKey",
                        "config.bootstrap_invitation.claim_of_another_audience",
                        "claim" to configKey,
                        "claimAudience" to matchingClaim.audienceId.orEmpty(),
                        "audience" to audienceId
                    )
                )
            } else {
                resolved[matchingClaim.id] = value
            }
        }
        return resolved.ifEmpty { null }
    }

    /**
     * Resolve each entry of [configLockedClaims] to the canonical ID of the claim of [resolvedClaims] it names,
     * matched the way [resolveClaimKeys] matches a key of `claims` to a claim, and refuse one naming a claim
     * the invitation does not pre-assign a value to: absent from [resolvedClaims], or present with a blank
     * value there.
     *
     * A claim of `claims` [resolveClaimKeys] refused is absent from [resolvedClaims], so locking it is reported
     * beside its own error rather than instead of it.
     */
    private fun resolveLockedClaims(
        ctx: ConfigParsingContext,
        configKeyPrefix: String,
        configLockedClaims: List<String>?,
        resolvedClaims: Map<String, String>?
    ): List<String> {
        if (configLockedClaims.isNullOrEmpty()) return emptyList()
        return configLockedClaims.mapIndexedNotNull { index, configKey ->
            val normalizedConfigKey = normalize(configKey)
            val matchingClaimId = resolvedClaims
                ?.filterValues { it.isNotBlank() }
                ?.keys
                ?.firstOrNull { normalize(it) == normalizedConfigKey }
            if (matchingClaimId == null) {
                ctx.addError(
                    configExceptionOf(
                        "$configKeyPrefix.locked-claims[$index]",
                        "config.bootstrap_invitation.locked_claim_not_assigned",
                        "claim" to configKey
                    )
                )
            }
            matchingClaimId
        }.distinct()
    }

    private fun normalize(key: String): String = key.replace('_', '-').lowercase()
}
