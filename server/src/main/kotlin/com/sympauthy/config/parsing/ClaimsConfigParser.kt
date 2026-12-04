package com.sympauthy.config.parsing

import com.sympauthy.business.claim.model.ClaimDataType
import com.sympauthy.business.claim.model.ClaimDataType.*
import com.sympauthy.business.claim.model.ClaimGroup
import com.sympauthy.business.claim.model.ClaimKind
import com.sympauthy.business.claim.model.ClaimPublicationPlace
import com.sympauthy.business.claim.model.DeclaredClaimGroup
import com.sympauthy.business.claim.model.GeneratedOpenIdConnectClaim
import com.sympauthy.business.claim.model.Language
import com.sympauthy.business.claim.model.StandardClaimGroup
import com.sympauthy.config.ConfigParser
import com.sympauthy.config.ConfigParsingContext
import com.sympauthy.config.exception.configExceptionOf
import com.sympauthy.config.model.ClaimTemplate
import com.sympauthy.config.properties.ClaimConfigurationProperties
import com.sympauthy.config.properties.ClaimConfigurationProperties.Companion.CLAIMS_KEY
import com.sympauthy.config.properties.ClaimTemplateConfigurationProperties.Companion.TEMPLATES_CLAIMS_KEY
import jakarta.inject.Inject
import jakarta.inject.Singleton

/**
 * Micronaut normalizes property keys to kebab-case (e.g. `preferred_username` becomes `preferred-username`).
 * OpenID claim IDs use underscores. This function normalizes the Micronaut key back to match the OpenID ID.
 */
internal fun String.normalizeClaimId() = replace('-', '_')

/**
 * Convert each of the [values] into the place it names, recording an error against the entry's own
 * index for every one that names none. [key] is the property the entries were written under — a
 * claim's or a template's, and either of the two lists a claim names places in.
 *
 * Returns null where [values] is null — nothing written, which falls through to whatever a template offers.
 * An entry-less list is a claim naming no channel, which does not.
 */
internal fun parsePublishedIn(
    ctx: ConfigParsingContext,
    parser: ConfigParser,
    values: List<String>?,
    key: String
): Set<ClaimPublicationPlace>? = values
    ?.mapIndexedNotNull { index, value ->
        ctx.parse { parser.convertToEnum<ClaimPublicationPlace>("$key[$index]", value) }
    }
    ?.toSet()

/**
 * The group [value] names: the [StandardClaimGroup] whose identifier it is, else the [DeclaredClaimGroup] it
 * declares. [key] is the property it was written under, a claim's or a template's.
 *
 * Throws `config.claim.group.blank` where [value] is blank, which names no group a claim could be shown in,
 * and `config.claim.group.invalid` where it is not spelled as [GROUP_ID] spells a group.
 */
internal fun parseGroup(key: String, value: String): ClaimGroup {
    val standardGroups = "standardGroups" to StandardClaimGroup.entries.joinToString(", ") { it.id }
    if (value.isBlank()) throw configExceptionOf(key, "config.claim.group.blank", standardGroups)
    if (!GROUP_ID.matches(value)) {
        throw configExceptionOf(key, "config.claim.group.invalid", "group" to value, standardGroups)
    }
    return StandardClaimGroup.entries.firstOrNull { it.id == value } ?: DeclaredClaimGroup(value)
}

/**
 * How a group is spelled: lowercase words of letters and digits joined by an underscore, as the standard claims are.
 *
 * A capital would make two groups differ only by case, which the collections a group is filtered on do
 * not tell apart, and a comma would split it in an `in` filter. It is also the identifier
 * `claim-groups.<id>.name` is read under.
 */
private val GROUP_ID = Regex("[a-z0-9]+(_[a-z0-9]+)*")

data class ParsedClaim(
    val id: String,
    val enabled: Boolean,
    val dataType: ClaimDataType?,
    val group: ClaimGroup?,
    val required: Boolean,
    val generated: Boolean,
    val verifiedId: String?,
    val kind: ClaimKind?,
    val audienceId: String?,
    val allowedValues: List<Any>?,
    /**
     * The `max-size` the claim declares, else the one its template offers, and null where neither does —
     * which is not yet the cap: a type holding values to one supplies it where the file says nothing.
     */
    val maxSize: Int?,
    val publishedIn: Set<ClaimPublicationPlace>,
    val publishedInWhenRequested: Set<ClaimPublicationPlace>,
    val acl: ParsedClaimAcl
)

@Singleton
class ClaimsConfigParser(
    @Inject private val parser: ConfigParser,
    @Inject private val claimAclParser: ClaimAclParser
) {
    fun parse(
        ctx: ConfigParsingContext,
        propertiesList: List<ClaimConfigurationProperties>,
        templates: Map<String, ClaimTemplate>
    ): List<ParsedClaim> {
        val generatedClaims = GeneratedOpenIdConnectClaim.entries.map(::parseGeneratedClaim)

        // A template several claims name is converted once per type rather than once per claim, so that a
        // mistake in one is reported once instead of once for every claim that inherits it.
        val inheritedAllowedValues = mutableMapOf<Pair<String, ClaimDataType>, List<Any>?>()

        val configurableClaims = propertiesList.mapNotNull { properties ->
            val normalizedId = properties.id.normalizeClaimId()
            if (normalizedId in GeneratedOpenIdConnectClaim.ids) return@mapNotNull null
            parseClaim(ctx, properties, templates, inheritedAllowedValues)
        }

        return generatedClaims + configurableClaims
    }

    /**
     * The claim [generatedClaim] describes, which a deployment's file has no part in.
     *
     * Nothing is read off `claims.<id>` here, not even the template it might name: every key that
     * section accepts is refused by [com.sympauthy.config.validation.ClaimsConfigValidator], so there
     * is nothing to resolve and nothing to fall back to.
     */
    private fun parseGeneratedClaim(generatedClaim: GeneratedOpenIdConnectClaim): ParsedClaim {
        return ParsedClaim(
            id = generatedClaim.id,
            enabled = true,
            dataType = generatedClaim.dataType,
            group = generatedClaim.group,
            required = false,
            generated = true,
            verifiedId = generatedClaim.verifiedId,
            // Neither kind: a generated claim is computed rather than collected and written by nobody,
            // so there is no writer for a kind to name.
            kind = null,
            audienceId = null,
            allowedValues = null,
            maxSize = null,
            // The places the claim already reaches, recorded rather than configured
            // (`docs/design/claims.md`): no place reads a generated claim out of the collected
            // claims, so no `published-in` written here could move one.
            publishedIn = generatedClaim.publishedIn,
            // No channel opens on request either, for the same reason: a client naming one of these in a
            // `claims` parameter is naming a value the channel computes rather than one it filters.
            publishedInWhenRequested = emptySet(),
            acl = ParsedClaimAcl.NONE
        )
    }

    private fun parseClaim(
        ctx: ConfigParsingContext,
        properties: ClaimConfigurationProperties,
        templates: Map<String, ClaimTemplate>,
        inheritedAllowedValues: MutableMap<Pair<String, ClaimDataType>, List<Any>?>
    ): ParsedClaim? {
        val claimId = properties.id.normalizeClaimId()
        val configKeyPrefix = "$CLAIMS_KEY.$claimId"
        val template = resolveTemplate(ctx, properties, templates, configKeyPrefix, claimId)

        val dataType: ClaimDataType? = ctx.parse {
            parser.getEnumOrThrow(properties, "$configKeyPrefix.type") { properties.type }
        }
        if (dataType == null) return null

        val enabled = ctx.parse {
            parser.getBoolean(properties, "$configKeyPrefix.enabled", ClaimConfigurationProperties::enabled)
        } ?: template?.enabled ?: true

        val required = ctx.parse {
            parser.getBoolean(properties, "$configKeyPrefix.required", ClaimConfigurationProperties::required)
        } ?: template?.required ?: false

        val kind = resolveKind(ctx, properties, template, configKeyPrefix, claimId)

        val group = ctx.parse {
            properties.group?.let { parseGroup("$configKeyPrefix.group", it) }
        } ?: template?.group

        val audienceId = properties.audience ?: template?.audienceId

        val declaredAllowedValues = properties.allowedValues
        val allowedValues = if (declaredAllowedValues != null) {
            parseAllowedValues(ctx, declaredAllowedValues, "$configKeyPrefix.allowed-values", dataType)
        } else if (template != null) {
            inheritedAllowedValues.getOrPut(template.id to dataType) {
                parseAllowedValues(
                    ctx, template.allowedValues, "$TEMPLATES_CLAIMS_KEY.${template.id}.allowed-values", dataType
                )
            }
        } else null

        val maxSize = ctx.parse {
            parser.getInt(properties, "$configKeyPrefix.max-size", ClaimConfigurationProperties::maxSize)
        } ?: template?.maxSize

        // No place, for a claim and a template naming none: `docs/design/claims.md` says why the
        // default is silence.
        val publishedIn = parsePublishedIn(ctx, parser, properties.publishedIn, "$configKeyPrefix.published-in")
            ?: template?.publishedIn
            ?: emptySet()

        // The same silence, and the same fall-through to a template.
        val publishedInWhenRequested = parsePublishedIn(
            ctx, parser, properties.publishedInWhenRequested, "$configKeyPrefix.published-in-when-requested"
        ) ?: template?.publishedInWhenRequested ?: emptySet()

        val acl = claimAclParser.parseAcl(properties.acl, template)

        return ParsedClaim(
            id = claimId,
            enabled = enabled,
            dataType = dataType,
            group = group,
            required = required,
            generated = false,
            verifiedId = properties.verifiedId,
            kind = kind,
            audienceId = audienceId,
            allowedValues = allowedValues,
            maxSize = maxSize,
            publishedIn = publishedIn,
            publishedInWhenRequested = publishedInWhenRequested,
            acl = acl
        )
    }

    /**
     * Who the claim's value belongs to: what the claim declares, else what its [template] offers, and null
     * where neither does — which is recorded as an error against `claims.<id>.kind` rather than answered.
     *
     * Nothing chains past the one template a claim names, and `docs/design/claims.md` says why the
     * server picks no kind of its own.
     *
     * A kind the claim declares and this layer cannot read answers null without reading the template,
     * because a claim is then refused for the value it wrote rather than held to one its file does not
     * contain. A claim naming a template that does not resolve is left alone too: that is refused where
     * the name is, and the kind the template would have carried is unknowable until the name is
     * corrected.
     */
    private fun resolveKind(
        ctx: ConfigParsingContext,
        properties: ClaimConfigurationProperties,
        template: ClaimTemplate?,
        configKeyPrefix: String,
        claimId: String
    ): ClaimKind? {
        val declared = properties.kind
        if (declared != null) {
            return ctx.parse { parser.convertToEnum<ClaimKind>("$configKeyPrefix.kind", declared) }
        }
        val inherited = template?.kind
        if (inherited != null) return inherited
        if (properties.template != null && template == null) return null
        ctx.addError(
            configExceptionOf("$configKeyPrefix.kind", "config.claim.kind.missing", "claim" to claimId)
        )
        return null
    }

    /**
     * Convert each of the [values] into the primitive the claim's [type] is exchanged as, recording an error
     * against [key] for every entry that cannot be. Returns null when [values] is null, and otherwise the
     * entries that converted.
     *
     * [values] may be the ones a claim declares or the ones it inherits from a template, and [key]
     * names whichever of the two they are written under. A template's entries are converted under
     * the type of the claim naming it, so the same template can convert for one type and fail for
     * another.
     *
     * An entry of a [LOCALE] claim is held as its canonical tag, which is what a value submitted for the
     * claim is cleaned to before it is compared against them.
     */
    internal fun parseAllowedValues(
        ctx: ConfigParsingContext,
        values: List<Any>?,
        key: String,
        type: ClaimDataType
    ): List<Any>? {
        return values?.mapIndexedNotNull { index, value ->
            val itemKey = "$key[$index]"
            ctx.parse {
                when (type) {
                    BOOLEAN -> parser.getBoolean(value, itemKey) { it }
                    NUMBER -> parser.getLong(value, itemKey) { it }
                    DATE, EMAIL, PHONE_NUMBER, STRING, TIMEZONE ->
                        parser.getString(value, itemKey) { it }
                    LOCALE -> parseAllowedLocale(value, itemKey)
                    // Not converted, because a JSON claim may hold no allowed values at all and the validator
                    // refuses the key; converting first would report the entry instead of the key.
                    JSON -> value
                }
            }
        }
    }

    /**
     * The BCP 47 language tag [value] spells, in its canonical form, or throws
     * `config.claim.allowed_values.invalid_locale` against [key] where it spells none: a language nobody
     * could pick, offered by the list the flow draws from the claim.
     */
    private fun parseAllowedLocale(value: Any, key: String): String {
        val text = value.toString()
        return Language.parseOrNull(text)?.tag ?: throw configExceptionOf(
            key,
            "config.claim.allowed_values.invalid_locale",
            "value" to text
        )
    }

    /**
     * The template [properties] names, or null where it names none or names one that does not exist —
     * which is recorded as an error against `claims.<id>.template`, listing what it could have named.
     *
     * There is no template a claim falls back to (`docs/design/claims.md`): a claim naming none is
     * read from its own keys alone.
     */
    private fun resolveTemplate(
        ctx: ConfigParsingContext,
        properties: ClaimConfigurationProperties,
        templates: Map<String, ClaimTemplate>,
        configKeyPrefix: String,
        claimId: String
    ): ClaimTemplate? {
        val templateName = properties.template ?: return null
        val template = templates[templateName]
        if (template == null) {
            ctx.addError(
                configExceptionOf(
                    "$configKeyPrefix.template",
                    "config.claim.template.not_found",
                    "template" to templateName,
                    "claim" to claimId,
                    "availableTemplates" to templates.keys.joinToString(", ")
                )
            )
        }
        return template
    }
}
