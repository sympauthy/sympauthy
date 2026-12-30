# The claims

A claim is something this server knows about a person: a name they typed, an address a provider
asserted, a score an application computed. A deployment declares which claims exist, and everything
else about one follows from that declaration — whose it is, who may read and write it, which
audience has it, and which places this server publishes it in.

This document is those four questions, in that order. Between the audience and the places it says
what a deployment writes to declare a claim, and what is known about a value it holds. What a
deployment identifies a person *by* is [the identifier claims](identifier-claims.md); a value
written by a sign-up that has not finished is [the provisional user](provisional-user.md); the
authentications, scopes and gates every rule here is enforced through are [security](security.md).

`Claim`, with the `ClaimAcl` it carries, is what a declaration is parsed into, and `EnabledClaim` is
the half of it this server serves. `ClaimAclManager` evaluates a door of the ACL in the
`ClaimAclContext` of a read or a write, into the `ClaimAclTokenDoors` a token comes through or the
`ClaimAclFlowDoors` of a flow, and the KDoc of those two is the authority on what each door asks. A
value collected for an account is a `CollectedClaim`, and `ConsentAwareCollectedClaimManager` is the
read and the write that apply the ACL to one.

## Kinds

**A claim is the person's or an application's, and it says which.** `kind: personal` or
`kind: application` declares it, the shipped [templates](#templates) are one per kind and named for
it, and a claim overrides its template like any other key. `ClaimKind` is the set, and [the design
FAQ](design-faq.md#is-a-persons-profile-one-value-for-every-audience-or-one-per-audience) holds the
options that lost to it.

**Each kind is a type, and so is the claim that is neither.** `PersonalClaim`, `ApplicationClaim`
and `GeneratedClaim` are the three shapes of an `EnabledClaim`, so a claim carries no kind it could
contradict: a generated claim has none by being one, rather than by a null the validator promises
to keep. What a generated claim cannot be — required, restricted to an audience, opened to a request
— its constructor does not take.

**The kind is not the origin.** `ClaimOrigin` says whether a claim's name is the specification's or
the deployment's own, and the administration API publishes it as `openid` or `custom`. A
deployment's own claim can be the person's and a standard-named one can be an application's, so the
name's provenance never said whose the value was, and access control is decided by the ACL and the
kind rather than by the origin.

### A personal claim

**A personal claim is the person's.** A name, an address, a birth date: collected from the person in
the flow, disclosed to a client once they agreed to a scope, and about them in the way nothing an
application computes is. An identifier claim is a personal claim because it is what the account
signs in with, and declaring one an application's is refused.

### An application claim

**An application claim is an application's, attached to the person.** A credit score, a tier, a flag
a backend computes: the person never types it, because a backend answers for the value. A door of
one may still open on consent to a scope, where the person has to agree before a client is told
their score — consent gates disclosure, and says nothing about whose the value is.

### A generated claim

**A generated claim is computed, not collected, and is neither kind.** `sub`, `updated_at`,
`auth_time` and `sid` are answered by this server rather than from a row, belong to every audience,
and are written by nobody. A key written on one is refused at startup, and [the design
FAQ](design-faq.md#why-is-a-key-written-on-a-generated-claim-refused-rather-than-applied-or-ignored)
says why refusing beat applying or ignoring it.

**What they share is where the value comes from, not who it is about.** `sub` and `updated_at`
describe the account and are answered for a person wherever this server is asked about one.
`auth_time` and `sid` describe a single authorization, so there is no value to answer for a person
in the abstract, and the surfaces that list what is known about somebody leave it out rather than
answering null for everybody.

**`updated_at` is dated by what its reader may read.** It is the last time a claim was collected
among the ones the reader is answered — those of its audience whose read door is open to it —
because when a claim was written says something about the person, as its value does. A reader is
never told that something it may not read changed, so two readers of one account can be answered
two dates; the administration API reads every claim, and dates by all of them.

## Who may read and write a claim

**A claim has one door per party and direction, and each is opened by a rule expression.** The flow
collecting it, the person reading it, the person writing it, a client reading it and a client
writing it are five doors, and the expression a deployment writes on one answers whether it is open
to the caller in front of it. It is the language every other decision of its kind is written in —
granting a scope, letting a client act as a person — so an ACL is not a vocabulary of its own, and a
condition is a term of an expression rather than a key of its own: consent to a scope, a scope a
rule granted, the client, how long ago the person authenticated, whether the token is bound to a
key. A door no expression opens is shut, and [the design
FAQ](design-faq.md#is-a-claims-acl-a-set-of-flags-or-an-expression-per-door) holds the options that
lost.

**The scope a door opens on is the door's.** Consent to a scope is a term of the door's own
expression, so a claim's doors may name different scopes or none: a client authorized for `profile`
reads a name, and writes it only where the person also agreed to `profile:write`. The administration
API lists a claim under every scope consent to which can open one of its doors, which is known when
the configuration is read and asks nothing of a request.

**A condition opens a door only where nothing but `&&` and `||` stands above it.** Under `!` meeting
it shuts the door, and under a comparison what meeting it does is the expression's to say, so such a
condition is evaluated like any other and is neither a scope the claim is listed under nor one a
refused client is told to meet.

**A scope is asked by how it reached the credential.** A door may ask whether the person consented
to a scope, or whether a rule granted one — a client's own scope on a `client_credentials` token, a
grantable scope on a person's. Each reads its own half of [the scopes a credential
carries](security.md#scopes), so a door opened to a granted scope is opened to what the deployment
decided and never to what a client asked for.

**The credential a party holds is half the question, and [the kind](#kinds) is the other half.** A
door says what this caller was authorized to do; the kind says whether the value was ever theirs to
set. So each party below is answered once per kind, and the reads and the writes part company there.

### The person

**The person reaches their own claims through two doors, and only one of them is presence.** In the
flow they are on this server's own pages having just authenticated, which is the one caller nothing
has to be proven about. A bearer access token is the other, and it says only that a client was
authorized to act within some scopes for as long as a refresh token lets it — a month under the
shipped configuration — and nothing at all about the person being there.

#### A personal claim

**Each door is named for itself, and none covers another.** What the flow collects, what the
person's token reads and what the person's token writes are three doors, so the word *person* on a
door always means the person holding their own access token and the flow is never one of them.
`ClaimAcl` draws the same distinction in Kotlin, and the reason it is drawn at all: one permission
spanning two doors is opened for the near one and read by the far one.

**The flow collects what its door lets through, and `/userinfo` answers what the person's read door
does.** The flow has no token behind it, so its door asks about consent and the client and nothing
else: a function of the token written there would shut the door for every person forever, and is
refused at startup instead. The rules grant their scopes at the end of the flow, after the claims
step has collected, so a granted scope is outside the flow's door too.

**The flow reads a person's claims back through the same door it collects them through.** One door
is one permission in both directions, so the claims the flow offers, the values it shows back, the
required ones it holds a person to and the address it sends a confirmation code to are all one
read. A flow reading them through a client's door instead would hold a person to a required set
drawn from one door and look for it collected under another: a claim a deployment collects and
discloses to no client would be asked for again on every pass, and the sign-in would never
complete.

**The person's own token writes through a door of its own.** It is shut unless a deployment opens
it, and [the user surface](security.md#the-user-surface) is where it is honoured, beside a read
through the person's read door. Honouring the flow's door instead would have made every profile
claim writable through an API on the day of the upgrade, with nobody asked.

**A read narrows, and is never challenged.** A read is answered with the claims whose door is open
and nothing about the others, so a claim whose door asks for an authentication younger than an hour
is in the id token the code exchange mints and absent from the one a refresh mints a day later —
[a refresh reissues `auth_time` unchanged](security.md#when-the-person-authenticated).

**A write the person's door refuses carries the challenge that would have satisfied it.** Every
condition that can open the door, that a different token would have met and this one did not, is
answered with its own challenge: a scope the person did not consent to with RFC 6750's
`insufficient_scope`, an authentication too old with RFC 9470's `insufficient_user_authentication`
and `max_age`, an unbound token with `invalid_token` on RFC 9449's `DPoP` challenge. A client reads
whichever it understands, re-authorizes, and retries. A refusal on which no challenge bears — a
granted scope, a scope the client is not allowed, the client, a literal — is refused by name,
because there is nothing to re-authorize for. Under `||` both operands refused are both challenged,
which over-reports; how the challenges are written into one response is
[security's](security.md#a-refusal-carrying-several-challenges), and
`ClaimAclManager.getPersonWriteChallenges` derives the set.

**A write naming several claims is refused once, and by name first.** A claim refused on nothing a
challenge bears is named, whatever else the write was refused for, because a client re-authorizing
for the others would be refused again for that one. Otherwise the challenges of every refused claim
are one set — each scope any of them names, the smallest age, the binding once — so a single
re-authorization meets them all. Nothing is written until every claim named is let through.

#### An application claim

**It is never the person's to write, through either door.** Neither the flow's door nor the person's
write door may be opened on one, so no flow ever asks somebody to type their credit score and no
token ever sets one; a declaration doing so is refused at startup. The literal `"false"` shuts a
door a template opens, and is accepted for that.

**The person reads one where the ACL says so.** Seeing one's own score is disclosure, and disclosure
is the read door's question whatever the value is.

### A client

**A client reads and writes by the person's consent or by its own scopes, and the two are terms of
one expression.** `SCOPE_IS_CONSENTED("profile") || SCOPE_IS_GRANTED("users:claims:read")` answers a
client the person agreed to disclose to, and a client holding a scope of its own whatever the person
agreed. The shipped `application` template opens both client doors to `users:claims:read` and
`users:claims:write`, which is what a claim a backend answers for needs; the shipped `personal` one
opens no door, since a door opens on a scope and the template names none, and each shipped claim
opens its own.

**The consent a client's door asks about is the one the client acts under**: its audience's where
it is first-party, its own where it is third-party, as [the consent](consent.md#what-reads-a-consent)
says. A third-party client is therefore told a claim on consent only where the person consented to
that client, whatever they gave the audience's own applications — through the client API and for a
token it obtained with `client_credentials` alike.

**The places a claim is published in do not ask the same door.** `/userinfo` asks the person's read
door, because that endpoint is not client-authenticated; every other place asks the client's. A
claim can therefore be permitted in one and refused in another before publication is asked at all —
[which door each place asks](#where-a-claim-is-published) is its own.

**Either way, a client write reaches no further than the deployment drew it.** For an application
claim the deployment drew it wherever it put the claim; for a personal claim it is the client's own
audience, which is the isolation a deployment with several audiences wants, obtained without a
second population of accounts. Which of its audience's claims a client may name at all is [writing a
claim](#writing-a-claim).

**A client write refused is refused by name.** A client refused a claim it holds no scope for has
nothing to retry with, so the client API carries no challenge.

#### A personal claim

**A client writes one only where it is restricted to the client's own audience.** A client of one
audience setting `name` would be choosing what every other audience is told a person is called, over
the person's head and with the person never asked; restricted to one audience, the value leaves this
server to that audience alone, and the clients of an audience already trust each other with what it
owns. A shared personal claim whose client write door is opened by anything but the literal
`"false"` is refused at startup, naming the claim and the key. An identifier claim a client
[pre-assigns in an invitation](#writing-a-claim) is no write of this kind: it reaches only the
account the invitation's sign-up creates, and the person is shown it there.

**A claim is refused for a write it takes from its template as readily as for one it wrote.** The
ACL the rule reads is the resolved one, so a deployment declaring `kind: personal` over the
`application` template is told about the client write that came with it. The answer is the
`personal` template, `"false"` under the claim's own key, or an audience — and the refusal names the
key each of those is written at.

**Reading one is the ordinary ACL question.** A client is told a personal claim of its audience by
consent or by its own scopes like any other, so the restriction above is about the write alone.

#### An application claim

**A client writes one wherever the deployment put it.** The value is the application's and the
deployment chose which applications have it, so an application claim left shared is one every
audience's backend may read and write — which is what leaving it shared means.

### An administrator

**An administrator reads every claim of every audience, whichever kind, and writes none.** An
administrator answers for the deployment rather than for one of its applications, so the audience a
claim is restricted to is something they are shown rather than something that hides it from them —
the one reader [the audience rules](#reading-a-persons-claims) exempt.

**The kind decides nothing here, because it decides who writes.** An application claim is its
application's to write and a personal claim is the person's, so neither is an operator's, and the
administration surface opens no claim write at all.

## Which audience has a claim

An audience is the set of applications entitled to a claim, and nearly every rule below keeps two
things straight: which audience a claim belongs to, and which audience a read or a write is made
for.

### What a restriction means

**A claim may be restricted to one audience, and it then leaves this server only to that audience.**
`Claim.audienceId` names the restriction and `Claim.belongsToAudience` is the whole of the test: a
claim naming no audience is every audience's, and a claim restricted to one is answered to no other.

**A generated claim belongs to every audience.** `sub` and `updated_at` are computed rather than
collected, the parser gives them no audience whatever the configuration says, and nothing about a
person is disclosed by either.

**An identifier claim belongs to every audience, and restricting one is refused at startup.**
`auth.identifier-claims` is declared once for the deployment, so every audience signs people in with
the same set of claims — what that set means, and how a person signs in with any one of them, is
[its own document](identifier-claims.md). A restriction on one would be filtered out of the reads
that resolve an account, and a deployment would lose its sign-in rather than be told; the validator
names it instead.

### Reading a person's claims

**A read of a person's claims names the audience it is for, and the audience is not optional.**
A consent is given in one audience, [its first-party clients' or one third-party client's of
it](consent.md#who-shares-a-consent), so a set of consented scopes is always some audience's, and
whoever holds them knows which. A reader taking the scopes and not the audience would be
modelling a state that cannot arise.

**What a client is told about is its own audience, resolved from the credential.** The id token, the
`/userinfo` response, the introspection response and the client API each take it from the client
that authenticated or that the token was issued to, never from anything the request carried, because
a client belongs to exactly one audience. A token issued for another audience than the one its
client belongs to now authenticates nothing and is answered as inactive at introspection, so that
audience is always the token's own.

**The audience is the one the decision lands in.** An authorization grants scopes to the client that
started the flow, so the flow's audience is that client's; an act-as token is issued for [the
audience a token exchange issues for](security.md#acting-as-a-person). Read the claims of that
audience, and of no other.

**The audience an interactive flow works in is the one its authorization is for**, the audience of
the client that started it. It decides the whole of what that flow does with claims: which it offers
to collect, which it accepts, which it holds as required, and which it asks a person to confirm with
a validation code. Someone signing in to one audience is neither asked for another's claims nor held
to them.

**A configured rule sees the audience's claims, and consent is the only thing it sees past.** What a
rule may branch on and what a person agreed to disclose are different questions, so a rule runs on
claims regardless of consent — but one keyed on a claim restricted to another audience decides from
a value it may not be told, and what it decides leaves the server: a granted scope, an act-as token.
The authorization webhook is handed the same claims and posts them off this server outright.

**Those claims are read for one audience rather than read whole and narrowed after.**
`CollectedClaimManager.findByUserIdAndAudience` is that read, and it applies no consent — the
audience is a different question from what a person agreed to disclose.

**The administration surface reads across every audience, and it is the only reader that does.** An
administrator answers for the deployment rather than for one of its applications, so the audience a
claim is restricted to is something they are shown rather than something that hides it from them.

### Writing a claim

**A client writes only its own audience's claims, and naming another's is refused rather than
ignored.** A restriction enforced on the way out alone would let a client set what it is not allowed
to read — choosing what another audience is told about a person while never being accountable for
the value. Which of its own audience's claims a client may write at all is
[the kinds'](#kinds) question: an application claim wherever the deployment put it, and a personal claim
only where it is restricted to that audience.

**An invitation pre-assigns only its own audience's claims, and an administrator is held to that
too.** An invitation names the audience it is for and is consumed by a client of that one alone, so
a claim restricted to another is a value chosen for an audience nobody asked and never read back by
the flow that writes it. A bootstrap invitation is refused at startup rather than at creation,
because the file it is written in is what the deployment is being told about.

**A token for the person writes only the claims of the audience it was issued for, for the same
reason.** The consent behind it was given in that audience, and a claim restricted to another is
refused by name rather than ignored. For an act-as token that is [the audience a token exchange issues
for](security.md#acting-as-a-person). The client and user surfaces are where either refusal is
made, and the manager behind each leaves such a claim out the same way, so a write reaching it by
another road sets nothing it names.

**No client writes an identifier claim, whatever its scopes, and no person's token does either.** An
identifier is what an account signs in with, and nothing in a claim write verifies the value it
stores — so a client able to set one could repoint an account's sign-in at an address it holds, with
nobody asked and nothing sent. The scopes that let a client write a claim say what it may record
about a person, not what that person signs in as; and a person's token says a client was authorized
to act for them, not that the person is the one asking. The client and user surfaces refuse one by
name whatever the ACL opens, rather than dropping it, and the manager behind each leaves it out the
same way the interactive flow already does. Why no surface changes one afterwards is
[security's](security.md#what-this-document-does-not-settle).

**A client holding `invitations:write` pre-assigns an identifier claim in the invitations it
creates, whatever the claim's ACL opens.** An invitation reaches no existing account: its values are
written only onto [the account its own sign-up
creates](security.md#what-this-document-does-not-settle), so the value is one the person redeeming
it could have typed themselves, and a permission of its own would guard nothing they do not already
have. The person is shown it on the sign-up step, [locked](#a-value-an-invitation-locks) or
[proposed](#a-value-an-invitation-proposes), and where the deployment validates the claim the code
goes to the value the account ends with. Every other claim an invitation pre-assigns is held to the
client's write door, and [the design
FAQ](design-faq.md#may-a-client-pre-assign-an-identifier-claim-in-an-invitation) holds what else
could have opened this.

## A value an invitation locks

**Whoever creates an invitation may lock a value it pre-assigns, claim by claim, and the person
redeeming it signs up under that value knowing it.** A locked value is written onto the account the
invitation's sign-up creates, so an address the person was invited at ends on the account whatever
they typed, and the flow shows it: it draws the claim filled in and not editable, and a step
submitting another value for it is refused. It is chosen per claim because an invitation
carries values of two natures — an address the person must not change, and a name the inviter
happened to know that the person may want to correct. A claim pre-assigned without a lock is
[proposed or written](#a-value-an-invitation-proposes), and [the design
FAQ](design-faq.md#what-does-an-invitations-lock-hold-a-sign-up-to) holds what else a lock could
have done.

**A locked claim is one the invitation pre-assigns a value to, and nothing else.** Locking a claim
absent from the invitation's values, or present with a blank one, is refused where the invitation
is created — by the API answering the request, or at startup for one the configuration declares. A
client therefore locks only what it may already pre-assign, [an identifier claim](#writing-a-claim)
included.

**A lock reaches only the account the session signs up, and only a value that account receives.**
That is the one account an invitation's values are written to, so a session that signs in to an
existing one draws and accepts its claims as it would without the invitation. A value the claim no
longer accepts, or a claim the invitation's audience no longer has, is not written, and its lock is
not held either: the claim is collected as though nothing locked it.

**The flow is told what to draw, not that an invitation exists.** Each claim a step lists says
whether it is locked, and the sign-up step adds the value to show; a claim is locked while no
account is on the session, and once the account is the one this session signed up and holds the
locked value. A submitted value is held to the lock under [the fold that makes two values
one](identifier-claims.md#when-two-values-are-one-value), for every claim and not only an
identifier, so nobody is refused over the case of a value they cannot change. A value one with the
locked one, or none at all, is accepted, and the account holds the value as the invitation spells
it. A value its own claim refuses is answered with that claim's refusal before the lock is asked,
and every refusal of one submission is answered together.

**A lock proves nothing about who controls the value.** The invitation's creator chose it, and
[a verification is the value's](#a-value-and-what-is-known-about-it), proven by a code sent to it.
Where the deployment validates the claim, the flow asks for that code exactly as it would for a
typed value, so the guarantee that only the holder of an address completes its sign-up is the
claim's validation and not the lock.

**`OAuth2AuthorizeInteractiveFlowTypeManager.listInvitationClaims` is what decides which claims a
step draws locked**, from what `InvitationManager.getLockedClaims` answers for the session's
invitation; the sign-up's own substitution and the refusal of a submitted value both start from it.

## A value an invitation proposes

**A value an invitation pre-assigns without locking it is proposed to the person rather than written
onto the account, where the flow collects the claim on a scope they consent to or the claim is an
identifier claim.** The step collecting the claim offers it filled in and editable, and the account
holds what the person submits there — on the claims step, the value kept, another one, or none. A
claim [the flow's door](#a-personal-claim-1) does not let through for this person — a scope they did
not consent to, or a door asking for another client too — gets neither the proposal nor the value,
since the claims step lists only what the door lets through. Every other value an invitation
pre-assigns — an application's claim for one — is written onto the account its sign-up creates, and
[the design
FAQ](design-faq.md#what-becomes-of-a-value-an-invitation-pre-assigns-without-locking-it) holds why
the line is drawn there.

**An identifier claim is proposed on the sign-up step, and the account holds the value the person
submits.** They may keep the invitation's or type another, and either is held to what [a sign-up
holds any identifier to](identifier-claims.md#collecting-them-at-sign-up): leaving it out is
refused, and so is a value another account holds. The invitation's value is not written, whoever
created the invitation — an address replaced without a word after the person typed theirs is what
the proposal exists to stop.

**The flow holds the claims step until the person answers every proposal.** The step is otherwise
served only while a required claim is missing, and a proposal for an optional claim would then be
dropped unseen. A proposal is answered once the claim holds a row, with a value or without one, and
is no longer suggested then. A submission leaving out a proposal not answered yet answers it as a
blank value would, and one leaving out a claim already answered leaves it as it is.

**A provider's value is suggested over the invitation's.** Where a provider the person signed up
with asserts a value for a claim the invitation proposes, the step suggests the provider's, and the
invitation's is neither shown nor written. A sign-up through a provider shows the person no
identifier claim, so the account holds the provider's value for one the invitation proposes, and a
provider asserting none is refused as it would be without the invitation.

**A proposal reaches only the account the session signs up**, as a lock does — while no account is
on the session yet, and then the one it signed up — and only a value the claim still accepts, for a
claim of the invitation's audience. `InvitationManager.getProposedClaims` is what tells a proposed
claim from a written one.

## Configuration

**A claim is declared under `claims.<id>`, and the id is the name its value travels under.** It is
the key every place publishes it under, the key a client names to write it and the key
`auth.identifier-claims` reaches for, so it is chosen once and not renamed afterwards. What each key
means and accepts is
[the public documentation](https://sympauthy.github.io/technical/configuration/claim); what this
document holds is what a declaration is for.

**The type is declared on the claim and can be declared nowhere else.** It decides the form a value
takes on the wire, whether a value may identify a person, and how a value is cleaned before two of
them are compared — so it is the claim's own, and a template carrying one would be deciding those
three for claims it knows nothing about.

**What a claim may declare beside its type is the type's to say.** `ClaimDataType` declares, beside
each type, whether a claim of it may be collected in the flow, required, grouped, verified or
restricted to allowed values or held to a `max-size`, and the size it is held to by default; a claim
declaring what its type refuses is refused, whether it wrote the key or its template supplied it,
and the error names the claim's own key. A type added later answers by declaring, so no refusal
names a type.

**A group organizes the claims a person is shown, and only `address` changes what a client
receives.** A claim names one of the standard groups, which the flow draws and names itself, or any
other identifier, which declares a group of the deployment's own that every claim naming it is in,
named from the display messages. The claims of `address` are [assembled into the one object OpenID
Connect defines](#where-a-claim-is-published); no other group is a shape on the wire, so moving a
claim between groups changes the page and never what a client receives. `StandardClaimGroup` is the
authoritative list, and [the design
FAQ](design-faq.md#is-a-claim-group-declared-before-a-claim-names-it) holds why a declared group
needs no section of its own.

**A group is spelled in lowercase letters and digits, its words joined by an underscore**, as the
standard groups are, and any other spelling is refused at startup. A capital would let `Address`
declare a group of its own beside `address` and quietly stop assembling the object, and two groups
differing only by case are one value to a collection, which matches a value ignoring case; a comma
would split the group in an `in` filter.

**A declaration that cannot mean anything is refused at startup, naming the claim and the key that
cannot mean it.** A server whose configuration is wrong refuses to report itself ready, so the
deployment is told in the file it owns rather than by a client's error log once a value fails to
come back. The two authorities on which refusals there are: `ClaimsConfigParser` holds the keys it
cannot read or resolve, and `ClaimsConfigValidator` the values the rest of the claim contradicts.

**An ACL expression is read when the configuration is, and what it names is held to the
configuration beside it.** A scope or a duration is written as a literal, so the scope consent is
asked for must be an enabled consentable one, the scope a rule is asked to have granted a grantable
or a client one, and the age of an authentication more than zero — one second or more on the
person's write door, whose refusal announces it in whole seconds. `ClaimAclValidator` holds each
refusal, naming the key the expression was written under. Each door is held to it on the resolved
ACL — a claim's own key over its template's — which is also where [the kind](#kinds) reads it.

**A claim the deployment turned off is a shape of its own, not an absence.** It is a
`DisabledClaim`: a claim this server knows about and does not serve, exactly as a disabled scope is
in [security](security.md). Everything that collects, writes, reads or publishes a value takes an
`EnabledClaim`, and `ClaimManager` hands out no other kind except to the one caller listing them
all, so a claim that is off cannot reach any of those paths — the compiler refuses it, rather than
each path remembering to filter it out. A path that once forgot is how a client came to write a
claim the deployment had turned off, and how a value stored before a claim was turned off kept
travelling in tokens afterwards.

**A value stored for a claim that is now off is kept and not read.** The row is not deleted, because
turning the claim back on is a configuration change and should not cost every account its value;
the mapper answers it as a row nothing is asking for, the way it answers one for a claim no longer
declared at all.

**The administration API lists a disabled claim, and publishes it nowhere.** An operator has to see
what they turned off, and what it would be — its type, its kind, whether it is required — is kept
for that. Where it is published is not: a place carries or advertises a value, and a claim that is
off has none to give, so both of its publication lists are empty however its file names them.

### Templates

**A template under `templates.claims.<id>` carries defaults, and a claim naming it overrides
whichever of them it declares for itself.** Everything a claim declares may be defaulted that way
except the three that cannot be shared: its type, the template it names, and the companion saying
its value was verified.

**A claim takes the template it names and no other, and a claim naming none takes none.** There is
no template a claim falls back to: the one key a claim cannot be left to default without the server
guessing is [the kind](#kinds), so a claim says whose its value is by naming a template that
declares one or by declaring it itself. A claim naming a template that does not exist is refused,
and told which it could have named.

**A template takes no template of its own.** One level resolves, so reading a claim means reading
its own keys and one template's, and nothing walks a chain to find out what a claim is.

**A template's allowed values are read under each claim's own type.** The list is written once and
the type belongs to the claim, so the same line admits `42` under a `number` claim and `"42"` under
a `string` one — which is also why the values are converted once per type rather than once per
claim.

**The server ships one template per kind, named for it.** `personal` declares `kind: personal`, the
two OpenID channels and the discovery document, and opens no door: a door opens on a scope and the
template names none, so each claim taking it opens its own under the scope it belongs to — three
lines where a claim used to write one, paid on the claim because the claim is where a reader looks
for who may know it. `application` declares `kind: application` and opens both client doors to the
client scopes that read and write a claim whatever the person consented to, which is what a value a
backend answers for needs and all it needs.

**Every claim the specification defines names `personal`, and ships disabled.** A deployment turns
on the ones its applications ask for rather than being served the whole set, so the `enabled` each
of them carries is a value a deployment overrides one claim at a time. Each opens the flow's door
and both read doors on consent to the scope the specification groups it in.

## A value, and what is known about it

**A value is held once per account and claim, as it was given.** `collected_claims` holds a row per
claim an account has a value for, and the row answers every reader with the value as the person or
the writer spelled it. How two spellings compare, and how a row is found by a value, is
[the identifier claims](identifier-claims.md#when-two-values-are-one-value).

**A claim is collected where its row holds a value, not where it has a row.** A blank submission is
a value being cleared, and it writes a row holding null rather than deleting the row; deleting it is
a different write, one that says the claim was never collected. So a reader asking whether a claim
was collected — the required claims a flow holds a person to, an identifier claim — reads the value,
since one reading presence alone would be satisfied by a person posting an empty field.

**A value leaves this server as the type the deployment declared.** `ClaimDataType` is the set of
types, its KDoc the authority on what each admits, and
[the design FAQ](design-faq.md#what-form-does-a-claims-value-take-once-it-leaves-this-server) holds
why the declared type rather than the value's own decides the wire form.

**A claim may hold a JSON object, for what this server does not model.** A `json` claim keeps a
deployment's own document about a person — preferences, flags, an application's small state — under
the same audience, ACL and publication as every other claim, so nothing has to stand up a second
store keyed by `sub` with a second place to get an audience check wrong. It holds an object and no
other JSON value, so every reader may assume one; null clears it and `{}` is a value; and a write
replaces the whole document, as a write of any claim replaces its value. [The design
FAQ](design-faq.md#where-does-a-deployment-keep-a-document-about-a-person-this-server-does-not-model)
holds what was weighed against it.

**A document is held to a size, 8 KiB unless its claim says otherwise.** `max-size` is measured on
the serialized form the row stores and a response publishes. A value with an inside rides into every
response a client reads it through, so one with no ceiling has a ceiling chosen by whoever writes
first; [the design FAQ](design-faq.md#is-a-json-claims-size-capped) holds why the cap is the
claim's.

**A document is written through the APIs and never through the flow.** There is no input one could
be typed into, so the flow's door cannot open on a `json` claim, and it cannot be required, grouped,
verified, enumerated or signed in with. It is published where `published-in` names, as the object it
is, and what that costs a token is [the design
FAQ's](design-faq.md#should-a-configuration-that-makes-a-large-token-be-refused).
No expression reads inside one — `CLAIM` answers a document as no value — and no collection offers
a field over one or searches it.

**A `locale` claim holds a language, and the flow offers the ones a person may pick.** Its value is
a BCP 47 language tag, held in the form the standard makes canonical — `en-us` is stored as `en-US`,
and a code ISO 639 replaced as its replacement, `iw` as `he` — and an `allowed-values` entry is
compared in that form too. The flow lists the claim's `allowed-values`, or else every language ISO
639-1 gives a two-letter code to, without a region, each named in its own language where this server
knows that name, so a person finds theirs without reading the page's. [The design
FAQ](design-faq.md#which-languages-does-the-flow-offer-for-a-locale-claim) holds the lists that
lost.

**A claim may name a companion saying its value was verified, and the companion travels only beside
a value.** `email_verified` beside `email` is the specification's own case, and a deployment's claim
declares one the same way. The flow proves a value by sending a code to it, and a place claiming the
companion true beside no value would be this server asserting it verified something it did not send.
A code is sent to `email` and `phone_number` alone, so the companion of any other claim is published
`false` beside every value; [what this document does not
settle](#what-this-document-does-not-settle) says why that is accepted.

**A code asked for again is sent beside the earlier one, and each proves the value until it
expires.** A mail is not promised to arrive before the one sent after it — one the mail server asks
to wait is tried again while the next goes through — so the person types whichever reached them
first, and refusing it would send them back to wait for another. [The design
FAQ](design-faq.md#does-a-resent-code-replace-the-earlier-one) holds what replacing it would have
bought.

**A verification is the value's, and a write that changes a value drops it.** The flow proved the
value a code reached and nothing about the next one, so a row keeping the companion true across an
edit would have this server asserting it verified an address it never wrote to — which is the same
assertion as a companion beside no value, made about a value somebody else chose. Every write
answers alike whether the value was changed, cleared or set again, and the flow then asks for a code
for the new value the way it asked for the first.

**A required claim holds up the flow of an audience that has it.** A person signing in to an
audience is asked for the required claims that audience has, and for no other audience's; what the
flow does with them once collected is [the interactive flow](interactive-flow.md). Required is read
against [what the flow collects](#the-person), so a claim outside that set holds up nothing — and a
claim the flow can never collect, an application claim or one whose flow door resolved shut, is
refused as required at startup, since it would read as required everywhere it is listed and hold
nobody to it. A door opening on a condition holds a person up in the flows it opens in.

**An identifier claim is required whatever its file says, and the sign-up is what collects it.** It
is what the account signs in with, so an account holding no value for one holds a row no login
matches — which is not something a `required` key or a client's consent decides. The flow holds a
person to it beside the required claims and never offers it at the claims step, so neither the set
it offers nor the set it holds them to asks the flow's own door about one. How a sign-up collects
them is [the identifier claims](identifier-claims.md#collecting-them-at-sign-up), and what is still
open about an account that predates one being added to the set is
[what that document does not settle](identifier-claims.md#what-this-document-does-not-settle).

## Where a claim is published

**A claim names the places it is published in, and publication is not permission.**
`claims.<id>.published-in` names them, `Claim.publishedIn` holds them and `Claim.isPublishedIn` is
the whole of the test. The ACL answers whether a caller may know a value at all; this answers which
of the places they may already know it through carry it, so it only ever narrows. It is never a
grant, and a claim the ACL refuses is published in no place whatever it names.

**There are five, and four of them carry a value.** The id token and `/userinfo` are the two OpenID
channels; a JWT access token is where [RFC 9068
§2.2.3](https://www.rfc-editor.org/rfc/rfc9068#section-2.2.3) defines the profile carrying identity
claims, and an introspection response where [RFC 7662
§2.2](https://datatracker.ietf.org/doc/html/rfc7662#section-2.2) leaves room for one. The fifth is
the discovery document, which publishes the claim's name and never its value.
`ClaimPublicationPlace` is the authoritative set and its KDoc is the authoritative description of
each.

**The four that carry a value each filter what they were handed, and the client, admin and user APIs
are gated by the ACL alone** — so a claim naming no place is still read through those.

**Which door of the ACL is asked is the place's question, and for three of the four it is the
client's read door.** An id token and an access token are issued to a client and an introspection
response is answered to one, so each asks whether the client may read the claim. `/userinfo` asks
whether the person may, because that endpoint is not client-authenticated. An id token is bound to
nothing itself, so its door is asked about the access token issued beside it. A claim can therefore
be permitted in one and refused in another before publication is asked at all, and
`ConsentAwareCollectedClaimManager.findByUserIdAndReadableByClientAndPublishedIn` is the read the
first three make.

**The audience restriction holds in every one of them.** A claim restricted to another audience is
left out wherever the value would have gone, because [the audience is asked beside the
ACL](#what-a-restriction-means) rather than inside it — and the audience a place answers for is the
one the token was issued for, which is always that of the client it was issued to.

**A claim looks the same in every place that carries it.** `CollectedClaim.publishedMembers` is the
one wire form: the value under the claim's id, the `<claim>_verified` companion beside it where the
claim declares one, and the claims of the address group assembled into the single `address` object
OpenID Connect Core §5.1.1 defines. A place naming its own spelling for any of those would answer a
client differently depending on which of them it read.

**A name is published by one member, so two may not share it.** Every place writes a person's claims
into one object, so a companion named after a claim, after another claim's companion or after
`address`, and a claim named `address` or `formatted`, would leave whichever the place wrote last.
Each is refused at startup on the key that names it, which settles it once for every place rather
than in each — [the design FAQ](design-faq.md#where-is-a-clash-between-two-members-names-settled)
holds what lost. A disabled claim is published nowhere, so it takes no name.

**A claim never displaces what a place states about the authorization.** A token says what it is —
its subject, its audience, its scopes, its binding — and an introspection response says the same in
RFC 7662's own members; a claim a deployment happens to have named after one of those is left out
rather than written over it. Each place hands its own set to `CollectedClaim.publishedMembers`,
which is why there is no default for it: a token reads back what it has already claimed, so nothing
has to remember to grow a list, and the introspection response passes
`IntrospectionResource.DECLARED_MEMBERS`.

### The access token is the place a value travels furthest

**An access token is a bearer credential presented on every request, to every resource server of its
audience, for the whole life of the token.** An id token is handed over once, so a claim in one
reaches the client the person authorized and stops there; a claim in an access token reaches
whatever that client presents it to, for as long as the token lives.

**What a deployment gets for that is a resource server reading an attribute of the person off the
credential it already holds**, rather than a round trip to `/userinfo` or to introspection on every
request, or a cache of its own that it then has to invalidate.

**Withdrawing a claim from a token already issued means revoking that token.** Editing the file
stops the next token carrying the value and does nothing to the ones already out; nothing here
re-reads a claim a token states.

**A claim in an access token is readable by whoever holds it.** Nothing encrypts a token this server
issues, so the deployment naming a place is deciding that the value may be read by every party the
credential passes through.

### Advertising and serving come apart, in both directions

**`claims_supported` is what a claim's file says and nothing else.** A claim naming `discovery` is
advertised, whichever half of the specification its name comes from; a claim naming no `discovery`
is served to every client that asks for it by name and named to none that does not. That is the
freedom the scopes already have, stated in [security](security.md#scopes): a deployment may hide
what it serves, and every client already naming it is answered exactly as before.

**The other direction stays shut: `discovery` on a claim naming no place that carries the value is
refused at startup.** Advertising a name no client could ever obtain a value for is what a derived
list prevented by construction, and it survives as a rule about the file rather than as a
consequence of one.

**A generated claim's places are recorded rather than configured.** `sub`, `updated_at`,
`auth_time` and `sid` are computed rather than collected, so no place reads them out of the claims
it filters — the id token claims the subject, the authentication time and its grant itself, the
`/userinfo` mapper computes what it answers, and the access token and the introspection response
state `auth_time` out of the authorization. The enum states where each one arrives all the same,
because that is the truth an operator is owed off the administration API and what the discovery
document is answered from: `sub` reaches both channels and the document, `updated_at` `/userinfo`
and the document, `auth_time` the id token, the access token, the introspection response and the
document, and `sid` the id token and the document.

### A channel a client may ask a claim into

**A claim may name a second list, `published-in-when-requested`, and a channel there carries the
value only for a request that asked for it by name.** `Claim.publishedInWhenRequested` holds them
and the two-argument `Claim.isPublishedIn` is the whole of the test. It is the deployment opening a
door rather than the client forcing one: a request may add a claim to a channel this list names and
to no other, so a deployment that named nothing here answers every request exactly as before — [the
design FAQ](design-faq.md#how-does-a-client-get-a-say-in-where-a-claim-is-delivered) holds what was
weighed against a second list.

**The parameter is the `claims` request parameter of [OpenID Connect Core
§5.5](https://openid.net/specs/openid-connect-core-1_0.html#ClaimsParameter), and it only ever
adds.** §5.5 says so in as many words — the claims listed "are being requested to be added to any
Claims that are being requested using scope values" — so it is not a way to ask for a smaller id
token, and `claims_parameter_supported` in the discovery document says a client may send one.

**Only the two OpenID channels can be asked for**, which is the set §5.5 defines a member for and
which `ClaimPublicationPlace.nameableInAClaimsRequest` names. A claim opening the access token or
the introspection response to a request has asked for a condition nothing will ever satisfy, so it
is refused at startup rather than accepted and never applied.

**A channel in both lists is refused at startup too, naming the claim and the channel.** Always and
on request are two answers for one channel and only one of them can be meant.

**A template is held to the first of those two and not the second.** A place no request can name is
refused on the template that writes it, because nothing a claim does afterwards could make the entry
take effect; a channel a template names in both of its lists is left alone, because a claim
overriding either list resolves to no collision at all, and the claim is where the resolved sets are
checked.

**The default stays silence**, which is the rule [the
default](#the-default-and-where-a-deployment-reads-it-back) already states: a claim naming neither
list is published nowhere and askable nowhere.

#### The request is asked last, and it narrows nothing

**Four questions are asked in order, and the request is the last and the least of them.** The ACL
decides whether the caller may know the value at all; the audience decides whether it is this
audience's to know; publication decides which channel carries it; and only then does the request
decide whether an on-request channel opens. The first three narrow, and the fourth can only open a
channel the claim's own file already named a condition for.

**That ordering is the whole of the security argument.** A claim restricted to another audience, or
one the person never consented to, must not appear because a client named it — and it does not,
because both filters run inside the read each channel makes before it sees a row:
`ConsentAwareCollectedClaimManager.findByUserIdAndReadableByClientAndPublishedIn` for the id token,
and `findByUserIdAndReadableByPerson` for `/userinfo`, since [each asks its own
door](#where-a-claim-is-published). The request is asked beside `Claim.isPublishedIn` and never in
place of it.

**A claim advertised in the discovery document may be carried on request alone.** A client reading
the name out of the document can ask for it and be answered, which is all [the advertising
rule](#advertising-and-serving-come-apart-in-both-directions) asks of a carrier.

#### The request outlives the authorization that carried it

**It arrives once, at `/authorize`, and is honoured in three later places**: the id token minted at
the code exchange, the id token minted again by a refresh, and `/userinfo` read with any access
token descended from the same grant.

**So it is stored where the consented scopes are stored, and for the same reason** — on the flow
session's OAuth2 row, and on the grant the authorization opens, which every token descended from it
is issued under. A request held on the session alone would be honoured by the first id token and
silently dropped by the refresh, which is a shape that changes on a schedule nobody chose.

**It is stored as a claim id per channel, sanitized at the endpoint**, the way
`InteractiveFlowSessionTypeOAuth2Authorize.requestedScopes` is. `RequestedClaimsManager` is the one reader of the
parameter, and a name matching no enabled claim is dropped there, so nothing downstream re-reads a
document or carries a row that can fail to read back.

#### What a request is answered with, and what it is refused for

**A name the deployment did not open is ignored rather than refused.** §5.5.1 forbids erroring over
a claim that is not returned, so a client asking for a claim in a channel a deployment never opened
gets the channels it did open.

**`essential` is parsed and ignored, and so are `value` and `values`.** §5.5.1 permits exactly that:
the server "MUST NOT generate an error when Claims are not returned, whether they are Essential or
Voluntary". An essential claim cannot make this server disclose what a deployment withheld, so
honouring the flag would have to mean something about collection instead — which the closing section
leaves open.

**A malformed `claims` parameter is refused.** §5.5 fixes the value as a JSON object whose
`id_token` and `userinfo` members are objects, so a value outside that shape is a request this
server cannot act on rather than a claim it declines to return. It is collected and reported the way
every other unreadable parameter of that endpoint is — `max_age` and the PKCE pair are the
neighbours — so the person lands on the flow's error page rather than being redirected to the
client.

### The default, and where a deployment reads it back

**A claim naming no place is published in none.** A value leaves this server through the places a
deployment named and through no other, so a claim its file never mentions reaches none of them. The
shipped `personal` template names the two channels and the document, which is what keeps the claims
the specification defines travelling where a client expects them, and advertised, without every
deployment writing it again. It names neither carrier a token holds: putting a deployment's profile
claims into a credential presented on every request is not a decision a file shipped with the server
takes on its behalf.

**The silent answer is the withholding one, deliberately.** Publishing by default would put a
deployment's own claim into every token a client may read on the strength of a line nobody wrote,
and nothing downstream would report it; withholding by default keeps back a value somebody meant to
send, which the deployment sees the first time it looks and fixes in the file it already owns. It is
the other way round from [a scope's default](security.md#scopes), and deliberately: a scope has no
value to keep back, and hiding one nobody asked to hide would take it out of `scopes_supported` on
upgrade.

**The administration API is where it looks.** `published_in` on the claim resource lists every place
a claim is published in and `published_in_when_requested` every channel it opens to a request, each
listing none where there is none, so an operator reads what their deployment publishes off the
surface built for them rather than by decoding a token. Publication is the part of a claim with no
other reader — what the ACL permits shows up in the consent a person is asked for, and where a value
goes shows up nowhere else.

**`/userinfo` declares no property for a claim, a standard one included.** Its schema names `sub`
and `updated_at`, and every claim it carries is an additional property, since the type a claim
travels as is the deployment's to declare — [the design
FAQ](design-faq.md#what-form-does-a-claims-value-take-once-it-leaves-this-server) holds what lost.
What it may carry is still what the person may read, consent alone, and the shipped `application`
claim template leaves that false.

**Nothing refuses a configuration that makes a large token.** What an audience publishes is what the
token carries, and no ceiling is imposed on that — [the design
FAQ](design-faq.md#should-a-configuration-that-makes-a-large-token-be-refused) holds what that costs
and where the limit actually bites.

## What this document does not settle

**Whether an essential claim should drive collection.** §5.5.1 lets a client mark a requested claim
essential, and [the request](#a-channel-a-client-may-ask-a-claim-into) reads past the flag: it
cannot make this server disclose what a deployment withheld, so the only thing it could mean here is
that the flow asks the person for a value it would otherwise not have collected. That is a change to
what the interactive flow collects, decided by a client rather than by `claims.<id>.required`, and
whether a client should get that say is open.

**The `value` and `values` members of §5.5.1.** A claim withheld because its value did not match is
indistinguishable from one the person never provided, so a client learns nothing it can act on, and
the specification lets a server ignore both. They are ignored.

**`claims_locales` and the language tags of §5.2.** Nothing reads either, and a claim has one value
whatever locale asks for it.

**The `request` and `request_uri` JWT request objects of §6.** They are the other way a client sends
the `claims` parameter, and an authorization request carrying one is
[refused](oauth2-authorization.md#what-a-request-becomes), so this server reads it from the query
alone.

**Whether a client may ask a claim into a token.** The request reaches the two OpenID channels and
no other place, so the access token and the introspection response carry what
[`published-in`](#where-a-claim-is-published) says and nothing a client asked for. A credential
presented on every request is the place a value travels furthest, and letting a request widen one
is a decision nobody has argued for.

**A per-client choice, and a per-place one.** `published-in` is the claim's, so every client of the
audience is told the same thing, and a place is named for the claim rather than for the pairing of a
claim with a client.

**What is inside a JSON claim.** A document's shape is checked against no schema, a write is never
merged into the stored document, and nothing filters, sorts or searches on a key inside one. Each is
a feature of its own that wanted the type to exist first, and none of them is decided.

**Proving the value of a claim a deployment declares.** A validation code goes to the `email` and
`phone_number` claims, by identifier, and to no other — a `company_email` of type `email` included —
so `verified-id` on any other claim starts the server and names a companion nothing sets true. That
is accepted rather than refused at startup: it is the place a deployment's own claim takes when it
can be proved, by a code or by something else, and how it is proved is a feature of its own that is
not decided.

**A size cap on a claim of any other type.** `max-size` is refused outside a type holding its values
to one, and capping a `string` is a change of its own.

**Whether an audience's own personal claim should be client-writable at all.** The kind leaves a
restricted one where a deployment puts it; whether an application should ever set what a person
would otherwise type, even for its own audience, is the deployment's call and is not decided here.

**Changing the identifier an account signs in with.** An account keeps the identifier claims it was
given, and why no surface writes one afterwards is
[security's](security.md#what-this-document-does-not-settle); proving a new one is a flow of its
own, and [the identifier claims](identifier-claims.md#what-this-document-does-not-settle) leave it
open too.

**A deployment wording a claim's hint.** A hint is read from the display messages, which are
compiled into the server, so the hints shown are the ones it ships for the standard claims and a
claim a deployment declares carries none. Where a deployment would write one, and in which
languages, is not decided here.

---

← [How the system works](index.md)
