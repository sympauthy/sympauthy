# The interactive flow

Signing in is not the only thing this server needs a browser for. Enrolling a second factor,
confirming an action a client asked for, re-proving who you are before something sensitive, linking
a third-party identity — and whatever is added next — all need the same things: a page to send a
person to, a way to remember where they were, and a rule for what comes next.

**A session runs one type of flow, and the person reaches its end through steps.** The type is what
the session is for — what whoever started it wants the person to achieve: signing in to a client,
enrolling a second factor, linking a provider. A step is one page the person goes through on the
way. One engine sequences the steps of every type over one session. This document is that engine —
the only subsystem here where reading the code in file order does not explain it.

## Types and steps

**`InteractiveFlowType` is the authoritative list of types and `InteractiveFlowStep` of steps, and
their KDocs are the authoritative description of each value**, the steps a type starts its session
with and the page each step has among them. Read them before adding one. What this document holds
is the part the enums cannot say: what a type owns, what a step is made of, and how the engine
treats the roles a step plays.

### A type is what the session is for

**A session's type is decided when it starts, by whatever starts it, and never changes.** An
authorization request starts an `oauth2_authorize`; a client or an administrator starts an
`mfa_enrollment` or a `link_provider`. The type owns what is not any one step's:

- how the session starts, the steps it starts with, and the record that start writes — an
  authorization's [OAuth2 record](oauth2-authorization.md#what-a-request-becomes);
- [where the session hands the person back](#how-a-session-hands-the-person-back), and whether it
  hands them back more than once;
- what completing does for whoever started it — an authorization grants the scopes and issues its
  code;
- what its steps read of it, such as the client, and for an authorization the audience whose
  claims are collected, the scopes consented and the invitation that brought the person.

**A type is not a step.** It has no page of its own, so an operator reading where a person stopped
reads a step, and never the type. [The design
FAQ](design-faq.md#is-a-sessions-type-one-of-its-steps) holds the shape that lost.

### A step is one page

**A step is one page the person goes through, and everything that serves that page.** It has:

- a page, whose URL the configured flow declares under `flows.<id>`;
- a controller answering that page under `/api/v1/flow`;
- a handler telling the engine whether the step still needs its page, and what settles it;
- a manager applying what the page submits, and keeping the step's record where it has one.

**A step has one page.** Work that spans two pages is two steps, each settled by its own fact:
collecting the claims and validating them, picking a second factor and answering it, asking for a
password reset, proving its code and choosing the new password. Each step is then a place a person
can be stopped at, and an operator reads which page that is rather than which part of a larger
step. [The design FAQ](design-faq.md#may-a-step-span-several-pages) holds the shape that lost.

**A walk carries what its steps share, and a step never asks another.** Collecting the claims and
validating them answer from the same claims of the account, and the same record and client of the
authorization they are collected for. The engine reads each once per walk of the steps, on first
use, and hands that `InteractiveFlowWalkContext` to every step it asks, so the two answer from one
read rather than from two that agree. Nothing a walk does between two steps writes what it holds,
and nothing it holds outlives the walk: the next request reads afresh. [The design
FAQ](design-faq.md#is-what-two-steps-share-read-by-each-of-them-or-once-per-walk) holds the shapes
that lost.

**Signing in and signing up are two steps, settled by one fact**: the session holding an account,
however it came to hold it. Each can then be put in a type without the other — a type that must sign
an existing account in carries the sign-in alone, one an invitation sends a person to the sign-up
alone. [The design FAQ](design-faq.md#are-signing-in-and-signing-up-one-step) holds the shape that
lost.

**A page may serve more than one step.** The sign-in page serves the re-authentication too, naming
the account to prove, and the sign-up where the configured flow declares no sign-up page. A
provider link's page is the provider's own authorization page, which no configured flow declares.

**A page reached by a link is served beside the step the session stands on, and submitting it is
what records its step.** The sign-in page links to the sign-up page and to the password reset's,
and the second factor's selection page to each method's page. Following the link writes nothing:
the session still stands where it did, the browser's Back returns to the page before, and the
person can still take the other way — sign in after all, or skip an optional second factor.
Submitting the page is what changes the session: a sign-up settles the sign-in by giving the
session an account, asking for a reset puts the reset's steps in front of the sign-in, and
answering a method puts the method's step right after the selection, already settled. Which pages
are served beside which step is [listed once](#the-routes-served-beside-a-step). [The design
FAQ](design-faq.md#is-following-a-link-between-two-pages-a-write) holds the shape that lost.

### The roles a step plays

| Role | A step has this role when |
| --- | --- |
| gate | it must be settled before another step may run |
| follow-up | another step adds it, right after itself, once it knows it is needed |

Confirming that the person meant to start this is a gate; challenging for a second factor is a
follow-up of the sign-in. Those are illustrations of the criterion, not the set — the roles are what
a new step has to be classified into, and the classification decides where in the order it goes.
A step a type starts its session with plays neither: it is what the type is made of.

**A step has a role in a session, not once and for all.** Linking a provider is a step the
`link_provider` type starts with, and a gate in front of an authorization whose provider sign-in
asserted the identifier of an existing account. One step doing one thing whichever way it was
entered is what keeps two copies of it from drifting.

A session's steps are **ordered**: the gates in front of the step they guard, and each follow-up
right after the step that needs it. The list **grows** while the session runs: a follow-up is
inserted once its step knows it is needed, and a gate in front of the step it guards once something
asks for it — the person resetting a forgotten password from the sign-in page, or a provider sign-in
that [collided with an existing
account](design-faq.md#is-a-provider-sign-in-asserting-an-existing-accounts-identifier-merged-into-it)
gaining a re-authentication and a provider link.

**The second factor follows the step that established the account.** It is a follow-up of the
sign-in and of the sign-up, inserted right after whichever settled the session's account, and of a
re-authentication proving one: a challenge for an account already enrolled, an enrollment for one
that signed up in this session or that the deployment requires to have one. Everything after it —
the claims an authorization collects, the code it issues — is reached only by a person who passed
the second factor the account calls for. [The design
FAQ](design-faq.md#does-the-second-factor-come-before-or-after-the-claims) holds the order that
lost. A [passkey](passkeys.md#signing-in-with-one) that established or proved the account passed the
second factor with it, so none follows it.

**A gate proving an account names it on its own record, and sets it on the session only once it is
proven.** A gate put in front of a sign-in runs while nobody is signed in, and the step behind it
reads a session with an account as one somebody signed in to. Until the proof, the session has no
account, so a gate skipped or reordered strands the person on the sign-in it stood in front of
rather than letting the flow run on an account nobody proved. [The design
FAQ](design-faq.md#when-is-the-account-a-re-authentication-proves-set-on-the-session) holds the
moments that lost.

**While such a gate names an account, nothing else gives the session one.** A sign-in, a sign-up and
a password reset each set an account on a session that has none, so each is refused there for as
long as the gate stands, and proving the named account refuses a session already holding another.
The gate is put in front of every step the session carries, a gate the person asked for included, so
that it is the step driving the session from the moment it is added.

### A second factor may be enrolled twice

**The choice of a method to enroll offers every method the session may enroll**, with a skip where
the enrollment is optional, and sends the person straight to the one method where there is nothing
to pick and no skip. An enrollment a client or an administrator started offers [no
passkey](passkeys.md#where-a-person-enrolls-one), and neither does a session whose browser [cannot
use one](passkeys.md#a-browser-that-cannot-use-one).

**Once one method is enrolled, the same choice is presented again, offering the methods left and a
skip.** The session stands on the choice of a method to enroll again, so an operator reads it there,
and the skip is accepted whatever `mfa.required` says, since the account holds a second factor by
then. The first choice keeps every refusal it has. Skipping the second is the one fact the step
keeps on a record of its own, and no back is offered from the second choice, since the method
enrolled is the account's. [The design
FAQ](design-faq.md#once-a-method-is-enrolled-how-is-another-one-offered) holds the shapes that lost.

## The session

`InteractiveFlowSession` is the primitive, and it is sealed: its subtypes are the states a flow can
be in, `OnGoing` and the terminal ones beside it. **It carries only flow-generic state** — what the
engine needs to sequence steps over it and to hand the person back where they came from, and what
frames every page the person is shown, such as its type, the ordered step list, [where it hands them
back](#how-a-session-hands-the-person-back) and [the languages the pages are shown
in](#what-frames-every-page). The type is the authority on which fields those are.

**Which type it runs and which client started it are stored rather than derived**, and set once.
Gates are put in front and follow-ups inserted at runtime, so no rule over the step list stays
correct as the chain grows; and the client sits on the record the type's start wrote, so no rule
reaching for it there stays correct as types gain starters. The client is written in the same
transaction as the record it duplicates and never written again, which is what keeps the two from
disagreeing.

**The languages a client named for the pages are kept on the session too**, set once and never
written again. They frame every page of the session, its error page among them, and a request
refused before the person saw anything still sends them to that error page, unless it asked for no
page at all — which reads no attached record, so the languages cannot live on the record of the type
whose request named them. Only an
authorization request names them today, as [its
`ui_locales`](oauth2-authorization.md#what-a-request-becomes).

**What the pages said of their browser is kept on the session too**, so that every step deciding
what to offer reads it there rather than off the request in front of it, and a route cannot answer
differently from the engine. The pages write it whatever step the session stands on, and it is the
one write that neither checks the version nor moves it: it is no step of the session, so a request
racing it is never failed by it, and the last one written is kept. What it changes is said in
[passkeys](passkeys.md#a-browser-that-cannot-use-one).

**The configured flow serving the pages is a session's too, whatever type it runs.** The pages a
deployment declares under `flows.<id>`, which the admin API publishes as a session's `flow_id`, are
where every step's page is found; a session is served by one configured flow, and its type decides
nothing of which.

**A session has the time `auth.interactive-flow.expiration` allows, from when it starts, whatever
type it runs.** That bounds the whole of what a person goes through — signing in, the claims
collected, a second factor — and nothing the session hands out: an authorization code has [a
lifetime of its own](oauth2-authorization.md#how-long-a-code-is-exchangeable), so a session
expiring, or collected, takes no code out of service.

**A second factor being enrolled belongs to the session enrolling it.** The secret the enrollment
page shows is kept until that session confirms it or is collected, so the page loading again — a
reload, a second tab — shows the key already in the authenticator rather than a new one, and another
session of the same account neither reads that secret nor replaces it. Confirming it makes it the
account's, and drops the secret any other session was showing. [The design
FAQ](design-faq.md#whose-is-a-totp-secret-waiting-to-be-confirmed) holds the shapes that lost. [A
passkey's challenge](passkeys.md#what-makes-a-ceremony-acceptable) belongs to the session that
issued it, for the same reason.

**Concern-specific state is not on the session.** Each type or step that needs to remember something
has its **own record, keyed by the session id**, in a table of its own named for it, read and
written only through its own manager — the OAuth2 request an authorization was started with is one
such record, what a confirm was for is another. A step that needs another's record asks that step's
manager. What several steps share without being one of them — the provider a session is away
authorizing with, the places it was driven from — is a record of its own too. [The database
standard](../standards/database-standard.md#naming) names the tables, and [the `data` layer
standard](../standards/data-layer-code-standard.md#the-repository) places their entities and
repositories. [The design FAQ](design-faq.md#does-a-step-keep-its-record-in-a-manager-of-its-own)
holds the shapes that lost, [and the table names that
lost](design-faq.md#is-a-flow-table-named-for-what-it-holds-or-for-who-owns-it).

The alternative — one session row that grows a column per step — fails on the first step that is
optional, because every other step then carries columns that are null for it and the row stops
saying anything about what a valid session is. It also makes every step's state readable by every
other, which is exactly what the split is protecting: a handler cannot accidentally depend on
another step's data if it has to ask another manager for it.

**A failed session never reads an attached record.** The failure path needs the session's id and its
configured flow, and nothing else, so it works even when the record that would explain the failure
is the thing that is missing.

**The session carries a version, and every lifecycle mutation but its failure checks it.** Two
tabs, a double submit, or a replayed callback all become one write that succeeds and one that finds
the version moved, rather than two writes that both look fine. The one that lost is sent where the
session now stands: where its sibling ended it, or to the error page when the session was still
running, since a conflict fails it. A failure is written only while the session is still running
instead, because the request failing it has usually moved the version itself, and a session another
request already ended keeps the outcome it ended with.

## How a session hands the person back

**A session hands the person back to whoever started it, whatever way it ends.** Where to is decided
once, when the session starts, and kept on the session itself rather than on the record its type
wrote — so a failed session, which [reads no attached record](#the-session), still knows where its
person goes. A session whose start request named nowhere this server may send them has nowhere to
go, and is left only through its error page: an authorization request from an unknown client, or
naming a redirect URI the client does not declare.

**An authorization answers through the protocol**, on the request's redirect URI: its code when it
completes, an OAuth2 error when it does not. What that error is, and when there is none, is [the
authorization's](oauth2-authorization.md#how-the-session-ends) to say.

**Any other type a client started returns to a page the client declared.** Enrolling a second factor
and linking a provider are the types started that way today, by the client from its own account
screen or by an administrator for it. `clients.<id>.return-uri` is where they return, and a start
request may name another URL as `return_uri` only where the client lists it under
`allowed-return-uris`, compared as [a redirect URI is](security.md#the-protocol-surfaces). A client
declaring neither cannot start one, so every such session that starts has somewhere to return to. A
return destination is never a redirect URI: a page that was not built to exchange a code would leave
it in its URL, so the two lists are never read for each other. [The design
FAQ](design-faq.md#where-does-a-flow-a-client-started-return-the-person-to) holds the shapes that
lost.

**The return names the type, and how it ended where it did not complete.** `sympauthy_flow` is the
value [the session's type is published by](#a-type-and-a-step-are-published-by-their-value-alone),
so one page can serve every type and branch on it. `sympauthy_flow_error` is present only where the
session did not complete, and holds the code the error page publishes for the same failure —
`auth.interactive_flow_session.cancelled` where the person left a session still running. The names
are prefixed because the page is the client's own and may already use OAuth2's `error` and `state`.

**A start request may carry a `return_state`, which comes back unchanged as
`sympauthy_return_state`.** The return is a plain redirect anyone can link a person to, so a client
that sent a value it can check tells a real return from a forged one, as OAuth2's `state` lets it do
for an authorization. Even so, the parameters say what to show the person; what the account now
holds is read through the client API. [The design
FAQ](design-faq.md#what-does-a-return-destination-receive) holds the names that lost.

### Leaving goes through this server

**Every page of every type lets the person leave it.** Each page answering a `GET` carries a
`cancel_url` leading to `GET /api/v1/flow/cancel`, which ends a session still running as cancelled —
its admin page and the flow metric say so — and redirects the person where the session hands them
back. A session that has already ended keeps its outcome, and the person is only sent away, told
what ended it: one that completed or was cancelled before its expiration passed is never answered as
expired, though the flow sends it to the error page as it does every expired session. A session the
link cannot end is shown the page it stands on and never advanced, and a state that resolves to no
session is sent to the error page, which answers its refusal.

**It ends a session on a `GET` and answers with a redirect, departing from two rules
deliberately.** [The API standard](../standards/api-standard.md#routes) has an action that is not a
state change on a resource sent as a `POST`, and a [page endpoint](#writing-a-page-endpoint)
answers with JSON rather than navigating the browser. A URL the page navigates to works from every
page without the page sending a request first. It is safe only because the page goes there when the
person presses its way out, and never offers `cancel_url` as a link: a browser loads the target of
a link nobody followed — a long-press preview does — and that load would end the session while the
person is still on the page. The URL never appears in a mail, and the state it carries is already
in every URL a flow response holds. Leaving is not a step, so a page still exposes at most two
operations. [The design FAQ](design-faq.md#how-does-a-person-leave-a-flow) holds the shapes that
lost.

## Going back to the page before

**Going back undoes on the session what the person did on the step before, rather than replaying a
history.** The step a person is sent to is worked out from the session and the configuration, as
every other step is, and nothing records the steps they went through. Going back undoes the account
they signed in to, the second factor they passed, the reset they asked for — or records that they
asked to see a step again, so the step worked out from the session is that earlier one. [The design
FAQ](design-faq.md#is-going-back-an-undo-on-the-session-or-a-history-of-the-steps) holds the shape
that lost.

**A page offering a way back carries a `back_url`, and posts to it.** It leads to
`POST /api/v1/flow/back`, names the page it was issued on, and is answered as a step's `POST` is,
with the `redirect_url` of the step the session now stands on. Going back is an action on the
session, so it is written as [the API standard](../standards/api-standard.md#routes) writes one,
rather than as a `GET` the page navigates to as [leaving](#leaving-goes-through-this-server) is: a
back fired by a browser loading a link nobody followed would sign the person out of the account they
are looking at. Like leaving, it is not a step, so a page still exposes at most two operations.
[The design FAQ](design-faq.md#is-going-back-a-get-the-page-navigates-to-as-leaving-is) holds the
shape that lost.

**A back is honoured only while the session stands on the step its page was served for.** Some
pages are served beside the step the session stands on — a second factor's method page beside the
choice of the method, the claims page beside their validation, the reset's first page beside its
code page — and carry a `back_url` honoured while the session stands there. One the session has not
reached yet leads back to the step it was served beside, undoing nothing. A page served while the
session stands on a later step carries none, since a back from it would not be honoured. A back that
no longer applies — posted from a second tab, a stale page, or twice by a double click — undoes
nothing, and is answered with where the session stands, as a step's `GET` that no longer applies is.
Going back writes the session like any other action, so a back racing another write is [a concurrent
modification](#the-session) like any other.

**It leads to the last step the person acted on, and undoes only what they did there.** A step they
did nothing on is passed over: a choice of method shown nowhere because there was nothing to choose,
a claims page that would show nothing because it collects only an identifier, the sign-in a reset's
code settled, a choice of method to enroll [passed
over](passkeys.md#a-browser-that-cannot-use-one) because the browser could use nothing it offered.
Undoing an action also undoes what it added to the session — the second factor that followed a
sign-in, the re-authentication and the provider link a provider sign-in added when it met an
existing account — and what the next action adds is worked out afresh, so an account signed in to
after going back gets the second factor it calls for.

**A gate the person's own request added is withdrawn by going back from it.** Going back from the
password reset's first page, once an identifier was typed, or from its new password page, withdraws
the reset, [keeping the wait](passwords.md#a-forgotten-password) before another code may be asked
for. Going back from the re-authentication a provider sign-in met an existing account with takes
it out with the link behind it, and the person is back where the session stood before that
sign-in: the sign-in itself, unless a reset left for it still waits for its code. A reset page
reached from the sign-in while the session carries no reset offers no back: nothing has been done,
and the way back is the link its page offers.

**A step gone back to whose fact still holds presents its page until it is submitted again.** The
claims collected stay on the account, and the reset keeps the identifier typed, so neither step
would otherwise ask for anything again. The step is recorded as the one the person went back to, and
is shown with what it holds until the person submits it.

**Going back stops at a change to the account.** A second factor confirmed is the account's, and the
person's authenticator holds its key, even for an account being signed up — a passkey registered
included; a provider linked to an existing account is written when its callback lands. Undoing
either is an operation on the account, not a page's way back, so no back is offered across them, and
a person who wants out cancels. Two writes to an account do not stop it, and stay when the person
goes back past the sign-in: the claims a provider sign-in refreshed and the claim values submitted
on the claims page, each a value the account's owner gave. [The design
FAQ](design-faq.md#does-going-back-undo-a-confirmed-second-factor-or-a-linked-provider) holds the
shape that lost.

**Going back never changes the account a session was started for.** A flow a client started for an
account holds it from its first request, so undoing a re-authentication's proof keeps it, and no
back leads to a sign-in that would choose another. Where the proof is what gave the session its
account, the session holds none again until it is proven.

**The first step of a session offers no back, and neither does a page reached by a link from it.**
Before the first step there is only whoever started the session, and leaving is the way back to
them. The sign-in and the sign-up reached from one another, and the reset reached from the sign-in,
are a choice between ways in made before the session holds an account, and moving along one undoes
nothing. A session that has ended offers no back, and a back posted on one is answered as any action
on it is.

**Going back past a sign-up discards the account it was signing up.** The account is [provisional
until the session completes](provisional-user.md#discarding-one-the-person-went-back-past), so it
goes in the request going back, with everything written against it, and the person may sign up again
with the same identifier. [The design
FAQ](design-faq.md#is-going-back-offered-once-the-person-has-signed-up) holds why going back is
offered past a sign-up at all.

## What frames every page

**What frames every page is read once, from the session's context, rather than off a page.**
`GET /api/v1/flow/context` answers the client the session was started for, the languages it was
started with and what the pages said of their browser, whatever the session has become — running,
ended, expired or failed — since the error page needs them as much as any step's does. A `state`
resolving to no session is answered with an empty context rather than refused, so the error page
draws for it as well. The context is not a page: it never answers a redirect, and holds no step's
configuration, which stays split per page.

**The pages say what their browser can use by updating the context**, with a `PATCH` of it, once
per session and before the first step is drawn. It answers whatever step a running session stands
on, as reading the context does, and is refused once the session has ended, since nothing is left
for it to change. What the pages say and what it changes is said in
[passkeys](passkeys.md#a-browser-that-cannot-use-one).

**No page carries the client.** A page loads the context before drawing and names the client from
it, so a session no client started — an enrollment an administrator asked for — names none on any
page. A copy of the client on every page would be a second place to keep in step with the first;
[the design FAQ](design-faq.md#how-is-a-client-named-to-a-person-and-to-an-operator) holds the
shapes that lost.

**The pages choose the language, and say it on every call.** A page is drawn in the first of the
session's languages it translates, ahead of the browser's own, and sends that language as
`Accept-Language` on every call to the flow API. The server picks nothing from the session's
languages itself and renders its own text in [the locale of the
request](../standards/i18n-standard.md#locale): only the pages know which languages they translate,
and one choice, made by them and said on every call, is what keeps a page and the server's text on
it in one language. A deployment running its own pages honours the languages by doing the same, and
pages saying no `Accept-Language` of their own are answered in the browser's. [The design
FAQ](design-faq.md#who-chooses-the-language-a-flow-is-shown-in) holds the shapes that lost.

## Which step a route answers

**A route answers a running session only where the step the session stands on is its own, or one it
is served beside.** Its own is the step the configured flow sends the person to it for, wherever
the configured flow maps that step to it: the sign-up route serves the sign-up whatever page the
configured flow gives it, and the sign-in route serves it too where the configured flow declares no
sign-up page. The routes served beside a step are the ones a page links the person to while that
step is still to be settled, listed once [below](#the-routes-served-beside-a-step). Nothing else
decides where a route applies: the step the session stands on is the first whose handler still
needs its page, so a route and the engine cannot answer that question differently.

**Everywhere else, a route applies nothing and sends the person to the step the session stands
on.** A `GET` a page calls answers that step's `redirect_url` alone. A `POST` writes nothing on the
session or the account, sends nothing, checks no credential and records no attempt, and answers the
same `redirect_url` — a password posted there is not checked, so a wrong one is neither refused nor
counted. A route the browser navigates to — the skip of an enrollment, a provider's authorize route
— skips nothing and authorizes nothing, and answers a `303` to that step's page. A resend answers
that it resent nothing. Like any request on a running session, it is still recorded as [driven from
where it came from](security-context.md#what-is-kept-and-for-how-long), and the session is still
moved on to the step it stands on before the redirect is answered — so a session standing on no
step, every step settled before a request moved it on, is completed or failed by that move as after
any request. [The design FAQ](design-faq.md#is-a-route-answered-only-where-the-session-stands-on-its-step)
holds the shapes that lost.

**A request off its step is sent on rather than refused.** A stale tab, a double submit or a page
opened out of order sent nothing wrong; it was sent too late or too early, and a redirect puts the
person where they can go on. A page left behind once its step is settled answers the same way,
since nothing is served beside a step already settled.

**A route's own conditions on what it serves stay its own.** The gate decides where the session
stands; within its step, a route still answers what it serves: a sign-up the client's audience does
not allow, a reset the configured flow does not offer, a claims step with nothing to collect, and a
validation medium no claim waits for are each answered as that route answers them. A medium a
claim validation route names is read before anything else, so one that does not exist is refused on
any step.

**A session that has ended is answered by each route as it always was**: sent to the error page or
where the session hands the person back, or refused as no longer running where the route answers no
redirect. The gate reads the step of a running session only.

### The routes served beside a step

| The session stands on | Served beside it |
| --- | --- |
| sign-in, or a re-authentication | sign-up, where the step lets the person sign up; the reset's identifier route, where it lets them reset a password; a provider's authorize route |
| sign-up | a provider's authorize route |
| the reset's identifier step | nothing |
| the reset's code step | its resend; sign-in, where it serves the step the reset stands in front of; sign-up; the reset's identifier route; a provider's authorize route |
| the reset's new password step | nothing |
| the choice of a method to enroll | the enrollment of each method it offers and the session has not enrolled; the skip |
| the TOTP enrollment | nothing |
| the passkey enrollment | nothing |
| the choice of a method to challenge | the challenge of each method enabled that the session's browser can use |
| the TOTP challenge | nothing |
| the passkey challenge | nothing |
| the claims step | nothing |
| the claim validation step | the claims step; its resend |
| the confirmation | nothing |
| a provider link | nothing: its own route is a provider's authorize route |

**Each pair is a link a page offers while its step is to be settled.** The sign-in page links to
the sign-up, to the reset and to the providers, and the sign-up page to the providers, and to the
reset only where it was reached from the sign-in: a session standing on the sign-up is an
invitation's, which reaches no existing account, and a reset proves one. The reset's code page
leads back to the identifier page, and from there to sign-in, the sign-up and the providers. A
sign-in there still sets the account as long as no code was proven. A method choice
links to the method it chose, and the claim validation page to the claims a person corrects while a
code waits for them. Whether a sign-in lets the person sign up or reset a password is [the
parameter its page carries](#the-engine), which a re-authentication's does not, so a person proving
a named account is served neither. A provider's authorize route is one route whatever the provider,
and which provider a session may be sent to is [the credential dispatch's
to say](#a-credential-is-applied-beside-the-handler).

**The routes outside the gate answer whatever step the session stands on.** The session's
[context](#what-frames-every-page) is not a step, nor is [leaving](#leaving-goes-through-this-server);
a claim's locales and time zones are reference data any page collecting a claim reads, the sign-up's
included; the error page and the pages the server hosts answer every session; and a provider's
callback is reached from the provider rather than from a page, and applied through [the credential
dispatch](#a-credential-is-applied-beside-the-handler).

## The engine

`InteractiveFlowEngine.advance(session)` is the only thing that decides what happens next, and the
only thing that mutates the session. It walks the steps in order and asks each one, through its
handler, whether it still needs its page:

1. The first step whose handler returns a page yields that page, and the walk stops.
2. A step whose handler returns nothing is settled. The engine marks it so and inserts that
   step's follow-ups **immediately after it** — which is why a gate's follow-up runs *before* the
   step the gate was protecting.
3. When every step has settled, the engine has each step's handler prepare its terminal effect, in
   order, then the type's handler, then moves the session to completed and applies them all in that
   order — or fails it on the first that refuses, without applying any.

It returns an `InteractiveFlowStepResult`: the session as it now stands, and the page to send the
person to.

**What completing does for the type comes after every step's writes.** It is prepared after every
step's effect is prepared, and applied after every step's writes, so a password reset's new password
is written before the authorization opens its grant, and the grant is not among those the reset
revokes. A type's refusal — an authorization that granted no scope — still fails the session [before
the completion transaction opens](#a-handler-is-pure), so nothing is written for a session that was
going to fail.

**The hand-off goes to the request that completed the session.** The engine answers `Complete` to
the call that completes it, so a request asks the engine once, after its work, and that work never
completes the session itself — a manager that did would leave its own request finding a session
already completed, which is what every later request looks like. A session already completed when
the engine is asked — a reload, a second tab, the request that lost the version check — gets what
its type says of a repeat: handed back again, or `AlreadyCompleted` where the type hands off once,
which sends the person to the error page to be told the flow is over. Whether a type does, and why,
is said on its handler.

**A request reads the step the session stands on once, before its work, and the reading writes
nothing.** Every route [the gate](#which-step-a-route-answers) answers, and a provider's callback,
is handed the step driving the session and the page it presents, from one walk of the steps that
writes nothing; the gate decides from that reading, and so does every branch in the request. Two
readings of one session disagree when another request moves it between them, so a request deciding
from two is deciding from neither. The walk `advance` takes after the work is unchanged. [The design
FAQ](design-faq.md#is-the-current-step-read-where-each-branch-asks-or-once-per-request) holds the
shapes that lost.

**A page is abstract and carries no URI.** `InteractiveFlowStepPage` is a sealed set of the pages a
step presents — sign in, confirm, collect claims, validate them, answer a TOTP challenge, authorize
with a provider — and turning one into a URL happens at the API boundary, from the page addresses a
deployment configured. That is what keeps the engine transport-free and testable without a
controller.

**A page carries what it needs that only the step presenting it knows.** Authorizing with a provider
names the provider, and the sign-in page names the account a re-authentication asks to be proven and
whether the person may leave it to sign up or reset a password, which a re-authentication does not
allow. A page reads these off the page the step presents rather than asking which step is current.
Whether it then offers sign-up or the reset also depends on the client and the configured flow,
read where the page is served.

**Completing is one transaction, and it is where a sign-up becomes an account.** The terminal
effects, the promotion of whatever the session signed up and the completion write commit together
or not at all — everything before them is deliberately not, because a flow a person is still
walking through is many requests and no transaction spans them. The completion write comes before
the effects, so a session that moved or was collected while they were prepared is refused before
anything is written against its account. What a promotion is, why it comes first, and what it has
to take turns with, is [the provisional user](provisional-user.md).

**A terminal effect is decided before that transaction and written inside it.** The promotion's
locks are held until the transaction commits, and [the locking
standard](../standards/locking-standard.md) forbids holding one across I/O — so whatever a step or a
type has to ask outside the database to decide its effect, it asks while the effect is prepared, and
what it hands the engine is the writes alone. The decision travels to those writes in memory rather
than through the session: two requests completing one session each decide, and only the one that
commits applies what it decided.

**A mail an effect sends is one of its writes.** It is written inside the completion transaction
and leaves only once that has committed, so a completion that rolls back — the request that lost the
version check, a sign-up whose identifier was taken — takes it back with the rest, and nobody is
told about a change that did not happen. When it leaves and how long it is tried is
[delivery](delivery.md)'s.

## The handlers

**`InteractiveFlowStepHandler` is one step's answers to the engine, and `InteractiveFlowTypeHandler`
one type's; their KDocs are the authority on what each member is asked.** Which of them a new
handler has to implement and which default is stated there; what this document holds is the part
the interfaces cannot say — why a handler may only answer, and what the engine does with each answer
it gives.

### A handler is pure

**A handler reads the session and describes what its step or its type needs. It never mutates or
persists anything.** Inserting steps, marking one settled, completing or failing the session are the
engine's, exclusively. A handler that writes is a handler whose effects happen even when a step
earlier in the list turns out to still need its page.

**`nextPageOrNull` is a pure query, and it alone says where a person stands.** No route decides
for itself whether it applies: [the gate](#which-step-a-route-answers) answers a route only on the
steps listed for it, read off the same walk. A route deciding again would be a second answer to the
same question, and where the two disagree the result is a redirect loop rather than an error — the
engine sends the person to a page that immediately decides it has nothing to do.

**A terminal effect may fail the session.** It is prepared as either the writes it comes to or a
failure carrying the exception, which is how a type that only discovers a problem at the end — no
scope was granted — stops the session instead of completing it. A refusal comes before the
completion transaction opens, so nothing is promoted for a session that was going to fail.

**There is no registration list to edit.** The registry injects every handler bean and indexes them
by step and by type, so a new handler is wired up by existing. A step or a type with no handler
fails at runtime, and a test asserts that every enum value resolves — so the gap is a build
failure, not a production one.

### A credential is applied beside the handler

**What a verified credential does to the session is its step's, and a component of that step
applies it.** A password, a passkey or a provider's callback is verified the same way whatever drives
the session, and answers only what it verified: the account a password matched and the password
that matched it, the account a passkey belongs to and that passkey, or the identity a provider
vouched for and the account already linked to it. Nothing is bound, created or refreshed by
verifying, for [the reason the design FAQ
gives](design-faq.md#does-verifying-a-providers-identity-create-the-account-it-belongs-to). One
dispatch, `InteractiveFlowCredentialDispatcher`, reads the request's current step and the session,
and picks the step that applies the credential:

1. where a re-authentication is current, it proves the account it names, or refuses another;
2. wherever the session may still take any account, the step it carries to establish one — the
   sign-in or the sign-up — establishes it, whatever step is current; creating an account and
   gating the session on a collision are theirs alone;
3. where a provider link is current on a fixed account, it links a provider's identity;
4. anywhere else nothing is applied, and the person is sent where the session stands.

Which provider a session may be sent to is picked the same way, so the order is written once. The
registry resolves each step's component as it does its handler. The sign-in and the sign-up share
one component: they apply a credential alike, and differ only in the page they present.

**The component is not the handler, because applying a credential writes.** A handler is asked
whenever the steps are walked, by whichever request walks them, so a write from one would happen
even where a step earlier in the list still needs its page — the reason [a handler is
pure](#a-handler-is-pure). A component is asked only by the dispatch, on the one request carrying a
credential, for the one step it picked. [The design
FAQ](design-faq.md#is-a-credential-applied-by-its-steps-handler) holds the shapes that lost.

**Only a credential is dispatched.** The reset's code, a confirmation, the claims, a second factor,
a sign-up and a new password are each taken by one step's page, and call that step's manager
directly: with one step taking them, there is nothing to pick between.

### Going back is prepared by the handler

**What going back over a step undoes is its handler's to say, as a `PreparedUndo`.** The handler
reads the session and answers whether the person acted on the step, whether that changed the
account, and otherwise the writes undoing it — prepared as a terminal effect is, so the handler
stays pure and only the step a back undoes has its writes run. It is required rather than
defaulted, because a default would pass over a step whose action changed the account. A handler also
says what going back from its own page withdraws, where the step is a gate the person's request
added, and beside which steps its page is served.

**`InteractiveFlowBackManager` walks back, once per request.** It reads the step driving the
session once, before its work, as [a request branching on the current step](#the-engine) does;
checks that the page the back names is that step's or one served beside it; asks that step's handler
what going back from its page withdraws, and otherwise the handlers of the steps before it, last
first, until one undoes something or stops; and applies the undo in one transaction, whose first
write is version-guarded, so a provisional account a back discards and the steps it takes out commit
together.

**The step a person went back to is the session's own `reopenedStep`.** It is flow-generic state —
which step presents its page whatever its record says — and every back unsets it before its undo
sets it again, so going back further leaves the one before. A step that can be reopened presents its
page while the session names it, and its own submission unsets it.

### A handler describes its own step or type

**`debugInformation` is what an operator reads when a session is stuck**, one code and one value at
a time, published by the admin API. A step's handler describes its step, and a type's handler what
the type holds that no step does — an authorization's request, the consent and grant decided on it —
in a `debug` list of the session's own. Each handler owns its entries because it is the only thing
that knows what its step or its type means. A step or a type holding nothing of its own answers an
empty list: the sign-in's account is the session's `user` already.

**It is required rather than defaulted to nothing.** A step that shipped contributing nothing here
would be discovered by whoever is debugging that exact step, at the worst possible moment, so the
compiler asks every handler for it and the gap is a build failure rather than a production one.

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

**The claims steps say why a person stopped on them without reading the account.** The claims step
names the claims still missing, and the claim validation step the media a claim waits to be
validated by — never the value it holds.

**A code is a key, and the interface owns the label** — [the design
FAQ](design-faq.md#is-a-steps-debug-entry-named-by-a-label-a-typed-field-or-a-code) holds the
shapes that lost. The interface reading a session switches on the code to choose what to call the
value and how to draw it, so a code is never renamed or removed without breaking it, and one a
handler adds is listed beside the others where the admin API describes them. The server writes no
label beside it: the interface already has to know a code to choose how to draw it, and a label
sent with the code would be a second name for the same entry, and one to switch on instead.

**Each entry says how its value is rendered** — text, a list of text, a date or a presence — and its
value is that type rather than a string. That is what keeps the list generic: an interface holding
no label for a code yet still draws the value properly under the code itself, so a step gaining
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

### A type and a step are published by their value alone

**The admin API names a type and a step by the value it is published under, and its name is the
capability document's.** The session collection's `flow_type` criterion enumerates every type under
the name `fields.interactive_flow_type.<value>.name` gives it, and its `step` criterion every step
under `fields.interactive_flow_step.<value>.name`, in the language the request asks for, as [the
collection standard](../standards/collection-standard.md#where-a-name-in-it-comes-from) has every
closed set named. A label on each session as well would be a second copy of that name, and the one
no bundle reaches. So a type and a step reach a caller as a string wherever the session names one —
the type it runs as `flow_type`, the step it is stopped at as `current_step`, each entry of its
`steps` — and the interface reads the name a person sees where it reads every other value's.

**The `step` criterion reads every step a session carries**, so it matches a session any of whose
steps is the value asked for, as a criterion over the places a session was driven from matches any
of them.

## Where the code is

**Each type and each step is a package of its own, in `business` and in `api`.** A reader changing a
step finds its page's controller, its handler and its manager under the step's one name, and adding
a step adds packages rather than editing a shared one. [The code organization
standard](../standards/code-organization-standard.md#business) lays the packages out. The engine,
the session, the registry and the credential dispatch stay in `business.flow` itself, and a part
several steps share — the round trip to a provider, deciding which second factor an account calls
for — is a package of its own beside them.

## Extending the engine

Adding a type, adding a step and writing the endpoint that serves a step's page are each set out
below.

### Adding a type

1. Add the value to `InteractiveFlowType`, with a KDoc saying what it is for and which steps its
   session starts with, and to the allowed values of every admin API field publishing a type.
2. Make a package for it under `business.flow.type`, and write there its handler as a bean,
   implementing the members `InteractiveFlowTypeHandler` requires and whichever of the defaulted
   ones it needs, and its manager.
3. If it has state of its own, add its record, keyed by the session id: its table in every dialect,
   its entity and repository, read and written by its manager alone, collected with the session by
   `InteractiveFlowSessionCleaner`, and covered by a repository test in every dialect.
4. Give it an entry point. There is no generic "start a flow" endpoint: each type is started by
   whatever asks for it, which creates the session with its type and its ordered steps, names the
   client it is for and [where it hands the person back](#how-a-session-hands-the-person-back), and
   persists any attached record **in the same transaction** — then hands the session it got back to
   `InteractiveAuthFlowSessionControllerUtil`, which records where it was started from, as [the
   `api` layer standard](../standards/api-layer-code-standard.md#the-flow-controller) requires. A
   type a client starts resolves its `return_uri` the way the existing ones do, rather than adding a
   key every client has to consider.
5. Test the handler directly — including that `debugInformation` answers for a session with no
   user, no attached record and a terminal status — list its codes where the admin API describes
   them, and add an integration test that drives the flow.

### Adding a step

1. Add the value to `InteractiveFlowStep`, with a KDoc saying what settles it, which page it has
   and which role it plays, and to the allowed values of every admin API field publishing a step.
2. Add its page to the sealed `InteractiveFlowStepPage` — an object, or a class when the page is
   parameterised — and the page's address to the configured flow, unless it shares a page another
   step already has.
3. Make a package for it under `business.flow.step`, and write its handler there as a bean,
   implementing the members `InteractiveFlowStepHandler` requires and whichever of the defaulted
   ones it needs, and the manager applying what its page submits.
4. If it has state of its own, add its record as a type does.
5. Map its page to a redirect, from the page address the configured flow names.
6. Serve its page from a package under `api.flow.step`, gated on the session token, going through
   `InteractiveAuthFlowSessionControllerUtil` rather than decoding the state itself. Add its route
   to `InteractiveFlowRoute`, and list in `InteractiveFlowRoute.servedOn` the routes answering the
   step — its own, and those its page links to — which does not compile until the step is there;
   then add the step to [the table](#the-routes-served-beside-a-step).
7. Test the handler's branches directly, under the same rule as a type's, and add an integration
   test that drives a flow through it.

### Writing a page endpoint

**Every flow controller goes through `InteractiveAuthFlowSessionControllerUtil`.** It verifies the
signed state, loads the session, records where the request came from, runs the work, asks the engine
what comes next, turns that into a redirect, and translates a failure into either a retryable error
or a failed session. A controller that decodes state, loads a session or builds a redirect itself is
re-doing work the helper already does identically everywhere else — and doing at least one part of
it slightly differently.

**A controller names its route to the helper, which runs its work only where [the
gate](#which-step-a-route-answers) serves it.** The work is handed the step the session stands on,
and never decides again whether it applies; what it may still decide is what its step serves.

**A controller binds the observed request and passes it to the helper.** It is read once at the
boundary and threaded down as an ordinary parameter, which [the security
context](security-context.md) requires of everything that reads where a request came from; a page
that binds it is a page whose places are recorded by having been written the ordinary way.

**A page exposes at most two operations.** A `GET` returns the page's configuration *or* a redirect,
never both, and every page answering one carries the redirect; a `POST` applies the action and
returns a redirect. When the redirect is present, the
configuration fields are absent, and the client tests for the redirect first.

**A page's response resource describes the UI and nothing else.** No sequencing, no prerequisites,
no step, no OAuth2 request data. What the pages are allowed to know is what they have to render,
because everything else is a decision the server has already made and the client must not re-make.
[The session's context](#what-frames-every-page) is not a page, and carries the languages an
authorization request named because choosing among them is the pages' to do.

**A rule a value typed is checked against is published as a code, and the page writes the
sentence.** The `password_rules` a page choosing a password carries are each a code, the type of its
value and the value the deployment configured, as [a debug
entry is](#a-handler-describes-its-own-step-or-type): a page keys its wording on the code in the
person's language, and draws by its type a rule whose code it does not know yet, so a rule added
later is one more entry rather than a field every page must learn. Their types are a set of their
own, apart from the debug entries', and `PasswordRule` is the authority on both. [A claim's name is
localised by the server](../standards/i18n-standard.md#a-bundle-per-audience) because the claim is
the deployment's; a rule is the server's own, and its code is what a page is written against.

**What a claim is for is said in a hint where one is defined, and a claim with none carries
none.** A claim a page asks for carries a `hint` where the display messages define one under
`claims.<id>.hint`, read in the person's language as its name is. A claim with none is answered
without the member rather than with its identifier, as its name falls back to. [The design
FAQ](design-faq.md#where-is-a-hint-under-a-claim-defined) holds why, and where else it could have
been written; who may write one is [left open](claims.md#what-this-document-does-not-settle).

**The shape of an input a page draws is a field of its own.** A page cannot draw an input whose
shape it does not know. Both pages a validation code is typed on publish `code_length`, the length
`advanced.validation-code.length` configures, so the reset's code page is the same whatever login
was typed and the claim validation page answers alike. [The design
FAQ](design-faq.md#how-does-a-page-learn-how-many-digits-a-validation-code-has) holds the shapes
that lost.

**Every page answering a `GET` carries a `cancel_url`, the error page included**, so a person can
[leave the flow](#leaving-goes-through-this-server) from whichever page they are on. It is
absent where there is nowhere to send them: the `state` resolves to no session, the session has
[nowhere to hand them back](#how-a-session-hands-the-person-back), or it is an authorization that
has already completed, whose code went to the client and to which OAuth2 defines no second answer.
It is absent beside a redirect too, like every other field.

**A page offering a way back carries a `back_url`, and the business layer decides whether it does.**
The controller names the step its page is served for and asks
`InteractiveAuthFlowSessionControllerUtil` for the URL, which is absent wherever [a back from
it](#going-back-to-the-page-before) would not be honoured or would find no step to lead to — so a
page never offers a way back the `POST` would refuse.

**Every URL in a flow response carries the state.** They are built through the page URI mapper,
never assembled by hand, because a link that loses the state is a page that cannot continue the flow
and whose failure looks like a session expiry.

## What this document does not settle

**It does not let a client choose the steps.** A client starts a type; which steps that implies is
the server's, derived from configuration and from what the person has already done — going back
included, which is the person's choice as asking for a password reset is.

**It does not build a type from the steps beyond the ones that exist.** A profile update running a
re-authentication then the claims, or a sign-up an invitation starts on its own, would each be a
type of its own, and so would what each allows on its pages — whether a provider may create an
account in a type that only signs in. So would the claims of a session no client started: with no
client there is no audience to read them for, and the first type that needs them settles where it
reads them from.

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

**It does not give one type a return destination of its own.** A client's return URI serves every
type it starts, and one page branches on `sympauthy_flow`. A deployment needing a separate page per
type is open: a map of types on the client, keyed by type and reusing the same keys, can be added
without changing any key the client declares today.

**It does not let a type other than an authorization name its languages.** Enrolling a second factor
and linking a provider start with none, and their pages draw in the browser's language. A start
request carrying `ui_locales` can be added to them without changing the session, which already keeps
the languages whatever type it runs. Handing the languages on to a provider the person signs in
through is open too.

**It does not record who left or went back, or from which page.** A session's outcome and the flow
metric say a person left, and nothing counts a back, which ends no session. A departure is not a
security event, so [the audit record](audit.md) does not record one, and a trail of departures is
not planned.

**It does not map the browser's Back to going back.** Back in the browser returns to a page a link
was followed from, which [writes nothing](#a-step-is-one-page), and otherwise reloads an earlier
page; whether a page draws a way back and maps the browser's Back to it is the pages' own.

**It does not model steps that branch on client-supplied data.** Every predicate is a function of
the session and the configuration; what the pages say of their browser is kept on the session
before any step reads it, so a step branches on the session, never on the request carrying it. A
page that needed the client to say which of two paths to take would be a step of its own, not a
branch of a page — and a path the person chooses is one too: the password reset is a gate the
person's request adds, rather than a branch of the sign-in page.

---

← [How the system works](index.md)
