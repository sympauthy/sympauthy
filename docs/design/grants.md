# The grants

A grant is what a client was allowed, and every token this server issues is issued under one. This
document is the grant: what opens one and what it records, what a token under it keeps of its own,
how a revocation and a lifetime reach it, how its client is told it was revoked, what an
administrator sees of it, and what collects it once it is finished. How a token is checked when it
is presented — its signature, the key it is bound to, the `auth_time` it states, the id token — is
[security's](security.md#tokens); the authorization that opens a grant before handing out its code
is [the OAuth2 authorization](oauth2-authorization.md), and whom a client may act as is
[security's](security.md#acting-as-a-person) too.

## What a grant is

**Every token is issued under a grant, and is live only while its grant is.** A grant is opened by
an authorization an interactive flow completes, a `client_credentials` request or a token exchange,
and records what every token under it has in common: the person if there is one, the client, the
audience, the scopes and how each set was obtained, when the person authenticated and the password
or the passkey they proved where they proved one, and the claims the authorization requested. A token records only
what is its own — its type, the grant type it was issued by, its expiry and the key it is bound to.

**An authorization opens its grant before it hands out its code, and the code names it.** The grant
is written as the interactive flow session completes, just before the code and in the same
transaction, once everything it records is decided — the scopes granted and consented, when the
person authenticated, the claims asked for. A session opens one grant and no more: a completion
that loses the race to another is refused at the grant, as the concurrent modification it is, and
rolls back with everything it wrote. Exchanging the code then issues tokens under that grant rather
than opening one.

**A refresh issues its tokens under the grant of the refresh token it was given.** Every token an
authorization produced, however often its client refreshed, is therefore under the one grant the
authorization opened, and naming that grant names all of them. The key a token is bound to is the
token's own, which is what lets a refresh bind a grant's later tokens to a key where its first were
bound to none.

**A grant opened by a token exchange records the grant of the token it was exchanged from.** That
is the acting client's own `client_credentials` grant, and an act-as token follows it: it is refused
once that grant is revoked, or once it has expired — past its lifetime, left with no token that has
not expired, or collected for either.

**A token cannot outlive its grant.** A token names the grant it was issued under, and a grant is
deleted only with its tokens, so there is no state in which a token stands without one and nothing
has to decide what such a token is worth. A token whose grant is revoked is refused on every surface
as a token this server never issued would be, and once the grant is collected it is one.

**A grant does not outlive its client.** A grant opened for a client the configuration no longer
declares is one whose tokens do not validate, and each of them is refused with a `401` on every
surface it is presented to. Removing a client is how a deployment withdraws it, and a client
withdrawn can no longer authenticate to refresh, introspect or revoke what it holds — so a grant
surviving it would be one nothing could withdraw before its tokens expired. The grant's scopes are
already read this way, each looked up among the scopes the deployment serves now; a client cannot
be dropped from a grant and leave the grant behind.

**It is refused, not revoked.** Nothing is written to the grant, so a client declared again under
the same identifier finds the unexpired tokens of its grants served again. [The design
FAQ](design-faq.md#does-a-grant-outlive-its-client) argues the alternatives.

## How a revocation reaches a grant

**Every revocation revokes grants, never a single token.** An administrator revoking the grants a
request names, a consent revoked, an authorization code replayed, a password reset, a passkey
removed, a client's call
to the revocation endpoint and a person signing out of a client each name the grants they reach, and
every token under them stops working at once. A revocation almost always means everything an
authorization was issued, and that is one row however often its client refreshed.

**The revocation endpoint revokes the grant of whichever token it is given**, a refresh token or an
access token. RFC 7009 §2.1 lets a server revoke the refresh token when it is presented an access
token, and a client revoking either is almost always signing the person out. A client that revoked
an access token to discard it while keeping its refresh token loses both, and signs the person in
again. [The design
FAQ](design-faq.md#does-revoking-an-access-token-revoke-the-refresh-token-beside-it) argues the
alternatives.

**Whoever holds an access token of a public client can therefore sign the person out of it.** The
endpoint authenticates a public client by its identifier alone and reads no DPoP proof, so a
resource server the token was presented to, a log it was written to, or a thief holding a token
bound to a key nothing else honours can revoke the grant it stands under. That is accepted: the
holder reads nothing and acts as nobody, the person signs in again, and a refresh token of a public
client in the same hands revokes as much. [The design
FAQ](design-faq.md#does-revoking-an-access-token-revoke-the-refresh-token-beside-it) weighs it.

**Revoking a grant revokes the grants opened by exchanging its tokens**, so a client revoking the
token it presented to a token exchange takes every act-as token issued from it out of service too.

**Revoking a consent revokes the grants opened under it, and no other.** A grant records the
consent it was opened under — the audience's for a client that was first-party then, the client's own
for one that was [third-party](consent.md#who-shares-a-consent) — so revoking an audience's consent
reaches every first-party client acting under it, and a revocation reaching only the client that last
asked would leave the others acting for a person who withdrew: their access tokens served until they
expire, and their refresh tokens waiting only for the person to consent again through any client of
the audience. It leaves standing the grants the audience's third-party clients opened under consents
of their own, and revoking a third-party client's consent reaches that client's grants alone.

**A grant keeps the consent it was opened under whatever its client is later declared to be.** A
client's kind, like its audience, is configuration, so a client whose kind changes would otherwise
take its grants out of reach of the consent they were opened under: revoking that consent still
reaches them and a refresh still checks it, while its next authorization is consented as its new
kind is. A grant records the audience it was opened for for the same reason: a client moved to
another audience or removed and declared again would otherwise take its grants out of reach of the
consent they were opened under. An act-as grant rests on the act-as rules rather than on a consent,
which [security](security.md#acting-as-a-person) argues, so no revocation of a consent reaches one.
[The design FAQ](design-faq.md#does-revoking-an-audiences-consent-reach-its-third-party-clients)
holds the reach that lost.

**A grant is the audience's it was opened for.** A client moved to another audience can no longer
use what it was granted in the old one: a refresh and a code exchange under such a grant are refused
with `invalid_grant` and `grant.mismatching_audience`, a token issued under one authenticates
nothing and is answered as inactive at introspection, and a `client_credentials` token issued under
one is not exchanged for an act-as token. Everything such a grant stands for — the `aud` of its
tokens, the claims they carry, the consent or the rule they rest on — is the old audience's, and a
client of the new one would answer for an audience it is no longer part of. A grant resting on a
consent would also escape it: tokens issued for the new audience would stand under a grant that
revoking the consent could not reach.

**Replacing a password revokes every grant it opened, and no other.** A person resets their
password because they believe someone else knows it, and a refresh token opened with it left alive
would keep that someone signed in. The password a sign-in checked, the one an account was created
with at sign-up and the one a reset chose are each what the grant they open records, so a reset
reaches exactly what the old password stood behind: the grant it opens itself is under the new one,
and a grant a provider's sign-in opened is not reached, since the provider's credential did not
leak. A person wanting everything withdrawn revokes their consent. [The design
FAQ](design-faq.md#does-a-password-reset-revoke-every-grant-of-the-account) weighs revoking more.

**A sign-in still in progress when its password is replaced opens no grant.** It proved the old
password before the reset, so no grant of it existed to revoke, and one opened afterwards would
stand beside the new password unrevoked. The authorization's completion reads the password again
under the account's lock, the lock the replacement takes, and fails the flow with
`flow.authorization_flow.complete.password_replaced` where it is gone.

**Removing a passkey revokes every grant whose account it proved, and no other.** A person whose
device was lost or stolen has it removed so that whoever holds it is signed out. A grant records the
passkey that signed its account in or re-authenticated it, as it records a password, and the cause
is `passkey_removed`, naming the administrator who removed it as one revoking a grant is named. A
grant a password or a provider opened records no passkey, even where a passkey answered its second
factor, and is not reached, since that credential did not leak. A sign-in still in progress when its
passkey is removed opens no grant, and fails with `flow.authorization_flow.complete.passkey_removed`,
under the same lock a replaced password is read under.

**A code still to be exchanged is reached with its grant.** A revocation finds the grant of a code
as surely as the grant of a token, so a person signed out, or a consent revoked, between the sign-in
and the exchange takes the code out of service too: its exchange is refused with `invalid_grant` and
`grant.revoked`, and the code is left unspent.

**A replayed authorization code reaches its grant through the code.** A second exchange revokes the
grant the code names, under [the replay rule](oauth2-authorization.md#a-code-is-exchanged-once): the
first exchange's tokens and every refresh descended from them are under it. A grant a stored code
names is kept as long as the code is, revoked or not, so every later replay finds it too.

**A grant is revoked once, and keeps the revocation that came first.** Every revocation reaches only
the grants still live — not revoked yet, not past their lifetime, and holding a token that has not
expired or a code still to be exchanged — so a row goes on saying who revoked it and when, and a
grant that lapsed on its own is not recorded as revoked afterwards. A revocation reaching many
grants therefore counts the ones it took out of service, and repeating it finds none.

**An administrator's revocation answers how many grants it revoked.** A grant is what was taken out
of service, and how many tokens stood under one depends only on how often its client refreshed.

## How a person signs out of a client

**A client signs a person out by sending them to the logout endpoint with an id token it holds, and
the grant that id token was issued under is revoked.** That is OpenID Connect RP-Initiated Logout
1.0. This server [keeps no session of its own between
authorizations](oauth2-authorization.md#what-this-document-does-not-settle), so there is no provider
session to end: what a person is signed in to is a grant, and a logout is a revocation like every
other. It revokes that one grant. The person's other grants, on the same client or another, stay
live, as a phone signed out leaves the laptop signed in; a person wanting everything withdrawn
revokes their consent. [The design FAQ](design-faq.md#what-does-a-logout-end) holds the reaches that
lost.

**An id token names the grant it was issued under as `sid`.** That is how a logout finds the grant,
whatever the age of the id token: the token's own row is [collected minutes after it
expires](#what-is-collected), and the grant outlives it for as long as its refresh token does. An id
token issued before `sid` was claimed names no grant, and is refused as a hint; the next id token
issued, at a refresh or at the person's next sign-in, carries it. [The design
FAQ](design-faq.md#how-does-an-id-token-name-its-grant-to-a-logout) holds the lookup that lost.

**The id token is required, and it is the only proof asked for.** Without one nothing says which
grant or which person is signing out, so a request carrying none is refused rather than read as
ending nothing. With one, the person is never asked to confirm: whoever holds an id token of a grant
can sign the person out of it, which is accepted for the reason [the holder of a public client's
access token](#how-a-revocation-reaches-a-grant) is. Its signature and its issuer are checked and
its expiry is not, since a client that has not refreshed lately still holds the id token of a live
grant. [The design FAQ](design-faq.md#does-a-logout-ask-the-person-to-confirm-it) weighs the
confirmations that lost.

**The page the person is sent to is required too, and is one the client registered.** A logout names
its `post_logout_redirect_uri`, and the client the id token was issued to must list it under
`allowed-post-logout-redirect-uris`, compared as [a redirect URI
is](security.md#the-protocol-surfaces). The specification makes it optional and has the provider
show a page of its own when it is absent; this server's pages are a separate application a flow
drives, and a logout has no flow, so every logout ends on a page of the client's. A client not
allowed the authorization code grant is never issued an id token, so a list it writes is refused at
startup rather than kept for a logout that cannot come. [The design
FAQ](design-faq.md#is-post_logout_redirect_uri-required) holds the pages that lost.

**A refused logout is answered, never redirected, and revokes nothing.** A missing or foreign id
token, a client the configuration no longer declares, a `client_id` other than the one the id token
names, a URL the client does not list and a `state` a `return_state` would be refused for — longer
than 512 characters, or holding a NUL — are each a `400` with `invalid_request`. A redirect to a
URL this server could not check is the open redirect the list exists to prevent, and one too long
for the client's server to accept would strand the person once the grant is gone. A grant that is
no longer live, or already collected, leaves nothing to revoke, and the person is sent to the
client's page all the same.

## How a client is told a grant was revoked

**A client is posted a logout token whenever a grant carrying `openid` that an authorization opened
for it is taken out of service by a revocation**, whichever revocation it is: an administrator's, a
consent revoked, a password reset, a passkey removed, a replayed code, a logout, the client's own
call to the revocation endpoint. That is OpenID Connect Back-Channel Logout 1.0, and it is what ends **the
client's own session** with the person — the cookie its application set after the sign-in — which
otherwise lives on until a refresh is refused, however soon the tokens under the grant stop working.

**The client's own revocation sends one too.** [Whoever holds an access token of a public
client](#how-a-revocation-reaches-a-grant) can make that call, so it is not always the client's own
act, and a session the client never ended is what a logout token exists to end. A client that made
the call is told what it did, which costs it one `200`. [The design
FAQ](design-faq.md#is-a-client-told-of-every-revocation) holds the revocations that would have been
left out.

**One logout token per grant taken out of service, and per receiver of its client declaring
`backchannel-logout`.** The token goes to [a receiver](receivers.md) the client references, at
`receivers.<id>.backchannel-logout.uri`, an endpoint of its own beside the receiver's `url` — see
[the design FAQ](design-faq.md#where-is-a-clients-logout-endpoint-declared). A revocation reaches
[only the grants still live](#how-a-revocation-reaches-a-grant), so a grant already revoked, lapsed
or expired sends nothing, and two revocations racing for one grant send one token.

**A grant whose client never received a `sid` sends none**: one without `openid`, a
`client_credentials` grant, an act-as grant, and a grant revoked before its code was exchanged. Each
would name a session the client cannot recognise.

**A logout token names the grant as `sid`, as [the id tokens issued under
it](#how-a-person-signs-out-of-a-client) do, and the person as `sub`.** A grant is the client's own
session with a person, so a client that signed the same person in twice ends the one the token
names. The discovery document says so, with `backchannel_logout_supported` and
`backchannel_logout_session_supported`.

**What a logout token names is fixed when the grant is revoked, and each attempt signs a new one.**
The client, the person and the grant are written with the revocation, since [a revoked grant is
collected on the next run](#what-is-collected); every attempt then signs a token of its own, with a
new `jti` and an `exp` two minutes after it, as §4 of the specification advises. A client that
checks for a repeated `jti` would refuse a repeat with `400`, and a new one is a logout for a
session already ended, which the specification counts a success — see [the design
FAQ](design-faq.md#is-a-logout-token-signed-once-or-at-each-attempt).

**A logout token is delivered by [the queue](delivery.md), and leaves once the revocation has
committed.** It is written in the transaction that revokes the grant, an administrator's mass
revocation included, which that lengthens — see [the design
FAQ](design-faq.md#are-logout-tokens-written-inside-the-revocations-transaction). A poll takes it
rather than a nudge, so that a mass revocation does not post every token to one receiver at once.

**A logout token is worth delivering until the grant would have lapsed on its own**: the latest
expiry among the grant's tokens and its codes at the moment it was revoked, and no later than the
grant's lifetime. Past that nothing under the grant could still be used, and there is nothing left
to end. A grant holding a refresh token with no expiry, and no lifetime of its own, sends a token
that never expires.

**Only a `2xx` delivers a logout token; an unwell or rate-limiting endpoint is retried, and every
other answer gives it up.**

| The endpoint | The token | The receiver's condition |
| --- | --- | --- |
| answers `2xx` | delivered | recovers |
| answers `408`, `429` or `5xx`, times out, or cannot be reached | retried | degraded |
| answers any other `4xx` | given up | degraded |
| answers `3xx` | given up, not followed | degraded |

**A `400` is given up**: the specification has the client answer it for a token it found invalid and
for a logout that failed alike, and has the provider retransmit only after a recoverable error. **A
`408` and a `429` are retried**, as asking to be tried later, and a mass revocation is what makes an
endpoint rate-limit. **Every answer but a `2xx` degrades the receiver**, since [a logout token is
composed by this server alone](logging.md#when-the-server-is-not-fully-operational), and a redirect
says the endpoint the deployment declared is not the one answering. [The design
FAQ](design-faq.md#which-answers-of-a-logout-endpoint-are-retried) holds the splits that lost.

**A client whose stream lists `session-revoked` is pushed one beside its logout token**, for the
same grants and for as long, through [OpenID Shared Signals](shared-signals.md), which says who
revoked the grant.

**A logout token whose receiver, callback, client or the reference between them is gone is given up
at its next attempt**, as [a stored record naming what the configuration no longer offers
is](../standards/config-layer-code-standard.md#nothing-is-carried-across-a-restart), and counted.
The endpoint is otherwise read from the configuration at each attempt, so a token waiting for a
receiver whose `uri` changed goes to the new one.

## How long a grant lives

**A grant may be given an absolute lifetime, which no refresh extends.** Once
`auth.grant.expiration` has passed since a grant was opened, its refresh token is refused with
`invalid_grant` and `grant.expired`, whatever its own expiry, and so is its code if it was never
exchanged; the person signs in again however often the client refreshed. Left unset, a grant has no
lifetime of its own beyond the one below, and refreshing keeps it alive for as long as its refresh
tokens allow.

**An act-as grant ends no later than the token it was exchanged from.** Its lifetime is the earlier
of `auth.grant.expiration` and that token's expiry: a `client_credentials` request opens a grant of
its own, so that token is the last of its grant, and an act-as grant outliving it would outlive what
it rests on.

**Every token under a grant expires no later than the grant does.** An access token issued a minute
before the grant ends lives that minute, and states it as its `exp`, so a resource server that is
not this one stops honouring it when the grant stops. That is also what lets a grant past its
lifetime be collected: every token under it has expired by then.

**A refresh token's signed expiry is its own lifetime, not the grant's.** Nothing reads a refresh
token but this server, and the grant is what refuses one presented past the grant's end — with the
code saying so, rather than the one a token that ran out on its own is refused with. Its stored
expiry is the earlier of the two, as every token's is, so the grant says so only until it is
collected: a refresh presented after that names a token this server no longer holds, and is refused
with `token.invalid_token_id` like any other.

## What is collected

**A grant is kept while a token or an authorization code names it.** A scheduled job deletes every
expired token, every token of a revoked grant and every code past [its
lifetime](oauth2-authorization.md#how-long-a-code-is-exchangeable), exchanged or not, and then every
grant left with neither; a grant whose code was never exchanged therefore goes once the code does. A
refresh adds an access token to its grant every time, so a grant refreshed for months would
otherwise keep every one of them.

**A token or a code is deleted a few minutes after it expires, not the moment it does.** A refresh
that found its token unexpired a moment before, or an exchange its code, is still writing under the
grant, and the margin is what keeps the job from deleting that grant beneath it.

**A revoked grant is deleted on the next run, with its tokens.** Until then an administrator reads
who revoked it and when; afterwards it is answered as a grant this server does not hold, and a token
whose grant is gone is refused as surely as one whose grant is revoked. The revocation outlives it
in [the audit record](audit.md), as a Logoff naming who revoked it. A refresh token without an
expiry keeps its grant for as long as it is not revoked. [The design
FAQ](design-faq.md#is-a-revoked-grant-kept) holds the retention that lost.

**What a person last did goes on being known after their grant goes.** [Their last authentication
and last refresh](security.md#when-a-person-was-last-active) are the account's own, and nothing here
moves them.

**A provisional account is not collected while a grant names it**, as [the provisional
user](provisional-user.md#collecting-one-that-never-will) has it of every row that refers to an
account and is not the account's own.

## What an administrator sees of a grant

**Grants are a collection of their own on the administration surface, and a person's grants are the
ones filtered on the person.** A `client_credentials` grant has no person behind it, so a collection
nested under a person could never show one, and could not answer what a client or an audience holds
either. An act-as grant is among the grants of the person it acts as. [The design
FAQ](design-faq.md#where-does-an-administrator-read-a-grant) weighs the nesting that lost.

**A grant names the person it was opened for, as a flow session does.** It embeds them in place of
their identifier — their status, when their account was created and the identifier claims they hold
a value for — so a list of grants reads as whose they are rather than as a column of account
identifiers. It takes no scope beyond the grants' own, so whoever may read grants learns the address
of every person holding one: knowing whose grants they are is what that scope is for, and what the
user scope guards beyond it — the rest of their claims and their activity — stays off it. A
`client_credentials` grant names nobody. [The design FAQ](design-faq.md#how-does-a-grant-name-the-person-it-was-opened-for)
holds the shapes that lost. It names its client the same way, by the identifier and the display name
the configuration gives that client, and a client the configuration no longer declares by its
identifier alone.

**A grant is found by typing the person's address or the client's identifier.** The free text
matches the identifier claims of the person, the client and the audience, and a client or an
audience is filtered by its identifier while the filter shows it under a name: a client under the
display name the configuration gives it, an audience under the one a bundle gives it in the reader's
language. One the configuration no longer declares is offered too, under its identifier, since its
grants are still stored and still revocable. [The design
FAQ](design-faq.md#what-does-the-free-text-of-the-grant-collection-match) holds the names that lost.

**Every grant still stored is listed, each with where it stands.** A grant is *live* while a
revocation made now would reach it, *revoked* once one has, *expired* past its lifetime, and
*lapsed* when it is neither revoked nor past its lifetime but is left with no token that has not
expired and no code still to be exchanged. A revoked grant is revoked whatever else holds of it,
because the revocation is what somebody acted on, and a grant past its lifetime is expired rather
than lapsed, since every token under it has expired by then too. An administrator who has just
revoked a grant therefore sees that it took, until the grant is collected; [the design
FAQ](design-faq.md#does-the-grant-collection-list-a-grant-that-is-no-longer-live) holds why the
collection is not of live grants only.

**An administrator revokes the grants a request names, and leaves the rest.** A person's stolen
phone and their laptop are two grants of the same client, and signing the person out would take
both. The request names grants by identifier, by the person holding them, and by the client and the
audience they were opened for, each set narrowing the others, so one route revokes a grant, a
person's grants — signing them out — a person's grants on one client and everything a client holds.
Each grant records that an administrator revoked it and which one, the grants exchanged from it go
with it, and one no longer live is left as it was, as every revocation does. A request naming no set
is refused rather than read as every grant, and an empty set reaches none. It is an action rather
than a deletion, since the grants stay readable; [the design
FAQ](design-faq.md#how-does-an-administrator-revoke-grants) argues the shape.

**Reading grants and revoking them take scopes of their own.** A `client_credentials` grant has
nothing to do with a consent, and a grant says more than a consent does — when the person
authenticated, and the claims an authorization asked for. Revoking a consent stays under the consent
scope and still revokes the grants it reaches: the scope gates the action rather than what follows
from it. [The design FAQ](design-faq.md#are-grants-read-and-revoked-under-the-consent-scopes) holds
the reuse that lost.

**A listed grant carries its scope sets, and the detail how each was obtained.** A row counts what
the grant holds and shows why a filter on a scope kept it, while how a set was granted or consented
to, when the person authenticated and the claims requested are read once the grant is found.

**Nothing an administrator reads of a grant is about the tokens under it.** When it was last
refreshed and when its last token expires are the tokens' own, and listing them is left open below.
[The design FAQ](design-faq.md#what-does-the-detail-of-a-grant-show) holds what the detail weighed.

## What implements it

**`Grant` is the model and `grants` the table, and a token row names its grant under a foreign
key.** That key is what makes a token without a grant impossible rather than a case to handle. The
authorization code names its grant under a foreign key of its own, which is what keeps the grant of
a code from being collected while the code is kept. [Why it is called a
grant](design-faq.md#why-is-the-record-a-token-is-issued-under-called-a-grant) is the design FAQ's.

**`OAuth2AuthorizeInteractiveFlowTypeHandler` opens an authorization's grant in its terminal
effect**, after the scopes are granted and the consent recorded and before
`AuthorizationCodeManager` generates the code naming it. It takes no lock of its own: the completion
transaction already holds the lock over the account, which the consent saved before it takes, or
the promotion of a sign-up named beside its identities. A unique index over the session a grant came
from is what settles two completions racing: the one refused there never reaches its code.

**`GrantManager` opens a grant, checks one presented to it and revokes grants**, and is where every
revocation above is written: whether a grant is live, and whether it was opened for the client and
the audience presenting it, are asked of it by a refresh and a code exchange alike. The use case of
each grant type in `business.token` issues the tokens under a grant, and `TokenManager` reads
one back once issued; `ActorGrantValidator` is the check an act-as token adds.

**A refresh, a code exchange and a revocation of the grants they write under take turns.** A token
issued under a grant is revoked with it whichever commits first, because a token's liveness is read
off its grant. What the turns protect is the two judgments made from committed rows. A revocation
reads a grant live from the tokens and the code committed under it, so a refresh renewing a grant
whose last token is about to expire, or an exchange spending a code about to expire, would otherwise
have its tokens written after the revocation judged the grant lapsed, and left live. An exchange
reads its grant live before spending the code, so a revocation committing in between would
otherwise leave the client handed tokens that are already dead, with the code spent. All of them
therefore take the lock over the account first, as [the locking
standard](../standards/locking-standard.md#the-named-lock) describes. Whichever goes second sees
what the first committed: a refresh or an exchange reads its grant revoked and is refused, or a
revocation finds their tokens and revokes their grant.

**An act-as grant is revoked with the grant it was exchanged from without the lock over the account
it acts as.** Nothing writes a token under an act-as grant once the exchange that opened it is done,
so no refresh or exchange can be racing to keep one live, and two revocations of the same act-as
grant are settled by the database, each writing it by an update that writes only a grant still live.
A revocation of the person's grants still takes their lock, as it does for every other grant it
reaches. Taking the locks of the persons acted as when the grant they were exchanged from is revoked
would hand a client revoking its own token a lock over every one of them — [the design
FAQ](design-faq.md#does-revoking-a-grant-lock-the-accounts-of-the-grants-exchanged-from-it) holds
what that weighed.

**`LogoutManager` is the logout.** It checks the id token against the key id tokens are signed
with, without reading its expiry, resolves the client it names, checks the URL through
`ClientRedirectUriManager`, and only then revokes the grant `sid` names through `GrantManager`.
`sid` is a generated claim like `auth_time`, which `IdTokenGenerator` writes.

**A revocation selects, under the lock it holds, the identifiers of the live grants it reaches, and
writes them by identifier**, so which grants it reaches is decided once, by the select, and the
grants written are the grants selected. `GrantManager` reads those grants back by the same
identifiers, and hands each one carrying `openid` and holding a token to `LogoutTokenManager`, which
queues a logout token for every receiver of its client declaring `backchannel-logout`; it hands
`AuditManager`, as it records each Logoff, the client and how long each of those sessions is worth
telling, measured once for both, which queues its `session-revoked`. Every revocation of a grant
naming a person takes that person's lock, but for an act-as grant, which carries no `openid`, so no
other revocation takes a grant carrying `openid` out of service between the select and the update.
`ReceiverDeliverer` attempts them: it signs each through `LogoutTokenGenerator` with the key id
tokens are signed with, posts it through `BackchannelLogoutClient`, and reads the endpoint's answer
as a `DeliveryAttempt`.

**`GrantStatus` is where a grant stands, and `GrantManager` reads it.** A grant is live when it
passes the condition every revocation in `GrantRepository` selects by, read at the same moment, so a
grant listed live is one a revocation then would take out of service. The rest is read off the grant
itself. `GrantCollectionManager` is the administrator's collection, read in memory as the admin
collections are, the record of security events aside. It reads the identifier claims of every
grant's person only when a free text was sent for them to match, and otherwise the persons of the
page it publishes alone.

**`GrantCleaner` is the collecting job**, run by `CleanFinishedGrantCron` under a
[lease](../standards/locking-standard.md#the-lease) like every job one instance is enough for. It
deletes a grant only once none of its tokens and none of its codes is left, and a token or a code
only some minutes after it expired, so a refresh that found its token unexpired a moment before, or
an exchange its code, still finds the grant to write under.

**A grant keeps the interactive flow session it came from.** The session is collected long before
most grants end, so the reference is left dangling by design: it is what the unique index keys a
session's one grant on, what the code a session handed back is found by, and it lets somebody
reading the store trace a grant back to its flow while that flow is still there. A token request
under the grant carries it as `session.id`, linked to the span that started the session, which the
grant keeps beside it — see [telemetry](telemetry.md#the-requests-of-one-flow-session).

## What this document does not settle

**It does not rotate refresh tokens.** A refresh token is presented as often as its client likes
until it expires, and one replaced by a refresh is not refused afterwards, so a refresh token that
leaked is not recognised as a replay when the thief and the client both use it.

**It shows a client nothing of its grant but the identifier.** An id token carries it as `sid`, and
the OpenID Grant Management API, which would let a client query and revoke a grant by it, is not
served; the name leaves room for it.

**It does not keep a record of revocations.** A revoked grant is deleted on the next run, and with
it who revoked it and when; [the audit record](audit.md) keeps each revocation, for
`audit.retention`.

**It does not list the tokens under a grant.** An administrator reads a grant and what it records,
and nothing of the tokens issued under it: how often it was refreshed, and when its last token
expires, wait for a collection of their own.

---

← [How the system works](index.md)
