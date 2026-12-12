package com.sympauthy.business.audit

import java.util.*

/**
 * Who made the request behind a recorded change, which the event names as its `actor`, as `docs/design/audit.md`
 * tabulates it.
 */
sealed interface AuditCause {

    /**
     * The account that acted, null where no person did.
     */
    val userId: UUID?

    /**
     * The client that acted, alone or for a person, null where none did.
     */
    val clientId: String?

    /**
     * A person, in the flow, or the person whose own act a revocation or a logout is.
     */
    data class Person(override val userId: UUID) : AuditCause {
        override val clientId: String? get() = null
    }

    /**
     * A person acting through a client: an access token issued for them presented at `/api/v1/user`, the revocation
     * endpoint called for their grant, or a logout their id token asked for.
     */
    data class PersonThroughClient(override val userId: UUID, override val clientId: String) : AuditCause

    /**
     * An administrator, through the administration API.
     */
    data class Administrator(override val userId: UUID) : AuditCause {
        override val clientId: String? get() = null
    }

    /**
     * A client alone: at an endpoint of its own, in a token exchange, or with an act-as token on any surface.
     */
    data class Client(override val clientId: String) : AuditCause {
        override val userId: UUID? get() = null
    }

    /**
     * The server itself: a code replayed, a bootstrap invitation created, or an earlier one revoked at startup.
     */
    data object Server : AuditCause {
        override val userId: UUID? get() = null
        override val clientId: String? get() = null
    }
}
