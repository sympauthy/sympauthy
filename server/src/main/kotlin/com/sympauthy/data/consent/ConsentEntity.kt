package com.sympauthy.data.consent

import io.micronaut.data.annotation.GeneratedValue
import io.micronaut.data.annotation.Id
import io.micronaut.data.annotation.MappedEntity
import io.micronaut.serde.annotation.Serdeable
import java.time.LocalDateTime
import java.util.*

@Serdeable
@MappedEntity("consents")
class ConsentEntity(
    val userId: UUID,
    val audienceId: String,
    /**
     * The third-party client this consent was given to, or null for the consent the audience's first-party clients
     * share.
     */
    val clientId: String?,
    val promptedByClientId: String,
    val scopes: Array<String>,
    /**
     * The scopes of [scopes] the person accepted on the consent page; the others were consented automatically.
     */
    val userConsentedScopes: Array<String>,
    /** When the consent was first given. Never rewritten: a consent keeps its row while it is active. */
    val consentedAt: LocalDateTime,
    val updatedAt: LocalDateTime,
    val revokedAt: LocalDateTime? = null,
    val revokedBy: String? = null,
    val revokedById: UUID? = null
) {
    @Id
    @GeneratedValue
    var id: UUID? = null
}
