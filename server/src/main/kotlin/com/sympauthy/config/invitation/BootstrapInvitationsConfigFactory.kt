package com.sympauthy.config.invitation

import com.sympauthy.business.claim.model.EnabledClaim
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.audience.AudiencesConfig
import com.sympauthy.config.audience.DisabledAudiencesConfig
import com.sympauthy.config.audience.EnabledAudiencesConfig
import com.sympauthy.config.claim.ClaimsConfig
import com.sympauthy.config.claim.DisabledClaimsConfig
import com.sympauthy.config.claim.EnabledClaimsConfig
import io.micronaut.context.annotation.Factory
import jakarta.inject.Inject
import jakarta.inject.Singleton

@Factory
class BootstrapInvitationsConfigFactory(
    @Inject private val validator: BootstrapInvitationsConfigValidator,
    @Inject private val uncheckedAudiencesConfig: AudiencesConfig,
    @Inject private val uncheckedClaimsConfig: ClaimsConfig
) {

    @Singleton
    fun provideBootstrapInvitations(
        propertiesList: List<BootstrapInvitationConfigurationProperties>
    ): BootstrapInvitationsConfig {
        if (propertiesList.isEmpty()) {
            return EnabledBootstrapInvitationsConfig(emptyList())
        }
        if (uncheckedAudiencesConfig is DisabledAudiencesConfig) {
            return DisabledBootstrapInvitationsConfig(emptyList())
        }
        if (uncheckedClaimsConfig is DisabledClaimsConfig) {
            return DisabledBootstrapInvitationsConfig(emptyList())
        }
        val audiencesById = (uncheckedAudiencesConfig as EnabledAudiencesConfig)
            .audiences
            .associateBy { it.id }
        val enabledClaims = (uncheckedClaimsConfig as EnabledClaimsConfig)
            .claims
            .filterIsInstance<EnabledClaim>()

        val ctx = ConfigParsingContext()
        val invitations = validator.validate(ctx, propertiesList, audiencesById, enabledClaims)
        return if (ctx.hasErrors) DisabledBootstrapInvitationsConfig(ctx.errors)
        else EnabledBootstrapInvitationsConfig(invitations)
    }
}
