# Shared Signals

How this server tells a client's risk platform what happened to the people it serves, as a
transmitter of [OpenID Shared Signals Framework
1.0](https://openid.net/specs/openid-sharedsignals-framework-1_0.html): which events exist, which
clients hear of each, what an event says, where it is pushed, and what a client reads of its stream.
An event is drawn from the change [the audit record](audit.md) holds; the receiver it is pushed to
is [a receiver](receivers.md); how it is delivered once its change commits is
[delivery](delivery.md)'s; the logout token a revoked grant also sends is [the
grants'](grants.md#how-a-client-is-told-a-grant-was-revoked).

## What Shared Signals is for

**A client can ask this server about a person, but is otherwise never told of a change.**
Introspection answers a revoked token when asked, and Back-Channel Logout ends a session without
saying who ended it; a password reset or a second factor removed reaches a client nowhere. A risk
platform a client runs speaks Shared Signals and nothing of this server's own, so this server
pushes it Security Event Tokens — RFC 8417 — carrying the CAEP events it has a cause for.

**This server transmits and does not receive, and delivers by push alone**, RFC 8935: it posts each
event to the endpoint the stream names. Poll delivery, RFC 8936, is not built.

## A client's stream is the configuration's

**A client has at most one stream: the one pushed to the receiver it references that declares the
callback `shared-signals`.** The stream belongs to the client whose sessions and people it reports,
and the receiver is that application's risk platform. Its identifier, `stream_id`, is the client's
id, and so is the `aud` of every event on it. One stream carries every event about the people the
client may hear of.

**A stream is declared, never created by its receiver.** It is what a deployment agrees with a
client, and the configuration is where a deployment says so; Shared Signals makes the management
API optional (§8) and lets a transmitter refuse a receiver creating one with `403` (§8.1.1.1). [The
design FAQ](design-faq.md#is-a-stream-declared-or-created-by-its-receiver) holds the management API
that lost.

**Only one of a client's receivers may declare `shared-signals`.** A stream has one identifier and
its configuration names one endpoint, so two receivers would be two streams under one identifier;
a list declaring it twice is refused where it is written, as a list declaring `authorization` twice
is. [The design FAQ](design-faq.md#is-a-clients-stream-pushed-to-one-receiver-or-to-each) holds the
stream per receiver that lost.

**A receiver referenced by several clients carries one stream per client.** Each event names its
client in `aud`, and the receiver's header authorizes every push to it, which the deployment decided
by pointing several clients at one receiver, [as every receiver credential
is](receivers.md#the-credentials-are-this-servers-not-a-clients). A template may reference such a
receiver, and every client built from it then shares it.

**The receiver declares where its events are pushed, the header authorizing them, and which events
it is sent**, under `receivers.<id>.shared-signals`. The endpoint is the platform's own, not the
receiver's `url`, which is the authorization webhook's; it is an absolute `https` URL with no
fragment, since RFC 8935 §5.3 requires TLS. An event is signed with this server's key, so the
header is how the platform knows the push is one it agreed to take, and nothing proves more. [The
design FAQ](design-faq.md#is-a-stream-declared-on-the-client-or-on-a-receiver) holds the stream
written on the client.

**A receiver is sent every event type this server emits unless it lists some.** A type this server
does not emit, and the verification event, which a client asks for rather than subscribes to, are
refused; so is an empty list. `session-revoked` is refused on a receiver no client referencing it is
allowed `authorization_code`, since only an authorization opens a session to revoke; a receiver
referenced by clients of both kinds is accepted, and sends it only for the clients that open
sessions.

**A receiver declaring `shared-signals` needs `auth.issuer` to be an `https` URL with no path, query
or fragment, and `urls.root` to be `https`.** §7.1 makes the issuer the `iss` of every event and has
every endpoint use TLS, and an issuer with a path would move the discovery document to a location of
its own (§7.2). A lone terminating `/` is no path, since §7.2 drops it before placing the document.

## Which events exist, and who hears of each

**`session-revoked` goes to the client of the grant revoked, and to no other.** It is sent on
exactly the revocations [a logout token is sent
on](grants.md#how-a-client-is-told-a-grant-was-revoked) — an administrator's, a consent revoked, a
password reset, a passkey removed, a replayed code, a logout, the client's own call to the
revocation endpoint — for a
grant carrying `openid` that handed the client an id token, whatever the person's consent is by
then. A client hears of its own sessions; another client's are not its business. A client whose
receivers declare both `backchannel-logout` and `shared-signals` receives both, for each grant. [The
design FAQ](design-faq.md#which-clients-hear-of-a-session-revoked) holds the wider audiences that
lost.

**`credential-change` goes to the stream of every client acting under a consent the person
holds**, when a password reset replaces a password — `credential_type: password`, `change_type:
update` — and when a second factor is enrolled or removed — `change_type: create` or `delete`, under
`credential_type: app` for a TOTP authenticator, `fido2-roaming` for a passkey registered on a
security key or a phone apart from the device, and `fido2-platform` for any other passkey. A client
never learns of an account it was not granted, and a client of one audience never
learns what happened to a person of another. [A password changes only through a
reset](passwords.md#what-this-document-does-not-settle), so a password change, once there is one,
adds its own. A first-party client acts under its audience's consent and a third-party client under
one of its own, as [the consent](consent.md#what-reads-a-consent) says, so a third-party client hears
of a person only where they consented to that client.

**The consents are counted as the change's transaction leaves them**, a consent it wrote itself
included: at an enrolment's confirmation for an account that exists, at its promotion for a
sign-up, and once the flow's completion has written its consent for a reset completed in an
authorization. A sign-up has no consent before its completion writes one, and counting earlier
would tell nobody of the second factor it enrolled. [The design
FAQ](design-faq.md#when-are-the-consents-a-credential-change-goes-by-counted) holds the moments that
lost.

**The RISC events wait for the features that cause them.** `account-disabled` and
`account-enabled` come with disabling an account, `identifier-changed` or
`recovery-information-changed` with changing an identifier, and `account-purged` with deleting an
account a client can observe.

## What an event says

**[The audit record](audit.md) is in charge of sending every Shared Signals event.** Recording a
change is what queues the events drawn from it, in the same call and the same transaction, and no
other code queues one: a change is told to a risk platform exactly when it is recorded, and a change
recorded from a new place is told without its caller knowing streams exist. [The design
FAQ](design-faq.md#who-queues-a-shared-signals-event) holds the callers handing the event on that
lost.

**An event is drawn from the event the record holds for its change.** A `session-revoked` is drawn
from the Logoff of its grant, and a `credential-change` from the Password Reset, or the Enable or
Disable MFA Factors, the change recorded. Its `txn` is the recorded event's
`metadata.correlation_uid`, its `event_timestamp` the recorded `time`, the person's `sub` its
`user.uid`, and a session's `sid` its `session.uid`, so a SIEM and a risk platform read one change
under one identifier.

**`initiating_entity` is read from the recorded `actor`**, through [the record's one table of who
made a change](audit.md#the-actor-is-whoever-made-the-request):

| The recorded actor | `initiating_entity` |
| --- | --- |
| an administrator | `admin` |
| a person, alone or through a client | `user` |
| the server itself | `policy` |
| a client alone | `system` |

A logout and a call to the revocation endpoint are the person's act through the client, so both are
`user`, and so is an enrolment, which the person confirms in the flow whoever started it; a replayed
code is the server enforcing a rule, so `policy`. No `reason_admin` or `reason_user` text is sent.
[The design FAQ](design-faq.md#is-the-revocation-endpoint-user-or-system) holds the readings that
lost.

**A person is named by `iss_sub`**, RFC 9493 §3.2.3, with the `sub` the client already holds for
them in its id tokens and as the `user_id` of `GET /api/v1/client/users`. **A `session-revoked`
names its session with a complex subject**, `user` as above and `session` an `opaque` subject
holding the grant's id, the `sid` of the client's id tokens and logout tokens. **A verification
event names the stream**, `opaque` with its `stream_id`, as §8.1.4.1 requires, and carries the
`state` the client sent and none of the CAEP claims. [The design
FAQ](design-faq.md#which-subject-names-a-person) holds the subject formats that lost.

**An event is a JWT of type `secevent+jwt`, signed with the key id tokens are signed with**,
carrying `iss`, `aud`, `iat`, `jti`, `sub_id`, one event, and `txn` on a CAEP event, with no `sub`
and no `exp`, as §4.1 has it.

**Its claims are fixed when it is written, and it is signed again at each attempt.** Every attempt
delivers the same `jti`, `iat` and `txn`, so a receiver answers a repeat [as it would one it had not
received](https://www.rfc-editor.org/rfc/rfc8935.html#section-2) — where a logout token, whose
client may refuse a repeated `jti`, is signed anew. Each attempt signs with the key current then, so
an event retried after `advanced.jwt.public-alg` changed carries a key `jwks_uri` publishes. [The
design FAQ](design-faq.md#is-a-security-event-token-fixed-when-written-or-at-each-attempt) holds the
two that lost.

## How an event is delivered

**An event is an item of [delivery](delivery.md)**, written in the change's transaction to the
receiver's destination `receiver:<id>`, with every promise delivery makes: it leaves once the change
has committed, at least once, retried while the endpoint is unwell, shared by the instances, in no
order. A poll takes it rather than a nudge, as it takes a logout token.

**How long an event is worth delivering is its type's:**

- a `session-revoked` as long as [the logout token of its
  grant](grants.md#how-a-client-is-told-a-grant-was-revoked);
- a `credential-change` for ever, tried every `advanced.queue.retry.max-delay` until it is
  delivered: it is the one fact a risk platform is there for, and an endpoint that stays down shows
  on its receiver's condition — see [the design
  FAQ](design-faq.md#does-a-credential-change-expire);
- a verification event for ten minutes after it was asked for.

**What the endpoint answers decides whether an event is tried again, as for a logout token:**

| The endpoint | The event | The receiver's condition | `outcome`, `error.type` |
| --- | --- | --- | --- |
| answers `2xx` | delivered | recovers | `success` |
| answers `408`, `429` or `5xx` | retried | degraded | `error`, the status |
| times out | retried | degraded | `error`, `timeout` |
| cannot be reached, or presents a certificate this server does not trust | retried | degraded | `error`, `connection` |
| answers `400`, `401`, `403` or any other `4xx` | given up | degraded | `error`, the status |
| answers `3xx` | given up, not followed | degraded | `error`, the status |

A `400` is RFC 8935 §2.3's answer to an event the receiver cannot accept, and a `401` or a `403`
says the header is wrong. RFC 8935 §4 lets a refusal of credentials be transient where a transmitter
refreshes them; here the header is the configuration's, and each would fail the same way again.

**An attempt waits `advanced.client-events.timeout`, goes through the receiver's breaker, and reads
the stream from the configuration.** An event waiting for a receiver whose endpoint or header
changed goes to the new one; one whose receiver is gone, no longer declares `shared-signals` or
lists its type, or is no longer referenced by its client, and one whose client is gone, is given up
at its next attempt and counted. A verification event is listed by no receiver, and goes to the one
its client asked of.

## What a client reads of its stream

**The stream endpoints are `/api/ssf/stream`, `/api/ssf/status` and `/api/ssf/verify`, and
`/.well-known/ssf-configuration` publishes them.** They carry no version because a receiver finds
them through discovery, [as every protocol prefix is
found](architecture.md#when-a-surface-carries-a-version); their bodies are the specification's.

**They are served only while some client has a stream**, and answer `404` otherwise: the discovery
document would publish a transmitter nobody may use, under an issuer nothing held to §7.1. The
document publishes `spec_version` `1_0`, `issuer`, `jwks_uri`, push as its one delivery method, the
three endpoints, `default_subjects` `ALL` and `authorization_schemes` naming RFC 6749; it publishes
no subject endpoint.

**Each stream endpoint takes the client's own `client_credentials` token carrying the client scope
`ssf:stream:read`, and answers about that client's stream alone**, as §8 requires an authorization
to associate a receiver with its streams. A client comes to hold the scope as it holds any client
scope. A refused token is [challenged as on every token-gated
route](security.md#a-refused-token-is-challenged). [The design
FAQ](design-faq.md#how-are-the-stream-endpoints-gated) holds the gates that lost.

**A client reads its stream's configuration and its status, and asks for a verification event:**

- the configuration read answers, without a `stream_id`, a list holding the client's stream or
  nothing, and with one, that stream — `iss`, `aud`, `events_supported`, `events_requested` and
  `events_delivered`, which are the receiver's events, the push endpoint and
  `min_verification_interval` — and never the header;
- the status read answers `enabled`: nothing pauses a stream, so §8.1.2.1's order for a paused
  stream's events never applies, and delivery's lack of one holds;
- the verification request queues a verification event carrying the `state` it sent, and is
  answered `204`; a `state` longer than 512 characters is answered `400`, since it is stored with
  the event and signed into it at every attempt;
- a `stream_id` naming another client's stream, and a client with no stream, are answered `404`,
  and a status read or a verification request naming none `400`.

**A client asks for a verification event at most once a minute**, counted from the last request
accepted for its stream and held alike by every instance, since a request may reach any of them. A
request inside the minute is answered `429` with the seconds left in `Retry-After`. Each request
makes this server push to the client's receiver, and without the interval a client could have it
push in a loop — see [the design FAQ](design-faq.md#is-the-verification-request-throttled).

**Everything that would change a stream is answered `403`**: creating, updating, replacing or
deleting one, and updating its status. **The subject endpoints are neither published nor served**:
a stream's subjects are every person holding the consent its client acts under, and narrowing them for
one receiver would be state the configuration does not hold.

## What an operator sees

**A receiver's stream reports to the receiver's condition**, which [`/health`
lists](receivers.md#a-receiver-is-one-dependency) under its id, and every attempt is recorded on
`sympauthy.remote_call.duration` under that condition and the operation `push`. Waiting and
given-up events are on [the queue's metrics](telemetry.md#what-an-authorization-server-counts)
under `destination=receiver:<id>` and `kind` `session_revoked`, `credential_change` or
`verification`. The administration API shows, on each receiver of a client declaring
`shared-signals`, its endpoint and its events, and never its header.

## What implements it

**`SecurityEventType` is the authoritative list of the events this server pushes**, with the kind
each is queued and counted under. `Callback.SHARED_SIGNALS` is the callback, and
`ReceiverSharedSignals` what a receiver declares for it; a client's stream receiver is
`Client.sharedSignalsReceiver`.

**`AuditManager` hands every event it records that a stream is told of to `SecurityEventManager`,
which queues it.** A revocation hands `AuditManager.recordLogoffs` the `ToldSession` of each grant
it revokes whose client is told of it — the client, and how long the session is worth telling,
which `GrantManager` measures once for the logout tokens too; a grant it does not name tells
nothing. The consents a `credential-change` goes by are counted at once, unless the change runs
inside `withCredentialChangesHeld`, which `InteractiveFlowEngine` wraps a flow's completion in, and
which counts them once its block has returned. A transaction that records a credential change and
then writes a consent wraps itself the same way: no hook of the transaction runs before its commit
and may still read and write in it. `SecurityEventManager` reads the
consents through their repository, since the consents' manager records events, which queue events
there.

**`QueuedSecurityEvent` holds an event's claims as written, and `SecurityEventTokenGenerator` signs
them at each attempt.** `ReceiverDeliverer`, which delivers every receiver's destination, pushes
them through `SecurityEventClient` and reads the answer as a `DeliveryAttempt`.

**`SharedSignalsStreamManager` answers the stream endpoints**, which `SharedSignalsStreamController`
and `SharedSignalsConfigurationController` serve. The interval between verification events is the
row of `stream_verifications` each client last asked from, written by one conditional statement per
dialect, so two instances asking at once record one request.

## What this document does not settle

**Poll delivery.** RFC 8936 is not built until a receiver needs it.

**The management API and the subject endpoints.** A stream is the configuration's, and no receiver
creates, changes, pauses or narrows one.

**Other events.** CAEP `token-claims-change` and `session-established`, and a provider linked or
unlinked, wait for a receiver asking for them; the RISC events wait for the features causing them.

**Receiving Shared Signals.** This server transmits only.

**The deployment's own security tooling.** It reads [the audit record](audit.md), not a stream.

---

← [How the system works](index.md)
