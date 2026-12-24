# The audit record

The record of the server's security events: the sign-ins it refused and accepted, the grants it
revoked, the consents, passwords, second factors, claims and provider links that changed, and the
invitations created and revoked. This document holds which events are recorded and which are not,
the OCSF event each is written as, who an event names as its actor and where it says the request
came from, how long the record keeps one, how each reaches the deployment's SIEM through its
collector, and how an administrator reads it back. How an item is delivered after its change commits
is [delivery](delivery.md)'s; the collector, its condition and the keys naming it are
[telemetry](telemetry.md)'s; where a request is believed to come from is [the security
context](security-context.md)'s.

## What the record is for

**The rows say what an account is now, and the record says what happened to it.** A grant's row
keeps its cause only until the collecting job deletes it, and no row holds a refused sign-in, a
second factor removed or a claim changed. The record answers what an operator is asked after the
fact: which accounts were tried, from where and how often, who revoked a grant or removed a factor,
and when.

**The record is always written.** No key turns it off: a security record a configuration can
silence is not one. [The design FAQ](design-faq.md#can-a-deployment-turn-the-record-off) holds the
switches that lost.

**The copy in the SIEM is what a deployment trusts.** Whoever can write this server's database can
rewrite its record too, so a deployment that needs to trust it reads the copy the export delivered,
out of that reach. The export is therefore at least once and retried, never dropped under pressure.

## An event is an OCSF 1.9.0 event, and nothing else

**The record holds each event as the [OCSF 1.9.0](https://schema.ocsf.io/1.9.0/) event it is**, of
the classes as OCSF defines them with no profile applied: `metadata.profiles` is empty, and
`metadata.version` says `1.9.0`. There is no catalogue of event codes of this server's own, and no
message per event; an event is named by its class and its activity, and a SIEM reads it without a
parser written for this server. [The design
FAQ](design-faq.md#is-an-event-ocsf-or-a-catalogue-of-the-servers-own) holds the catalogue that
lost.

**Moving to a later OCSF version is a change to the server, not to its configuration.** An
operator's rules read a stable shape until a release says otherwise.

**An event carries every attribute OCSF requires or recommends for its class that the server knows
a value for, except two that would carry a person's data the record leaves out**: `updated_user`,
which would hold the new values of the claims an Update changed, and an invitation's
`entity.email`. An optional attribute is carried only where this document names it.

**Every event carries:**

- `metadata.product` — `SympAuthy`, as name and vendor, and the server's version;
  `metadata.version`; and `metadata.uid`, the event's own id, by which a SIEM drops an event it
  received twice;
- `metadata.correlation_uid`, the id of the change: every event one change writes carries the same
  one — the Password Reset, Logon and Logoffs of one reset, the Create, Update, Enable MFA Factors
  and Logon of one sign-up, the Logoffs of one administrator's request;
- `time`, the moment the event was written;
- `severity_id` Informational for a success and Low for a failure, with `status_id` saying which;
- each `_id` it carries with its caption beside it, as OCSF pairs them;
- on a failure, `status_detail` — `INVALID_CREDENTIALS` for a wrong password, second factor, reset
  code or client secret, `ACCOUNT_DISABLED` for an account that is not enabled — and no `actor`;
- otherwise its `actor`, [as below](#the-actor-is-whoever-made-the-request);
- `src_endpoint` and `http_request.user_agent`, where a request lies behind it.

**`message` and `status_code` are left empty**, since OCSF fills them from a source's own text and
codes and this server has neither. The other recommended attributes — `logon_type_id`, `is_remote`,
`dst_endpoint`, `certificate`, `observables`, `timezone_offset`, `comment`, `entity_result`,
`updated_entity`, `policies`, `iam_roles`, `resources` — have no value here that OCSF's definitions
fit.

**A person is a `user`**: `uid` the account's id, `name` the value of the first claim of
`auth.identifier-claims` the account holds, `type_id` User, and `has_mfa`. Which claim a sign-in
matched is [not remembered](identifier-claims.md#the-set-a-deployment-declares), so every event
names the account by that same claim — except a failed sign-in by identifier and password, which
names it by the identifier as typed. An administrator acting is a `user` too, with `type_id` Admin.
A client is a `user` only where OCSF requires one and no person is concerned, a client failing to
authenticate: `uid` its `client_id`, `type_id` Service. `user.name` is the one identifier carried,
because it is what a SIEM matches sign-ins on.

**Each class carries what it has a place for:**

- **Authentication** carries `service`, the client the event concerns — or `sympauthy` where it
  concerns none — and `auth_protocol_id`: OpenID for a sign-in whose authorization asked for
  `openid` and for the Logoff of a grant carrying it, OAuth 2.0 for the others, an Account Switch
  and a client failing to authenticate, Unknown for a sign-in with no authorization behind it. A
  Logon carries `is_mfa`, `auth_factors` a WebAuthn factor where a passkey took part, and `session`
  the grant it opened where it opened one; an Account Switch
  carries `session` the act-as grant it opened and `account_switch_type_id` Impersonate; a Logoff
  carries `session` the grant revoked. `session.uid` is the grant's id, the `sid` the client's id
  tokens and logout tokens carry, so a SIEM names a session as the client does.
- **User Management** carries `user`, the account the change is about; `privileges`, the scopes, on
  an Assign or a Remove Privileges; `auth_factors` on an Enable or a Disable MFA Factors, an OTP
  factor for a TOTP authenticator and a WebAuthn factor for a passkey. An Update carries in `unmapped` the ids of the claims it changed, of the claims a
  validation code proved, and of the provider linked or unlinked, each only when it holds
  something. It never carries a value.
- **Entity Management** carries `entity`, the invitation: its id, `type` `invitation`, `type_id`
  Other.

## Which events are recorded

**The events below are recorded, and no others.** OCSF gives each its shape, not the selection, and
[the design FAQ](design-faq.md#which-changes-are-recorded) holds the selections that lost.

| What happens | OCSF class / activity |
| --- | --- |
| A sign-in completes — by password, passkey or provider, with or without a second factor, a re-authentication included | Authentication / Logon, succeeded |
| A sign-in against an account is refused: a wrong password, a passkey the server holds that does not verify, an account not enabled, a wrong second factor, or a re-authentication through a provider whose identity resolves to another account or to none | Authentication / Logon, failed |
| A client fails to authenticate at the token, revocation or introspection endpoint, naming a configured client | Authentication / Logon, failed |
| A token exchange opens an act-as grant | Authentication / Account Switch |
| A grant a person is behind is revoked, by whichever cause, and an act-as grant revoked however it is reached | Authentication / Logoff |
| An authorization adds scopes the person had not consented to, or the person accepts on the consent page a scope consented automatically — to an audience or to a third-party client | User Management / Assign Privileges |
| An administrator revokes a consent, an audience's or a third-party client's | User Management / Remove Privileges |
| A password reset completes | User Management / Password Reset |
| A reset code is refused for an account: a wrong code, or a right one for an account no longer enabled | User Management / Password Reset, failed |
| A second factor is enrolled or removed | User Management / Enable or Disable MFA Factors |
| An account is created — a sign-up, a first sign-in through a provider, an invitation accepted | User Management / Create |
| A claim's value changes, a claim is proven by a validation code, or a provider is linked or unlinked | User Management / Update |
| An invitation is created | Entity Management / Create |
| An invitation is revoked | Entity Management / Deactivate |

**An invitation revoked is a Deactivate**, since the invitation is kept, revoked, and OCSF's Delete
would say the row is gone.

**A grant with no person behind it records nothing when it is revoked**, as its token records
nothing when it is issued: its Logoff would pair with nothing. An act-as grant names the person it
acts as, and its Logoff pairs with its Account Switch.

**A provider's own answer is never a refused sign-in.** Whatever `error` it redirects back with, a
provider that cannot be reached, a code its token endpoint refuses and an id token that fails its
check say nothing of the account's credentials; recorded, a provider's outage would read in a SIEM
as a run against every account re-authenticating meanwhile. A provider identity that resolves to
another account, or to none, is a failed Logon against the account the session named: somebody
proved an identity that is not that account's. [The design
FAQ](design-faq.md#is-a-providers-error-a-refused-sign-in) holds the reading that lost.

**An Update is one per write.** A write setting several claims names them all in one event, and a
write leaving every value as it was records nothing; a provider's claims refreshed at a sign-in are
the provider's data read again, and record nothing either.

**A sign-up records its account as it completes.** What a sign-up writes before it completes belongs
to an account that does not exist yet, so its Create, its one Update — the claims the person gave
it, the claims a validation code proved, the provider it linked — and its Enable MFA Factors are
written when [the account is promoted](provisional-user.md#becoming-an-account), beside its Logon.
The claims a provider supplied are its data and are not named. A sign-up abandoned records nothing.

**A change somebody starts and the person completes is recorded when it completes.** An
administrator starting an enrolment, or a client starting a provider link, records nothing; the
enrolment or the link is recorded when the person finishes it in the flow, as the person's act.

**A consent is recorded only where it widens or is revoked.** An authorization granting nothing new
records nothing, or every sign-in would read as a consent given again. A scope held automatically
that the person accepts on the consent page widens it, since the person gave it for the first time.

**The record is in charge of telling a client's risk platform, through [OpenID Shared
Signals](shared-signals.md).** Recording a Logoff of a grant carrying `openid`, a Password Reset, or
an Enable or Disable MFA Factors queues the Shared Signals events drawn from it, under its
correlation id and its actor, in the same call and the same transaction, and nothing else queues
one: a change is told exactly when it is recorded.

**No order is promised between the events of one change**, since they share its transaction and
[delivery](delivery.md) promises none.

**What is not recorded:**

- **a refresh**, which says nothing new about the account and is the volume that would bury the
  rest;
- **a read**: introspection and `/userinfo` change nothing;
- **an authorization code exchanged and a `client_credentials` token issued**: OCSF defines its
  ticket activities for Kerberos, and an exchange adds nothing to its sign-in's Logon and grant;
- **a refusal that is a client's bug or an ordinary answer, not a guess**: an exchange refused, a
  claim write refused, a confirmation declined, a sign-up whose identifier is taken, a completion
  refused because the password was replaced, a refusal by the authorization webhook;
- **a sign-in against an identifier no account has** —
  [below](#a-failed-sign-in-is-recorded-only-against-an-account);
- **a person leaving a flow**: a departure is not a security event.

## A sign-in is recorded once it completes

**A successful Logon is written when the flow completes**, so `is_mfa` says whether a second factor
was proven, and its `session` is the grant the sign-in opened. A sign-in with a passkey is one that
proved its second factor, so its `is_mfa` is true. A Logon carries `auth_factors` wherever a passkey
was used: to sign in, to re-authenticate, or to answer the second factor of a password or provider
sign-in; every other Logon carries none. A re-authentication whose flow opens
no grant — one guarding a provider link — carries no `session`, and no Logoff follows it. An
abandoned sign-in records nothing.

**It carries the place the credential was proven at**, which is the place [the security
context](security-context.md#what-is-kept-and-for-how-long) records against the person, rather than
the request that happened to complete the flow. A failed Logon carries the place of the request
refused.

**A failed Logon is written when its step refuses, and names the account the session was signing
into**: for a re-authentication, the account the session already named. It carries no `actor`,
because whoever sent the request has not been proven to be anybody; neither does any other failure.
A failed Logon for a refused passkey carries the WebAuthn factor, so the record says which method was
refused, and no `is_mfa`, as no failed Logon does.

## A failed sign-in is recorded only against an account

**A sign-in refused for an identifier no account has records nothing**, and is left to [the sign-in
metric](telemetry.md#what-an-authorization-server-counts), which already shows how large a guessing
run is. Recording it would keep an identifier that names nobody, against the security context's
[nothing unidentified is kept](security-context.md#what-is-kept-and-for-how-long). A passkey the
server does not hold records nothing either, wherever it is refused, and neither does a passkey of
another account that verified at a re-authentication, as another account's correct password does
not.

**A guess against an account writes one event each.** [Nothing limits password
attempts](security.md#what-this-document-does-not-settle), so a run against one account writes as
many events as it makes guesses: that is what the record is for. [The design
FAQ](design-faq.md#which-refusals-are-recorded) holds the refusals left out.

**An account that is not enabled is refused as `ACCOUNT_DISABLED` without its password being
checked.** The account is refused either way, and the record says why.

**A client failing to authenticate is recorded only when it names a configured client and sends a
secret.** A request with no credentials, or one naming no client, names nobody.

## The actor is whoever made the request

| Who made the request | `actor` |
| --- | --- |
| A person, in the flow | `actor.user`, the person |
| A client presenting an access token issued for a person, at `/api/v1/user` | `actor.user` the person, and `actor.application` the client |
| An administrator | `actor.user`, the administrator's account |
| A client at an endpoint of its own, in a token exchange, or with an act-as token on any surface | `actor.application`, the client |
| The revocation endpoint, for a grant a person is behind | `actor.user` the grant's person, and `actor.application` the client calling it |
| A logout | `actor.user` the grant's person, and `actor.application` the client whose id token asked for it |
| The server itself — a code replayed, a bootstrap invitation created, or an earlier one revoked at startup | `actor.application`, `sympauthy` |

**A logout and a call to the revocation endpoint are the person's act through the client**: [a
revocation is almost always the person signing out through the
client](grants.md#how-a-revocation-reaches-a-grant), and a logout is the person signing out.

**A revocation's actor is read from the cause the grant records**, through the same table: an
administrator's revocation names the administrator, a revoked consent's grants name whoever revoked
the consent, a replayed code names the server, a password reset the person whose password it reset.
An act-as grant was opened by its client, so its Logoff names the client alone when the client
revoked it or the grant it was exchanged from.

## Where a request came from

**The address is `src_endpoint.ip`, the user agent `http_request.user_agent`, and the location
`src_endpoint.location`**, as [the security context](security-context.md) read them under the
deployment's trust model. The location carries the country, the region's code and the city, and
not the region's name, the time zone, the postal code or the coordinates. An event with no request
behind it — a bootstrap invitation created at startup — carries none.

**The record keeps its own copy.** The security context's places are merged per person and expire
on their own retention, and the record has to stand on its own once they have. [The design
FAQ](design-faq.md#does-the-record-point-at-the-security-contexts-places-or-copy-them) holds the
reference that lost.

**The record keeps the trace and the span of the request beside each event**, outside its OCSF
body, for the log record exporting it, so that an operator reads the application's log lines for
that request beside it. They replace a request id and a flow session id, which would lead to the
same lines by means of the server's own — see [the design
FAQ](design-faq.md#how-does-an-event-say-which-request-it-came-from).

## An event is written in the transaction of the change it records

**Whoever makes the change writes the event inside its transaction**, as [delivery](delivery.md) has
every item written: a change that rolls back takes its event with it, and one that commits keeps it,
whatever happens to the process afterwards. A failure, which changes nothing, is written in a
transaction of its own, which the refusal that follows does not roll back. [The design
FAQ](design-faq.md#is-an-event-published-after-the-commit-or-written-in-its-transaction) holds the
publication after the commit that lost.

**An administrator revoking many grants writes a Logoff for each inside that transaction**, which
it holds the longer for, as a revocation already holds it for its logout tokens.

**How the record is stored is not a contract.** The administration API reads it through [the
collection](#an-administrator-reads-the-record-as-a-collection) and nothing else, and the SIEM reads
the copy the export delivered.

## The record is kept for `audit.retention`

**An event older than `audit.retention` is deleted**, because it holds addresses and identifiers,
which are personal data kept no longer than they are read for. The deletion is a job run every
fifteen minutes under a job lease, like the other cleaners, and counted on
`sympauthy.job.deletions`.

## An administrator reads the record as a collection

**`GET /api/v1/admin/audit-events` lists the events the record still holds**, under
`admin:audit:read`, as [every collection does](../standards/collection-standard.md). It answers a
deployment with no SIEM, and an administrator without access to one, the questions the record is
kept for: which accounts were tried, from where and how often, and who revoked a grant or removed a
factor.

**Under that scope alone, an event is read in full**, the identifiers of the people it names and the
address it came from included. Reading the record is reading whose accounts were tried and from
where, so requiring `admin:users:read` as well would leave a reader unable to answer the question it
is read for, as [the grants
decided](design-faq.md#how-does-a-grant-name-the-person-it-was-opened-for).

**An event is listed in the server's own format, with OCSF's codes.** An administrator is not
expected to read OCSF, so an item is a summary — what happened, how it ended, what it is about, who
acted, the client it concerns and the address — and every code it carries is OCSF's: its type is the
class and the activity [the export names its log records
by](#each-event-reaches-the-siem-through-the-collector), without `ocsf.`, its status OCSF's status
and its reason the event's `status_detail`. The list adds a format, not a vocabulary — see [the
design FAQ](design-faq.md#is-a-listed-event-ocsf-or-the-servers-own-format).

**A person an event names is read as they are now.** The record holds one identifier per person,
without the claim it belongs to, so a person is read from their account and embedded as [a grant
embeds the person it was opened
for](design-faq.md#how-does-a-grant-name-the-person-it-was-opened-for). An account whose address
changed since a refused sign-in shows its new address against it — see [the design
FAQ](design-faq.md#is-a-person-in-a-listed-event-read-as-recorded-or-as-they-are-now).

**An actor is named by its account's id beside the account embedded**, so an event whose account can
no longer be read keeps who acted, and a person acting through a client never reads as the client
acting alone.

**`user` filters on the account an event is about, and `client` on any client it names** — the one
it is about, the one that acted and the one it concerns. An administrator who acted is not matched
by `user`. `q` matches the identifier claims of the account an event is about, the clients it names,
its address and its id; neither the address nor the id is a filter.

**The collection keeps the standard's order, oldest first.** A console reading newest first asks
for `sort=-time` beside an upper bound on `time` fixed when the list loads, so events written while
an administrator turns pages fall outside the bound rather than pushing rows from one page onto the
next — see [the design
FAQ](design-faq.md#does-the-security-event-collection-read-newest-first).

**The collection publishes `audit.retention` as how long it keeps an event**, under [the `time` a
collection of events publishes](../standards/collection-standard.md#the-capability-document), so a
console draws the time range it offers without a configuration scope. A bound older than the
retention is not refused: it answers what the record still holds.

## Each event reaches the SIEM through the collector

**While telemetry exports logs, every event is also an item of [delivery](delivery.md)**, of the
`collector` destination and the `audit` kind, written in the same transaction as the event, with
every promise delivery makes: it leaves once the change has committed, at least once, retried while
the collector cannot take it, shared between the instances, in no order. Telemetry exports logs
while `micronaut.otel.enabled` is true and `otel.logs.exporter` names `otlp`.

**An event written while the export is off is never sent**, even once it is turned on: the record
holds it, and the SIEM receives what happened from then on. **An item queued before the export is
turned off waits**, as [a destination that stops delivering keeps its
items](delivery.md#an-item-is-tried-until-it-goes-through-or-expires), and is given up only if it
expires first — see [the design
FAQ](design-faq.md#what-becomes-of-an-event-queued-when-the-export-is-turned-off).

**An item expires at `audit.retention`**, when its event is gone from the record too. Its expiry is
counted, and written at DEBUG, as every expiry is: the collector's condition already reports the
outage it expired in.

**The item carries the event itself, with its trace and span**, so its export never depends on the
record still holding the event, which the retention job deletes first where a deployment lowers
`audit.retention`.

**No attempt is made as the change commits.** A poll takes each item, since an event reaching a SIEM
seconds later loses nothing. An instance exports at most `advanced.queue.batch-size` of them every
`advanced.queue.poll-interval`.

### Each event leaves in an export of its own

**Each attempt exports one event as one log record**, so an export that fails leaves that item alone
to be retried, and a record the collector refuses holds back no other. [The design
FAQ](design-faq.md#is-an-event-exported-on-its-own-or-with-every-event-a-poll-took) holds the
grouping that lost.

**The record is sent by an OTLP exporter of its own**, copied from the one the SDK builds for its
own logs, and so reaching the collector the operational logs reach with the same endpoint, headers,
timeout, compression, certificates and retries. Handed to the SDK's own log pipeline, the event
would wait in a queue that drops it under pressure — see [the design
FAQ](design-faq.md#is-the-record-exported-through-the-sdks-log-pipeline). Where the SDK builds no
OTLP log exporter, none is copied, and the record's items wait as they do while the export is off.

**Every answer of the collector is the SDK's to read.** An export the SDK reports failed is retried
until its item expires, and a partial success that rejects the record is a success to the SDK: the
record is lost to the SIEM, though not to the record.

**Each log record carries one OCSF event:**

- its event name is `ocsf.` followed by the class's and the activity's names in lower case, their
  words joined by underscores — `ocsf.authentication.logon`,
  `ocsf.user_management.enable_mfa_factors`;
- its body is the OCSF event, as a structured value;
- its severity is `INFO` for an Informational event and `WARN` for a Low one, and its timestamp is
  the event's `time`;
- its resource is the SDK's, naming the instance that exported it, which need not be the one that
  served the request;
- it carries the trace and span of the request the event came from, where there was one;
- its instrumentation scope is `com.sympauthy.audit`, which a collector routes on to send the record
  apart from the operational logs.

**A collector forwards it to a SIEM through whichever exporter the operator runs** — syslog, Splunk
HEC, Elasticsearch, Azure Monitor — none of which shapes OCSF itself, which is why the server does.

**The export reports to [the collector's condition](telemetry.md#when-the-collector-does-not-answer)
as a signal of its own.** A failed export degrades it, and it recovers only once every signal whose
last export failed has exported again, this one included. A failed export of the record is retried
rather than lost, so the recovery line's count of what an outage lost leaves it out. An operator
also sees a backlog on [the queue's metrics](telemetry.md#what-an-authorization-server-counts) under
`destination` `collector` and `kind` `audit`.

## What implements it

**`AuditManager` is where every event is written**, in `business.audit`, one method per kind of
event, called by the manager making the change from inside its transaction. It writes the event to
`audit_events` as its OCSF document, and queues it for the collector where the export is on.
`AuditEventMapper` writes that document, and `AuditActivity` is the authority on the classes and
activities recorded. A method recording a change a stream is told of hands the event it wrote to
`SecurityEventManager`, which queues the Shared Signals events drawn from it.

**`AuditCause` is the actor table**, and the one place a cause becomes an `actor`. A change whose
manager knows who made it passes the cause; a revocation's is read from the cause its grant records.

**Where the request came from, and its trace, are read off the request the change is made under**,
the way a span reads them, rather than handed down from the route through every manager a recorded
change passes. A manager stays callable without a request, and an event written outside one carries
neither. A successful Logon reads its place from the session's proven place instead.

**The correlation id is the transaction's**, drawn by its first event and dropped once its
connection closes, so every event one change writes shares it without a parameter naming it.

**`AuditEventCollectionManager` reads the record for the administration API**, and its criteria
reach the database: the record is written on every refused guess and kept for `audit.retention`, so
reading all of it to answer a page would cost what the record holds rather than what the page shows
— see [the design
FAQ](design-faq.md#is-the-security-event-collection-read-in-memory-as-the-others-are).
`audit_events` copies out of each event the columns it is filtered and searched on, written by
`AuditEventMapper` with the document, and `RecordedAuditEventMapper` reads an event back.

**`AuditDeliverer` delivers the `collector` destination's items** through `AuditRecordExporter`, in
`platform.telemetry`, which holds the exporter copied from the SDK's and builds each log record. The
retention job is `CleanExpiredAuditEventCron`, handing the sweep to `AuditEventCleaner`.

## What this document does not settle

**An event's own page.** Reading one event by its id, with its OCSF document, its location, its user
agent and the events of the same change, is a feature of its own, and so is a filter on who acted,
on the address, on the correlation id, on the reason or on the location.

**Whether the record is being delivered to the SIEM.** The collector's condition and the queue's
metrics say it; the administration API does not.

**A person's own security history.** Which events a person sees, and how an OCSF event is told to
them in their language, are a feature of their own.

**Deleting an account.** The server deletes no account. Whichever change builds it keeps an
account's events, records the deletion as a User Management / Delete, and makes the events stop
naming the account — a stable pseudonym in place of its id, its identifiers and addresses removed —
so that nobody erases their own tracks by deleting their account — see [the design
FAQ](design-faq.md#is-an-accounts-record-pseudonymized-when-it-is-deleted).

**Tamper evidence.** No hash chain or signature covers the record, and none is planned: whoever can
rewrite the database can rewrite the server too, and a deployment needing evidence keeps its copy
in the SIEM.

**A trail of who left a flow.** A departure is not a security event, and none is planned.

---

← [How the system works](index.md)
