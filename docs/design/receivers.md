# Receivers

A receiver is a server of the deployment's that this server calls about a client: a **callback**.
The authorization webhook, asked during an authorization which scopes to grant, is the callback
named `authorization`. This document covers what a deployment declares for one, what a client
references, and why a receiver is one dependency whichever clients it serves. What a degraded
dependency does to serving, and what its breaker does, is [logging](logging.md)'s.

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

**A callback that decides is declared by only one of a client's receivers.** An authorization
waits on one answer, so a list in which two receivers declare `authorization` is refused.

**A receiver that no client references, or that declares no callback, is refused at startup.**
Either would be a dependency on `/health` that nothing ever calls, and a value that cannot apply
where it was written [is
refused](../standards/config-layer-code-standard.md#the-artifacts-of-a-configuration-domain).

**A receiver's URL resolves `${urls.root}` and nothing else.** It belongs to no single client, so a
client's own URIs have nothing to resolve against.

## The credentials are this server's, not a client's

**What a receiver is authenticated with proves that a call comes from this server, and every client
referencing the receiver shares it.** Each callback names its client in what it sends, as the
authorization webhook sends `client_id`, so nothing about a client needs to be in the credential;
a deployment sharing one between clients decides it by writing the reference — see [the design
FAQ](design-faq.md#are-a-receivers-credentials-its-own-or-each-clients).

**A receiver carries the credential of each callback it declares, and only while it declares
it.** The `authorization` callback is signed with `receivers.<id>.secret` and sent to
`receivers.<id>.url`, so both are required while a receiver declares it.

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

## What implements it

**`Receiver` and its `Callback` are the model, and `Callback`'s KDoc is the authoritative list of
the callbacks this server makes.** A client carries the receivers it resolved and its own policy, and
reads the one receiving `authorization` off its receivers rather than holding a second copy of it.

**`config.receiver` builds the receivers, and `config.client` resolves the references.** The
clients and the templates are validated against the receivers declared, so the refusal of a
receiver nobody references is recorded by `ClientsConfigValidator`, the one place every reference
is known.

**`Condition.Receiver` is the receiver's condition**, declared by `ReceiverConditionDeclarer` and
reached through `RemoteCallMonitor` with the receiver's id, whichever client the call is made for.

## What this document does not settle

**The callbacks a queue delivers.** None is built yet, so how a receiver's queue is a destination of
[the delivery](delivery.md), and what its breaker does to the items waiting for it, is built and
written here with the first of them.

**An expression deciding whether a callback is sent.** Each receiver receives every callback it
declares, for every client referencing it.

**Breaker thresholds, a timeout or a retry schedule per receiver.** The values under
`advanced.circuit-breakers.receivers` hold for every receiver's breaker, as those under `providers`
hold for every provider's.

**A signature on a receiver's answer.** What a receiver answers is read as it arrives, unsigned.

---

← [How the system works](index.md)
