package com.sympauthy.business.audit

import java.util.*

/**
 * Who made the request behind a recorded change, which the event names as its `actor`, as `docs/design/audit.md`
 * tabulates it.
 */
sealed interface AuditCause {

    /**
     * A person, in the flow, or the person whose own act a revocation or a logout is.
     */
    data class Person(val userId: UUID) : AuditCause

    /**
     * A person acting through a client: an access token issued for them presented at `/api/v1/user`, the revocation
     * endpoint called for their grant, or a logout their id token asked for.
     */
    data class PersonThroughClient(val userId: UUID, val clientId: String) : AuditCause

    /**
     * An administrator, through the administration API.
     */
    data class Administrator(val userId: UUID) : AuditCause

    /**
     * A client alone: at an endpoint of its own, in a token exchange, or with an act-as token on any surface.
     */
    data class Client(val clientId: String) : AuditCause

    /**
     * The server itself: a code replayed, a bootstrap invitation created, or an earlier one revoked at startup.
     */
    data object Server : AuditCause
}
