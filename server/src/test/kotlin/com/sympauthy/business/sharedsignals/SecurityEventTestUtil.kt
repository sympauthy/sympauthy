package com.sympauthy.business.sharedsignals

import com.sympauthy.business.audience.Audience
import com.sympauthy.business.audience.FirstPartyConsent
import com.sympauthy.business.audit.AuditActivity
import com.sympauthy.business.audit.AuditActor
import com.sympauthy.business.audit.AuditApplication
import com.sympauthy.business.audit.AuditEvent
import com.sympauthy.business.audit.AuditUser
import com.sympauthy.business.audit.AuditUserType
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientKind
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.receiver.Receiver
import com.sympauthy.business.receiver.ReceiverSharedSignals
import java.net.URI
import java.time.LocalDateTime
import java.util.*

fun streamReceiverOf(
    id: String = "risk",
    events: Set<SecurityEventType> = SecurityEventType.subscribableTypes.toSet(),
    authorizationHeader: String? = "Bearer secret"
) = Receiver(
    id = id,
    sharedSignals = ReceiverSharedSignals(
        endpoint = URI.create("https://$id.example.com/ssf/events"),
        authorizationHeader = authorizationHeader,
        events = events
    )
)

fun clientOf(
    id: String = "my-app",
    audienceId: String = "default",
    receivers: List<Receiver> = emptyList()
) = Client(
    id = id,
    secret = "secret",
    audience = Audience(id = audienceId, tokenAudience = audienceId, firstPartyConsent = FirstPartyConsent.AUTOMATIC),
    allowedGrantTypes = setOf(GrantType.AUTHORIZATION_CODE),
    authorizationFlow = null,
    receivers = receivers,
    kind = ClientKind.FIRST_PARTY
)

fun recordedEventOf(
    activity: AuditActivity,
    userId: UUID,
    actor: AuditActor = AuditActor(user = AuditUser(userId.toString(), null, AuditUserType.USER, false), null),
    sessionId: UUID? = null,
    correlationId: UUID = UUID.randomUUID(),
    time: LocalDateTime = LocalDateTime.of(2026, 12, 11, 10, 0)
) = AuditEvent(
    id = UUID.randomUUID(),
    correlationId = correlationId,
    time = time,
    activity = activity,
    failure = null,
    user = AuditUser(uid = userId.toString(), name = null, type = AuditUserType.USER, hasMfa = false),
    actor = actor,
    sessionId = sessionId,
    place = null,
    trace = null
)

fun administratorActor() = AuditActor(
    user = AuditUser(uid = UUID.randomUUID().toString(), name = "admin", type = AuditUserType.ADMIN, hasMfa = true),
    application = null
)

fun serverActor() = AuditActor(user = null, application = AuditApplication(uid = null, name = "sympauthy"))
