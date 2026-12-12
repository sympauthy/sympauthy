package com.sympauthy.business.audit

import com.sympauthy.business.securitycontext.ObservedPlace
import com.sympauthy.platform.telemetry.SpanReference
import java.time.LocalDateTime
import java.util.*

/**
 * A security event as the server records it, before it is written as the OCSF 1.9.0 event `docs/design/audit.md`
 * shapes. Which of its attributes an event carries depends on its [activity]'s class, and the mapper writing it
 * leaves out what the class has no place for.
 */
data class AuditEvent(
    /**
     * The event's own id, OCSF's `metadata.uid`, unique and never reused.
     */
    val id: UUID,
    /**
     * The id of the change the event records, OCSF's `metadata.correlation_uid`, shared by every event the change
     * writes.
     */
    val correlationId: UUID,
    val time: LocalDateTime,
    val activity: AuditActivity,
    /**
     * Why the event failed, null where it succeeded.
     */
    val failure: AuditFailure?,
    /**
     * The account the event is about, or the client failing to authenticate. Null for an invitation's event.
     */
    val user: AuditUser?,
    /**
     * Who made the change, null on a failure: nobody has been proven to be anybody there.
     */
    val actor: AuditActor?,
    /**
     * What the person signed in to or out of, on an Authentication event only.
     */
    val service: AuditService? = null,
    val authProtocol: AuditAuthProtocol? = null,
    /**
     * Whether a second factor was proven, on a successful Logon only.
     */
    val isMfa: Boolean? = null,
    /**
     * The second factor an Enable or a Disable MFA Factors changed, and the passkey a Logon used, succeeded or failed.
     * Null on a Logon no passkey took part in.
     */
    val authFactor: AuditAuthFactor? = null,
    /**
     * The grant a Logon or an Account Switch opened, or a Logoff revoked.
     */
    val sessionId: UUID? = null,
    /**
     * The scopes an Assign or a Remove Privileges added or revoked.
     */
    val privileges: List<String>? = null,
    /**
     * The invitation an Entity Management event is about.
     */
    val invitationId: UUID? = null,
    /**
     * What an Update changed, never the values it wrote.
     */
    val changes: AuditUserChanges? = null,
    /**
     * Where the request behind the event came from, null where none lay behind it.
     */
    val place: ObservedPlace?,
    /**
     * The trace and span of the request behind the event, null where none lay behind it.
     */
    val trace: SpanReference?
)

/**
 * Why a recorded event failed, and the OCSF `status_detail` saying so where one does.
 */
enum class AuditFailure(val statusDetail: String?) {
    /**
     * A wrong password, a wrong second factor, a wrong reset code or a client's wrong secret.
     */
    INVALID_CREDENTIALS("INVALID_CREDENTIALS"),

    /**
     * A sign-in refused because the account is not enabled.
     */
    ACCOUNT_DISABLED("ACCOUNT_DISABLED"),

    /**
     * Any other failure, a provider identity resolving to another account among them, which carries no detail.
     */
    OTHER(null)
}

/**
 * An account, an administrator's or a client failing to authenticate, as OCSF's `user` names it.
 *
 * [name] is the value of the first identifier claim an account holds, null where it holds none; [hasMfa] whether
 * it has a second factor, null for a client.
 */
data class AuditUser(
    val uid: String,
    val name: String?,
    val type: AuditUserType,
    val hasMfa: Boolean?
)

enum class AuditUserType(val typeId: Int, val typeName: String) {
    USER(1, "User"),
    ADMIN(2, "Admin"),
    SERVICE(4, "Service")
}

/**
 * A client, or the server itself, as OCSF's `application` names one acting.
 */
data class AuditApplication(
    val uid: String?,
    val name: String?
)

/**
 * Who made a change, as OCSF's `actor`: a person, an application, or both where a person acted through a client.
 */
data class AuditActor(
    val user: AuditUser?,
    val application: AuditApplication?
)

/**
 * What an Authentication event concerns, as OCSF's `service`: a client, or the server where it concerns none.
 */
data class AuditService(
    val uid: String?,
    val name: String?
)

/**
 * A kind of second factor, as OCSF's `auth_factors` names it: its `factor_type_id` and `factor_type`, and whether it
 * is a time-based one-time password.
 */
enum class AuditAuthFactor(val factorTypeId: Int, val factorType: String, val isTotp: Boolean?) {
    /**
     * A TOTP authenticator, which OCSF counts as an OTP.
     */
    OTP(7, "OTP", true),

    /**
     * A passkey.
     */
    WEBAUTHN(10, "WebAuthn", null)
}

enum class AuditAuthProtocol(val protocolId: Int, val protocolName: String) {
    UNKNOWN(0, "Unknown"),
    OPENID(4, "OpenID"),
    OAUTH2(6, "OAUTH 2.0")
}

/**
 * What a User Management / Update changed, carried in OCSF's `unmapped`: the ids of the claims it changed and of
 * those a validation code proved, and the provider it linked or unlinked.
 */
data class AuditUserChanges(
    val claimsChanged: List<String> = emptyList(),
    val claimsValidated: List<String> = emptyList(),
    val providerLinked: String? = null,
    val providerUnlinked: String? = null
) {
    val isEmpty: Boolean
        get() = claimsChanged.isEmpty() && claimsValidated.isEmpty() && providerLinked == null &&
            providerUnlinked == null
}
