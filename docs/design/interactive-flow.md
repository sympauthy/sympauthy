# The interactive flow

Signing in is not the only thing this server needs a browser for. Enrolling a second factor,
confirming an action a client asked for, re-proving who you are before something sensitive, linking
a third-party identity — and whatever is added next — all need the same things: a page to send a
person to, a way to remember where they were, and a rule for what comes next.

**They are not separate flows. They are separate purposes, sequenced by one engine over one
session.** This document is that engine — the only subsystem here where reading the code in file
order does not explain it.

## Purposes

**`InteractiveFlowPurpose` is the authoritative list, and its KDoc is the authoritative description
of each value.** Read it before adding one. What this document holds is the part the enum cannot
say: the three roles a purpose plays, and how the engine treats each.

| Role | A purpose has this role when | Owns the handoff at the end |
| --- | --- | --- |
| initiating | it is the reason the session was created at all | yes |
| gate | it must be satisfied before another purpose may run | no |
| follow-up | another purpose adds it, right after itself, once it knows it is needed | no |

Authorizing a client is initiating; confirming that the person meant to start this is a gate;
challenging for a second factor is a follow-up. Those are illustrations of the criterion, not the
set — the roles are what a new purpose has to be classified into, and the classification decides
where in the order it goes and whether it may complete the session.

**A purpose has a role in a session, not once and for all.** Linking a provider initiates the
session of a link a client started, and is a gate in front of an authorization whose provider
sign-in asserted the identifier of an existing account. One purpose doing one thing whichever way it
was entered is what keeps two copies of it from drifting.

A session's purposes are **ordered**: the gates in front of the purpose they guard, and each
follow-up right after the purpose that needs it. The list **grows** while the session runs: a
follow-up is inserted once its purpose knows it is needed, and a gate in front of the purpose it
guards once something asks for it — the person resetting a forgotten password from the sign-in step,
or a provider sign-in that [collided with an existing
account](design-faq.md#is-a-provider-sign-in-asserting-an-existing-accounts-identifier-merged-into-it)
gaining a re-authentication and a provider link.

**A gate proving an account names it on its own record, and sets it on the session only once it is
proven.** A gate put in front of a sign-in runs while nobody is signed in, and the purpose behind it
reads a session with an account as one somebody signed in to. Until the proof, the session has no
account, so a gate skipped or reordered strands the person on the sign-in it stood in front of rather
than letting the flow run on an account nobody proved. [The design
FAQ](design-faq.md#when-is-the-account-a-re-authentication-proves-set-on-the-session) holds the
moments that lost.

**While such a gate names an account, nothing else gives the session one.** A sign-in, a sign-up and
a password reset each set an account on a session that has none, so each is refused there for as long
as the gate stands, and proving the named account refuses a session already holding another. The
gate is put in front of every purpose the session carries, a gate the person asked for included, so
that it is the purpose driving the session from the moment it is added.

## The session

`InteractiveFlowSession` is the primitive, and it is sealed: its subtypes are the states a flow can
be in, `OnGoing` and the terminal ones beside it. **It carries only flow-generic state** — what the
engine needs to sequence purposes over it and to hand the person back where they came from, and what
frames every page the person is shown, such as the ordered purpose list, [where it hands them
back](#how-a-session-hands-the-person-back) and [the languages the pages are shown
in](#what-frames-every-page). The type is the authority on which fields those are.

**Which purpose and which client started it are stored rather than derived**, and set once. Gates
are put in front and follow-ups inserted at runtime, so no positional rule over the purpose list
stays correct as the chain grows; and the client sits on the attached record of whichever purpose
initiated the session, so no rule reaching for it there stays correct as purposes gain initiators.
The client is written in the same transaction as the record it duplicates and never written again,
which is what keeps the two from disagreeing.

**The languages a client named for the pages are kept on the session too**, set once and never
written again. They frame every page of the session, its error page among them, and a request
refused before the person saw anything still sends them to that error page — which reads no attached
record, so the languages cannot live on the record of the purpose whose request named them. Only an
authorization request names them today, as [its
`ui_locales`](oauth2-authorization.md#what-a-request-becomes).

**A session has the time `auth.interactive-flow.expiration` allows, from when it starts, whatever
purpose started it.** That bounds the whole of what a person goes through — signing in, the claims
collected, a second factor — and nothing the session hands out: an authorization code has [a
lifetime of its own](oauth2-authorization.md#how-long-a-code-is-exchangeable), so a session
expiring, or collected, takes no code out of service.

**A second factor being enrolled belongs to the session enrolling it.** The secret the enrollment
step shows is kept until that session confirms it or is collected, so the page loading the step
again — a reload, a second tab — shows the key already in the authenticator rather than a new one,
and another session of the same account neither reads that secret nor replaces it. Confirming it
makes it the account's, and drops the secret any other session was showing. [The design
FAQ](design-faq.md#whose-is-a-totp-secret-waiting-to-be-confirmed) holds the shapes that lost.

**Concern-specific state is not on the session.** Each purpose that needs to remember something has
its **own record, keyed by the session id**, in its own table, fetched on demand through its own
manager — the OAuth2 request context is one such record, what a confirm was for is another.

The alternative — one session row that grows a column per purpose — fails on the first purpose that
is optional, because every other purpose then carries columns that are null for it and the row stops
saying anything about what a valid session is. It also makes every purpose's state readable by every
other, which is exactly what the split is protecting: a handler cannot accidentally depend on
another purpose's data if it has to ask another manager for it.

**A failed session never reads an attached record.** The failure path needs the session's id and its
flow, and nothing else, so it works even when the record that would explain the failure is the thing
that is missing.

**The session carries a version, and every lifecycle mutation but its failure checks it.** Two
tabs, a double submit, or a replayed callback all become one write that succeeds and one that finds
the version moved, rather than two writes that both look fine. The one that lost is sent where the
session now stands: where its sibling ended it, or to the error page when the session was still
running, since a conflict fails it. A failure is written only while the session is still running
instead, because the request failing it has usually moved the version itself, and a session another
request already ended keeps the outcome it ended with.

## How a session hands the person back

**A session hands the person back to whoever started it, whatever way it ends.** Where to is decided
once, when the session starts, and kept on the session itself rather than on the record of the
purpose that started it — so a failed session, which [reads no attached record](#the-session), still
knows where its person goes. A session whose start request named nowhere this server may send them
has nowhere to go, and is left only through its error page: an authorization request from an
unknown client, or naming a redirect URI the client does not declare.

**An authorization answers through the protocol**, on the request's redirect URI: its code when it
completes, an OAuth2 error when it does not. What that error is, and when there is none, is [the
authorization's](oauth2-authorization.md#how-the-session-ends) to say.

**Any other flow a client started returns to a page the client declared.** Enrolling a second factor
and linking a provider are the purposes started that way today, by the client from its own account
screen or by an administrator for it. `clients.<id>.return-uri` is where they return, and a start
request may name another URL as `return_uri` only where the client lists it under
`allowed-return-uris`, compared as [a redirect URI is](security.md#the-protocol-surfaces). A client
declaring neither cannot start one, so every such flow that starts has somewhere to return to. A
return destination is never a redirect URI: a page that was not built to exchange a code would leave
it in its URL, so the two lists are never read for each other. [The design
FAQ](design-faq.md#where-does-a-flow-a-client-started-return-the-person-to) holds the shapes that
lost.

**The return names the flow, and how it ended where it did not complete.** `sympauthy_flow` is
the value [the session's initiating purpose is published
by](#a-purpose-is-published-by-its-value-alone), so one page can serve every flow and branch on it.
`sympauthy_flow_error` is present only where the flow did not complete, and holds the code the error
page publishes for the same failure — `auth.interactive_flow_session.cancelled` where the person
left a session still running. The names are prefixed because the page is the client's own and may
already use OAuth2's `error` and `state`.

**A start request may carry a `return_state`, which comes back unchanged as
`sympauthy_return_state`.** The return is a plain redirect anyone can link a person to, so a client
that sent a value it can check tells a real return from a forged one, as OAuth2's `state` lets it do
for an authorization. Even so, the parameters say what to show the person; what the account now
holds is read through the client API. [The design
FAQ](design-faq.md#what-does-a-return-destination-receive) holds the names that lost.

### Leaving goes through this server

**Every page of every flow lets the person leave it.** Each step answering a `GET` carries a
`cancel_url` leading to `GET /api/v1/flow/cancel`, which ends a session still running as cancelled —
its admin page and the flow metric say so — and redirects the person where the session hands them
back. A session that has already ended keeps its outcome, and the person is only sent away, told
what ended it: one that completed or was cancelled before its expiration passed is never answered as
expired, though the flow sends it to the error page as it does every expired session. A session the
link cannot end is shown the step it stands on and never advanced, and a state that resolves to no
session is sent to the error page, which answers its refusal.

**It ends a session on a `GET` and answers with a redirect, departing from two rules
deliberately.** [The API standard](../standards/api-standard.md#routes) has an action that is not a
state change on a resource sent as a `POST`, and a [step endpoint](#writing-a-step-endpoint) answers
with JSON rather than navigating the browser. A URL the page navigates to works from every page
without the page sending a request first. It is safe only because the page goes there when the
person presses its way out, and never offers `cancel_url` as a link: a browser loads the target of
a link nobody followed — a long-press preview does — and that load would end the session while the
person is still on the page. The URL never appears in a mail, and the state it carries is already
in every URL a flow response holds. Leaving is not a step, so a step still exposes at most two
operations. [The design FAQ](design-faq.md#how-does-a-person-leave-a-flow) holds the shapes that
lost.

## What frames every page

**What frames every page is read once, from the session's context, rather than off a step.**
`GET /api/v1/flow/context` answers the client the session was started for and the languages it was
started with, whatever the session has become — running, ended, expired or failed — since the error
page needs both as much as any step does. A `state` resolving to no session is answered with an
empty context rather than refused, so the error page draws for it as well. The context is not a
step: it never answers a redirect, and holds no step's configuration, which stays split per step.

**No step carries the client.** A page loads the context before drawing any step and names the
client from it, so a session no client started — an enrolment an administrator asked for — names
none on any page. A copy of the client on every step would be a second place to keep in step with
the first; [the design FAQ](design-faq.md#how-is-a-client-named-to-a-person-and-to-an-operator)
holds the shapes that lost.

**The pages choose the language, and say it on every call.** A page is drawn in the first of the
session's languages it translates, ahead of the browser's own, and sends that language as
`Accept-Language` on every call to the flow API. The server picks nothing from the session's
languages itself and renders its own text in [the locale of the
request](../standards/i18n-standard.md#locale): only the pages know which languages they translate,
and one choice, made by them and said on every call, is what keeps a page and the server's text on
it in one language. A deployment running its own pages honours the languages by doing the same, and
pages saying no `Accept-Language` of their own are answered in the browser's. [The design
FAQ](design-faq.md#who-chooses-the-language-a-flow-is-shown-in) holds the shapes that lost.

## The engine

`InteractiveFlowEngine.advance(session)` is the only thing that decides what happens next, and the
only thing that mutates the session. It walks the purposes in order and asks each one, through its
handler, whether it still needs a step:

1. The first purpose whose handler returns a step yields that step, and the walk stops.
2. A purpose whose handler returns nothing is complete. The engine marks it so and inserts that
   purpose's follow-ups **immediately after it** — which is why a gate's follow-up runs *before* the
   purpose the gate was protecting.
3. When every purpose has resolved, the engine has each handler prepare its terminal effect, in
   order, then moves the session to completed and applies them all — or fails it on the first
   that refuses, without applying any.

It returns an `InteractiveFlowStepResult`: the session as it now stands, and the step to send the
person to.

**The hand-off goes to the request that completed the session.** The engine answers `Complete` to
the call that completes it, so a request asks the engine once, after its work, and that work never
completes the session itself — a manager that did would leave its own request finding a session
already completed, which is what every later request looks like. A session already completed when
the engine is asked — a reload, a second tab, the request that lost the version check — gets what
its initiating purpose says of a repeat: handed back again, or `AlreadyCompleted` where that purpose
hands off once, which sends the person to the error page to be told the flow is over. Whether a
purpose does, and why, is said on its handler.

**A request whose work branches on the current purpose reads it once, before that work, and the
reading writes nothing.** The sign-in step, a password's `POST`, a provider's authorize route and
its callback are each handed the purpose driving the session and the step it presents, from one walk
of the purposes that marks none completed and inserts nothing, and every branch in the request
decides from that one reading. Two readings of one session disagree when another request moves it
between them, so a request deciding from two is deciding from neither. A request whose work branches
on nothing reads nothing, and the walk `advance` takes after the work is unchanged. [The design
FAQ](design-faq.md#is-the-current-purpose-read-where-each-branch-asks-or-once-per-request) holds the
shapes that lost.

**A step is abstract and carries no URI.** `InteractiveFlowStep` is a sealed set of what has to
happen — sign in, confirm, enrol a factor, collect claims, validate them, authorize with a provider
— and turning one into a URL happens at the API boundary, from the page addresses a deployment
configured. That is what keeps the engine transport-free and testable without a controller.

**A step carries what its page needs that only the purpose presenting it knows.** Authorizing with a
provider names the provider, and signing in names the account a re-authentication asks to be proven
and whether the person may leave the page to sign up or reset a password, which a re-authentication
does not allow. A page reads these off the step rather than asking which purpose is current.
Whether it then offers sign-up or the reset also depends on the client and the flow, read where the
page is served.

**Completing is one transaction, and it is where a sign-up becomes an account.** The terminal
effects, the promotion of whatever the session signed up and the completion write commit together
or not at all — everything before them is deliberately not, because a flow a person is still
walking through is many requests and no transaction spans them. The completion write comes before
the effects, so a session that moved or was collected while they were prepared is refused before
anything is written against its account. What a promotion is, why it comes first, and what it has
to take turns with, is [the provisional user](provisional-user.md).

**A terminal effect is decided before that transaction and written inside it.** The promotion's
locks are held until the transaction commits, and [the locking
standard](../standards/locking-standard.md) forbids holding one across I/O — so whatever a purpose
has to ask outside the database to decide its effect, it asks while the effect is prepared, and
what it hands the engine is the writes alone. The decision travels to those writes in memory rather
than through the session: two requests completing one session each decide, and only the one that
commits applies what it decided.

**A mail an effect sends is one of its writes.** It is written inside the completion transaction
and leaves only once that has committed, so a completion that rolls back — the request that lost the
version check, a sign-up whose identifier was taken — takes it back with the rest, and nobody is
told about a change that did not happen. When it leaves and how long it is tried is
[delivery](delivery.md)'s.

## The handlers

**`InteractiveFlowPurposeHandler` is one purpose's answers to the engine, and its KDoc is the
authority on what each member is asked.** Which of them a new handler has to implement and which
default is stated there; what this document holds is the part the interface cannot say — why a
handler may only answer, and what the engine does with each answer it gives.

### A purpose handler is pure

**A handler reads the session and describes what its purpose needs. It never mutates or persists
anything.** Appending purposes, marking one complete, completing or failing the session are the
engine's, exclusively. A handler that writes is a handler whose effects happen even when a purpose
earlier in the list turns out to still need a step.

**`nextStepOrNull` is a pure query, and the endpoint serving that step must mirror it.** A step's
`GET` decides for itself whether it applies, and if that predicate and the handler disagree, the
result is a redirect loop rather than an error — the engine sends the person to a page that
immediately decides it has nothing to do. [The design
FAQ](design-faq.md#is-a-steps-get-served-only-where-the-current-purpose-presents-its-page) holds
why a step's `GET` is not gated on the purpose its request reads.

**A terminal effect may fail the flow.** It is prepared as either the writes it comes to or a
failure carrying the exception, which is how a purpose that only discovers a problem at the end — no
scope was granted — stops the session instead of completing it. A refusal comes before the
completion transaction opens, so nothing is promoted for a flow that was going to fail.

**There is no registration list to edit.** The registry injects every handler bean and indexes them
by purpose, so a new handler is wired up by existing. A purpose with no handler fails at runtime,
and a test asserts that every enum value resolves — so the gap is a build failure, not a production
one.

### A credential is applied beside the handler

**What a verified credential does to the session is its purpose's, and a component of that purpose
applies it.** A password or a provider's callback is verified the same way whatever drives the
session, and answers only what it verified: the account a password matched and the password that
matched it, or the identity a provider vouched for and the account already linked to it. Nothing is
bound, created or refreshed by verifying, for [the reason the design FAQ
gives](design-faq.md#does-verifying-a-providers-identity-create-the-account-it-belongs-to). One
dispatch, `InteractiveFlowCredentialDispatcher`, reads the request's current purpose and the
session, and picks the purpose that applies the credential:

1. where a re-authentication is current, it proves the account it names, or refuses another;
2. wherever the session may still take any account, the authorization establishes one, whatever
   purpose is current — creating an account and gating the session on a collision are its alone;
3. where a provider link is current on a fixed account, it links a provider's identity;
4. anywhere else nothing is applied, and the person is sent where the session stands.

Which provider a session may be sent to is picked the same way, so the order is written once. The
registry resolves each purpose's component as it does its handler.

**The component is not the handler, because applying a credential writes.** A handler is asked
whenever the purposes are walked, by whichever request walks them, so a write from one would happen
even where a purpose earlier in the list still needs a step — the reason [a handler is
pure](#a-purpose-handler-is-pure). A component is asked only by the dispatch, on the one request
carrying a credential, for the one purpose it picked. [The design
FAQ](design-faq.md#is-a-credential-applied-by-its-purposes-handler) holds the shapes that lost.

**Only a credential is dispatched.** The reset's code, a confirmation, the claims, a second factor,
a sign-up and a new password are each taken by one purpose's page, and call that purpose's manager
directly: with one purpose taking them, there is nothing to pick between.

### A handler describes its own purpose

**`debugInformation` is what an operator reads when a session is stuck**, one code and one value at
a time, published by the admin API. The handler owns it because the handler is the only thing that
knows what its purpose means.

**It is required rather than defaulted to nothing.** A purpose that shipped contributing nothing
here would be discovered by whoever is debugging that exact purpose, at the worst possible moment,
so the compiler asks every handler for it and the gap is a build failure rather than a production
one.

**It takes the session in any state, and must answer for any shape of one.** No user, no attached
record, a terminal status: each emits the code with no value rather than throwing. This is called
precisely when a session is malformed, and nothing catches around the call — a swallowed exception
would make a handler that cannot describe a session look like one with nothing to say — so the
handler's own test is what holds the rule, and it covers those three shapes rather than only the
happy path. It is the one member taking the base type: the most valuable session to describe is a
failed one, and every attached-record read it needs already takes the base type too.

**It emits what an operator can act on, and never a credential.** A TOTP seed and the recovery codes
beside it are never among the entries — one published there is a second factor defeated for good,
and undoing it means re-enrolling the person. Neither is the authorization code. A value that exists
so that only the client and the browser hold it — an OAuth2 `state`, an OpenID Connect `nonce` — is
reported as present or absent rather than published. What stops a caller driving somebody else's
flow is the signed state, so this may say what a session *is* and never anything that substitutes
for what drives it.

**A code is a key, and the interface owns the label** — [the design
FAQ](design-faq.md#is-a-purposes-debug-entry-named-by-a-label-a-typed-field-or-a-code) holds the
shapes that lost. The interface reading a session switches on the code to choose what to call the
value and how to draw it, so a code is never renamed or removed without breaking it, and one a
handler adds is listed beside the others where the admin API describes them. The server writes no
label beside it: the interface already has to know a code to choose how to draw it, and a label
sent with the code would be a second name for the same entry, and one to switch on instead.

**Each entry says how its value is rendered** — text, a list of text, a date or a presence — and its
value is that type rather than a string. That is what keeps the list generic: an interface holding
no label for a code yet still draws the value properly under the code itself, so a purpose gaining
an entry needs no release of the interface in step with it. A value that stood in for a meaning in
words becomes an entry of its own instead: a confirmation an administrator started says so in an
`initiated_by` entry beside the client, since a client with no value would read as a missing
record.

**What a failed session failed with is rendered by the server, and that is not the same rule.** Its
two messages have been bundle keys since they were thrown, rendered on every other surface that
carries them, and the server already holds the sentence an interface would otherwise have to write
again. So the session's page publishes both the keys and the sentences they name, read against the
locale the operator's own request asks for — and a key this deployment holds no message under yields
no sentence rather than a dotted identifier, the key beside it still saying what happened.

**A session that ran out of time ended with a failure too, and it is the same one.** Nothing refused
anything and no column records it, so the failure is named once — beside the session model, where
both the projection that routes the person and the page that answers an operator read it — rather
than synthesised twice with two chances to drift. An expired session therefore publishes every error
field a failed one does.

**Both halves are rendered the way the error page rendered them**, through the same mapper and as
the same terminal failure. An operator asking what a person was told is asking about that page, and
two renderings of one failure are two sentences to reconcile the first time they disagree — so a
failure naming no message of its own carries the generic sentence that was on the screen, and the
code published beside it is the one that sentence was read under rather than the absence the row
holds. The technical half is asked for whatever `features.print-details-in-error` says, which is
what that mapper's override is for, and the reason is [the API
standard](../standards/api-standard.md#errors)'s.

### A purpose is published by its value alone

**The admin API names a purpose by the value it is published under, and its name is the capability
document's.** The session collection's `purpose` filter enumerates every purpose under the name
`fields.interactive_flow_purpose.<value>.name` gives it, in the language the request asks for, as
[the collection standard](../standards/collection-standard.md#where-a-name-in-it-comes-from) has
every closed set named. A label on each session as well would be a second copy of that name, and
the one no bundle reaches. So a purpose reaches a caller as a string wherever the session names
one — the purpose it was started for, the one it is stopped at, each entry of its list — and the
interface reads the name a person sees where it reads every other value's.

**Only an initiating purpose is published as a session's initiating purpose.** A gate or a
follow-up runs inside a session another purpose started, so the allowed values of an
`initiating_purpose` field leave it out rather than advertise a value no session holds; [the
roles](#purposes) are what decides which are listed.

## Extending the engine

Adding a purpose, adding a step and writing the endpoint that serves one are each set out below.

### Adding a purpose

1. Add the value to the enum, with a KDoc saying what it is for and which role it plays, and to
   the allowed values of every admin API field publishing a purpose — of an `initiating_purpose`
   field only when its role is initiating.
2. Write its handler as a bean, implementing the members `InteractiveFlowPurposeHandler` requires
   and whichever of the defaulted ones it needs.
3. If it has state of its own, add a record keyed by the session id, its table in every dialect,
   and a manager that reads and writes it.
4. Give it an entry point. There is no generic "start a flow" endpoint: each purpose is initiated by
   whatever asks for it, which creates the session with the ordered purpose list, names the client
   it is for and [where it hands the person back](#how-a-session-hands-the-person-back), and
   persists any attached record **in the same transaction** — then hands the session it got back to
   `InteractiveAuthFlowSessionControllerUtil`, which records where it was started from, as [the
   `api` layer standard](../standards/api-layer-code-standard.md#the-flow-controller) requires. A
   purpose a client starts resolves its `return_uri` the way the existing ones do, rather than
   adding a key every client has to consider.
5. Test the handler's branches directly — including that `debugInformation` answers for a session
   with no user, no attached record and a terminal status with every code it emits, and that no
   credential is among them — list its codes where the admin API describes them, and add an
   integration test that drives the flow.

### Adding a step

1. Add it to the sealed step type — an object, or a class when the step is parameterised.
2. Map it to a redirect, from the page address the flow's configuration names.
3. Serve it as an endpoint under the flow surface, gated on the session token, going through
   `InteractiveAuthFlowSessionControllerUtil` rather than decoding the state itself.
4. Make its applicability predicate mirror the handler's, or expect a loop.

### Writing a step endpoint

**Every flow handler goes through `InteractiveAuthFlowSessionControllerUtil`.** It verifies the
signed state, loads the session, records where the request came from, runs the work, asks the engine
what comes next, turns that into a redirect, and translates a failure into either a retryable error
or a failed session. A controller that decodes state, loads a session or builds a redirect itself is
re-doing work the helper already does identically everywhere else — and doing at least one part of
it slightly differently.

**A handler binds the observed request and passes it to the helper.** It is read once at the
boundary and threaded down as an ordinary parameter, which [the security
context](security-context.md) requires of everything that reads where a request came from; a step
that binds it is a step whose places are recorded by having been written the ordinary way.

**A step exposes at most two operations.** A `GET` returns the step's configuration *or* a redirect,
never both; a `POST` applies the action and returns a redirect. When the redirect is present, the
configuration fields are absent, and the client tests for the redirect first.

**A step's response resource describes the UI and nothing else.** No sequencing, no prerequisites,
no purpose, no OAuth2 request data. What the pages are allowed to know is what they have to render,
because everything else is a decision the server has already made and the client must not re-make.
[The session's context](#what-frames-every-page) is not a step, and carries the languages an
authorization request named because choosing among them is the pages' to do.

**A rule a value typed is checked against is published as a code, and the page writes the
sentence.** The `password_rules` a step choosing a password carries are each a code, the type of its
value and the value the deployment configured, as [a purpose's debug entry
is](#a-handler-describes-its-own-purpose): a page keys its wording on the code in the person's
language, and draws by its type a rule whose code it does not know yet, so a rule added later is one
more entry rather than a field every page must learn. Their types are a set of their own, apart from
the debug entries', and `PasswordRule` is the authority on both. [A claim's name is localised by the
server](../standards/i18n-standard.md#a-bundle-per-audience) because the claim is the deployment's;
a rule is the server's own, and its code is what a page is written against.

**What a claim is for is said in a hint where one is defined, and a claim with none carries
none.** A claim a step asks for carries a `hint` where the display messages define one under
`claims.<id>.hint`, read in the person's language as its name is. A claim with none is answered
without the member rather than with its identifier, as its name falls back to. [The design
FAQ](design-faq.md#where-is-a-hint-under-a-claim-defined) holds why, and where else it could have
been written; who may write one is [left open](claims.md#what-this-document-does-not-settle).

**The shape of an input a page draws is a field of its own.** A page cannot draw an input whose
shape it does not know. Both steps a validation code is typed on publish `code_length`, the length
`advanced.validation-code.length` configures, so the reset's code step is the same whatever login
was typed and the claims validation step answers alike. [The design
FAQ](design-faq.md#how-does-a-page-learn-how-many-digits-a-validation-code-has) holds the shapes
that lost.

**Every step answering a `GET` carries a `cancel_url`, the error page included**, so a person can
[leave the flow](#leaving-goes-through-this-server) from whichever page they are on. It is
absent where there is nowhere to send them: the `state` resolves to no session, the session has
[nowhere to hand them back](#how-a-session-hands-the-person-back), or it is an authorization that
has already completed, whose code went to the client and to which OAuth2 defines no second answer.
It is absent beside a redirect too, like every other field.

**Every URL in a flow response carries the state.** They are built through the step URI mapper,
never assembled by hand, because a link that loses the state is a page that cannot continue the flow
and whose failure looks like a session expiry.

## What this document does not settle

**It does not let a client choose the steps.** A client asks for a purpose; which steps that implies
is the server's, derived from configuration and from what the person has already done.

**It does not throttle anything.** Nothing limits how many times a credential, a validation code or
a second factor may be attempted within a session. This is a known gap with its own work, not a
decision.

**It does not resume across sessions.** An expired session is gone: a scheduled job collects it
with its attached records, and [another](provisional-user.md#collecting-one-that-never-will) the
account a sign-up had not finished creating, once the session is. A person starts again from the
client that sent them.

**One attached record is read rather than collected, where the flow completed.** [The places a
session was driven from](security-context.md#what-is-kept-and-for-how-long) are attached to it, one
row per distinct place. Completing the flow folds the one a credential was proven at into that
person's own record and consumes them all; what the cleaner collects is
therefore only the places of flows that never finished. It is the one thing a session writes whose
contents outlive it — deliberately, because [the security context](security-context.md) keeps a
place for months and a session for half an hour, and only the row a proof stamped is ever read that
way.

**It does not give one flow a return destination of its own.** A client's return URI serves every
flow it starts, and one page branches on `sympauthy_flow`. A deployment needing a separate page per
flow is open: a map of flows on the client, keyed by purpose and reusing the same keys, can be added
without changing any key the client declares today.

**It does not let a flow other than an authorization name its languages.** Enrolling a second factor
and linking a provider start with none, and their pages draw in the browser's language. A start
request carrying `ui_locales` can be added to them without changing the session, which already keeps
the languages whatever purpose started it. Handing the languages on to a provider the person signs
in through is open too.

**It does not record who left, or from which step.** A session's outcome and the flow metric say a
person left; a trail of each departure belongs to an audit log nothing writes yet.

**It does not serve a step only where the current purpose presents its page.** A step's `GET`
decides for itself whether it applies, and some are served more widely than any purpose's answer
names; settling each case changes what a person is answered, and is a feature of its own.

**It does not model steps that branch on client-supplied data.** Every predicate is a function of
the session and the configuration. A step that needed the client to say which of two paths to take
would be a purpose, not a step — and a path the person chooses is one too: the password reset is a
gate the person's request adds, rather than a branch of the sign-in step.

---

← [How the system works](index.md)
