# Receivers

A receiver is a server of the deployment's that this server calls about a client: a **callback**.
The authorization webhook, asked during an authorization which scopes to grant, is the callback
named `authorization`; the logout token of OpenID Connect Back-Channel Logout, posted when a grant
of the client is revoked, is the one named `backchannel-logout`, and [the
grants](grants.md#how-a-client-is-told-a-grant-was-revoked) hold when one is sent; the events of a
client's OpenID Shared Signals stream are the one named `shared-signals`, and [Shared
Signals](shared-signals.md) holds which are sent. This document covers what a deployment declares
for one, what a client references, and why a receiver is one dependency whichever clients it serves.
What a degraded dependency does to serving, and what its breaker does, is [logging](logging.md)'s.

## A receiver is declared once, and a client references it by id

**`receivers.<id>` declares a server: where it is, how this server authenticates to it, and the
callbacks it receives.** `clients.<id>.receivers` lists the receivers a client's callbacks go to,
and each receiver listed receives every callback it declares, for that client. Moving a server is
one edit, and adding a client to a server is one line, where a callback written on each client
would be a copy per client of the same server.

**A callback a request waits on goes through a receiver, as a callback a queue delivers will.**
Leaving the one callback built on the client would leave it apart from the declaration meant to
hold every callback — see [the design
FAQ](design-faq.md#is-a-receiver-only-for-the-callbacks-a-queue-delivers).

**A callback a client has one of is declared by only one of its receivers.** An authorization waits
on one answer, so a list in which two receivers declare `authorization` is refused, and a client has
[one stream](shared-signals.md#a-clients-stream-is-the-configurations), so is one in which two
declare `shared-signals`.

**A receiver that no client references, or that declares no callback, is refused at startup.**
Either would be a dependency on `/health` that nothing ever calls, and a value that cannot apply
where it was written [is
refused](../standards/config-layer-code-standard.md#the-artifacts-of-a-configuration-domain).

**A receiver's URLs resolve `${urls.root}` and nothing else.** It belongs to no single client, so a
client's own URIs have nothing to resolve against.

## The credentials are this server's, not a client's

**What a receiver is authenticated with proves that a call comes from this server, and every client
referencing the receiver shares it.** Each callback names its client in what it sends, as the
authorization webhook sends `client_id`, so nothing about a client needs to be in the credential;
a deployment sharing one between clients decides it by writing the reference — see [the design
FAQ](design-faq.md#are-a-receivers-credentials-its-own-or-each-clients).

**A receiver carries the endpoint and the credential of each callback it declares, and only while it
declares it.** The `authorization` callback is signed with `receivers.<id>.secret` and sent to
`receivers.<id>.url`, so both are required while a receiver declares it and refused where it does
not. The `backchannel-logout` callback is posted to `receivers.<id>.backchannel-logout.uri`,
required while the receiver declares it and refused where it does not; it needs no credential, since
a logout token is signed with this server's key. The `shared-signals` callback is pushed to
`receivers.<id>.shared-signals.endpoint`, with the header
`receivers.<id>.shared-signals.authorization-header` where one is written, and its keys are refused
where the receiver does not declare it.

**A logout endpoint is an absolute `https` URL with no fragment.** A logout token carries a person's
identifier and their session, and Back-Channel Logout §2.2 refuses a fragment.

## What an authorization does without an answer is the client's

**`clients.<id>.webhooks.authorization.on-failure` stays on the client.** What an authorization
does when its receiver cannot answer is a property of the client's authorization rather than of
the server, and two clients sharing a receiver may want different policies — see [the design
FAQ](design-faq.md#is-on-failure-a-receivers-or-a-clients).

**A policy written where no receiver of the client declares `authorization` is refused.** A
template that writes no list may carry one, so a deployment sets every client's policy once while
each client lists its own receivers; a client inheriting a policy it has no use for is accepted,
since nothing was written on it.

## A template's list is replaced, never extended

**A client that writes no list inherits its template's, and a client that writes one replaces
it.** A client's value replaces its template's whole, as it does [for the return
URIs](design-faq.md#where-does-a-flow-a-client-started-return-the-person-to). An empty list
references none, whatever the template lists: an absent list inherits, an empty one does not.

**A list is refused where it is written.** A template listing two receivers of `authorization` is
refused on the template, and a client inheriting its list is never refused for it.

## A receiver is one dependency

**A receiver's condition is its own, whichever client or callback a call was made for.** A failure
of a call made for one client degrades the receiver for every client referencing it, and a success
recovers it for all of them, because that is what happens to the server itself. Its circuit
breaker is likewise one, so calls to a receiver that is down stop after `failure-threshold`
failures counted across its clients, rather than once per client.

**`/health` lists a degraded receiver by its id, so an operator names a receiver as a public
name.** [What `/health` publishes](logging.md#what-health-publishes) is visible anonymously, and
listing a receiver under the ids of its clients instead would report one server once per client
again — see [the design
FAQ](design-faq.md#is-a-degraded-receiver-listed-by-its-id-or-by-its-clients).

## A receiver is a destination of the queue

**What the queue delivers to a receiver is an item of the destination `receiver:<id>`**, named as
its condition is, so [the cap on what an instance attempts at once](delivery.md) holds per receiver,
and the backlog is counted per receiver. A receiver referenced by several clients receives every one
of their callbacks there, each naming its client.

**While a receiver's breaker is open, its waiting items are left untouched.** No poll attempts them,
their retries do not advance, and each is still given up at its expiry; once the open duration has
passed, the first call to the receiver, whatever makes it, is the test call. A receiver's
authorization webhook failing, its logout endpoint failing and its stream endpoint failing move the
one breaker.

## What implements it

**`Receiver` and its `Callback` are the model, and `Callback`'s KDoc is the authoritative list of
the callbacks this server makes.** A `Receiver` carries what each callback it declares is sent with,
and what it does not declare is absent, so a callback it declares is one it can be sent. A client
carries the receivers it resolved and its own policy, and reads the one receiving `authorization`
off its receivers rather than holding a second copy of it.

**`config.receiver` builds the receivers, and `config.client` resolves the references.** The
clients and the templates are validated against the receivers declared, so the refusal of a
receiver nobody references is recorded by `ClientsConfigValidator`, the one place every reference
is known.

**`Condition.Receiver` is the receiver's condition**, declared by `ReceiverConditionDeclarer` and
reached through `RemoteCallMonitor` with the receiver's id, whichever client the call is made for.

**`ReceiverDeliverer` delivers what the queue holds for every receiver**, and asks
`ConditionMonitor.isRefusing` whether the receiver's breaker lets a call through before the poll
claims its items.

## What this document does not settle

**An expression deciding whether a callback is sent.** Each receiver receives every callback it
declares, for every client referencing it.

**Breaker thresholds, a timeout or a retry schedule per receiver.** The values under
`advanced.circuit-breakers.receivers` hold for every receiver's breaker, as those under `providers`
hold for every provider's.

**A signature on a receiver's answer.** What a receiver answers is read as it arrives, unsigned.

---

← [How the system works](index.md)
