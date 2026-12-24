package com.sympauthy.config.audience

import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.audience.AudienceConfigurationProperties.Companion.AUDIENCES_KEY
import com.sympauthy.config.exception.configExceptionOf
import jakarta.inject.Singleton

data class ParsedAudience(
    val id: String?,
    val tokenAudience: String?,
    val signUpEnabled: Boolean?,
    val invitationEnabled: Boolean?,
    val firstPartyConsent: FirstPartyConsent?
)

@Singleton
class AudiencesConfigParser(
    private val parser: ConfigParser
) {
    fun parse(
        ctx: ConfigParsingContext,
        propertiesList: List<AudienceConfigurationProperties>
    ): List<ParsedAudience> {
        if (propertiesList.isEmpty()) {
            ctx.addError(configExceptionOf(AUDIENCES_KEY, "config.audiences.empty"))
            return emptyList()
        }
        return propertiesList.map { properties ->
            parseAudience(ctx, properties)
        }
    }

    private fun parseAudience(
        ctx: ConfigParsingContext,
        properties: AudienceConfigurationProperties
    ): ParsedAudience {
        val subCtx = ctx.child()
        val id = subCtx.parse {
            parser.getStringOrThrow(
                properties,
                "$AUDIENCES_KEY.${properties.id}",
                AudienceConfigurationProperties::id
            )
        }
        val tokenAudience = subCtx.parse {
            parser.getString(
                properties,
                "$AUDIENCES_KEY.${properties.id}.token-audience",
                AudienceConfigurationProperties::tokenAudience
            )
        }
        val signUpEnabled = subCtx.parse {
            parser.getBoolean(
                properties,
                "$AUDIENCES_KEY.${properties.id}.sign-up-enabled",
                AudienceConfigurationProperties::signUpEnabled
            )
        }
        val invitationEnabled = subCtx.parse {
            parser.getBoolean(
                properties,
                "$AUDIENCES_KEY.${properties.id}.invitation-enabled",
                AudienceConfigurationProperties::invitationEnabled
            )
        }
        // Required although it is read once per audience: whether a person is asked before the audience's
        // applications read their data is the operator's to state for each audience, so no value is supplied here.
        val firstPartyConsent = subCtx.parse {
            parser.getEnumOrThrow<AudienceConfigurationProperties, FirstPartyConsent>(
                properties,
                "$AUDIENCES_KEY.${properties.id}.first-party-consent",
                AudienceConfigurationProperties::firstPartyConsent
            )
        }
        ctx.merge(subCtx)
        return ParsedAudience(
            id = id,
            tokenAudience = tokenAudience,
            signUpEnabled = signUpEnabled,
            invitationEnabled = invitationEnabled,
            firstPartyConsent = firstPartyConsent
        )
    }
}
