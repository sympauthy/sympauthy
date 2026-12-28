# The OAuth2 authorization

A client sending a person to `/api/oauth2/authorize` is asking for an authorization code it can
exchange for tokens. The request starts an interactive flow session running the `oauth2_authorize`
type, and this document is that type: what a request becomes, the steps the person is put through
for it, how the session hands them back to the client, and what the code is then good for. The
engine sequencing it is [the interactive flow](interactive-flow.md); the tokens the code is
exchanged for are [security's](security.md#tokens), the claims they carry are [the
claims'](claims.md), and the account a sign-up creates along the way is [the provisional
user](provisional-user.md).

## What a request becomes

**Every authorization request becomes a session, a refused one too.** The client and whether it may
use the authorization code grant, the flow it is configured with, a request object, the scopes, the
redirect URI, `state`, `nonce`, the PKCE challenge, an invitation, `max_age`, the `claims` parameter
and `prompt` are each checked, and the first refusal in that order is recorded on a session created
already failed. The person is sent to the error page, which reads the refusal off that session like
any other failure, unless the request carried `prompt=none`, as below, and an operator finds it
among the sessions with the rest. The OAuth2 record is written for it too, holding whatever was
known, so the session carries the error that explains it.

**`prompt=none` is answered `login_required`, since nobody can be signed in without a page.** A
client sends it to learn, from a hidden iframe or a background redirect, whether the person can be
signed in silently, and OpenID Connect Core §3.1.2.1 forbids showing them anything. With no session
kept between authorizations, every one signs the person in anew, so the answer is always no. It is
checked last: a request refused for anything else is answered with the error the client can correct,
rather than told to send the person through a flow that would refuse it. `none` beside any other
value is refused with `invalid_request`, as §3.1.2.1 requires, ranked after every other parameter
and ahead of `login_required`; a value this server does not understand is another value there, so
`none NONE` is refused. [The design
FAQ](design-faq.md#how-is-prompt-answered-when-no-session-is-kept-between-authorizations) holds the
answers that lost.

**A refused request carrying `prompt=none` is sent back to the client, not to the error page.** The
error page is a page, which `none` forbids, so the browser goes straight to the `redirect_uri` with
what leaving that failed session would send, the error and the client's `state`. The session is
still written and counted among those started; only where the browser goes changes. A request whose
client or `redirect_uri` was refused still goes to the error page, `none` or not: RFC 6749 §4.1.2.1
forbids redirecting to a URI that was not validated, so there is nowhere else to answer it. A
`response_type` this server does not serve is answered `400` by the endpoint itself, before the
request is read as an authorization, whatever `prompt` holds. `prompt=none` is answered
`login_required` before consent is reached, so it never answers `consent_required`.

**`login` and `select_account` are met by every authorization.** Every authorization signs the
person in, or up, proving a credential of whichever account it ends with, and the id token states
[when](security.md#when-the-person-authenticated). A provider the person signs in through keeps
sessions of its own, so both are passed on to an OpenID Connect provider: `login` as the `max_age=0`
it amounts to, held there as [a `max_age` is](security.md#when-the-person-authenticated), and
`select_account` as it is, refusing nothing, since no provider states which account the person
chose.

**`create` sends the person to the sign-up page rather than the sign-in page, and changes nothing
else.** The authorization still stands on signing the person in, and the sign-up page is [served
beside it](interactive-flow.md#a-step-is-one-page), as when the person follows the sign-in page's
link there: they sign up, or go to the sign-in page from it to sign in to an account they already
hold, or through a provider. The authorization does not keep `create`: reloading the sign-up page,
or a sign-up it refuses, shows it again, and whatever sends the person to where the authorization
stands — going back past their sign-up included — shows the sign-in page. Only the first page
changes, so a person sent to sign up who already holds an account is not locked out of it. [The
design FAQ](design-faq.md#how-is-promptcreate-served) holds the answers that lost.

**`create` is served as if absent where the sign-up page offers no way to sign up**: the client's
audience does not let a person sign up uninvited, neither signing up with a password nor any
provider is enabled, or the client's flow declares no sign-up page. The person is shown the sign-in
page and nothing is refused: the discovery document lists `create` for the whole server while
signing up is allowed audience by audience, and a person sent to sign up may already hold an
account. A request carrying an invitation starts on the sign-up page whether or not it carries
`create`, as [below](#what-the-person-goes-through).

**`consent` shows the consent page whatever the client's audience decides**, with every
consentable scope the request asks for, those already consented included: the client asked for it
explicitly, and §3.1.2.1 has the server prompt the person. The answer is recorded as the person's,
and declining answers `access_denied` as leaving does. A request carrying `consent` that asks no
consentable scope shows no page, since there is nothing to ask. Who is asked otherwise is [the
consent](consent.md#when-a-person-is-asked)'s to say.

**`consent` is refused with `consent_required` where the client's flow declares no consent page**
and the request asks a consentable scope, as §3.1.2.1 has the server answer when it cannot obtain
consent; one asking no consentable scope has nothing to obtain, and is served. The refusal is
recorded on a session created already failed like any other, so the person is sent to the error page
and leaving it hands them back with `error=consent_required` and the client's `state`: only `none`
forbids that page, and here the cause is the deployment's configuration, which an operator reads on
the session. It is ranked after every other refusal, `login_required` included, so a request
refused for anything else is answered with the error the client can correct. [The design
FAQ](design-faq.md#how-is-promptconsent-refused-where-no-consent-page-exists) holds the answer that
lost.

**A value this server does not understand is served as if absent**, as §3.1.2.1 recommends, and the
discovery document lists `none`, `login`, `select_account`, `consent` and `create` under
`prompt_values_supported`. The values are read as the client wrote them, case included, an empty
and a repeated one dropped, and a `prompt` holding no value is not sent.

**A request the database's circuit breaker cuts becomes no session**, since the session cannot be
written. Once its client and `redirect_uri` are validated, which needs only the configuration, it is
sent back to the client with `error=temporarily_unavailable` and its `state`, as RFC 6749 §4.1.2.1
sends an error back — a `state` holding a NUL character left out, as from every error — and the
person sees no error page; otherwise it is answered `503`, as
[logging](logging.md#a-request-that-needs-the-database-while-it-is-not-called) says of every request
needing the database. Either is counted among the sessions started, as a request refused before a
person sees a page.

**`ui_locales` is read and never refused.** The well-formed tags of OpenID Connect's `ui_locales`
are kept on [the session](interactive-flow.md#the-session), as the client wrote them and in its
order, for [the pages to choose a language from](interactive-flow.md#what-frames-every-page). A
malformed tag is dropped and the request goes on, unlike every other parameter here: a language is
a preference, and refusing one would stop a person from signing in over the wording of the pages.
Whether a tag names a language the pages translate is theirs to decide, and the discovery document
publishes no `ui_locales_supported`, since the server cannot know which those are.

**A request object is refused, never read.** OpenID Connect Core §6 lets a client move any parameter
of its request into a JWT, sent in `request` or behind `request_uri`, and requires a server that
reads neither to refuse it. Serving what was left in the query would answer a request the client did
not make — a `nonce` or a `claims` the object carried dropped without a word — so the refusal is
recorded ahead of every parameter the object could have held. The discovery document says the same,
with `request_parameter_supported` and `request_uri_parameter_supported` both false.

**What the client asked for is the session's OAuth2 record**, keyed by the session id and read
through its own manager, the way [the interactive flow](interactive-flow.md#the-session) has every
type and step keep its state. It holds the request as it was validated — the client, the redirect
URI, the scopes and claims asked for, the client's `state` and `nonce`, the PKCE challenge, the
invitation — and the consent and grant decisions the flow takes on it.

## What the person goes through

**The session starts with the steps that give the client's audience what it needs of the
account.** The person signs in, or signs up where an invitation brought them; they consent, on the
consent step, to the consentable scopes they have not consented to yet where [they are
asked](consent.md#when-a-person-is-asked); an account missing a claim the audience requires is asked
for it on the claims step; a claim that must be validated is validated on the claim validation
step. Each step's handler is the authority on when it is settled,
and `OAuth2AuthorizeInteractiveFlowTypeManager` on which steps an authorization starts with.

**A second factor comes right after the sign-in or the sign-up, before the claims**, where the
deployment enables one: a challenge for an account already enrolled, an enrollment for one that
signed up in this session or that the deployment requires to have one. It follows [the step that
established the account](interactive-flow.md#the-roles-a-step-plays), so the claims step, which
shows the values the account holds, shows them only to a person who passed the second factor that
account calls for. No code is issued before it is passed: the code is issued once every step is
settled.

**The consent step comes after the person is known, and before the claims.** Which scopes are new
depends on whose account it is, so the page waits for the account and its second factor; the claims
step collects the claims of the scopes consented, so it waits for the consent. [The design
FAQ](design-faq.md#where-does-the-consent-step-stand-in-an-authorization) holds the order that lost.
A person who goes back from the claims page is shown the consent page again where it was shown, and
what they accepted there is withdrawn until they submit it again.

**Until the second factor is passed, the claims steps act on nothing.** A `GET` or a `POST` of the
claims step, of the claim validation step, or of its resend, on a session whose second factor is
still to be passed, writes no value and sends no code: each answers with a redirect to the step the
session stands on, except the resend, which answers that it resent nothing. A person holding an
account's password, and not its second factor, can no more change its claims or have a code sent to
its address than read them.

## How the session ends

**Completing grants the scopes, records the consent, opens the grant and generates the code, in one
transaction.** The type's terminal effect, prepared and applied after every step's, runs the scopes
through the granting pipeline first, before [the completion
transaction](interactive-flow.md#the-engine) opens, because the pipeline asks the client's
authorization webhook where one is configured and that transaction holds the promotion's locks.
Inside it, the effect records the granted scopes and [the consent the client acts
under](consent.md#who-shares-a-consent) — what the person accepted on the consent step included —
consumes the invitation where one brought the person here and the session signed up their account,
opens the grant every token of the authorization will be issued under, resting on that consent, and
generates the authorization code naming that grant — so a session never
completes without a code, and a code never outlives a completion that failed. It then moves the
person's [last authentication](security.md#when-a-person-was-last-active) to the moment their
credential was proven. Where no scope was granted and the deployment does not allow access to a
client without one, the session fails before that transaction opens instead.

**The code is handed out once.** It goes to the client's redirect, answered to the request that
completed the session. A later request with the same state to a step that answers with where the
flow goes — a reload, the back button, a form submitted twice — is sent to the error page, which
says the authorization has already completed, and the session is left completed; a step answering
with a body of its own refuses it as over, as it refuses every session that has ended. Handing the
code out again would give it to whoever holds the state, which outlives the flow and travels in
URLs, and would send the client a code it has already exchanged.

**Leaving answers the client through the protocol.** The client has a request waiting, and RFC 6749
§4.1.2.1 has it told the outcome on its callback, so a person [leaving the
flow](interactive-flow.md#leaving-goes-through-this-server) is handed back to the redirect URI
with an error, the client's `state` echoed, and no code. A `state` the authorize endpoint refused is
not echoed: one holding a NUL character cannot be stored, and RFC 6749 Appendix A.5 admits none in
a `state`. Leaving a session still running answers `access_denied`: a person declining is the
client's to know.

**Leaving a failed authorization answers the error the authorize endpoint decided when it refused
the request.** That endpoint knows which parameter it refused, so it records the error the
specifications name for it beside the request — `invalid_scope` for a scope,
`unauthorized_client` for a client not allowed the `authorization_code` grant,
`request_not_supported` or `request_uri_not_supported` for a request object, `server_error` for an
authorization flow the configuration no longer declares, `login_required` for `prompt=none`,
`consent_required` for `prompt=consent` where the flow declares no consent page, `invalid_request`
for any other parameter.
Anything that ended the authorization once the person was going through the flow, including its
expiry, answers `access_denied`: the client could not have corrected it, so nothing is recorded
then, and the code a failure was raised with is never read for the answer.

**That redirect is OAuth2's, and carries nothing of this server's own.** It is parsed by client
libraries that know nothing of a [return destination's
parameters](interactive-flow.md#how-a-session-hands-the-person-back), and `error_description` is
where any detail would go — so a client that only signs people in never needs a return destination.

**Some authorizations cannot be left.** A request from an unknown client, or naming a redirect URI
the client does not declare, is never redirected, as RFC 6749 §4.1.2.1 forbids; its error page
offers no way out. Neither does an authorization that has already completed: its code went to the
client, and OAuth2 defines no second answer that would not contradict it. That holds once it has
expired too, for as long as the session is still kept.

## What the code is good for

**A code is good only for the client that asked for it, with the verifier of its challenge.** The
token endpoint refuses a code it does not hold, one past [its own
lifetime](#how-long-a-code-is-exchangeable), or one whose grant was opened for another client or
for an audience its client [no longer belongs to](grants.md#how-a-revocation-reaches-a-grant); then
one whose PKCE verifier does not match the challenge. The redirect URI is not compared again,
as [OAuth 2.1](security.md#the-protocol-surfaces) has it: PKCE is what binds the code to the request
that produced it, so a code read off a redirect is useless without what only that client holds.

**A code is issued under a grant, and exchanging it issues tokens under that grant.** The grant
copies what the person went through for — the client, the scopes and how each set was obtained, when
they authenticated, the claims asked for — and a refresh issues its tokens under the same grant:
[the grants](grants.md) are that record. A code whose grant was revoked before it was exchanged is
refused, and [a second exchange](#a-code-is-exchanged-once) of the code revokes it.

**An exchange reads the code and its grant, never the session that issued them.** Everything it
checks either comes with the code — the PKCE challenge, the `nonce` the id token repeats — or is
already on [the grant](grants.md#what-a-grant-is): the client, the person, the scopes, when they
authenticated, the claims asked for. A session therefore does not have to outlive its code, and a
code issued near the end of a flow's time is exchangeable for its whole lifetime, the session
collected or not.

### How long a code is exchangeable

**A code is exchangeable for a lifetime of its own, counted from when it was issued.**
`auth.authorization-code.expiration` says how long, a minute unless a deployment says otherwise,
where RFC 6749 §4.1.2 allows up to ten. A client exchanges a code as soon as the person is
redirected back to it, so a minute covers a slow network and a retry, and leaves a code that leaked
little time to be used. How fast the person got
through the flow has no bearing on it: a code ending with its session would stay exchangeable for
nearly the whole flow's time when they were quick, and for a moment when they were slow. [The design
FAQ](design-faq.md#how-long-is-an-authorization-code-exchangeable) holds the lifetimes that lost.

### A code is exchanged once

**An authorization code is exchanged once**, as RFC 6749 §10.5 requires. The exchange that is
issued tokens is the one that spends it: the code is marked in the transaction that writes those
tokens, so two exchanges racing over one code are issued one set between them, and an exchange that
fails while issuing leaves the code unspent.

**A second exchange is refused, and revokes the grant the code was issued under.** RFC 6749 §4.1.2
recommends it. A code presented twice is either a client that lost track of its own exchange or a
code somebody else is using, and the two cannot be told apart; revoking the grant — under which the
first exchange's tokens and every refresh descended from them stand — is what takes back the tokens
of whichever of them came first. A client that retries an exchange whose answer it lost pays for
that: the person signs in again. The code names the grant its authorization opened, which is how [a
replay reaches it](grants.md#how-a-revocation-reaches-a-grant) rather than through the session the
grant came from, which is collected long before most grants end.

**Only an exchange that passes every other check is a second one.** Client authentication and the
PKCE verifier are checked before the code is spent, and a request failing either is refused for that
reason and revokes nothing. A code alone is what leaks — into a log, a browser's history, a
`Referer` — and a party holding only that is not handed a way to sign a person out of the client
that exchanged it. [The design
FAQ](design-faq.md#does-any-presentation-of-a-spent-authorization-code-revoke-what-it-was-exchanged-for)
argues the alternative.

**A spent code is kept at least until its own lifetime ends, not deleted when it is exchanged.** A
replay is recognised by the code it presents: a row deleted on exchange would make the second
exchange read as a code nobody issued, refused like any unknown one and revoking nothing. Kept that
long, a replay is recognised for as long as the code could have been exchanged at all; [the
grants](grants.md#what-is-collected) hold what collects it afterwards.

**A code presented after its lifetime is refused as expired, and revokes nothing**, exchanged or
not. The revocation answers a code that reached somebody who exchanged it before the client did, and
both of them exchange within its lifetime, the client because it exchanges as soon as it is
redirected. [The design FAQ](design-faq.md#how-long-is-a-spent-authorization-code-kept) holds the
retention that lost.

## What implements it

**`OAuth2AuthorizeInteractiveFlowTypeHandler` is the type**: the terminal effect, the entries an
operator reads of the request, and that it hands off once — the member [the
engine](interactive-flow.md#the-engine) asks of a type.
**`OAuth2AuthorizeInteractiveFlowTypeManager` is its manager**: `startAuthorizationWith` validates a
request and starts its session with its steps, and the manager alone reads and writes the OAuth2
record, kept in `interactive_flow_session_type_oauth2_authorize`. The steps themselves are packages
of their own under `business.flow.step`.

**`AuthorizationCodeManager` owns the code, one per grant.** The primary key over `grant_id` is what
makes a second impossible, and a session opens one grant, so a completion that lost the race is
refused at [the grant](grants.md#what-implements-it) before it reaches its code. The code names no
session: it outlives the one that issued it, and reaches it through its grant while the session is
there to be reached.

## What this document does not settle

**It does not keep a session between authorizations.** Every authorization signs the person in
anew, which is what makes `max_age`, `prompt=login` and `prompt=select_account` satisfied by
construction on this server's own pages and `prompt=none` never, and what leaves a provider's
session the only one to ask them of — [security](security.md#when-the-person-authenticated) argues
it.

**It does not answer `prompt=none` with `consent_required`.** That waits on a session kept between
authorizations: without one, `none` is refused with `login_required` before consent is reached.

**It does not serve two submissions racing to complete it.** One that loses the version check while
the other is still completing fails the session, as [any conflict
does](interactive-flow.md#the-session), so neither is handed a code and the person starts again from
the client. One arriving after the other finished is a later request like any other.

**It does not resend a hand-off that never arrived.** A request that completed the session and
failed before answering leaves a code nobody was given; a later request is told the authorization
has completed, and the person starts again from the client. Resending the code would be the second
hand-off the rule above refuses.

---

← [How the system works](index.md)
