package com.sympauthy.business.consent

import com.sympauthy.business.client.Client
import java.time.LocalDateTime
import java.util.*

/**
 * The type of actor who revoked a consent.
 */
enum class ConsentRevokedBy {
    /** The consent was revoked by the user themselves. */
    USER,

    /** The consent was revoked by an administrator. */
    ADMIN
}

/**
 * A record of the scopes a person has consented to: for an audience, the consent its first-party clients share, or
 * for one third-party client of the audience, a consent of its own. See `docs/design/claims.md`.
 *
 * A person holds at most one active (non-revoked) consent for an audience and, beside it, at most one for each of its
 * third-party clients. A consent is considered active when [revokedAt] is null, and keeps its [id] while it is.
 */
data class Consent(
    /** Unique identifier of the consent, kept while the consent is active. */
    val id: UUID,
    /** Identifier of the user who granted the consent. */
    val userId: UUID,
    /** Identifier of the audience the consent was given in. */
    val audienceId: String,
    /**
     * Identifier of the third-party client this consent was given to, or null for the consent the first-party
     * clients of [audienceId] share.
     */
    val clientId: String?,
    /**
     * Identifier of the client whose authorization last updated the consent. It records who asked, and decides
     * nothing about which clients act under the consent.
     */
    val promptedByClientId: String,
    /** List of scope identifiers the user consented to. */
    val scopes: List<String>,
    /**
     * The scopes of [scopes] the person accepted on the consent page, the others having been consented
     * automatically. A scope automatically consented does not count as consented where the page is asked for.
     */
    val userConsentedScopes: List<String>,
    /** Date and time at which the consent was first given. */
    val consentedAt: LocalDateTime,
    /** Date and time at which an authorization last added a scope to the consent, or the person accepted one. */
    val updatedAt: LocalDateTime,
    /** Date and time at which the consent was revoked, or null if still active. */
    val revokedAt: LocalDateTime?,
    /** Actor who revoked the consent, or null if still active. */
    val revokedBy: ConsentRevokedBy?,
    /** Identifier of the user or admin who revoked the consent, or null if still active. */
    val revokedById: UUID?
) {
    /**
     * Whether [client] acts under this consent: it was given in the client's audience, and to the client itself
     * where it is third-party, or to no client where it is first-party.
     */
    fun isActedUnderBy(client: Client): Boolean =
        audienceId == client.audience.id && clientId == client.consentClientId
}
