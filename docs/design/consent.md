# The consent

A consent is what a person agreed a client may be told about them: the [consentable
scopes](security.md#scopes) they consented to, and for each of them whether they gave it on a page
or it was given automatically. This document is who shares a consent, when a person is asked for
one, what it records and what reads it. The step of an authorization that asks is [the OAuth2
authorization](oauth2-authorization.md#what-the-person-goes-through)'s, the claims a consented
scope opens are [the claims](claims.md#who-may-read-and-write-a-claim)', and the grants resting on
a consent are [the grants](grants.md#how-a-revocation-reaches-a-grant)'.

## Who shares a consent

**Every client declares whether it is first-party or third-party, and nothing declares it for
it.** `clients.<id>.kind` is `first-party` — one of the audience's own applications — or
`third-party` — an outside party the audience lets in. The kind decides who shares the person's
consent, so a configuration where a client states none is refused: an operator who forgot to mark a
partner's application would otherwise hand it every consent the audience holds, without a word. A
client template cannot state it either, since a kind shared by several clients would be a default
again; the key is refused there as a key nothing binds, as [`display-name`
is](design-faq.md#how-is-a-client-named-to-a-person-and-to-an-operator). [The design
FAQ](design-faq.md#who-decides-whether-a-client-shares-its-audiences-consent) holds the shapes that
lost.

**First-party clients share one consent per person and audience.** The audience's own applications
are one product to the person, so a consent given through one of them serves them all, and each acts
under it.

**A third-party client's consent is its own, and is never shared.** It is given per person and
client, and neither way does it reach another: the audience's consent does not open a third-party
client, and a consent given to a third-party client opens neither the audience's clients nor another
third-party client. A person therefore holds at most one active consent for an audience, and beside
it at most one for each of the audience's third-party clients.

**A third-party client's consent is the client's within the audience it was given in**, as [a grant
is the audience's it was opened for](grants.md#how-a-revocation-reaches-a-grant). A third-party
client moved to another audience finds no consent there and is asked again; the consent it held in
the old audience stays listed, naming that audience, until it is revoked, and opens nothing in the
new one.

**Every completed authorization records the consent its client acts under, one holding no scope
included.** A third-party client asking only `openid` asks nothing to consent to, yet it then reads
the person through the client API, hears of them over Shared Signals and, where it asked for
`offline_access` too, refreshes — each of which reads the consent, as for any person who authorized
it.

## When a person is asked

**The audience decides whether its first-party consent is asked.**
`audiences.<id>.first-party-consent` is `automatic`, where the scopes are consented without a page,
or `prompted`, where the person is shown the consent page for the scopes they have not consented to
yet. The setting is the audience's rather than each client's because the consent is: with one
consent shared by every first-party client, a client asking would be answered by another that did
not, and the next to ask would reuse what the first was told.

**The key is required on every audience, and the server supplies no value for it.** Whether a person
is asked before an audience's applications read their data is the operator's to state for each
audience they declare, as a client's kind is, which is why it is one of [the keys read once per entry
that the server supplies no default
for](../standards/config-layer-code-standard.md#where-a-default-lives).

**A third-party client's consent is always asked, and no setting makes it automatic.** Sharing a
person's data with an outside party is the person's decision. [The design
FAQ](design-faq.md#where-is-it-decided-whether-a-consent-is-asked) holds the switches that lost.

**The page asks only for the scopes the person has not given on it.** A scope already accepted on
the page, through any client acting under the same consent, is not shown again, and a narrower
request than the one consented to asks nothing. A scope consented automatically does not count:
an operator who switches an audience from `automatic` to `prompted` has every person who never saw
the page asked on their next authorization, rather than being left with consents nobody gave. [The
design FAQ](design-faq.md#which-scopes-is-a-person-asked-about-again) holds the rule that lost.

**`offline_access` is never asked.** It stays a scope [granted on the request
alone](security.md#scopes): it is the client's technical marker asking for a refresh token, not data
the person discloses, so a request asking only `openid` and `offline_access` asks nothing and shows
no page.

**The person accepts every scope asked, or declines.** The page asks about all of its scopes at
once, so a client is answered with every consentable scope it asked for or with none. Declining is
[leaving the flow](interactive-flow.md#leaving-goes-through-this-server), and nothing is recorded
for a person who declines.

**An acceptance answers for the scopes the person was shown, and no others.** The page sends back
the scopes it showed, and an acceptance leaving out one the step asks about now is refused with
`flow.consent.scopes_changed`, so the person reads the page again. What the step asks is worked out
again at every page of the flow, so an acceptance settles it only while it covers what is asked: a
consent revoked after the person accepted puts its scopes back on the page rather than recording
them as accepted on a page that never showed them.

**A flow declares a consent page where its clients need one.** `flows.<id>.consent` is required on a
flow serving a third-party client, or a first-party client of a `prompted` audience, and a
configuration lacking it there is refused with `config.flow.consent.missing`; elsewhere it is
optional, so a deployment whose clients are never asked builds no page. The flow bundled with the
server declares one. [The design FAQ](design-faq.md#is-a-consent-page-required-on-every-flow) holds
the requirement that lost.

**A request carrying `prompt=consent` is asked whatever the audience decides**, with every
consentable scope it asks for, those already consented included. How the authorize endpoint serves
it is [the OAuth2 authorization](oauth2-authorization.md#what-a-request-becomes)'s.

## What a consent records

**A consent records, for each of its scopes, whether the person gave it on the page.** A consent
merges the scopes of several authorizations, so how it was given is a fact of each scope rather than
of the consent. A scope accepted on the page is the person's from then on, and an automatic
authorization adding scopes later leaves it so. [The design
FAQ](design-faq.md#how-is-it-recorded-how-a-consent-was-given) holds the shape that lost.

**A grant is consented by the person where every consentable scope it was opened under was given on
a page**, this authorization's or an earlier one, and automatically otherwise — a grant opened under
no consentable scope included. That is the grant's `consented_by`, `user` or `auto`.

**What the person accepts is recorded only once the authorization completes.** It is kept on the
authorization until then, and [completing
it](oauth2-authorization.md#how-the-session-ends) records it in the consent with the rest. A person
who accepts and whose authorization never completes — they leave on a later step, or it expires or
fails — has nothing recorded, and is asked again on their next authorization.

**A consent keeps its identifier while it is active.** An authorization adding scopes to it changes
its scopes, not its row, so an identifier an administrator listed still names it after the person
signs in again. When it was first given never moves, which is what an administrator's list is
ordered on; when it was last updated moves only where an authorization adds a scope or the person
accepts one held automatically, and so does the client recorded as having prompted it. [The design
FAQ](design-faq.md#does-a-consent-keep-its-identifier) holds the shape that lost.

## What reads a consent

**Everything that reads a consent for a client reads the one that client acts under**: its
audience's where it is first-party, its own where it is third-party.

- A [door of a claim's ACL](claims.md#a-client) asking `SCOPE_IS_CONSENTED` answers from it, through
  the client API and for a token the client obtained with `client_credentials`.
- The client API lists, and reads, only the people holding it, and answers `not_found` for anyone
  else.
- Shared Signals' [`credential-change`](shared-signals.md#which-events-exist-and-who-hears-of-each)
  reaches a client's stream only for a person holding it.

**A grant rests on the consent it was opened under, and a refresh reads that one.** A grant opened
for a first-party client rests on the audience's consent and one opened for a third-party client on
that client's own, whatever the client's kind is later declared to be: a refresh is refused once that
consent is revoked, and [revoking it reaches the
grant](grants.md#how-a-revocation-reaches-a-grant). A client's kind is configuration, like its
audience, and a grant reading it afresh would escape the consent it was opened under. [The design
FAQ](design-faq.md#does-a-grant-rest-on-the-consent-its-client-is-declared-to-act-under-now) holds
the shape that lost.

**A bootstrap invitation counts the audience's consent alone.** It is [skipped while its audience
holds an active consent](https://sympauthy.github.io/functional/invitation#bootstrap-invitations),
and a person who consented only to a third-party client of that audience has not consented to the
audience.

**An administrator reads both kinds and revokes each by its identifier.** A consent given to a
third-party client is not named by its audience, so `DELETE
/api/v1/admin/users/{userId}/consents/{consentId}` takes the consent's own identifier, and a consent
the person does not hold, or one already revoked, is answered `not_found`. Each consent of the
collection names the third-party client it was given to, none for an audience's, and the scopes the
person gave on the page. A consent given or revoked is recorded in [the audit
record](audit.md#which-events-are-recorded) whichever kind it is.

## What implements it

**`ConsentManager` owns the consents**, and is the one place that decides which consent a client
acts under, from `Client.consentClientId`: saving one under the lock over the account, finding the
one a client acts under, and revoking one with the grants opened under it. `Consent` is the model,
`ClientKind` a client's kind and `FirstPartyConsent` an audience's setting. The `consents` table
holds both kinds, a consent with no `client_id` being an audience's.

**The consent step is `InteractiveFlowStep.CONSENT`**, with its handler and its manager in
`business.flow.step.consent`. `ConsentInteractiveFlowStepManager.listScopesToAsk` is the authority on
which scopes the page asks about, and what the person accepted is the step's record, kept in
`interactive_flow_session_step_consent`.

## What this document does not settle

**It does not let a person consent to some of the scopes asked and not others.** A later feature
issue holds it.

**It does not link consent to terms of service**, which the audience's `prompted` consent prepares,
and does not show a client's terms-of-service, policy or logo on the consent page. Both are later
work.

**It does not let a consent expire.** One stands until it is revoked.

**It does not ask a first-party public client whose redirect URI is not https**, as RFC 8252 §8.6
and OAuth 2.1 §7.3 recommend where a client's identity cannot be proven. No session is kept between
authorizations, so every authorization still signs the person in on a page; whether that page should
also ask is open.

**It does not let a person read or revoke their own consents.** No user API holds them yet.

**It does not word the scopes a deployment defines.** The page translates the scopes it knows, and
text a deployment writes for its own is a later feature.

**It does not filter an administrator's collection of consents by client or by how a scope was
given.** The collection filters on what it did before.

---

← [How the system works](index.md)
