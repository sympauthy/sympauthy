package com.sympauthy.business.sharedsignals

import com.sympauthy.business.audit.AuditActor
import com.sympauthy.business.audit.AuditUserType
import com.sympauthy.platform.PublishedUnderAnotherName
import java.time.Instant

/**
 * A Security Event Token queued for the stream of the client [clientId], holding every claim it carries, fixed when
 * it was written: every attempt signs the same claims, so a receiver tells a repeat by its [id], as RFC 8935 §2 has
 * it. Nothing in it is signed, since each attempt signs it with the key current then — see
 * `docs/design/shared-signals.md`.
 */
sealed interface QueuedSecurityEvent {
    val type: SecurityEventType
    val clientId: String

    /**
     * Its `jti`.
     */
    val id: String

    /**
     * Its `iat`, the moment it was written.
     */
    val issueDate: Instant
}

/**
 * A CAEP event, caused by a change the record holds: it says who caused the change, and when.
 */
sealed interface QueuedCaepEvent : QueuedSecurityEvent {
    /**
     * Its `txn`, the id of the change that caused it, which every event that change caused shares.
     */
    val transactionId: String

    /**
     * The `sub` of the person it is about.
     */
    val subject: String

    /**
     * Its `event_timestamp`, when the change was made.
     */
    val eventDate: Instant
    val initiatingEntity: InitiatingEntity
}

/**
 * CAEP `session-revoked`: the grant the client knows as [sessionId] was revoked.
 */
data class QueuedSessionRevoked(
    override val clientId: String,
    override val id: String,
    override val issueDate: Instant,
    override val transactionId: String,
    override val subject: String,
    override val eventDate: Instant,
    override val initiatingEntity: InitiatingEntity,
    val sessionId: String
) : QueuedCaepEvent {
    override val type: SecurityEventType get() = SecurityEventType.SESSION_REVOKED
}

/**
 * CAEP `credential-change`: a credential of the person was created, updated or deleted.
 */
data class QueuedCredentialChange(
    override val clientId: String,
    override val id: String,
    override val issueDate: Instant,
    override val transactionId: String,
    override val subject: String,
    override val eventDate: Instant,
    override val initiatingEntity: InitiatingEntity,
    val credentialType: CredentialType,
    val changeType: CredentialChangeType
) : QueuedCaepEvent {
    override val type: SecurityEventType get() = SecurityEventType.CREDENTIAL_CHANGE
}

/**
 * The verification event the client asked for, carrying the [state] it sent, null where it sent none.
 */
data class QueuedVerification(
    override val clientId: String,
    override val id: String,
    override val issueDate: Instant,
    val state: String?
) : QueuedSecurityEvent {
    override val type: SecurityEventType get() = SecurityEventType.VERIFICATION
}

/**
 * Who caused the change a CAEP event reports, its `initiating_entity` as CAEP §2 defines it.
 */
enum class InitiatingEntity {
    ADMIN,
    USER,
    POLICY,
    SYSTEM;

    companion object {
        /**
         * Who [actor], the actor the record names for the change, is to a receiver: an administrator, a person —
         * acting alone or through a client —, the server itself enforcing a policy, or a client acting alone.
         */
        fun of(actor: AuditActor?): InitiatingEntity = when {
            actor?.user?.type == AuditUserType.ADMIN -> ADMIN
            actor?.user != null -> USER
            actor?.application != null && actor.application.uid == null -> POLICY
            else -> SYSTEM
        }
    }
}

/**
 * The kind of credential a `credential-change` names, its `credential_type`.
 */
enum class CredentialType(override val publishedName: String? = null) : PublishedUnderAnotherName {
    PASSWORD,

    /**
     * An authenticator application, which a TOTP second factor lives in.
     */
    APP,

    /**
     * A passkey living in the device it was registered from, or the account that device syncs it with.
     */
    FIDO2_PLATFORM("fido2-platform"),

    /**
     * A passkey living in a security key or a phone the person carries apart from the device.
     */
    FIDO2_ROAMING("fido2-roaming")
}

/**
 * What a `credential-change` did to the credential, its `change_type`.
 */
enum class CredentialChangeType {
    CREATE,
    UPDATE,
    DELETE
}
