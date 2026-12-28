# Design FAQ

Questions that came up during development, the options considered, and what was decided. It exists
so that a settled question stays settled, and so that a decision that looks arbitrary from the code
can be read with its reasoning attached.

**An entry belongs here when the answer is a choice rather than a rule.** A rule — something every
future change has to hold to — belongs in the standard that owns it, where it will be found by
someone about to break it. A choice is something that was decided once, could defensibly have gone
the other way, and does not generalise: it is only ever read by someone asking "why is it like
this?"

Each entry names the decision, the options that lost, and why. An entry may be reopened, and is
edited in place when it is.

---

## Cryptographic keys

### Why is `public_key` `NOT NULL`, holding an empty array where there is no public key?

**Decision:** The column is `NOT NULL`, the row of a symmetric key holds an empty array in it, and
`StoredPublicKeyMapper` translates that array into the `null` the domain spells absence with.

**Options considered:**

- **A nullable column** — what the schema had, and the natural spelling of a key with no public
  half.
- **`NOT NULL`, an empty array, translated in the mapper** — the entity mirrors the column and the
  business model keeps its null.
- **`NOT NULL`, an empty array, carried into the domain** — `CryptoKeys.publicKey` non-null too, and
  every reader of a key testing `isEmpty()` where it tested `== null`.

**Rationale:**

The first option is not available. A null cannot reach a `bytea` column through this stack at all:
`micronaut-data-r2dbc` binds a null `ByteArray` as a `Byte[]`, r2dbc-postgresql encodes that as
`smallint[]`, and PostgreSQL refuses it.

```
[42804] column "public_key" is of type bytea but expression is of type smallint[]
```

The base `QueryStatement` that binding overrides binds the same case as a `byte[]`, which the driver
encodes as a `bytea`, and no `DataType` reaches it — `BLOB` binds as an `Object`, which the driver
refuses in turn. H2 accepts the null either way, so the nullable column was a state one dialect
stored, the other refused, and only an insert could tell the two apart.

Between the two spellings that remain, the mapper is where this codebase already puts the difference
between a row and a model. Carrying the empty array into the domain would spread one storage
limitation across every reader of a key, and `HMACKeyImpl` — the one algorithm with no public half —
would go on saying so with a workaround rather than with a null.

What it costs is a column holding a value that means no value, which is what the database standard's
*absence is spelled `NULL`* forbids. The deviation stops at the mapper, and the standard names the
`bytea` exception so that the next binary column is written knowing it.

---

## Cryptographic algorithms

### Is ML-DSA offered before the JWT library implements it?

**Decision:** No. ML-DSA-65 and ML-DSA-87 are added as values of `advanced.jwt.public-alg` and
`advanced.jwt.access-alg` once Nimbus JOSE + JWT implements RFC 9964.

**Options considered:**

- **A signer of our own over Bouncy Castle, plugged into Nimbus** — Bouncy Castle and the JDK both
  implement ML-DSA, and Nimbus takes a signer it does not ship.
- **A second JOSE library that implements it** — sign ML-DSA tokens with it and the rest with
  Nimbus.
- **Wait for Nimbus.**

**Rationale:**

[Technology](technology.md#nimbus-jose--jwt) keeps Nimbus the only JWT library so that one place
answers which algorithms are accepted. A second library breaks that outright, and a signer of our
own does so in part: Nimbus reads no `AKP` key, so the key set would serialize one key outside the
library publishing the others, and the code checking a signature would be ours.

Waiting costs less than it would for an encryption: [a forged signature needs the machine at the
moment of forging](cryptography.md#what-a-quantum-computer-changes), so the threat is met by being
able to switch once it is near. Few clients verify ML-DSA yet, so the algorithm would sit behind a
deployment's opt-in in either case.

---

### Which ML-DSA parameter sets are offered?

**Decision:** ML-DSA-65 and ML-DSA-87. ML-DSA-44 is not.

**Options considered:**

- **All three** — leave the choice to the deployment.
- **ML-DSA-44 alone** — the smallest token.
- **ML-DSA-87 alone** — the widest margin.
- **ML-DSA-65 and ML-DSA-87.**

**Rationale:**

ML-DSA-44 has the module of lowest rank, which [the quantum attack on
Module-LWE](cryptography.md#what-a-quantum-computer-changes) leaves the least margin, and the
Cryptography Incident Review Group's advice is to adopt the highest level an application supports.

ML-DSA-87 alone would make every access token about 7 KB once encoded, close to the 8 KB many
proxies allow a header line, where ML-DSA-65 makes it about 5 KB. Offering both leaves a deployment
whose path allows the larger header the larger margin, and one whose path does not a set that fits.

---

### Is a composite ML-DSA and ECDSA signature offered?

**Decision:** No, while the composite signatures for JOSE are an Internet-Draft.

**Options considered:**

- **Offer the composite** — a token stays valid unless both ML-DSA and ECDSA break.
- **Offer ML-DSA alone, and revisit the composite once it is an RFC.**

**Rationale:**

A composite hedges against either half breaking, which is what the Cryptography Incident Review
Group encourages. The draft's algorithm names and key format can still change, and a client
verifies what the key set names, so a token signed under a draft name may stop verifying when the
RFC renames it.
ML-DSA alone rests on RFC 9964, which is published.

---

### Is EdDSA offered?

**Decision:** No.

**Options considered:**

- **Offer EdDSA beside ES256** — FAPI 2.0 §5.4.1 lists it, and its signatures do not depend on a
  random number.
- **Keep ES256 and PS256.**

**Rationale:**

EdDSA falls to a quantum computer exactly as ES256 does, so it adds an algorithm without adding
margin against the threat that moves the choice. ES256 is in the same FAPI list, so a FAPI client is
served without it, and Nimbus signs Ed25519 only with Google Tink on the classpath, a dependency the
server does not otherwise need.

---

### Can the key the server alone verifies be chosen from several algorithms?

**Decision:** No. `advanced.jwt.private-alg` accepts `hs256` alone, and stays a key.

**Options considered:**

- **Keep RS256 beside HS256** — what the key accepted before.
- **Remove `advanced.jwt.private-alg`** — one value needs no key.
- **Add HS384 and HS512.**
- **HS256 alone, the key kept.**

**Rationale:**

Nothing outside this server verifies a refresh token, a flow's state or a provider nonce, so a
public half buys nothing, and RSA is what a quantum computer forges. A 256-bit HMAC key keeps 128
bits against Grover's search, the margin the rest of the server is held to, so a longer digest adds
nothing a forger has to cross.

Removing the key would refuse every deployment that wrote the default as a key binding to nothing,
and an algorithm added for these tokens later would need the key back.

---

## MFA

### Should clients control whether MFA is required, and which methods are enabled?

**Decision:** No. MFA policy is global.

**Options considered:**

- **Global policy only** — the requirement and the enabled methods apply to every client uniformly.
- **Per-client overrides** — each client's configuration could carry its own requirement and method
  list.

**Rationale:**

SympAuthy is built around a single pool of accounts shared by every client. Per-client MFA control
would produce a confusing experience — the same person challenged on one application and not on
another — and a real bypass, since a client could opt out of a policy the deployment enforces
globally.

The deeper reason is that enrolment is a property of the person, not of the client: someone has one
authenticator regardless of which application sent them here. A policy attached to the client would
be describing something the client does not own.

Audiences group clients for the purposes of consent, but they do not create separate populations of
accounts. Per-audience MFA policy is the version of this that could be reconsidered later;
per-client is not.

### Whose is a TOTP secret waiting to be confirmed?

**Decision:** The interactive flow session's that initiated it. The enrollment step answers the
secret its session is already enrolling, and initiates one only when the session has none;
confirming one deletes what any other session of the account was enrolling.

**Options considered:**

- **A new secret on every load of the step**, replacing the one waiting.
- **The account's** — one secret waiting per account, answered to every session.
- **The session's** — what was chosen.
- **Initiated on entering the step**, with the step's `GET` a pure read.

**Rationale:**

A new secret on every load throws away the key the person already added to their authenticator
whenever the page loads again, a reload or a second tab, and every code it shows is then refused
with nothing saying why. Holding one per account keeps the key across those loads, but answers it
to any session of the account: a session a client started to enroll the person reads the secret
another sign-in is about to confirm, and a secret shown once and abandoned is shown again however
long after. Holding it per session keeps the key for as long as the page showing it can, and no
longer, since a session is collected when it expires.

Initiating the secret on entering the step only moves the write: the step is reached through
another `GET`, or by its URL directly, so the step's own `GET` would still have to initiate one it
does not find. The claims validation step sends its code on its `GET` the same way.

### Is a passkey sign-in followed by a second factor?

**Decision:** No. Unlocking a passkey signs the person in and passes their second factor at once.

**Options considered:**

- **A passkey as a sign-in credential still followed by a TOTP challenge.**
- **A passkey as a second factor only**, answering the challenge after a password or a provider.
- **A passkey proving both** — what was chosen.

**Rationale:**

A passkey created and used with user verification is already two factors: the device the person
holds, and the fingerprint, face or PIN that unlocks it. A TOTP challenge after it would add nothing
a second factor is for, and would be exactly the friction passkeys exist to remove. Keeping a
passkey a second factor only would leave the password in front of it, so nothing would become
passwordless. A passkey therefore also answers the challenge after a password or a provider sign-in,
as a TOTP code does.

### Where is a passkey enrolled?

**Decision:** Where a person already chooses their second factor: the enrollment after a sign-up,
and the one `mfa.required` forces on an account enrolled in nothing.

**Options considered:**

- **Only through an enrollment a client or an administrator starts**, on an account already holding
  a password or a provider.
- **Right after any password sign-in**, offered to an account that holds none.
- **Where the second factor is chosen** — what was chosen.

**Rationale:**

The choice of a second factor is the step a person already meets, and it follows a credential proven
in the same session, which is what entitles a browser to be handed a credential that signs in. The
enrollment a client or an administrator starts proves nothing about who drives the browser, as the
next entry argues, and offering a passkey after every password sign-in is a prompt of its own, left
for later work.

### May an enrollment a client or an administrator starts offer a passkey?

**Decision:** No. It offers TOTP alone, and is refused while TOTP is off.

**Options considered:**

- **Offer a passkey there as TOTP is.**
- **Offer it behind a re-authentication**, as linking a provider is.
- **Offer TOTP alone** — what was chosen.

**Rationale:**

That enrollment confirms the person meant to start it, then enrolls. It proves nothing about who
drives the browser, which a second factor could afford because it only adds a factor. A passkey is
also a way to sign in, and minting one there would hand a sign-in credential to a browser nobody
proved — what [linking a provider is gated behind re-authentication
for](#does-a-reset-give-an-account-created-through-a-provider-its-first-password). Gating it the
same way would lift the restriction, and is left for later work rather than half-built here.

### Does the sign-in page ask for an identifier before offering passkeys?

**Decision:** No. The page carries a request for any passkey the browser holds for this server,
before anything is typed.

**Options considered:**

- **An identifier typed first, then a request listing that account's passkeys.**
- **A request for any passkey, before anything is typed** — what was chosen.

**Rationale:**

Answering an identifier with the passkeys of its account would say which accounts exist, which [the
reset](passwords.md#a-forgotten-password) was built not to. A passkey is discoverable and names its
account itself, so nothing typed is needed. A re-authentication already names its account, so it
asks for that account's passkeys alone.

### Where does the passkey configuration live?

**Decision:** Under `mfa.passkey`, beside `mfa.totp`.

**Options considered:**

- **Under `auth.by-passkey`**, beside the other ways to sign in.
- **Under `mfa.passkey`** — what was chosen.

**Rationale:**

Enabling a passkey is what adds a method to the enrollment and the challenge, and a passkey that
signs in passes the second factor as well. `mfa.required` is read against the methods enabled under
`mfa`, so keeping the passkey there keeps the rule about which methods may satisfy it in one place.

### How does the server learn that a browser cannot use a passkey?

**Decision:** The pages say it once per session, with a `PATCH` of the session's context, and the
server keeps it on the session. Pages that say nothing are taken to run in a browser that can. It
leaves the passkey out of what the session is offered, never out of what the account is enrolled in,
and an account left with nothing it can use there fails the session.

**Options considered:**

- **Said on every call, in a header**, as `Accept-Language` is.
- **Pages that say nothing taken to run in a browser that cannot.**
- **The passkey left out of what the account counts as enrolled in**, as while passkeys are off.
- **The passkey offered anyway to an account with no other second factor.**
- **A skip in place of a required enrollment with nothing enrollable.**
- **Each page building its own fallback** for such a browser.
- **Kept on the session, said once, offered and never enrolled** — what was chosen.

**Rationale:**

Said on every call, it would have the steps branch on what each request carries, and a route and
the engine could answer one session differently; kept on the session, every predicate stays a
function of the session and the configuration. Taking silence as a browser that cannot would take
passkeys from every deployment running its own pages until they sent the call.

Leaving the passkey out of the account would offer an account holding only a passkey an enrollment,
or no second factor, on the strength of a password alone; offering it anyway would stall the person
on a challenge their browser cannot answer. A skip in place of a required enrollment would get
around `mfa.required`. A fallback on each page would ask every operator writing their own flow to
rebuild what the person is offered, which is the server's to decide.

### Is one WebAuthn challenge issued per ceremony or per session?

**Decision:** Per session. A session issues one challenge, answers it on every load, and consumes it
once a ceremony with it verifies.

**Options considered:**

- **A new challenge on every load of a page.**
- **One challenge per kind of ceremony**, a registration's apart from an assertion's.
- **One challenge per session** — what was chosen.

**Rationale:**

A new challenge on every load refuses the passkey a first tab was about to use as soon as a second
tab or a reload asks for another, with nothing saying why — the reason [a TOTP secret waiting to be
confirmed](#whose-is-a-totp-secret-waiting-to-be-confirmed) is kept per session. Splitting it per
kind of ceremony protects nothing: what the browser signs says whether it registered or
authenticated, and the verification checks that it did what the page asked.

### Once a method is enrolled, how is another one offered?

**Decision:** The choice of a method to enroll presents its page again, offering the methods left
and a skip. Skipping it is recorded on the step's own record.

**Options considered:**

- **Nothing more**: one method enrolled ends the enrollment.
- **A step of its own** for the second method.
- **The same choice presented again** — what was chosen.

**Rationale:**

A person who enrolled a passkey on one device benefits from a TOTP authenticator as a fallback, and
the moment they hold a second factor is the moment to offer it. The session stands on the choice of
a method to enroll again, so an operator reads it as the same step, and a step of its own would be a
second name for one page. The skip is accepted whatever `mfa.required` says, since the account then
holds a second factor; and since the method enrolled is the account's, no back is offered from the
second choice, as [no back crosses a confirmed second
factor](#does-going-back-undo-a-confirmed-second-factor-or-a-linked-provider).

### Is the JSON of a WebAuthn ceremony spelled as this API spells its own?

**Decision:** No. The options a page hands the browser, and the credential it posts back, are the
JSON WebAuthn serializes them as: camelCase members, binary values in base64url.

**Options considered:**

- **This API's own spelling**: snake_case members, mapped to WebAuthn's by every page.
- **WebAuthn's own JSON** — what was chosen.

**Rationale:**

A page passes the options to `PublicKeyCredential.parseCreationOptionsFromJSON` or
`parseRequestOptionsFromJSON` and posts back what `toJSON` makes of the credential, both defined by
the WebAuthn specification. A spelling of this API's own would make every page translate one
specification's structure into another and back, and a translation is where a member gets lost. It
is the rule the API standard already holds of a protocol endpoint: the structure a specification
names follows the specification. The members around it, such as the step's `cancel_url`, keep this
API's spelling.

---

## Tokens

### Is a grant that did not ask for `openid` owed an id token?

**Decision:** No. One rule covers every response this server sends: an id token is issued where the
grant carries `openid`, and `IdTokenGenerator` answers that for the authorization-code exchange and
the refresh alike.

**Options considered:**

- **Gate both** — ask the condition once, where both grant paths pass, and stop issuing an id token
  to a grant that did not request an identity.
- **Ungate both** — drop the condition from the refresh as well, and go on issuing one either way.

**Rationale:**

OpenID Connect Core §3.1.2.1 makes `openid` REQUIRED of an authentication request. A request without
it is a plain OAuth 2.0 request, and RFC 6749 §5.1 defines no `id_token` in the response to one. An
id token is the only thing this server signs that says who a person is, and a client that did not
ask to know who they are is being answered a question it never put.

Ungating was the compatible answer, and what decided against it is where this server is. It has no
stable release, so the deployments a break reaches are few and still correctable by hand. The same
change made after a 1.0 would cost every one of them a migration.

**What a deployment sees.** A client requesting `openid` is unaffected: the scope is auto-granted
when requested. A client that does not request it stops receiving an `id_token` in either response,
and reads the person's claims from `/userinfo`, which is the endpoint for exactly that.

**What correcting one takes.** The client sends `openid` in its authorization request, which is what
a client wanting an id token was always meant to send. Where the deployment names `allowed-scopes`
for that client, `openid` joins it — a scope outside that set is refused as
`scope.parse_requested.not_allowed` rather than ignored — and it joins `default-scopes` too where
that is named, for a request that sends no `scope` at all. The two are [held to each
other](#may-a-clients-default-scopes-fall-outside-its-allowed-scopes), so naming it in one and not
the other is refused at startup.

---

### Is a grant that did not ask for `offline_access` owed a refresh token?

**Decision:** No. A refresh token is issued at the authorization-code exchange where the grant
carries `offline_access`, the deployment issues refresh tokens and the client is allowed the
`refresh_token` grant. `offline_access` is granted on the request alone, where the client may ask
for it, and dropped from the scopes granted where no refresh token can be issued.

**Options considered:**

- **Gate it on `offline_access`, for every client** — what OpenID Connect Core §11 defines the scope
  for, and what Okta, Auth0, Ory Hydra and Microsoft Entra ID do.
- **Keep issuing one to every client allowed the refresh grant** — what the server did, under a
  default client template allowing that grant to every client.
- **A per-client setting choosing between the two.**
- **Issue one always, and make `offline_access` a refresh token surviving sign-out**, as Keycloak
  does.
- **A scope the person consents to**, rather than one granted on the request.
- **Refuse `offline_access` with `invalid_scope` where no refresh token can be issued.**

**Rationale:**

A refresh token is the longest-lived credential this server hands out, and one held by a client
that only wanted to know who the person is acts for them for a month with nobody there. That is
[the id token's question](#is-a-grant-that-did-not-ask-for-openid-owed-an-id-token) asked of a
longer-lived credential, and it is answered the same way: a client is not answered with something
it never asked for, and the break reaches only deployments of a server with no stable release.

A per-client setting leaves two behaviours for one scope, and a client could not tell from the
specification which one it is under. Keycloak's split separates a refresh token tied to a session
with the server from one that is not, and [this server keeps no session between
authorizations](oauth2-authorization.md#what-this-document-does-not-settle): every refresh token is
already usable while the person is away. A consented `offline_access` would put the client's
technical marker asking for a refresh token on [the consent page](consent.md#when-a-person-is-asked)
beside the data the person discloses, and the page asks only about data.
Refusing the request is what §11 has a server not do: it ignores an `offline_access` it cannot
honour, and the `scope` a client is answered with tells it what it was granted.

**What is not checked again.** A refresh does not ask for `offline_access` a second time: only a
grant carrying it holds a refresh token, so the check would refuse nothing.

**What a deployment sees.** A client asking for `offline_access` is issued a refresh token as
before. One that does not is answered with an access token, and an id token where it asked for
`openid`, and signs the person in again when its access token expires. The default client template
does not default to `offline_access`, since every client built from it would then be issued a
refresh token without asking; the shipped admin client does, so the console renews its tokens
across an administrator's working session.

---

### Does a refresh issue a new id token?

**Decision:** Yes, where the grant is one an id token is owed at all. The refresh response carries
an `id_token` beside the access token, holding the subject and the audience of the original
authentication and issued under its grant, with a fresh issue date, expiry, claim set and
`at_hash`.

**Options considered:**

- **Issue one** — the refresh reissues the identity as well as the access, from what the refresh
  token already records.
- **Issue none** — and delete the `IdTokenGenerator` overload written for it. A client wanting
  current claims calls `/userinfo`, which is the endpoint for exactly that.

**Rationale:**

Either would conform. OpenID Connect Core §12.2 says the refresh response is the token response of
§3.1.3.3 "except that it might not contain an `id_token`", so this is a choice, and what settles it
is what a client holding a long session can otherwise know.

An id token is the only thing this server signs that says who the person is. Issued once at sign-in
and never again, it describes the account as it was then: a claim the person has since corrected
stays wrong in it until the session ends. `/userinfo` answers with the current values, but it
answers only to a client that asks — and a relying party that validates an id token and reads its
claims, which is the ordinary shape of one, has no reason to.

Refresh is also the one moment after sign-in when this server rechecks consent, and it already
refuses a refresh the consent behind which was revoked. The identity it reissues is therefore one a
live consent stands behind, which is not true of the id token still sitting in the client.

**What is read again, and what is not.** The claim values are; the consented scopes that filter them
are the set recorded on the grant, which every refresh issues its tokens under. Consent here is a
yes or a no — revoking is what a person does to it, and a revoked consent stops the refresh rather
than narrowing what it issues. Filtering on `Consent.scopes` as it stands at each refresh would be a
different decision from this one.

Which grants are owed an id token at all is the question above, and it is not asked a second time
here: a refresh reissues what the authorization it descends from was issued, or issues nothing.

---

### Does a token state `auth_time` only when a client asked for it?

**Decision:** No. Every token issued for a person states it — the id token, the access token and
the introspection response alike — whether or not the authorization carried `max_age`.

**Options considered:**

- **Only where `max_age` was asked**, which is the minimum OpenID Connect Core §2 allows: the claim
  is REQUIRED when the request asked for it and OPTIONAL otherwise.
- **Always in the id token**, and nowhere else.
- **Always in the id token, the access token and introspection**, which is what was built.

**Rationale:**

The whole point of the claim is that somebody downstream can tell a password typed a minute ago
from one typed a month ago. The party that needs to do the telling is a resource server, and a
resource server does not make the authorization request — so making the claim conditional on a
parameter the *client* sent decides, at authorization time, whether a rule the resource server has
not been written yet will be enforceable. A deployment that adds a recency rule later would have to
go round every client and have them send `max_age` before the rule could refuse anything, and until
they all had, the rule would fail open on exactly the tokens it was written for.

Nothing is disclosed by stating it unasked. `auth_time` is a property of the authentication rather
than an attribute of the person, and the client it reaches is the one that just drove that
authentication.

The access token carries it because RFC 9068 §2.2.1 puts it there, and because a resource server
that is not this one holds an access token and no id token. Introspection carries it because
RFC 9470 §6.2 puts it there, for the resource server that validates by asking rather than by
verifying a signature.

The cost is a claim in every token nobody may read. That is the shape of `iat` and `jti` too.

---

### Is `iat` the recency a resource server should read?

**Decision:** No, and that is the gap `auth_time` closes rather than a second way of saying the
same thing.

**Options considered:**

- **`iat`** — the token is already stamped with it, and no column, no claim and no plumbing would
  have been needed.
- **A claim of its own**, recorded where the authorization is recorded and reissued unchanged by
  every refresh.

**Rationale:**

`iat` is the minting time. A refresh mints a new token whenever the client likes — for thirty days
under the shipped `auth.token.refresh-expiration` — so an authentication thirty days old shows an
`iat` of a minute ago on every refreshed token. A resource server reading recency off it would let
through precisely the unattended caller it was asking about, and would do so silently.

---

### Is a stale authentication answered with a challenge or with a re-authenticated flow?

**Decision:** With the challenge RFC 9470 §3 defines — a `401` naming
`insufficient_user_authentication` and the `max_age` the operation demands — rather than with a
flow of its own.

**Options considered:**

- **The RFC 9470 challenge.** The client re-authorizes with `max_age` and retries with the token it
  is issued.
- **A re-authenticated edit session**, Keycloak's shape for its sensitive actions, and what #470
  keeps for changing an identifier.
- **Refuse, and say nothing about how to succeed.**

**Rationale:**

The second is right where the *new value* has to be proven as well as the person — changing the
address an account signs in with is that, and it stays a flow. For a claim write there is no new
value to prove: the question is only whether the person is there, and a redirect already answers it.
An edit session would cost a browser round trip through a type of flow of its own on every write, to
obtain what one redirect obtains.

The third is what a bare `403` would be. A client cannot tell a permission it will never have from
one it could have by sending the person through a redirect it already knows how to make, so the
challenge is the difference between an error a client can act on and one it can only report.

The challenge names `max_age` alone of the two parameters RFC 9470 allows. `acr_values` would mean
inventing a vocabulary of authentication strengths for one value, and advertising
`acr_values_supported` for a server that offers no choice: an account is proven by its credential,
and by its second factor where one is enrolled.

---

### Is a refusal owing several challenges answered with one, or with all of them?

**Decision:** With all of them, one challenge per error, repeated under the scheme the token came
under — the binding under `DPoP` alone — in a fixed order: the scope, the age, the binding.
[Security](security.md#a-refusal-carrying-several-challenges) holds the rule.

**Options considered:**

- **Every challenge, the scheme repeated for each.**
- **One challenge, the first in a fixed priority**, the others left for the retry to discover.
- **One challenge per scheme carrying every error**, as a list in `error`.

**Rationale:**

The third is not available: RFC 6750 §3 gives `error` a single code, and a client parsing it as one
would match none of them.

The second is what a client reading only the first challenge of a scheme gets from the first anyway,
and it costs every other client a round trip per condition: told to re-authenticate, it comes back
with a fresh authentication, is refused for the binding, and goes through the redirect a second time
for what one redirect would have obtained. It is also the under-reporting [the ACL's
expression](#is-a-claims-acl-a-set-of-flags-or-an-expression-per-door) rejected when it chose to
report every term that failed; writing one challenge would throw away at the header what the manager
was built to derive.

Repeating a scheme is allowed by RFC 9110 §11.6.1 and is rare in practice, so a client library may
read the first `Bearer` challenge and ignore the next. The fixed order is what makes that client
correct as far as it goes.

---

### Should a configuration that makes a large token be refused?

**Decision:** No. What an audience publishes is what the token carries, for an id token and for an
access token alike, and nothing caps the number of claims or the serialized token. The one cap on a
value is a `json` claim's `max-size`, which bounds what may be stored rather than what fits in a
token.

**Options considered:**

- **Refuse at startup** a configuration whose audience publishes past some ceiling of claims or
  bytes.
- **Refuse at issue**, when a token is actually built and its size is known.
- **Warn at startup** and issue the token anyway.
- **Cap nothing**, and publish what the deployment asked for.

**Rationale:**

The limits that bite are not this server's. An id token is returned in a response body rather than
a header, so this server hands over whatever it built; what fails is downstream — a browser cookie
a client chose to store it in, an `id_token_hint` on a logout request travelling as a query
parameter, a proxy's header ceiling on a request carrying it. Each of those belongs to a component
this server does not know it is talking to, and a deployment whose clients hold the token in memory
meets none of them.

A startup ceiling would therefore refuse a configuration that works. It cannot be computed from the
configuration either: what a token carries depends on the claim values a person actually holds, so
the only honest startup figure is a worst case over value lengths nothing bounds. Refusing at issue
is worse — it turns a sizing problem into a failed sign-in, at the moment a person is waiting, for
a token the client may have been perfectly able to hold.

Warning at startup is the option that nearly wins and loses on where the warning goes. It would fire
on every boot of a deployment that has already decided it is fine, which is the shape of message an
operator learns to scroll past, and it would say nothing about the client that is actually in
trouble. The deployment that hits a real limit finds out from the component that imposed it, and
what it changes in response is `published-in` on the claims it does not need in the token — which is
the setting it already owns, readable off the administration API.

**An access token meets a limit more often, and it is the same limit.** It travels in an
`Authorization` header on every request rather than once in a response body, so the ceiling it hits
is a proxy's or a resource server's rather than a browser's — a component this server knows even
less about, and one a deployment discovers by trying. Nothing here changes: a header a token no
longer fits in is reported by whatever imposed the header, and the deployment answers by naming
fewer places for its claims.

What the chosen option costs is that a deployment can configure a token too large for a client or a
resource server it has, and nothing says so until that party fails. It is the same trade [the silent
answer is the withholding one](claims.md#where-a-claim-is-published) makes from the other direction:
the defaults keep a value back rather than publish it, so reaching a size worth worrying about takes
a deployment writing `published-in` on claim after claim deliberately.

---

### Does a grant outlive its client?

**Decision:** No. Every token of a grant opened for a client the configuration no longer declares is
refused with a `401` whenever it is presented, and the grant is left as it is.

**Options considered:**

- **Honour its tokens until they expire** — they were valid when they were issued, and removing the
  client already stops it opening another grant.
- **Refuse its tokens when they are presented** — the client is looked up on every request, beside
  the grant.
- **Revoke it** — write the revocation to every grant naming the client, once the client is found
  missing.

**Rationale:**

Honouring it leaves a grant nothing can withdraw. Revocation under RFC 7009 is the client's own and
needs it to authenticate, which a client the configuration no longer declares cannot do; an
administrator revokes by person, and a `client_credentials` grant has none. Its tokens would serve
until they expired, and the operator who removed the client would have no way to say otherwise.

Revoking writes rows because a file changed, which nothing in this server does at startup, and it
cannot be taken back: an identifier mistyped in an edit would sign every person of that client out
for good, where refusing costs them only until the edit is corrected. Revocation also records who
revoked, and no person and no client did.

What refusing costs is that a client declared again under the same identifier finds the unexpired
tokens of its grants served again. A refresh is the client's own and needs it to authenticate, so
what returns is what the client still holds, for as long as it has left to run.

---

### Does any presentation of a spent authorization code revoke what it was exchanged for?

**Decision:** No. A spent code revokes the grant it was issued under only when it is presented by
an exchange that passes client authentication and the PKCE verifier — one that would have been
issued tokens had the code not been spent. Any other request presenting it
is refused for what it got wrong, and revokes nothing.

**Options considered:**

- **Revoke on any presentation** — the literal reading of RFC 6749 §4.1.2, *"If an authorization
  code is used more than once"*, checking the code before anything else the request carries.
- **Revoke on an exchange that would otherwise succeed** — the code is spent at the moment tokens
  are issued, and a request is a second exchange only where it reached that moment.
- **Never revoke** — refuse the second exchange, which is all the specification requires, and leave
  the tokens of the first in service.

**Rationale:**

Revocation is there for one case: a code that reached somebody able to exchange it, who did so
before the client it was issued to. The client's own exchange is then the second, and revoking is
the only way the first set of tokens comes back. Never revoking leaves that case uncontained, and it
is the case RFC 6749 recommends against leaving.

Being able to exchange a code here means holding its verifier. PKCE is required of every
authorization request this server accepts, and the verifier never leaves the client that generated
it unless that client is compromised. A code on its own leaks routinely — into a server log, a
browser's history, a `Referer` header — and a party holding only that cannot be issued anything. Had
any presentation revoked, that same party could end the person's session at the client whenever it
liked, with something it had been handed for free; a recommendation qualified *"when possible"* is
not one that asks for that.

Nothing is left uncontained by it. A request refused before the code is spent was never issued
anything, so the tokens it leaves in service are those of an exchange that passed every check — and
where nobody but the client holds the verifier, that exchange was the client's own.

---

### How long is an authorization code exchangeable?

**Decision:** For a lifetime of its own, `auth.authorization-code.expiration`, counted from when the
authorization hands it out — a minute unless a deployment says otherwise.

**Options considered:**

- **Until the session that issued it expires** — what this server did while a code copied the
  expiry of its session, which is given the whole time a flow is allowed when it starts.
- **A lifetime of its own, ten minutes by default** — the most RFC 6749 §4.1.2 recommends.
- **A lifetime of its own, a minute by default.**

**Rationale:**

A code is what leaks — into a log, a browser's history, a `Referer` — so how long it stays
exchangeable is how long a leaked one is worth something, and that is a security property a
deployment should be able to set. Ending it with the session made it depend on how fast the person
was instead: one who signed in within a minute handed the client a code exchangeable for almost the
whole of the flow's time, and one who took nearly all of it handed over a code with a moment left,
so the client most likely to be refused was the one whose person had been slowest.

A client exchanges a code as soon as the person is redirected back to it, so the lifetime has to
cover that one request, a slow network and a retry, and a minute does. Ten would add nine minutes no
client needs, and the only party they help is one holding a code that leaked.

---

### How long is a spent authorization code kept?

**Decision:** Until its own lifetime ends. A code is collected then whether or not it was exchanged,
and one presented after it is refused as expired and revokes nothing.

**Options considered:**

- **Until its session is collected** — what this server did while a code went with its session.
- **Until its lifetime ends.**
- **Until its grant is collected** — a replay recognised for as long as anything stands under the
  grant.

**Rationale:**

A spent code is kept so that a replay is recognised, and revokes the grant [the OAuth2
authorization](oauth2-authorization.md#a-code-is-exchanged-once) says it does. That revocation
answers one race: a code reaching somebody who exchanged it before the client did. Both of them
exchange within the code's lifetime — the client because it exchanges as soon as it is redirected —
so a code kept that long recognises every replay the race can produce.

Keeping it until its grant is collected would recognise a replay for as long as the grant lives, but
a grant is kept while a code names it, so the two would keep each other alive long after the race
was over. Keeping it until its session is collected tied it to the time a flow is allowed, which no
longer bounds anything about the code.

---

### Does revoking an access token revoke the refresh token beside it?

**Decision:** Yes. The revocation endpoint revokes the grant of whichever token it is given, so an
access token presented to it takes the refresh token of its grant, and every other token under it,
out of service with it.

**Options considered:**

- **Revoke the grant, whichever token is presented** — RFC 7009 §2.1 allows a server to revoke the
  refresh token when handed an access token.
- **Revoke a single access token, and the grant only when handed a refresh token** — what this
  server did while revocation was written to tokens one by one.
- **Revoke an access token by deleting it** — the refresh token survives, and nothing is recorded.

**Rationale:**

A client revoking a token is almost always signing the person out, and the refresh token is the
part of that it cannot do on its own: an access token it discards expires within minutes anyway.
Revoking one access token would also need a revocation on the token as well as on the grant — two
places a token's liveness is read from, and the rule that a revocation is recorded once held on
both of them.

Deleting the access token instead keeps the refresh token without that second record, but it is the
one revocation nothing records, and introspection could no longer tell it from a token this server
never issued.

What it costs is twofold. The rare client that revoked an access token to discard it while keeping
its refresh token loses both, and signs the person in again. And an access token is shown to every
resource server it is used against, where a refresh token is shown to nobody: for a public client,
which the endpoint authenticates by its identifier alone and asks no DPoP proof of, whoever sees one
of its access tokens can revoke the grant it stands under — a resource server, a log, or a thief
holding a token bound to a key nothing else honours — and sign the person out of that client.
Nothing throttles the endpoint either, as
[security](security.md#what-this-document-does-not-settle) has of every surface.

That second cost is accepted. The holder reads nothing and acts as nobody, so what is lost is a
sign-in, which a refresh token of the same client in the same hands could already cost the person;
RFC 7009 §2.1 asks no more of a public client than that the token was issued to it, which is the
check the endpoint makes; and revoking one access token for a public client while revoking the
grant for a confidential one would be two revocations to read a token's liveness from, where the
rationale above wants one.

---

### What does a logout end?

**Decision:** The one grant the id token sent as `id_token_hint` was issued under.

**Options considered:**

- **The grant of the id token** — what the revocation endpoint revokes for a token of it.
- **Every grant of the person on the client the id token names.**
- **Every grant of the person**, on every client — a sign-out of everything this server issued them.

**Rationale:**

A person signing out of a client on their phone is signing that phone out. Their laptop holds
another grant of the same client, opened by another authorization, and a logout reaching it would
sign out a device nobody touched — the reason [an administrator's
revocation](grants.md#what-an-administrator-sees-of-a-grant) names grants rather than people. Every
grant of the person is a global sign-out, which a provider keeping a session offers because its
session spans the clients; this server keeps none, and the consent revocation already withdraws
everything an audience holds for a person who wants that.

---

### How does an id token name its grant to a logout?

**Decision:** Every id token claims `sid`, the identifier of the grant it was issued under, and a
logout revokes the grant `sid` names.

**Options considered:**

- **`sid`, the grant's identifier** — the claim OpenID Connect Front-Channel and Back-Channel Logout
  define for the session an id token belongs to.
- **The id token's own `jti`**, looked up among the stored tokens for the grant it was issued under.

**Rationale:**

A token's row is [collected a few minutes after it expires](grants.md#what-is-collected), and an id
token lives an hour unless a deployment says otherwise. A client that has not refreshed for longer —
a page left open overnight — would send an id token whose row is gone, and the lookup would find no
grant, end nothing and say so to nobody, while the refresh token beside it stayed live. The grant
outlives every id token issued under it for as long as its refresh token does, so the claim naming
it is what reaches it.

What `sid` costs is a grant's identifier on the wire, which [the
grants](grants.md#what-this-document-does-not-settle) had kept off it. It names a session the client
already holds, and lets it do nothing the id token does not, so the deferral ends for the identifier
alone. An id token issued before the claim names no grant and is refused as a hint, until the next
id token issued, at a refresh or at the person's next sign-in, carries it.

---

### Does a logout ask the person to confirm it?

**Decision:** No. A logout carries the id token of the grant it ends as `id_token_hint`, a request
without one is refused, and the id token is the only proof asked for.

**Options considered:**

- **Confirm every logout** — a type of interactive flow, and a page of the flow asking the
  person to approve signing out.
- **Confirm only a logout without `id_token_hint`**, and end one with a valid hint at once — what
  Keycloak and Auth0 do.
- **Require `id_token_hint`, and confirm nothing** — what Okta does.

**Rationale:**

RP-Initiated Logout 1.0 §2 has the provider ask the person when it cannot verify the request came
from them. A provider keeping a session asks so that a link nobody followed cannot end the session
its cookie names. This server keeps none, so the case those providers confirm — a request without a
hint — names no grant and no person here, and a confirmed logout would end nothing. The client
would be redirected believing the person signed out while every token it holds stayed live, so the
request is refused instead.

With a hint, a confirmation would ask the person to approve what the id token already proves, and
none of the providers surveyed asks then. Whoever holds the id token can therefore sign the person
out of its grant, which is accepted as it is for [the holder of a public client's access
token](#does-revoking-an-access-token-revoke-the-refresh-token-beside-it): the holder reads nothing
and acts as nobody, and the person signs in again.

---

### Is `post_logout_redirect_uri` required?

**Decision:** Yes. A logout without it is refused with `invalid_request`, and one with it is sent
there once it matches a URL the client lists under `allowed-post-logout-redirect-uris`.

**Options considered:**

- **Required**, the person always ending on a page of the client's.
- **Optional, answered with a `200` and no page.**
- **Optional, with every logout an interactive flow session** — a refusal sent to the flow's error
  page, and a logout naming no URL to a page of the flow saying the person is signed out.

**Rationale:**

The specification makes the parameter optional and has the provider show a page of its own when it
is absent. This server has no page of its own: [the sign-in pages are a separate
application](../index.md#goals) driven by a flow, and a logout asks the person nothing, so there is
no step for a flow to run. Making every logout a session for the sake of an error page and a
closing page would build a type of flow with no step, a page in that application, and a session per
logout, to serve a client's integration mistakes and a URL it chose not to send. A `200` with no
page would leave the person in front of a blank one.

Requiring the URL is stricter than the specification, and a client omitting it is refused rather
than shown a page. The client is the one that knows what to show a person who has just signed out of
it, and every logout then ends there.

---

### Is a revoked grant kept?

**Decision:** No. The job collecting expired tokens deletes a revoked grant, with its tokens, on
the next run after the revocation — once no stored authorization code names it.

**Options considered:**

- **Delete it on the next run** — a grant gone is refused as surely as a revoked one.
- **Keep it for a retention period** — a configuration key saying how long who revoked a grant, and
  when, is kept after it is written.

**Rationale:**

Who revoked a grant and when is read only while the grant is stored: an administrator sees it on the
grant until the next run, which is long enough to see that a revocation took. A token whose grant is
gone is a token this server does not know, which every surface refuses already, so keeping the row
longer changes nothing a caller's tokens observe. A retention period would be a configuration key
and a second rule for a record kept after it stopped mattering to anything it governs: [the audit
record](audit.md) keeps that, as a Logoff naming who revoked the grant, for a retention of its own.

The code is the exception, and not for the record's sake: a grant a stored code names is kept so
that a later replay of the code reaches it, and is collected once the code is.

---

### Why is the record a token is issued under called a grant?

**Decision:** It is a grant: `Grant` in the code and `grants` in the schema.

**Options considered:**

- **A grant** — what node-oidc-provider calls the same record, and what the OpenID Grant Management
  draft puts on the wire as `grant_id`.
- **An authorization** — what OpenIddict and Spring Authorization Server call it.

**Rationale:**

"Authorization" is already the flow's word, the code's and the server's: the authorize endpoint,
the authorization code, the OAuth2 authorization an interactive flow session serves. A
`client_credentials` grant is also nobody's authorization — no person was asked anything. A grant is
what a client was allowed, whichever grant type opened it, and the name leaves room for exposing it
to clients through Grant Management without renaming anything.

---

### Does acting as a person need their consent?

**Decision:** No. A token exchange is allowed or refused by the act-as rules alone and reads no
consent, so a client may act as a person who has never signed in to its audience.

**Options considered:**

- **Require an active consent for the acting client's audience** — the exchange refused where
  the person has none, so that revoking a consent stops every client acting for them there.
- **The act-as rules alone** — who may be acted as is the deployment's to decide, and a consent
  stays what a person agreed to in a flow.

**Rationale:**

Acting as a person who has never signed in is a case the exchange is meant to serve, and that person
has no consent to give: a consent is recorded by a flow, and they have been through none. Requiring
one would refuse exactly that case.

What it costs is that revoking a consent does not stop a client acting as the person. Nothing an
act-as token carries rests on the consent — it holds no scope the person consented to — so revoking
one leaves every act-as token in service, and a client free to exchange for another.

---

### Can an act-as token be issued for another audience than the acting client's?

**Decision:** No. The exchange issues an act-as token for the audience the acting client belongs to,
and refuses an `audience` naming any other with `invalid_target`.

**Options considered:**

- **Issue it for any configured audience the exchange names** — what the exchange first did.
- **Issue it for any audience, and leave out the claims restricted to it.**
- **Let a client exchange another client's token, so that a client of the named audience is the one
  acting.**
- **Issue it for the acting client's audience alone** — what was chosen.

**Rationale:**

A client belongs to exactly one audience, and an audience is the set of applications entitled to its
claims. An act-as token for another audience is held by a client outside it, which reads the claims
restricted to that audience off the token it was handed, and the rule deciding the exchange would be
keyed on claims of an audience the client has no part in. Leaving those claims out does not settle
it: the token's `aud` still tells that audience's resource servers that a client outside it is one
of theirs.

Exchanging another client's token breaks [the client proving it is the actor with a token of its
own](security.md#acting-as-a-person): the rule would be decided for the client that authenticated
while the token named the other, and holding a bearer token of a client would be enough to act as
people under its name.

What it costs is crossing audiences, which the on-behalf-of exchange is meant to do. It will have to
say who acts in the audience it crosses into before an act-as token may name one.

---

### Does revoking a grant lock the accounts of the grants exchanged from it?

**Decision:** No. Revoking a grant revokes the act-as grants exchanged from it in the same
transaction, holding the lock over the account of the grant revoked and over no account an act-as
grant acts as.

**Options considered:**

- **Lock the account of every person acted as** — read the act-as grants first, lock their persons
  beside the grant's own, and revoke under that lock what it covers.
- **Lock the grant exchanged from** — a key the token exchange and the revocation both take, so no
  act-as grant is opened from a grant while it is being revoked.
- **Take neither** — what was chosen.

**Rationale:**

The lock over an account protects a judgment a revocation makes from committed rows: that a grant
is live, read off tokens a refresh or a code exchange may be about to write. No token is written
under an act-as grant once the exchange that opened it is done, so that judgment has nobody to race,
and two revocations of one act-as grant are each an update that writes only a grant still live.

Locking every person acted as protects nothing and costs twice. A client revoking its own token
would take a lock over every person it has acted as, which for a service acting as a few hundred
covers nearly every stripe and holds every refresh and sign-in of the deployment behind one request
any client may send. And a person acted as for the first time while the revocation waits for those
locks is one it does not hold, so the act-as grant opened for them would be left live where the
select made under the grant's own lock would have reached it.

Locking the grant exchanged from closes the window in which an exchange opens an act-as grant from
a grant being revoked. That window leaves an act-as grant unrevoked whose tokens are refused anyway,
since a token of one is refused once the grant it was exchanged from is no longer live; a lockable
object and a lock on the exchange are more than that is worth while it is the only thing at stake.

---

### Does the discovery document list RS256, as OpenID Connect Discovery requires?

**Decision:** No. `id_token_signing_alg_values_supported` lists the one algorithm id tokens are
signed with, `advanced.jwt.public-alg`, which is ES256 unless a deployment chooses otherwise.

**Options considered:**

- **List RS256 anyway** — meet the letter of §3 while signing with something else.
- **Ship RS256 as the default** — conform out of the box, and leave ES256 and PS256 to a deployment
  that departs knowingly.
- **Hold an RS256 key beside the configured one** — list both, and sign with whichever a client's
  configuration names.
- **Always sign with RS256** — and drop `public-alg`.

**Rationale:**

OpenID Connect Discovery 1.0 §3 has every server include RS256, and FAPI 2.0 §5.4.1 allows PS256,
ES256 and EdDSA and nothing else, retiring the PKCS#1 v1.5 signature RS256 is. The two cannot both
be met, and where this server's specifications disagree it takes the newer, stricter text, as it
takes OAuth 2.1 over RFC 6749.

Listing RS256 without signing with it is the failure the discovery document exists to prevent: a
client configuring itself from the document would expect a signature it never receives. Shipping
RS256 as the default meets §3 by stepping back from the profile the server otherwise follows, and
always signing with it does so with no way back. A key per client meets both, at the cost of a
second id-token key in the key set, a choice in every client's configuration and an `at_hash`
computed per algorithm — machinery bought for a client that cannot verify ES256.

**What a deployment sees.** A client verifying an id token with the key the key set publishes under
its `kid` is unaffected. A client registering no algorithm and holding to the RS256 default OpenID
Connect Core §3.1.3.7 gives it rejects the id token, and a deployment serving one sets
`advanced.jwt.public-alg: rs256`, which the document then lists.

---

## Grants on the administration surface

### Where does an administrator read a grant?

**Decision:** In a collection of its own, `/api/v1/admin/grants`, where a person's grants are the
ones filtered on `user`.

**Options considered:**

- **A collection of its own** — every grant, filtered on the person, the client or the audience.
- **Nested under the person, `/users/{userId}/grants`, as consents are.**

**Rationale:**

A `client_credentials` grant has no person behind it. Nested under a person, it could never be
shown, and neither could what a client or an audience holds, which are questions an administrator
asks of grants as often as who holds them. A console's page for a person gets that person's grants
by filtering, which costs it nothing.

---

### Does the grant collection list a grant that is no longer live?

**Decision:** Yes. Every grant still stored is listed with its status — `live`, `revoked`,
`expired` or `lapsed` — until the cleanup job collects it.

**Options considered:**

- **Every stored grant, with its status.**
- **Live grants only** — what a revocation could still reach.

**Rationale:**

An administrator who has just revoked a grant would see it vanish from a collection of live grants,
which reads the same as the revocation failing and the grant being deleted. Shown as `revoked`, the
revocation is seen to have taken, and so is what took it — its client, a consent revoked, a replayed
code, an administrator. `status=live` is one criterion away for a console that wants the other
reading.

---

### How does an administrator revoke grants?

**Decision:** `POST /api/v1/admin/grants/revoke`, its body naming the grants by `grant_ids`,
`user_ids`, `client_ids` and `audience_ids`, which narrow together. It answers `200` with how many
grants it revoked. A body sending none of them is refused with `grant.revoke.no_criterion`, and an
empty list leaves no grant to revoke.

**Options considered:**

- **One route on the collection, a body naming the grants.**
- **`POST /api/v1/admin/grants/{grantId}/revoke`, answering the grant** — one grant per call, the
  force logout's paths under the person, `/users/{userId}/logout` and `…/logout/{clientId}`, kept
  beside it.
- **`DELETE /api/v1/admin/grants/{grantId}`, answering `204`** — the shape consents are revoked
  with.
- **Revoking what the collection's criteria keep** — a bulk revocation over a filter.
- **Answering the grants revoked** rather than how many.

**Rationale:**

What an administrator revokes differs only in which grants it reaches: a stolen phone, a person, a
person on one client, a client withdrawn. One route with a set for each is one shape for all of
them. The force logout's two paths were narrower spellings of it, so they are removed rather than
kept as siblings to hold in step; no release had shipped them under the grant scopes, and a console
signing a person out sends their `user_ids`.

The body names identifiers only. The collection's criteria also hold the free text, which matches
identifier claims partially, and ranges of dates, so a revocation over them reaches grants nobody
named. An absent set narrows nothing and an empty one reaches nothing, so a console sending an empty
selection revokes no grant rather than every one; a body sending no set is refused for the same
reason. A client or an audience is not checked against the configuration, because the grants of one
no longer declared are still stored, and revoking them is a reason to call.

A revoked grant is not deleted: it stays readable as `revoked` until the cleanup job collects it.
Under [the API standard](../standards/api-standard.md#verbs-and-status-codes) a `DELETE` says the
row is gone, which this one would not be.

A revocation may reach many grants, so it answers their number, as the force logout did, and the
grant an administrator wants to see is read at `/api/v1/admin/grants/{grantId}`. A grant is revoked
once and keeps the revocation that came first, so a retry is not an error to refuse but a call
answering `0`, and a grant that expired or lapsed is left as it is rather than recorded as revoked
afterwards, which is what every revocation already does.

---

### Are grants read and revoked under the consent scopes?

**Decision:** No. Grants are read under `admin:grants:read` and revoked under `admin:grants:write`.
Revoking a consent stays under `admin:consent:write`.

**Options considered:**

- **Scopes of their own.**
- **`admin:consent:read` and `admin:consent:write`** — what force logout was already gated by.

**Rationale:**

A `client_credentials` grant has nothing to do with a consent, and a grant says more than a consent
does: when a person authenticated, and the claims an authorization requested. An administrator
allowed to manage consents is not thereby one allowed to read that.

Revoking a consent still revokes the grants of its audience, because the scope gates the action an
administrator takes rather than what follows from it — the way a client revoking a token holds no
admin scope at all.

An administrator signed in before the change holds a grant opened without the new scopes, and a
refresh adds none, so they sign in again. No release had shipped, so nothing eases that.

---

### What does the free text of the grant collection match?

**Decision:** The person's identifier claims, the client identifier and the audience identifier,
each partially and ignoring case. The client and the audience are filtered by identifier. The
capability document shows a client under the display name the configuration gives it, and an
audience under the name a bundle gives it.

**Options considered:**

- **The identifiers, with display names in the capability document.**
- **A name configured on every client and every audience**, to filter and search on.
- **The display names of the client and the audience.**

**Rationale:**

A name read from a bundle depends on the reader's language, and a name a deployment configures can
change from one configuration to the next. Searching either would make the same `q` answer one
collection to a French reader and another to an English one, or one collection this month and
another the next. The collection matches on what changes with neither, and a console's filter still
reads as names because the capability document names each value.

A client does carry a configured name now, because a person reads it on the flow's pages and only a
name the deployment chose tells them who is asking — [how a client is
named](#how-is-a-client-named-to-a-person-and-to-an-operator) holds why. That name is what the
capability document shows, and it changes nothing about what a search matches. No person reads an
audience, so an audience still carries no name of its own.

---

### What does the detail of a grant show?

**Decision:** Everything the grant records — its scope sets and how each was obtained, when the
person authenticated, the claims requested, who revoked it — and nothing of the tokens under it. A
list item is a summary: every field the collection filters on, the three scope sets among them.

**Options considered:**

- **The grant's own record.**
- **That, with the last refresh and when the last token expires.**
- **A list item carrying the detail whole.**
- **A list item without the scope sets**, the decision until the administration panel counted them.

**Rationale:**

When a grant was last refreshed and when its last token expires are the tokens' own information,
and they get a collection of their own rather than a summary of it squeezed into the grant. How each
scope set was obtained and the requested claims are what an administrator reads once they have found
the grant, which is one request away from the list. The sets themselves are not: a row counts them,
and a filter on `scope` keeps rows that would otherwise not show why they were kept.

---

### How does a grant name the person it was opened for?

**Decision:** It embeds the person in place of their identifier, as a flow session does, with the
identifier claims they hold a value for and neither of their last dates. It is read under
`admin:grants:read` alone, and the filter on the person is named `user` after it.

**Options considered:**

- **The person embedded, as a flow session embeds them.**
- **An `identifier_claims` map beside `user_id`.**
- **The claims a `claims` parameter selects**, as the user collection takes.
- **The identifier claims only to a caller also holding `admin:users:read`.**

**Rationale:**

A list naming each row by an account identifier cannot be read, and filling it took one user read
per grant. Embedding the person the way a flow session does gives a grant and a session one shape
for the person they belong to, so the identifier beside it and the filter named after the identifier
would each be a second spelling. A `claims` selection reaches any claim, so on this surface it would
have to be narrowed to the identifier claims and refuse the rest, which is a parameter and an error
to pick out of a set a deployment already keeps small.

Answering the address under the grants' own scope does widen it: the free text only confirmed an
address a caller already had, and the list now hands over the address of every person holding a
grant. That is what the scope is for — whoever reads grants is reading whose they are, which is the
question an administrator revoking a stolen phone's grant asks first — and requiring the user scope
as well would leave a grants reader unable to answer it. What the user scope guards beyond that is
the rest of a person's claims and their activity, which is why their last dates stay where users are
read.

---

## Invitations on the administration surface

### Where does an invitation keep who created it and who revoked it?

**Decision:** On the invitation itself, as a kind and an identifier each: the administrator whose
access token created or revoked it, the client that did through the client API, or the key the
configuration declares a bootstrap invitation under. A bootstrap invitation the server revokes at
startup records the key of the one created in its place.

**Options considered:**

- **On the invitation, for every kind of creator and revoker.**
- **Only in an audit trail of invitation events.**
- **Only an administrator**, as creator or as revoker.

**Rationale:**

A grant and a consent already keep who revoked them on their own row, and an administrator reads
the invitation, not a trail of events. [The audit record](audit.md) records each creation and
revocation as it happens, which a field on the row neither replaces nor is replaced by: the record
says what happened, and the row what the invitation is now.

A page showing who created an invitation needs an answer for every invitation, and one a client
revoked would show nobody if only an administrator were recorded. The client and the bootstrap key
were already recorded as creators, so a revoker is recorded the same way.

---

### How does an invitation name who created it, revoked it and signed up with it?

**Decision:** `created_by` and `revoked_by` are objects carrying the `kind` and the `id`, a
client's `display_name`, and an administrator embedded as `user`; the person who signed up is
embedded as `user` in place of `user_id`. Each person is embedded as a grant embeds one, with the
identifier claims they hold a value for, and under the invitation scopes alone: a read answers them
under `admin:invitations:read`, and a revocation answers the same detail under
`admin:invitations:write`. A list item carries `created_by` without `user`, keeps `user_id`, and
carries no `revoked_by`.

**Options considered:**

- **Each person embedded, in an object naming the kind beside the identifier.**
- **Bare identifiers**, as a grant's `revoked_by_user_id`.
- **`created_by` kept a string, with the creator in fields beside it.**
- **The revocation answering without the people**, so that only a read shows them.
- **A list item carrying the detail whole**, each person embedded.
- **`created_by` shaped one way in the list and another in the detail.**

**Rationale:**

This follows [how a grant names the person it was opened
for](#how-does-a-grant-name-the-person-it-was-opened-for): an identifier cannot be read, and showing
one cost a user read per person. Whoever may revoke an invitation is reading whose it is, as whoever
reads grants is reading whose they are, so the write scope answers what the read scope does. No
person who signed up is ever in that answer, since only a pending invitation is revoked.

An identifier alone does not say which of the three kinds it names, so one object carries both. That
departs from a grant and a consent, where `revoked_by` is a string and the revoking administrator a
bare identifier beside it: the page shows the revoker's address, and neither of their fields
changes for it.

The list's page shows no person, and each would cost a user read, so a list item is a summary, as
[a grant's is](#what-does-the-detail-of-a-grant-show). Its `created_by` drops only `user`, so one
field name keeps one shape in both.

---

## A person's last activity

### Is a person's last activity one date or two?

**Decision:** Two, `last_authenticated_at` and `last_refreshed_at`, neither folded into the other.

**Options considered:**

- **One last-interaction date** — one column, and one thing for a console to show.
- **Two dates** — a sign-in and a refresh kept apart.
- **`last_signed_in_at` for the first of them** — the word a console would use.

**Rationale:**

An administrator reading these is looking for an account nobody uses, and a client refreshes with
nobody there. With one date, an application on a forgotten phone keeps the account looking active
for months, which hides exactly what is being looked for.

A grant already states `authenticated_at` for the moment the first date holds, so naming it anything
else would give one moment two names.

### What moves a person's last authentication?

**Decision:** A flow that completes after a credential was proven, whatever the flow was for.

**Options considered:**

- **Any request during a flow** — the earliest sign that somebody is there.
- **Any sign-in attempt, failed ones included** — a record of everything tried.
- **An authorization flow completing** — the date would always match the person's newest grant.
- **Any flow completing after a proof** — the rule that already decides what is recorded of a
  person's places.

**Rationale:**

The first is not available: the state a flow travels under carries no identity, so whoever holds it
could move a person's date. The second would stop the date meaning the person was here, and a record
of attempts belongs to [the audit record](audit.md).

Between the last two, a person who re-authenticated to link a provider proved a credential and is
not dormant, and limiting the date to authorizations would report that they are. What the wider rule
costs is that the date can be newer than the newest grant, which nothing relies on.

### Are a person's last dates derived or recorded?

**Decision:** Recorded on the account when the interaction happens, on every refresh, with no window
and nothing to configure.

**Options considered:**

- **Derived from grants, tokens and sessions** — no new column, and nothing to keep in step.
- **Recorded, at most once per window** — fewer writes to the row.
- **Recorded every time** — one write per refresh.

**Rationale:**

Grants, tokens and sessions are collected, so a date derived from them moves backwards as they go,
and a person signed out yesterday could read as never seen. That defeats the one question the dates
exist to answer.

A window adds a rule to explain and possibly a key to configure, and no problem has been observed
that would justify either. A refresh already writes a row for the access token it adds, and a client
normally refreshes about once per access-token lifetime.

### Where does a person's last authentication read its moment from?

**Decision:** From the record each type or step already keeps of its proof: the authentication date
of an authorization and the proven date of a re-authentication, written in the transaction
completing the flow.

**Options considered:**

- **The stamp on the place a credential was proven at**, in the fold that records a person's places
  — one rule in one place, and already blind to everything nothing was proven at.
- **A new date on the session**, written at every proof — one column to read, beside the records.
- **The records the types and steps already keep** — a date per record, read by its owner's terminal
  effect.

**Rationale:**

The fold runs after the completion has committed and is allowed to fail, because a place is a
history row and a person's sign-in must not be answered with an error over one. A date an
administrator acts on cannot be lost that way. Its stamp is also a separate reading of the clock
from the one written for `auth_time`, so the two could land on different seconds.

A new date on the session would be a second copy of what each record already holds, and would need
keeping equal to them. Reading the record makes the date equal the `auth_time` of the tokens by
construction, and the terminal effect is what ties it to the flow completing.

---

## Clients

### May a client's default scopes fall outside its allowed scopes?

**Decision:** No. `ClientsConfigValidator` holds a client's `default-scopes` inside its
`allowed-scopes` and refuses the configuration where they are not, so the set a request naming no
scope falls back on is one the same file already permits.

**Options considered:**

- **Refuse the configuration** — take readiness down at boot, naming the client, the scope and
  where the default came from, and let the operator say which of their two lines they meant.
- **Filter at the request** — have `parseRequestedScopes` intersect the defaults with the allowed
  set, so nothing stops booting and the narrower reading is picked for them.

**Rationale:**

The allowed set was applied to every scope a request named and to none of the scopes it fell back
on, so the two lines disagreeing was resolved in favour of the wider one: a client the deployment
forbade `openid` was granted it by asking for nothing, and `profile` with it.

Which line the operator meant cannot be read off either of them. A client allowed `reports` alone
and defaulting to `openid` says two things about `openid`, and picking one is guessing between a
default that should have been narrowed and an allowed set that was written short. This layer answers
a contradiction between two values the same way everywhere else — a value that cannot apply where it
was written is
[refused rather than
ignored](../standards/config-layer-code-standard.md#the-artifacts-of-a-configuration-domain) — and
filtering would have left the file saying something the server does not do, which is what hid this
in the first place.

**What a deployment sees.** A client whose defaults are all allowed is unaffected, and so is one
with no allowed set at all — its own or a template's — which allows every scope and has nothing to
contradict. Everything else reports one error per offending scope at startup, against the client,
because a template one client narrows below is still right for every other client on it.

**What correcting one takes.** The scope joins `allowed-scopes`, or the client names
`default-scopes` of its own. The shipped `templates.clients.default` gives a client that names none
`default-scopes: [openid, profile]` — and `email` beside them under the `mail` environment — so
narrowing `allowed-scopes` without naming defaults is the case this refuses. Either list may have
been inherited, so the error names the key each of the two was written at rather than a line the
operator may not have. That break is the compatibility question
[#453 answered](#is-a-grant-that-did-not-ask-for-openid-owed-an-id-token), answered the same way:
no stable release, and the deployments it reaches are correctable by hand.

**What is not held.** A template's own two lists. A client falls back on each of them
independently, so a template that contradicts itself is a client's problem only where that client
overrides neither — and the pair that decides a grant is the client's resolved one, which is what is
checked.

---

### How is a client named to a person and to an operator?

**Decision:** By `clients.<id>.display-name`, one string for every language, written on the client
alone. A client without one, and one the configuration no longer declares, is shown by its
identifier. Every administration response naming a client carries `{"id", "display_name"}` in place
of the identifier: `client` on a grant and an interactive flow session, `prompted_by_client` on a
consent. A filter and a sort take those names too, replacing `client_id` and
`prompted_by_client_id`, and still match and order by identifier. The client's own resource keeps
`client_id` and adds `display_name` beside it. The flow names it once per session, in the context
`GET /api/v1/flow/context` answers, when a client started the session, and no step carries it —
the confirmation step's `initiating_client_id` included.

**Options considered:**

- **One string, on the client.**
- **A name per language** (`display-name: {en: …, fr: …}`).
- **A display name a client template carries too.**
- **A `client_name` field beside `client_id`**, rather than an embedded object.
- **The client on the confirmation step alone**, or on sign-in and sign-up as well.
- **The client on every step answering a `GET`**, the error page included.
- **A blank display name read as absent.**

**Rationale:**

A client's name is a product's name, which nobody translates, and it is read the way the
deployment's own `ui.display-name` is. A name per language would bring back what [the grant
collection's search](#what-does-the-free-text-of-the-grant-collection-match) refused: the same
client reading differently for different readers.

A name identifies one client, and a template is shared by several, so a name on a template would
give them all the same one. The key is not declared there, and a template writing it is refused as a
key nothing binds.

A grant and a session already embed the person they belong to, so embedding the client the same way
lets a console draw it with one component wherever it appears. Two flat fields would draw a client
differently from the person on the same row. The client's own resource is the exception: an object
named after the client inside the client's resource would read as a client inside a client. A
request still names a client by its identifier, because selecting a client is all it does with it,
and a sort orders by it for the reason [a search
matches](#what-does-the-free-text-of-the-grant-collection-match) it: a configured name can change
from one configuration to the next.

The claims step, where a client asks for a phone number, is where a person most needs to know who is
asking, so every page has to be able to name the client, and the error page as much as any. The
context a page loads before drawing any step, beside [the languages a client
names](#who-chooses-the-language-a-flow-is-shown-in), is where it reads it: a copy on every step as
well would be two places to keep in step. A session no client started, such as an enrollment an
administrator asked for, names none. Once the context
carries the client, `initiating_client_id` would be a second name for the same thing.

A blank name is refused with `config.empty`, as a blank value is everywhere in the configuration.
Read as absent, a typo would start the server and show the person an identifier instead of the
name the deployment meant.

---

### Is a client that fails to authenticate answered `400` or `401`?

**Decision:** `401`, with `WWW-Authenticate: Basic realm="oauth2"`, wherever no public client can be
the one refused: for Basic credentials anywhere, and for any refusal on introspection and on the
`client_credentials` and token exchange grants. On revocation and on the `authorization_code` and
`refresh_token` grants, a client refused for credentials in the body, or for sending none, is
answered `400`. The `error` is `invalid_client` either way.

**Options considered:**

- **By whether a public client can be the one refused** — the rule above.
- **By where the credentials were sent, alone** — a `401` for the header, which is all RFC 6749
  §5.2 requires.
- **A `401` with the `Basic` challenge, always** — §5.2 allows it on every `invalid_client`, to
  name the schemes a server accepts.
- **A `401` with no challenge, always** — what many servers answer.

**Rationale:**

The last is not available: RFC 9110 §15.5.2 requires a challenge on every `401`. The second breaks
RFC 7662 §2.3, which answers invalid credentials at introspection with a `401` wherever they were
sent.

The third sends a request for a username and password to every public client, and a public client is
usually a page in a browser. The Fetch standard lets a browser answer a `Basic` challenge to a
request from its own origin by prompting the person, who can do nothing with it when the cause is a
client identifier the deployment mistyped. Only what a public client may call is exposed to that, so
only it is spared the challenge. A client branching on the failure loses nothing to the split,
because the code it branches on is `invalid_client` either way.

---

### Where does a flow a client started return the person to?

**Decision:** To `clients.<id>.return-uri`, or to another URL a start request names as `return_uri`
where the client lists it under `clients.<id>.allowed-return-uris`. Both are accepted on a client
template too, and a client's value replaces its template's whole. A client declaring neither cannot
start such a flow. `allowed-redirect-uris` lists only where an authorization's codes may go, and
neither list is read for the other. The person returns there whether the flow completed or not.

**Options considered:**

- **One list for every destination**, as `allowed-redirect-uris` was.
- **A destination per type** — `mfa-enrollment-return-uri`, and one more per type of flow.
- **One `redirect-uris` root with `authorization` and `return` under it.**
- **`default-return-uri`** beside the allowed list.
- **A single list whose first entry is the default.**
- **A separate destination for a person who leaves** — `cancel-uri`, and `cancel_uri` on the
  request.

**Rationale:**

One list cannot tell a page that receives a code from one that must never receive one, and a page
not built to exchange a code leaves it in its URL. Splitting the list is the point of the change.

A key per type is one more every client has to consider each time a type is added, where one
page branching on `sympauthy_flow` covers it. A nested root would make a template override a second
rule to learn — a client writing `redirect-uris.return` could replace its template's `authorization`
list without anything saying so — would call account pages redirect URIs, which is the confusion the
split removes, and would be the only three-level structure on a client.

`default-return-uri` reads like `default-scopes`, whose default is refused unless also listed in
`allowed-scopes`, so an operator would write the default twice. A first entry standing for the
default would let a reordered list change behaviour without saying so.

A destination for a person who leaves is a second key for one page to serve, and
`sympauthy_flow_error` already tells that page which outcome it was. One destination keeps the
smallest configuration supporting an account screen to one key, and a client that only signs people
in to none.

---

### What does a return destination receive?

**Decision:** `sympauthy_flow`, the value the type of flow the session runs is published under;
`sympauthy_flow_error`, the code the error page publishes for the same failure, where the flow did
not complete; and `sympauthy_return_state`, the `return_state` the start request carried, unchanged.
An authorization's redirect carries none of them.

**Options considered:**

- **Nothing**, leaving the client to read the account to learn what happened.
- **OAuth2's `error` and `state`.**
- **`state` for the client's own value**, as the request field.
- **`nonce` for the client's own value.**
- **One prefix for every parameter** — `sympauthy_return_flow`, `sympauthy_return_error`.
- **`sympauthy_flow_error` on an authorization's redirect too.**

**Rationale:**

With nothing to read, a page could not say what happened without an API call, and the forgeability
of a parameter is answered by `return_state`: a client that sent a value it can check tells a real
return from a link anybody could have written.

A return destination is the client's own page, and it may already use `error` and `state` for its
own purposes. The start response already uses `state` for the signed state that drives the flow, so
the request field naming it too would give one name two meanings on one endpoint. An OpenID Connect
`nonce` comes back inside a signed token and is read as single-use; this value comes back in a URL
and is checked by nobody but the client, so the name would promise a guarantee this server does not
give.

`sympauthy_flow` and `sympauthy_flow_error` describe the flow, while `sympauthy_return_state` is the
client's own value coming back, and the prefix marks that difference. An authorization's redirect is
the protocol's answer, parsed by client libraries that do not know this server, and
`error_description` is where any detail would go.

---

## Receivers

### Is a receiver only for the callbacks a queue delivers?

**Decision:** No. A callback a request waits on, such as the authorization webhook, goes through a
receiver too, and the per-client `webhooks.authorization.url` and `.secret` are removed.

**Options considered:**

- **Receivers for the queued callbacks only**, the webhooks a request waits on staying on the
  client.
- **Every callback through a receiver.**

**Rationale:**

The one callback built is one a request waits on. Keeping it on the client would leave it apart
from the declaration meant to hold every callback, move nothing that exists, and keep a server two
clients share reported, and broken, once per client.

### Are a receiver's credentials its own, or each client's?

**Decision:** The receiver's own, shared by every client referencing it.

**Options considered:**

- **Credentials on a client's reference to the receiver.**
- **Credentials on the receiver.**

**Rationale:**

A credential proves to the receiver that the call comes from this server, not from a particular
client, and every callback already names its client in what it sends. Clients sharing a template
were once refused a shared header because nobody decided to share it; here the deployment decides
it, by writing the reference.

### Is `on-failure` a receiver's, or a client's?

**Decision:** The client's, at `clients.<id>.webhooks.authorization.on-failure`, unchanged.

**Options considered:**

- **On the receiver**, beside the URL the callback is sent to.
- **On the client.**

**Rationale:**

What an authorization does without an answer is a property of the client's authorization rather
than of the server answering it, and two clients sharing a receiver may want different policies.

### Is a degraded receiver listed by its id, or by its clients?

**Decision:** By its id, under the `receivers` indicator, which makes a receiver's id public.

**Options considered:**

- **Under the ids of the clients referencing it**, which are already public.
- **Under its own id.**

**Rationale:**

Listing it by its clients would report one server once per client again, which is what a receiver
exists to end. The id is the first name on `/health` nothing else makes public, so an operator
names a receiver knowing that.

---

## Back-Channel Logout

### Is a client told of every revocation?

**Decision:** Yes. Every revocation that takes a grant carrying `openid` out of service sends its
client a logout token, the client's own call to the revocation endpoint included.

**Options considered:**

- **Every revocation.**
- **Every revocation but the client's own**, since the client knows what it did.
- **Waiting for a session of the provider's own**, and telling a client only when that session
  ends.

**Rationale:**

[Whoever holds an access token of a public client](grants.md#how-a-revocation-reaches-a-grant) can
call the revocation endpoint, so a call to it is not always the client's own act, and a session the
client never ended is exactly what a logout token exists to end. A client that did make the call is
told what it did, and the specification counts a logout for a session already ended as a success, so
it costs one `200`. A provider session would add one more revocation to tell a client of, and change
nothing about the ones already made on the server's side, which nothing tells a client of today.

---

### Where is a client's logout endpoint declared?

**Decision:** On a receiver the client references, as `receivers.<id>.backchannel-logout.uri`, an
endpoint of its own resolving `${urls.root}` alone, and an absolute `https` URL.

**Options considered:**

- **On the client, `clients.<id>.backchannel-logout.uri`.**
- **The receiver's `url`.**
- **An endpoint of its own on the receiver.**

**Rationale:**

A receiver is [one server declared once](receivers.md), with one condition and one breaker; an
endpoint on the client would make each client's logout endpoint a dependency of its own again. The
receiver's `url` is the `authorization` callback's, and the path a client's OpenID library listens
for logout tokens on is the library's, not one a backend chose for its webhook.
`${client.uris.<key>}` has nothing to resolve against, since a receiver belongs to no single client.
`http` is refused: a logout token carries a person's identifier and their session. A key saying
whether a client needs `sid` would change nothing, since every logout token carries it.

---

### Is a logout token signed once, or at each attempt?

**Decision:** At each attempt, with a new `jti`, a fresh `iat` and an `exp` two minutes later, for
the client, the person and the grant fixed when the grant was revoked.

**Options considered:**

- **One token, signed at the revocation and retried as it is.**
- **One `jti` kept across attempts**, each attempt signing anew.
- **A new token per attempt**, reading the grant again at each.
- **A new token per attempt**, from what the revocation fixed.

**Rationale:**

A token signed once expires during any outage longer than its two minutes, and every retry after it
is refused. A client checking for a repeated `jti` would answer a retry carrying the same one with a
`400`, and the endpoint would be counted unwell for doing its job; a new `jti` is a logout for a
session already ended, which the specification counts a success, and one token goes out per grant
and receiver, so there is no second logout a stable `jti` would tell apart. A revoked grant is
[collected on the collecting job's next run](grants.md#what-is-collected), long before a token stops
being retried, so an attempt cannot read it.

---

### Are logout tokens written inside the revocation's transaction?

**Decision:** Yes, one per grant the revocation took out of service, an administrator's mass
revocation included, which lengthens the transaction holding its locks.

**Options considered:**

- **Inside the revocation's transaction.**
- **After it commits**, so that a mass revocation holds its locks no longer than it does today.

**Rationale:**

A revocation that committed could otherwise lose its logout tokens with a process that died just
after it, which breaks [the delivery's
promise](delivery.md#an-item-leaves-only-once-the-change-it-reports-has-committed) for exactly the
revocations that matter most. A revocation split into several transactions writes each part's tokens
in that part's.

---

### Which answers of a logout endpoint are retried?

**Decision:** A `408`, a `429`, a `5xx`, a timeout and a connection failing are retried; a `2xx`
delivers; every other answer, a `400` and a `3xx` included, gives the token up. Every answer but a
`2xx` degrades the receiver, and a redirect is not followed.

**Options considered:**

- **Retrying a `400`.**
- **Giving up a `408` or a `429`.**
- **A `408` or a `429` that leaves the condition as it was.**
- **Reading `Retry-After`.**
- **Following a redirect.**
- **A `4xx` that leaves the condition operational**, as a `4xx` caused by what a person sent does.

**Rationale:**

The specification has the client answer `400` for a token it found invalid and for a logout that
failed alike, and has the provider retransmit only after a recoverable error. A `408` and a `429`
ask to be tried later, and a mass revocation is what makes an endpoint rate-limit; no outcome of a
remote call leaves its condition as it was, since an answer recovers one and a failure degrades it.
`Retry-After` would give the delivery a schedule set by the destination, which nothing else in it
has. A redirect would take a token to an endpoint the deployment never declared. A logout token is
composed by this server alone, so an endpoint answering `401` or `404` to every token says the
receiver is wrong, and not counting it would lose every logout in silence.

---

### Is a logout token counted on a metric of its own?

**Decision:** No. An attempt is `sympauthy.remote_call.duration` under the receiver's condition and
the operation `logout`, and a waiting or given-up token is on the queue's metrics under
`destination=receiver:<id>`.

**Options considered:**

- **A counter of logout tokens sent.**
- **A condition of its own per receiver's logout endpoint.**
- **`client_id` on the queue's metrics.**
- **A timeout key per event, or one under `advanced.webhooks`.**

**Rationale:**

A counter would repeat the remote call's histogram under the same condition, with no attribute of
its own to add. A receiver is one server, with one condition whatever it receives. The destination
names the receiver, which is whose backlog grows. One attempt to a receiver's event endpoint waits
the same whatever it carries, so `advanced.client-events.timeout` serves every event, and these
endpoints are not webhooks.

---

## Shared Signals

### Is a stream declared, or created by its receiver?

**Decision:** Declared in the configuration, for the receiver a client references, and never
created, changed, paused or deleted through the stream endpoints, which answer every such request
`403`.

**Options considered:**

- **Declared in the configuration.**
- **Created by the receiver through the management API**, §8 of the specification.

**Rationale:**

A stream is what a deployment agrees with a client, and the configuration is where a deployment says
what it agrees to. Shared Signals makes the management API optional and lets a transmitter refuse a
receiver creating one. A stream created through it would be state the configuration does not hold,
and a stream a receiver may pause would hold its events and owe them an order delivery does not
promise.

---

### Is a stream declared on the client, or on a receiver?

**Decision:** On a receiver the client references, which declares the callback `shared-signals`,
its endpoint, its authorization header and its events.

**Options considered:**

- **On the client, `clients.<id>.shared-signals`.**
- **On a receiver, pushed to the receiver's `url`.**
- **On a receiver, pushed to an endpoint of its own.**

**Rationale:**

[A receiver](receivers.md) declares every callback's endpoint and credentials, so one server down is
one condition and one breaker; a stream on the client would make each client's risk platform a
dependency of its own again. The receiver's `url` is the `authorization` callback's, and a risk
platform's push endpoint is the platform's own, not one a backend chose for its webhook.

---

### Is a client's stream pushed to one receiver, or to each?

**Decision:** To one. A client's receivers may declare `shared-signals` once, and a list declaring
it twice is refused.

**Options considered:**

- **One receiver per client.**
- **A stream per receiver**, a client's events pushed to each receiver declaring `shared-signals`.

**Rationale:**

A stream's identifier is the client's id, and its configuration read answers one endpoint, so two
receivers would be two streams under one identifier, of which the stream endpoints could describe
only one. A client wanting a second platform told points a receiver of its own at a collector that
fans out.

---

### Who queues a Shared Signals event?

**Decision:** The audit record. Recording a change a stream is told of queues the events drawn from
it, in the same call, and no other code queues one.

**Options considered:**

- **The record, as it records the change.**
- **The manager making the change**, handed the recorded event by the record and passing it on.

**Rationale:**

A Shared Signals event is drawn from the recorded one — its `txn`, its timestamp, its subject and
its `initiating_entity` — so the two have to stay together. Left to each manager making a change, a
change recorded from a new place would be recorded and never told until its caller remembered
streams exist, and two calls that must always pair would be written at every call site. The record
asks of a revocation only what it cannot know: how long each session is worth telling, which the
revocation computes for its logout tokens anyway.

---

### Which clients hear of a session revoked?

**Decision:** The grant's own client alone, whatever the person's consent is by then.

**Options considered:**

- **The grant's own client.**
- **Every client of the grant's audience.**
- **The grant's own client, while the person still consents.**

**Rationale:**

A `session-revoked` reports a session of the client it goes to; another client's sessions are not
its business. Waiting on the consent would silence the very events a revoked consent causes.

---

### When are the consents a credential change goes by counted?

**Decision:** As the change's transaction leaves them: at once for a change made alone, and, for a
change made as a flow completes, once every effect of the completion has run, so that the consent
the completion writes is counted.

**Options considered:**

- **When the change is recorded.**
- **As the transaction leaves them.**
- **When the event is delivered.**

**Rationale:**

A sign-up's second factor is recorded at its promotion, before the completion writes the consent
the sign-up gave; counted then, it would be told to nobody, and a reset completed inside an
authorization would miss the client the person is consenting to. Counted at delivery, the recipients
would depend on how long an outage lasted, and a client would learn of a change made before it was
granted the account. The completion holds the events back by the coroutine it runs in rather than
by a hook on the transaction, which has none that may read the database.

---

### Which subject names a person?

**Decision:** `iss_sub`, with the `sub` the client already holds; a session as an `opaque` subject
holding the grant's id beside it, in a complex subject.

**Options considered:**

- **`iss_sub`.**
- **`email`.**
- **`opaque`, an identifier of the stream's own.**

**Rationale:**

The `sub` is what the client already holds for the person, in its id tokens and as the `user_id` of
its users list. An email address names an identifier that changes, and that a person may not have
shared with the client; an opaque identifier of its own is one the client has never seen. The
session is the `sid` the client's id tokens and logout tokens carry, so a client consuming both
reads one session by one identifier.

---

### Is the revocation endpoint `user` or `system`?

**Decision:** `user`, read from the record's actor, which names the person acting through the
client; a replayed code is `policy`, and an administrator `admin`.

**Options considered:**

- **Read from the record's actor.**
- **A table of the server's own per cause**, with `system` for the revocation endpoint.
- **A `reason_admin` text beside it.**

**Rationale:**

A call to the revocation endpoint is [almost always the person signing out through the
client](grants.md#how-a-revocation-reaches-a-grant), and the record already says whose act each
change is; a second table would be a second answer to the same question. An administrator's reason
is not recorded, and a fixed text would say no more than `initiating_entity`.

---

### Is a Security Event Token fixed when written, or at each attempt?

**Decision:** Its claims are fixed when it is written — `jti`, `iat` and `txn` included — and it is
signed again at each attempt, with the key current then.

**Options considered:**

- **Claims fixed, signed at each attempt.**
- **A new token at each attempt**, as a logout token is.
- **Signed once when written.**

**Rationale:**

RFC 8935 has a receiver treat a repeat as a token it had not received, and tells one apart by its
`jti`; a new token at each attempt would hand it every retry as a new event. Signed once, an event
retried after `advanced.jwt.public-alg` changed would carry a key `jwks_uri` no longer publishes.

---

### Does a credential change expire?

**Decision:** No. A `credential-change` is tried every `advanced.queue.retry.max-delay` until it is
delivered; a `session-revoked` expires with its grant's logout token, and a verification event after
ten minutes.

**Options considered:**

- **No expiry.**
- **An expiry, as a mail has.**

**Rationale:**

A credential change is the one fact a risk platform is there for, and one missed is a reset or a
second factor removed that the platform never weighs. An endpoint that stays down shows on its
receiver's condition, which is where an operator learns of it. A revoked session stops mattering
once the grant would have lapsed, and a verification event once the client has stopped waiting for
it.

---

### How are the stream endpoints gated?

**Decision:** By a client scope, `ssf:stream:read`, on the client's own `client_credentials` token,
which answers about that client's stream alone.

**Options considered:**

- **A client scope**, as the client surface is gated.
- **The protocol's own rules**, as the other protocol prefixes are, with no role and no scope.
- **The stream endpoints under `/api/v1/client`.**

**Rationale:**

Shared Signals leaves the authorization scheme to the two parties (§7.1.1), and the scheme this
server publishes is RFC 6749: an OAuth client-scope gate is the scheme the protocol was told. The
endpoints are found through discovery and their bodies are the specification's, so they sit on a
protocol prefix rather than on the versioned client surface. A refusal carries the challenge every
token-gated route sends, rather than a status alone.

---

### Is the verification request throttled?

**Decision:** Yes. A client asks for one verification event per stream every sixty seconds, counted
from the last request accepted and held by every instance alike; a request inside the interval is
answered `429` with the seconds left.

**Options considered:**

- **One per stream per interval, across the instances.**
- **No throttle.**
- **One per interval per instance.**

**Rationale:**

Each request makes this server push to the client's receiver, so without a throttle a client could
make it push in a loop. A request may reach any instance, so an interval held in one process would
let a client multiply it by the number of instances; the interval is a row the request updates in
one conditional statement.

---

## Claims

### Is an administrator held to an invitation's audience?

**Decision:** Yes. `InvitationManager.validateAndCleanClaims` refuses a pre-assigned claim
restricted to an audience other than the invitation's own, and it asks that of every caller — the
client API, the admin API and the bootstrap alike. A bootstrap invitation is refused at startup
instead, by `BootstrapInvitationsConfigValidator`, so the operator is told by the same report as
every other configuration error.

**Options considered:**

- **Refuse only a client** — the literal reading of the rule
  [#454 stated](claims.md#writing-a-claim), beside the ACL check, which is already a
  client-only question.
- **Refuse every caller** — the audience asked apart from the ACL, of whoever names it.
- **Refuse a client, and warn an administrator** — the capability kept, with the mistake reported.

**Rationale:**

The administration surface reads across every audience, so excepting it here would have been
consistent with the one exception [the claims document](claims.md#reading-a-persons-claims) already
grants it. It is not the same question. Reading across audiences is an administrator answering for
the deployment; an invitation is an instrument of exactly one audience, consumed by a client of that
audience and by no other. A claim restricted to another is therefore a value the flow applying it
can never read back, chosen for an audience nobody asked — a mistake whether an operator or a client
makes it, and one the admin API names its audience as deliberately as a client does.

What it costs is a capability, and it is removed rather than moved. Nothing else writes a claim on
the administration surface — `AdminUserClaimController` reads and nothing more — so an operator who
was pre-seeding another audience's claim through an invitation has nowhere left to do it. That is
accepted here because the invitation was never the right instrument for it: it wrote a value the
sign-up applying it could not read back, and an operator would have had no way to see the result.
A warning would have kept the capability, and with it the silent success this entry is about — a
caller told its invitation was created, holding a token that will not do what the request said.

### What does an invitation's lock hold a sign-up to?

**Decision:** A locked claim is shown to the person filled in and not editable. A step submitting
another value for it is refused under `flow.claims.locked`, a provider asserting another value is
not, and the lock verifies nothing. Whoever creates the invitation chooses which claims it locks.

**Options considered:**

- **Every identifier an invitation pre-assigns locked, with no choice** — no new field to carry.
- **Ignoring a different submitted value** — the account holds the invitation's value either way.
- **Refusing a provider sign-up asserting another value** — the provider held to the invited
  address too.
- **A lock marking the value verified** — an invitation skipping the validation code.

**Rationale:**

A lock is something an invitation's creator may want, not something every invitation must do: a
name the inviter happened to know is one the person may want to correct, and the values an
invitation leaves unlocked are the ones that can later become editable suggestions. So it is chosen
per claim rather than implied by the claim being an identifier.

Ignoring a different value would leave the account right and the page wrong. A page letting a locked
value be edited misled the person, and silently replacing what they typed is the very thing a lock
exists to stop; refusing it surfaces the page's mistake where ignoring it would hide it.

A provider's assertion is not the person's choice, and refusing it would turn away somebody who
signs in with a provider account under another address than the one they were invited at. The
account still holds the invited value, and where the claim is validated the code goes to it, so the
person still has to control it.

Marking the value verified would have the server assert it verified an address it never wrote to.
The creator choosing a value proves nothing about who controls it; what proves that is
[the claim's validation](claims.md#a-value-and-what-is-known-about-it).

### May a client pre-assign an identifier claim in an invitation?

**Decision:** Yes, with `invitations:write` and nothing more, locked or not. The client write door
of every other claim is still asked, and so is the claim's own validation of the value.

**Options considered:**

- **Refused** — what a client was answered before, `invitation.claim_not_writable`, since no client
  writes an identifier claim.
- **A client scope of its own** — one more scope for a deployment to grant.
- **A door of the claim's ACL for pre-assignment** — the deployment choosing per claim.
- **Refused unless locked, under a code of its own** — a client's invitation and an
  administrator's behaving differently.

**Rationale:**

No client writes an identifier claim because a write verifies nothing, so a client able to set one
could repoint an existing account's sign-in at an address it holds. An invitation reaches no
existing account: its values land only on the account its own sign-up creates, and on that account
the value is one the person redeeming it could have typed themselves. A scope or a door of its own
would therefore guard nothing the person does not already have, and an application inviting the
people it knows by their address had to leave the address out.

A door of the ACL would also sit beside one nobody can open: an identifier claim belongs to every
audience, and a personal claim of every audience opening a client write door is refused at startup.

Refusing an unlocked value would make an invitation behave differently depending on who created it,
where letting the person change it answers the same worry for everyone. What guarantees that only
the holder of the address completes the sign-up is the claim's validation, which sends the code to
the value the account ends with, and not who created the invitation.

### What becomes of a value an invitation pre-assigns without locking it?

**Decision:** Where the flow collects the claim on a scope the person consents to, the value is
proposed on the claims step rather than written, and the account holds what the person submits
there. An identifier claim is proposed on the sign-up step the same way, whoever created the
invitation. Any other claim is written when the sign-up creates the account. Where a provider
the person signed up with asserts a value too, the provider's is the one suggested, and for an
identifier claim the one the account holds.

**Options considered:**

- **Written when the account is created, and shown editable on the claims step** — what an unlocked
  value did before.
- **Every unlocked value proposed** — an application's claim too.
- **An identifier claim written over what the person submitted or a provider asserted** — what an
  unlocked identifier did before.
- **An identifier claim proposed only in an invitation a client created** — an administrator's
  invitation left writing it.
- **The invitation's value suggested over a provider's** — the inviter's word over an assertion.

**Rationale:**

A value written when the account is created is stored before the person sees it, on a scope they
may not have consented to, and the claims step shows it only while a required claim is still
missing — so an invitation filling every required claim had its values written unseen. The scope
the claim is collected on is the person's to agree to, and a value for it is theirs to give, so
the flow holds the step until they answer.

An application's claim has no consent to ask and is never collected from the person, so there is
nothing for them to confirm.

An identifier claim written over what the person submitted chose what every audience signs them in
as over their head, and replaced without a word the address they had just typed. The sign-up step
already asks the person for it, so proposing it there costs the flow nothing it does not draw. It
holds of every invitation because an invitation behaves the same whoever created it, and the silent
write misled the person whoever chose the value; an operator wanting the person held to it locks it.

A provider's value is one the person keeps up to date themselves; the invitation's is one the
inviter happened to know when they wrote it. A lock is what makes the inviter's word win, and it is
chosen per claim for exactly that.

### What form does a claim's value take once it leaves this server?

**Decision:** The type the deployment declared. `ClaimDataType.typeClass` is the type a validated
value is held in, the type a stored one is read back as, and the JSON type a published one takes,
and every place publishes through the one `publishedMembers` rather than switching on the type the
value is carrying. A `boolean` claim is therefore the JSON `true`, not the string `"true"` it used
to be, and `/userinfo` types no claim in its schema, since no type fixed at build time holds for
every declaration.

A claim's `<claim>_verified` companion goes with that: it is claimed only beside a value, where it
used to be claimed whether or not one was published. `foo_verified: true` with no `foo` is this
server asserting it verified something it did not send, and a client reading the companion alone was
reading an assertion about nothing.

**Options considered:**

- **The runtime type of the value** — publish a `String` as a string, and log whatever else arrives.
- **The declared type, with `boolean` left as a string** — the `number` half fixed, the wire form
  of a `boolean` claim left as every deployment already reads it.
- **The declared type, exhaustively** — one `when` per publisher over `ClaimDataType`, with no
  `else`.
- **For `/userinfo`, a typed property per standard claim** — the types OpenID Connect Core §5.1
  gives them, kept in the published schema.
- **For `/userinfo`, refusing a type that contradicts §5.1** — a standard claim declarable only
  under the JSON type the specification gives it.

**Rationale:**

The runtime type is an artifact of how a value round-tripped through `ObjectMapper`, so reading the
wire form off it makes an id token's contents a consequence of a mapper's behaviour rather than of a
decision. That is how `number` — then the only type whose value was not a `String` — came to be
absent from every id token ever issued, whatever its ACL and whatever the person consented to, with
nothing to notice it but an error line per claim per token. An `else` arm is what swallowed it, and
an exhaustive `when` is what makes the next type answer for itself instead of inheriting that
silence.

Leaving `boolean` as a string was the cheaper half, and it was already ruled out here: [the API
standard](../standards/api-standard.md#json) says a boolean is a boolean. A claim published as
`"false"` is truthy in every language that tests it without comparing, which is the failure a client
writes once and never sees. And it was not even one form consistently — `/userinfo` answered
`"email_verified": "true"` where the id token answered `true` for the same account, against OpenID
Connect Core, which makes the same value two shapes depending on which endpoint a client asked.

What it costs is a wire change for a deployment holding a `boolean` claim, and it is taken now
because pre-1.0 is the cheapest this gets: the value is `true` on the id token, the client API and
the admin API alike, and a client comparing against `"true"` stops matching. Nothing migrates the
rows, because which claim a row belongs to is configuration rather than a column and no migration
could find them — the mapper reads a stored `"true"` back as a `Boolean` instead, which is what
carries the existing ones across.

The address is the one place the declared type does not decide, and it is not an exception to the
rule so much as the specification answering first: every member of the `address` object is a string
under OpenID Connect Core §5.1.1, so a component is rendered rather than published as its own type —
and rendered rather than dropped, which is what a `postal_code` configured as a number used to be.

`/userinfo` is held to it by typing no claim in its schema. A property per standard claim, typed as
§5.1 types it, publishes a schema the configuration contradicts the moment a deployment declares
`gender` as a `number` or `birthdate` as a `string`: the response carries what a generated client
cannot bind, and that client loses the whole response rather than one member. Refusing such a
declaration would keep the schema true, but takes back the type a deployment may declare on any
claim.

### Where is a clash between two members' names settled?

**Decision:** At startup. A `verified-id` naming a claim, another claim's companion or `address`,
and a claim named `address` or `formatted`, are refused by `ClaimsConfigValidator`.

**Options considered:**

- **Nowhere** — `publishedMembers` writes the later member over the earlier.
- **In each place** — every place leaves out a member named after one it carries itself, as
  `/userinfo` did for the names its resource declared.
- **At startup** — the configuration naming two members alike is refused.

**Rationale:**

Nowhere leaves the answer to the order the rows were read in, which differs between databases: a
`work_email` whose companion is also named `email_verified` can have a place claim the person's
unverified `email` verified. Settling it in each place answers it once per place, and the id token,
the access token and introspection did not; one place filtering and the others not is two answers to
one account. Two members under one name are a configuration that says two things where one can be
meant, which is what a startup refusal is for, and it reaches every place at once.

### Where does a deployment keep a document about a person this server does not model?

**Decision:** In a claim of type `json`, holding a JSON object and no other JSON value, written
through the client and user APIs like any other claim.

**Options considered:**

- **A store of its own** — a table and endpoints for per-person metadata, outside the claim
  vocabulary.
- **A `json` claim holding any JSON value** — an array, a string or a number as well as an object.
- **A `json` claim holding an object** — the type a named container for what this server does not
  model.

**Rationale:**

A store of its own would carry every access-control decision claims already carry a second time —
the audience restriction, the consent scope, the client scopes, an administrator reading across
audiences — and the case it serves is exactly what the claims surface already does. A second thing
shaped like a claim is two places to get an audience check wrong.

Any JSON value never refuses a caller over a rule it could not have anticipated, at the cost of the
type meaning less than `string` and `number` already mean: it would overlap both, and a reader could
assume no shape. An object costs a caller with a list one key, and keeps every reader able to assume
one.

### Is a JSON claim's size capped?

**Decision:** Yes, per claim: `claims.<id>.max-size`, inheritable from a template, defaulting to
8 KiB and measured on the serialized form the row stores.

**Options considered:**

- **No cap** — `collected_claims.value` is an unbounded `text`.
- **One fixed constant** — the same ceiling for every deployment.
- **A cap per claim, with a default** — what a deployment says, and 8 KiB where it says nothing.
- **A cap tuned to what fits in a token** — so that a document published in the id token never
  outgrows it.

**Rationale:**

A document a client may read rides into every response it reads it through, so with no cap the
first large document is the deployment's de facto limit, chosen by whoever wrote it. A constant has
no escape hatch short of a fork, so a deployment needing more says so and one saying nothing is
protected.

Tuning the cap to a token would have it doing two jobs — what may be stored, and what fits in a JWT
— and the second moves whenever a proxy does. Whether a document travels in a token is the
deployment's to weigh in `published-in`, under [the large-token
entry](#should-a-configuration-that-makes-a-large-token-be-refused).

### Which languages does the flow offer for a `locale` claim?

**Decision:** The claim's `allowed-values` where it has some, and otherwise every language ISO 639-1
gives a two-letter code to, without a region, each named in its own language where this server
knows that name and in English otherwise. A value is a BCP 47 language tag, and the list hangs on
the claim's type rather than on its identifier.

**Options considered:**

- **Keeping `locale` a `string`, and listing languages for the claim named `locale`.**
- **Every locale the runtime knows, region variants included.**
- **The languages the server's own messages are translated into.**

**Rationale:**

A list hung on the identifier `locale` misses a deployment that names its own language claim
otherwise, and a `string` would go on taking any text, so the picker would draw from one list and
the server accept another. A type is what `timezone` already is for the same reason.

The runtime knows hundreds of locales, most of them one language repeated per country, which is a
list nobody picks from; a deployment wanting regions writes them in `allowed-values`. And the
languages this server translates its messages into are the ones it speaks, not the ones a person
may prefer: a person whose language the server does not translate still has one.

### Does a granting rule see claims of every audience?

**Decision:** No. Each caller reads the claims of the audience its decision lands in, through
`CollectedClaimManager.findByUserIdAndAudience`: `prepareTerminalEffect` reads the flow's audience
before granting, and the token exchange reads the audience the act-as token is being issued for.
Consent is still not applied — what a rule may branch on and what a person agreed to disclose
remain different questions.

**Options considered:**

- **The whole person** — every claim, as before, on the grounds that a deployment's own rules answer
  for the deployment the way an administrator does.
- **The audience's claims** — the flow's audience deciding what its own grant may be keyed on.
- **The audience's for the webhook, the whole person for the rules** — the value filtered only where
  it actually leaves the server.
- **Narrowed inside the managers that own the rules** — `grantScopes` and `isActAsAllowed` filtering
  what their callers hand them.

**Rationale:**

A rule's value does not leave the server, but what it decides does, and a scope granted in a
`default` grant because of a `billing` claim publishes that claim's content one indirection away.
The authorization webhook settles it: it is handed the same list and posts it to an endpoint
configured on the client, so under the first option a restricted value leaves this server outright,
to an audience it was restricted from. Splitting the two would have left one list filtered and one
not — a distinction the next caller of `grantScopes` has to know about and the type does not carry.

The act-as rules are a second rule engine, reached from the token exchange rather than the flow, and
they answer the same question for a different caller: the acting client, whose audience nothing the
flow would have resolved. A manager narrowing on its
callers' behalf would have had to guess which, so the read is the caller's — the caller is what
knows where its decision lands. And it is a read rather than a filter, because loading a value a
rule may not see and dropping it afterwards is one refactor away from not dropping it.

What it costs is real and silent: a deployment whose rule branches on a claim restricted to
another audience stops granting that scope, with no error to read. Nothing can tell that rule apart
from one whose claim is merely absent for this person. The alternative is a server where the
audience restriction holds everywhere except the one place a value is posted to a third party, and a
rule about who may know a claim is worth less than the weakest path to it.

### Is the identifier lookup indexed over the claims a deployment identifies by?

**Decision:** No. `collected_claims__claim_folded_equality_hash__where_committed` covers every
committed row carrying a value, whatever claim it belongs to: its predicate is `session_id IS NULL
AND folded_equality_hash IS NOT NULL`, and it names no claim.
`collected_claims.folded_equality_hash` is likewise written for every claim carrying a value,
whatever `auth.identifier-claims` names.

**Options considered:**

- **Enumerate the identifier claims in the index** — what the file held, `claim =
  'preferred_username' OR claim = 'email' OR claim = 'phone_number'`, beside the state predicate.
- **Index every committed row carrying a value** — the whole of what a migration can say about
  this table without reading the configuration.
- **Write the hash for the configured claims only**, index `WHERE folded_equality_hash IS NOT NULL`,
  and rewrite the rows on a job lease when the set changes.
- **A `user_identifiers` projection** — a row per identifier an account holds, written beside the
  claim and rebuilt from the hash when the set changes.

**Rationale:**

The enumeration was a guess about configuration made in a file that cannot read it.
`ClaimDataType.canIdentify` admits `email`, `phone_number`, `number` and `string`, and a custom
claim has whatever id a deployment gave it, so no migration can name the set: one identifying by an
`employee_number` had no index for it, and every sign-in, uniqueness check, promotion and provider
link scanned `collected_claims` — answering correctly, getting slower with each account, and
reporting nothing. The H2 twin carried no predicate at all, so the two files disagreed about which
rows were indexed, and the dialect without the index was the one a production deployment runs. What
generalises out of it is a rule rather than this entry, and [the database
standard](../standards/database-standard.md#one-schema-spelled-per-dialect) states it.

The two narrow options are the ones worth arguing about, and both make a row depend on the
configuration it was written under. Writing the hash for the configured claims alone is the smallest
index of the four and strands every account created before a claim joined the set: unreachable by
the identifier it was told it had, until a pass over the table rewrites its rows. That trades a size
cost for an availability one. The projection answers that objection — the hash stays on every row,
config-independent, so the second table is a pure function of the first and a rebuild can never lose
an account — and it is the only shape here that is both general and minimal. It costs a table, a
write inside every transaction that writes a claim, the provisional and committed distinction
spelled a second time, and a window after a configuration change where the new identifier does not
resolve yet.

What the chosen option costs is index keys for claims nobody signs in with, and the second half of
the predicate is what keeps that from being every row of the table. A claim submitted blank is
stored rather than skipped — `ClaimValueValidator` answers `Optional.empty()`, which
`CollectedClaimUpdate` defines as a value replaced by null, and only a caller passing no optional at
all deletes the row — so a sign-up posting every declared field writes a row for each of them,
carrying no value and no hash. `folded_equality_hash IS NOT NULL` leaves all of those out, and it
costs the read nothing: every branch of `findCommittedClaimsMatching` is an equality on the hash,
which is strict, so the planner has the implication it needs to use the index.

The name goes on saying only `__where_committed`. It is 61 bytes with that half alone and does not
fit the other one, and which half a short name keeps was settled when the index was renamed: the one
that makes a lookup correct over the one that only makes the index small.

Leading with the hash rather than the claim was dropped with the enumeration. It plans identically
for an exact match on both columns, and would only pay off if `findCommittedClaimsMatching` were
rewritten as one `IN` over the hashes — its own change, and one that would want its own measurement.
The projection is what to build when the index that remains is measured and found to matter.

---

### Why is a key written on a generated claim refused rather than applied or ignored?

**Decision:** A generated claim — `claims.sub`, `claims.updated_at`, `claims.auth_time` — accepts no
key at all. `ClaimsConfigValidator` records one error per key a file wrote under one, whatever value
it was written with and whether or not any property binds it — so `claims.sub.enabled: true` is
refused although it is what `sub` already is, `claims.sub.template` is refused rather than
resolved, and `claims.sub.enabled:` with nothing under it is refused too.
`GeneratedOpenIdConnectClaim` is the whole of what a generated claim is, its ACL included.

**Options considered:**

- **Refuse in the parser**, where the generated claim is already assembled from the enum.
- **Refuse in the validator**, handed what the file wrote by its factory.
- **Refuse the values that bound**, reading each property a claim declares off
  `ClaimConfigurationProperties` and reporting the ones that are not null.
- **Refuse every key but `template` and `acl.readable-with-client-scopes-unconditionally`**, the two
  the parser reads.
- **Let the properties apply**, making a generated claim disableable, typed, restricted to an
  audience and published where a file says.
- **Warn in the log and carry on.**
- **Refuse only the keys with a visible effect** — `enabled`, `audience` — and go on ignoring the
  rest.

**Rationale:**

Nothing here fails to convert. `type: string` on `updated_at` is a perfectly good enum value with
nowhere to go, and deciding that it has nowhere to go is a decision rather than a conversion — so it
belongs with the other decisions, in the validator, and not in the class the standard says only
converts. Refusing in the parser costs ten lines and no signature, and it would leave a reader
looking for why a key was refused with two places to open and the next inapplicable value landing in
whichever one its author happened to be in.

The refusal is on the key rather than on the value under it, which is not the same rule written
twice. A properties class cannot answer for a key: `claims.sub.enabled:` with nothing under it binds
to null, exactly as a key nobody wrote does, so a rule reading the bound values accepts in silence
the very file this exists to refuse. Reading the keys instead also names them as the operator spelt
them — `claims.updated-at.type` rather than the `updated_at` Micronaut normalises to — and needs no
list of what a claim accepts, so a property added to a claim tomorrow is refused on a generated one
without anyone classifying it, which is exactly the step `published-in` skipped.

Sparing the two keys the parser reads was the first shape of this, and it does not survive reading
what becomes of them. `acl.readable-with-client-scopes-unconditionally` reached what is now the
client's read door, and a generated claim's door is the one its own declaration opens rather than
one a file writes, because its value is computed rather than collected from a person. Every place
that publishes one computes it instead: the id token through `IdTokenGenerator`, `/userinfo` and the
client claims endpoint through `GeneratedClaimsManager`, the last of them through the client read
door the generated claim declares rather than anything in the file. `template` was then read for
that same list and nothing else, so it decided nothing either. Keeping a key whose only effect is
that a misspelt scope under it takes readiness down is the defect this entry is about, not an
exception to it.

Making the properties apply is a feature per property rather than one change, and most of them are
incoherent on their face: OpenID Connect Core §2 requires `sub` in every id token, and a `type` on a
value this server computes is a promise the server would then have to keep against its own
computation. A log line reaches whoever is already looking, and the deployment this protects is the
one that wrote a key, restarted, and saw a ready server.

Refusing only the keys with a visible effect draws a line that is invisible from the file an
operator is holding, and it would have to be argued again for every key added afterwards. The same
reasoning refuses a value equal to the one the server would have used — comparing them would make
the refusal depend on the value rather than on the key, and a rule that fires only sometimes is one
nobody can predict from their own file.

**What a deployment sees.** A deployment writing no section for a generated claim is unaffected,
which is every file the server ships. One that wrote a key under one reports one error per key at
startup and serves nothing until the keys are gone, where the previous release started and ignored
them. A key reaching those sections from `System.env` or `System.properties` is not read here, the
same surface [the key-binding rule](../standards/config-layer-code-standard.md) answers for.

**What correcting one takes.** Deleting the key, and nothing else: none of them decided anything, so
no behaviour follows the deletion. A `templates.claims` template carrying keys a generated claim
cannot use is untouched — a generated claim names no template, so nothing a template holds reaches
one, and the template goes on serving the claims that do name it. That break reaches no
stable release, and the deployments it does reach are correctable by hand.

### How does a client get a say in where a claim is delivered?

**Decision:** A claim may name a second list, `claims.<id>.published-in-when-requested`, and a
channel there carries the value only for a request whose `claims` parameter named the claim. The
request adds and never removes, it reaches the two OpenID channels and no other place, and a channel
named in both lists is refused at startup. The parameter is stored as a claim id per channel on the
flow session's OAuth2 row and copied onto the grant the session opens.

**Options considered:**

- **A second list, `published-in-when-requested`** — the deployment opens a channel to a request,
  and the request chooses among the channels it opened.
- **Let the request publish past `published-in`** — no second list and no validator: a client asking
  for a claim in the id token gets it there if the ACL allows it at all.
- **Read §5.5 as a narrowing filter**, letting a client ask for a smaller id token out of what the
  scopes already deliver.
- **A single list with a per-entry modifier** — `published-in: [ userinfo, id-token-on-request ]`.
- **Store the raw `claims` JSON on the row** and parse it on each read.
- **Hold the request on the flow session only**, where the parameter arrives.
- **Go on implementing none of it**, leaving `claims_parameter_supported` absent.

**Rationale:**

Letting the request publish past `published-in` is the smallest change and it hands the decision to
the caller. A deployment that deliberately kept a claim out of the id token would find it there
because a client asked, with nothing in its file saying so — which is the fail-open shape [the
publication rule](claims.md#where-a-claim-is-published) was written to prevent. The second list
costs a key and a validator and keeps the destination the deployment's, which is what makes a
request safe to honour at all: with nothing opened, every request is answered exactly as before.

Reading §5.5 as a narrowing filter is the reading this server's model makes easy and the one the
specification forbids. §5.5 says the listed claims "are being requested to be added to any Claims
that are being requested using scope values", so a client library written against any other provider
would get the opposite of what it asked for. There is no half-measure available either: a parameter
that sometimes narrows and sometimes adds is one no client can predict.

The per-entry modifier saves a key at the cost of a value that is a channel and a condition glued
together — `id-token-on-request` — which nothing else in this configuration does and which
`ClaimPublicationPlace` would then have to carry as a second entry per channel. Two keys read as the
rule they are: published in `userinfo`, and published in the id token when requested. It is also the
spelling `claims.<id>.acl` already uses, with the condition last.

Storing the raw JSON costs a parse per id token and per `/userinfo` call, and puts a row in the
database that can fail to read back — which the business mapper would then have to refuse as this
server's own failure, on a value a client sent. Sanitizing once at the endpoint is what the
consented scopes beside it already do, and it leaves the row holding claim ids that cannot fail to
parse.

Holding the request on the session alone is the cheapest and is wrong in a way that is hard to see:
the code exchange honours it and every refresh afterwards does not, so a client's id token changes
shape the first time its token is renewed. That is the bug a refresh already had once for the id
token itself, and the fix is the same one — carry it on the grant, where the consented scopes
live.

Implementing none of it leaves the discovery document telling a client it may not ask, which was
accurate and is the thing worth changing: a deployment with a claim too large for an id token and
wanted in `/userinfo` had no way to offer both, and a client that knows which it wants had no way to
say.

**What a deployment sees.** Nothing, unless it writes the new key: a claim naming no
`published-in-when-requested` is published where it always was, for every request, and a `claims`
parameter against such a deployment changes no response. `claims_parameter_supported` becomes `true`
in the discovery document whatever any claim's file says, which is accurate — a client may send the
parameter, and a deployment that opened no channel answers it by changing nothing.

### Is a person's profile one value for every audience, or one per audience?

**Decision:** One value, declared as the person's. A claim carries a kind, `personal` or
`application`, and a personal claim every audience has grants no client write — it is written by the
person, in the flow or through their own token — while an application claim stays the client's
wherever the deployment put it. #507 stated it, and [the
claims](claims.md#who-may-read-and-write-a-claim) hold the rule.

**Options considered:**

- **A population of accounts per audience** — Keycloak's realm: a person signing up to two audiences
  is two accounts, and nothing one audience's client writes reaches the other.
- **A value per audience for a shared claim** — one account, and a row per audience for `name`, the
  person confirming it once per audience from a suggestion.
- **Every shared claim the person's** — a client writes only a claim restricted to its audience,
  whatever the claim is.
- **The kind inferred from the consent scope** — a claim carrying one is the person's, a claim
  carrying none an application's.
- **A declared kind** — what was chosen.

**Rationale:**

The pain was a client of one audience writing `name` for every other, and full isolation is the
largest fix for it. It pays with everything an identity is made of — identifier uniqueness,
password, second factor and provider links per audience, an administrator holding a second account,
an act-as token whose subject is another population's row — and it does not remove the concern,
only shrinks it, since a client still writes what its siblings in the audience read. A value per
audience keeps identity whole and makes the person maintain their profile once per audience. Its
precedent, Okta's per-application profile, exists for provisioning into SaaS schemas and is not read
into OIDC claims, and no product ships a per-application `name`.

What the market agrees on is narrower than a shared profile: the person's profile is written by the
person, through the sign-in pages or their own token, and a client secret writes application data —
Auth0's `user_metadata` against `app_metadata`, Cognito's write permission per attribute per app
client. Making every shared claim the person's took that too far, and took the application's claims
from the client that owns them: a credit score would have needed an audience to be writable at all,
every bare custom claim with it. Inferring the kind from the consent scope missed in both
directions, because consent gates disclosure and not ownership — a person's claim may carry no
scope, and an application's may carry one where the person has to agree before a client is told
their score. So the kind is declared, a template carries the default, and the validator holds the
ACL to it.

**What it costs.** Every claim a deployment declared says whose its value is or names a template
that does, which is one line per claim or one per template, and a claim of the person's that a
client could write is refused until the deployment restricts it to an audience or drops the grant.
And a person's name is one value: a deployment wanting a different display name per audience
declares a personal claim restricted to each.

### Is a claim's ACL a set of flags, or an expression per door?

**Decision:** An expression per door. A claim keeps one key per party and direction —
`collected-in-flow`, `readable-by-person`, `writable-by-person`, `readable-by-client`,
`writable-by-client` — and each holds a rule expression in the language the scope granting and
act-as rules use, combining consent to a scope the door names, a scope a rule granted, the client,
the authentication's age and the token's binding. A write the person's door refuses is answered with
a challenge for every condition of its expression the credential did not meet. [The
claims](claims.md#who-may-read-and-write-a-claim) hold the rule.

**Options considered:**

- **Keep the booleans and add a key per condition** — what the ACL was: a consent flag per door, one
  `consent-scope` for the claim, two lists of client scopes, and `write-max-authentication-age`
  qualifying one door, with a validator rule saying which door it may be written on.
-  **Make only the grant an expression, and keep the conditions that carry a challenge as keys** —
  each key knows its challenge by construction.
- **An expression per door, every condition a term of it** — what was chosen.
- **Report only the first false term** of a refused write, rather than every one.
- **Keep `consent-scope` on the claim**, read by a `SCOPE_IS_CONSENTED()` taking no argument, or
  overridden by one that takes it.
- **Name a client's scope by the client** — `CLIENT_HAS_SCOPE`.
- **A shipped template per scope** — `profile`, `email`, `address`, `phone`, each opening the three
  doors, so a claim stays at one line.
- **Wall-clock functions**, so a claim is writable during business hours.
- **One function set for every door**, the flow answering false to the token's functions.

**Rationale:**

The flags made every condition a key of its own, written once per direction, each with a rule about
which doors it may sit on and which keys it may meet, and `A || B` could not be written at all. The
one such rule already shipped was for the authentication's age, and a key binding or a particular
client would each have been the next. One scope for the whole claim also meant every door a claim
opened by consent opened on the same scope, so the only way to let a person write their name was to
open it to every client already reading it — not something a person can be asked to agree to
separately.

Keeping the challenge-bearing conditions as keys solves the challenge by construction and keeps the
key explosion for exactly the conditions a deployment most wants to combine. Deriving the challenge
from the terms instead costs over-reporting under `||`: both operands refused are both challenged,
and a client meeting either would have been answered. Reporting the first false term only
under-reports the other way — a client holding an unbound token with a fresh authentication would be
told to re-authenticate when binding its token would have done — and sending every challenge lets
the client pick.

A `consent-scope` the argument-less function reads is two spellings for one condition, and the
template's `SCOPE_IS_CONSENTED()` silently binding to whatever scope the claim names is the
one-scope-per-claim coupling a scope per door exists to remove; as a default the argument overrides,
it means something different on each door it reaches. A function named for the client answers a
`client_credentials` token alone and leaves a scope a rule granted a person with nothing to ask it,
so the scope functions are named by how the scope reached the credential, which is the split
[security](security.md#scopes) already draws. A template per scope cannot be had without repeating
the kind and the places in each, since [a template takes no template](claims.md#templates), and a
deployment adding a scope would add a template to carry it; three lines on the claim say the same
where the claim is.

A door answering differently at 17:01 is a rule that fires only sometimes, and there is no challenge
to send a client refused by the clock. And one function set for every door would accept
`TOKEN_IS_BOUND()` on the flow's door and shut it for every person forever, in silence — the flow's
set is its own so that is a startup refusal.

**What a deployment sees.** The keys a deployment wrote under `acl` before are refused at startup as
keys nothing binds. Each flag set `"true"` becomes `SCOPE_IS_CONSENTED("<its consent-scope>")`, or
`"true"` where it named no scope; each list of client scopes becomes `SCOPE_IS_GRANTED(...)` terms
joined by `||` to the consent term; the age becomes `&& AUTHENTICATION_IS_YOUNGER_THAN(...)` on
`writable-by-person`. The shipped `personal` template opens no door, so a deployment's own personal
claim writes three lines where it wrote one.

### How does a person's own access token write their claims?

**Decision:** Through a surface of its own, `/api/v1/user`, gated on the person's access token, with
the person's write door of each claim deciding which of them it writes. The door is shut unless a
deployment opens it, so no claim is writable this way on upgrade.
[Security](security.md#the-user-surface) holds the rule.

**Options considered:**

- **Honour the flow's door** — the person is the person either way.
- **A surface of its own, opened per claim by the ACL** — what was chosen.
- **The same surface behind a switch of its own**, as `admin.enabled` turns the admin surface on.
- **A grantable scope gating the surface**, beside the ACL.
- **A claim write on the admin surface**, for the console a person administers from.
- **Routes under `/api/v1/client`**, reached by a person's token as well as a client's.

**Rationale:**

An access token says a client was authorized to act for the person, for as long as a refresh token
lets it, and nothing about the person being there; the flow is the person on this server's own
pages having just authenticated. One permission over both is opened for the near caller and read by
the far one, and the shipped claims open the flow's door, so honouring it would have made every
profile claim writable through an API the day a deployment upgraded. A written claim also leaves
this server, into the id tokens of every client of the audience, so a client able to write one
chooses what other applications are told about a person.

A switch is all-or-nothing where the ACL is per claim: a deployment wanting one claim writable would
open the surface for every claim whose door it ever opened. A grantable scope is a rule evaluated
against the person and the client, which is not the question asked here — the question is which
claim, and the door answers it per claim. The admin surface would have the console write its own
operator's profile with a scope that rewrites every account's, and would do nothing for any other
client's page. And a prefix with two gates is two surfaces under one name, since [a surface is a
prefix with one audience and one gate](architecture.md#surfaces).

### Does an act-as token reach the user surface?

**Decision:** Yes, and each claim's doors decide what it reads and writes, in the acting client's
audience. [Security](security.md#the-user-surface) holds the rule.

**Options considered:**

- **Let it in, the doors deciding** — what was chosen.
- **Refuse it with `forbidden`**, as `/userinfo` refuses a `client_credentials` token.

**Rationale:**

The door is where a deployment already says who may read and write a claim, and a door asking for
the person's consent or a recent authentication of theirs refuses an act-as token by itself, since
neither stands behind one. Refusing the token at the surface would have been a second answer to the
same question, overriding a door a deployment opened on purpose.

### Does a resent code replace the earlier one?

**Decision:** No. A resend draws a new code beside the earlier one, and every code a session was
sent for a value proves it until that code expires. A password reset's codes are held to the same
rule.

**Options considered:**

- **The resend replaces the earlier code**, so only the last one sent is accepted.
- **The resend adds a code**, and each one sent stays good until its own expiry.

**Rationale:**

A person asks again because the first code has not arrived, and it may still be on its way: a mail
the mail server asked to wait is [tried
again](mail.md#what-the-mail-server-answers-decides-whether-a-mail-is-tried-again), and can reach
the inbox before the one sent after it. Replacing would refuse the code the person is holding and
send them back to wait for the other, which may be the one held up.

What adding costs is breadth: a session asking again at every resend date holds as many codes at
once as the lifetime spans resend delays, and each is one more value a guess can hit. The lifetime
bounds it, and what makes a guess cheap is that attempts are [not
limited](security.md#what-this-document-does-not-settle). A limit on those answers one code and
several alike, and refuses nobody the code they are holding.

### How does a page learn how many digits a validation code has?

**Decision:** Both steps a validation code is typed on, the claims validation step and the reset's
code step, publish `code_length` at the top level of the step, holding the length
`advanced.validation-code.length` configures.

**Options considered:**

- **`length` on the claims validation step's `code`.**
- **The length of the code the session holds.**
- **A rule entry with a code, a type and a value**, as `password_rules` publishes.
- **A field of the step, holding the configured length** — what was chosen.

**Rationale:**

The reset's code step has no code object, so a `length` on the claims validation step's `code` would
have left it needing a field of its own or a new object anyway; one name in one place serves both.
The reset's code step is the same whether or not a user holds the login and whether or not a code
was sent, so it can publish nothing only a sent code would give, and the claims validation step
publishing the same value keeps the two alike. A list of rules lets a page draw one whose code it
does not know yet by its type, but a page cannot draw boxes for a length it does not know, and the
length is the shape of the input rather than a rule a value is checked against.

What the configured length costs is a restart with another length while a code is outstanding. The
step publishes the new length at once while the code already sent has the old one, so the boxes do
not fit it until the person asks for a new code; a page drawn before the restart keeps boxes that a
code asked for after it does not fit, until the page reads the step again.

### Where is a hint under a claim defined?

**Decision:** In the display messages, under `claims.<id>.hint`, beside the claim's name. A claim
with no hint defined is answered without one.

**Options considered:**

- **A `hint` key under `claims.<id>` in the configuration.**
- **The display messages, falling back to the identifier as the name does.**
- **The display messages, with nothing where none is defined** — what was chosen.

**Rationale:**

A claim's name is already defined in the display messages, one copy per language. A hint written in
the configuration would be in one language only, shown under a name in the person's, and a claim's
text would be defined in two places. The name falls back to the identifier because
a field needs a label to stand; a hint is optional on the page, and one repeating the identifier
only adds noise under a field already labelled with it.

### Is a claim group declared before a claim names it?

**Decision:** No. A claim's `group` names one of the standard groups or any other identifier
spelled as they are, and a value naming no standard group declares a group every claim naming it is
in. Its name is read from the display messages under `claim-groups.<id>.name`, and only a standard
group is the server's to know.

**Options considered:**

- **A section of its own, `claim-groups.<id>`, refusing a group nobody declared** — a misspelt
  group caught at startup.
- **The server naming the standard groups too** — one name per group on the wire, whichever it is.
- **Any group assembling an object, as `address` does** — a deployment's group as a shape on the
  wire.
- **A group declared by naming it, named in the display messages** — what was chosen.

**Rationale:**

A group carries nothing to declare beyond its name, and a name belongs in the display messages, per
language, as a claim's does. A section holding nothing else would exist only to catch a misspelling,
and a misspelt group shows on the page as a heading of its own, where the deployment sees it before
a person does.

The flow draws the standard groups in an order and a wording of its own, so a name the server sent
for one would be read by nothing. OpenID Connect defines one composite object, the address, and a
deployment's group is a heading on a page: letting it assemble an object would have moving a claim
between headings change what every client receives.

---

## Where a request came from

### Should the places a session is driven from share the table the fold reads?

**Decision:** One table. `interactive_flow_session_security_context` holds a row per distinct place
a session was driven from, and a `proven_date` — set only where a credential verified and resolved
that session's user — is what the fold reads. Every other row is invisible to it.

**Options considered:**

- **One table, a proven column** — one shape, one fingerprint, and the fold's gate left at the
  five call sites that prove a credential.
- **A second table for the places no proof wrote** — the fold could not read them if it wanted to.
- **Two columns on `interactive_flow_sessions`** — where the session started, written once, and no
  writer on the flow path at all.

**Rationale:**

The second option is the structurally safest and was rejected on what it duplicates: the two tables
would carry the same ten columns and the same fingerprint, computed by the same
`SecurityContextKey` for the same reason, and the copy that drifts is the one nothing reads until
an operator is looking at a stalled flow. A column the fold filters on keeps the gate where the
safety already comes from — the call sites that know a credential verified — and a row anybody
holding the state wrote is outside the fold by construction rather than by a filter somebody has to
remember.

The third answers only *where it started*. A session driven from a second place would look
identical to one that was not, and the change of place is the whole signal; it also puts
request-shaped state on a row [the interactive flow](interactive-flow.md) keeps flow-generic.

**What it costs.** A table a caller can write to feeds, at one remove, a record kept for months —
which is why the number of distinct places one session may hold is bounded, why the place rolled
out to make room is the one seen least recently rather than the one just observed, and why a proven
place is the last to go. [The security context](security-context.md) holds them.

### Is a header carrying a list refused for the address, or read at a position?

**Decision:** Refused. `advanced.security-context.ip.header` naming `X-Forwarded-For`, `Forwarded`
or `X-Forwarded`, in any case, takes readiness down, and the message points at a single-value header
or an `ip.provider` profile.

**Options considered:**

- **Refuse it at startup** — the operator learns before a single address is recorded.
- **Read the Nth entry from the right** — the general answer to where the client is behind N
  proxies.
- **Read the rightmost entry** — well defined, and needing no count.
- **Accept it and document it** — the header read as it stands, as any other named header is.

**Rationale:**

The second option needs an N, which is a hop count or a proxy allow-list. The server deliberately
holds neither: [the topology is the deployment's to
close](security-context.md#what-is-believed-and-on-whose-word), with a firewall rather than in YAML,
and introducing a count here would reopen that rather than harden the override. If it is ever
reopened, this entry is where the argument goes.

The third reads the last proxy, never the client, so it is well defined and useless. The fourth
records the whole list as one address, which never matches another observation, and a later change
reading its first element would record an address the caller chose — a caller-controlled input to
the access decision the security context feeds. [A value that cannot apply where it was
written](../standards/config-layer-code-standard.md#the-artifacts-of-a-configuration-domain) is
refused, not ignored.

---

## Where TLS ends, and HTTPS at the server

### How does a deployment say where TLS ends?

**Decision:** One key, `server.ssl.termination`, naming the server, a proxy or nowhere. Plain HTTP
is answered under a proxy and nowhere, and an `http` root URL or issuer accepted only nowhere.

**Options considered:**

- **Plain HTTP wherever no certificate is written**, as the server answered before the key.
- **A local host keeping `http` without a key.**
- **No way to accept `http` at all.**
- **One boolean turning on plain HTTP and `http` URLs together.**
- **Two keys, one for plain HTTP and one for `http` URLs.**
- **One key naming where TLS ends.**

**Rationale:**

Plain HTTP wherever no certificate is written has every deployment end TLS at a proxy without
choosing to, which RFC 9700 §4.13 accepts only while nothing but the proxy reaches the server, and
lets a deployment hand out `http` protocol URLs on its public host without a word; Keycloak's
production mode refuses plain HTTP unless `http-enabled` is set. A local host exempted by its name
guesses what a key can say, and a setup on one machine writes the key once. Refusing `http` outright
leaves no way to run Docker Compose on one machine or the Testcontainers module, which reach the
server at `http://localhost`. One boolean would be turned on by every deployment behind a proxy to
answer plain HTTP, and would accept an `http` public URL with it, losing the refusal where it
matters. Two keys have a setup on one machine write both, and leave where TLS ends something the
startup log cannot name as one value. One key with three values separates the proxy, which answers
plain HTTP and hands out `https`, from nowhere, which does neither.

### Is where TLS ends shipped as a default?

**Decision:** No. Every deployment writes `server.ssl.termination`, and one that writes none is
refused with `config.missing`, its server answering and checked as under `server` meanwhile.

**Options considered:**

- **`server` shipped in the `default` environment.**
- **No value shipped.**

**Rationale:**

Where TLS ends is a fact of the deployment's network, and the server cannot know it. A shipped
`server` would have every deployment behind a proxy that forgot the key answer HTTPS with no
certificate, and every setup on one machine refuse its `http` root, each for a value nobody chose;
refusing the absent key says what is missing in the one signal an operator watches. A server reading
a missing key as `server` until it is written answers nothing in the clear meanwhile.

### Does writing a certificate turn HTTPS on?

**Decision:** No. `server.ssl.termination` alone chooses the scheme: the certificate's keys are
required where TLS ends at the server, and refused as unnecessary elsewhere.

**Options considered:**

- **The certificate's keys turning HTTPS on under any value.**
- **The certificate's keys ignored where TLS does not end at the server.**
- **The certificate's keys refused where TLS does not end at the server.**

**Rationale:**

Keys turning HTTPS on would put a second place in the configuration saying where TLS ends, and the
two could disagree: a deployment writing `proxy` beside a certificate would be answered in HTTPS by
a server it told to answer plain HTTP. A key ignored is a setting accepted in silence that takes no
effect, which [the configuration
standard](../standards/config-layer-code-standard.md#the-artifacts-of-a-configuration-domain)
refuses. Refused, each key gets that one code: the files it names are not read, since nothing would
serve them.

### Is the issuer held to the scheme and host of `urls.root`?

**Decision:** No. Each is refused as `http` on its own, and neither has to share the other's scheme
or host.

**Options considered:**

- **The issuer sharing its scheme and host with `urls.root`.**
- **Each checked on its own.**

**Rationale:**

The two are independent today, and a deployment may issue under one host while serving its
endpoints from another. Nothing in where TLS ends needs them tied, so tying them would refuse
configurations that work for a reason this does not have.

### Is an issuer that is no URL accepted?

**Decision:** No. An issuer is an `http` or `https` URL naming a host, as `urls.root` is, and one
that is not is refused with `config.invalid_url`.

**Options considered:**

- **Any string, as the issuer was accepted before.**
- **A URL, refused otherwise.**

**Rationale:**

OpenID Connect Core §2 makes the issuer a URL, so `sympauthy` or `ftp://auth.example.com` is an
issuer no relying party can use, and checking an issuer's scheme needs it to be one. The issuer is
kept as written, since it is what a token carries and a relying party compares.

### Is plain HTTP kept answering beside HTTPS?

**Decision:** No. Where TLS ends at the server, the server answers HTTPS alone, on
`micronaut.server.port`.

**Options considered:**

- **HTTPS alone, on the port the deployment already writes.**
- **Plain HTTP kept on `micronaut.server.port`, and HTTPS on a second port.**
- **HTTPS on a port of its own, 8443 as Micronaut and Keycloak default to, and plain HTTP off.**

**Rationale:**

A deployment that has TLS end at the server does so to close the clear-text path, and a second port
left answering plain HTTP keeps it open for whoever forgot to turn it off; `server.ssl.termination`
names one place where TLS ends, and plain HTTP beside HTTPS would name two. HTTPS on a port of its
own would move every image, probe and upstream with the scheme, where keeping it on the port a
deployment already writes changes only the scheme its proxy and its probes use. Micronaut itself
answers HTTPS alone once TLS is on; redirecting plain HTTP to HTTPS is left open.

### Does a deployment configure TLS with Micronaut's own keys?

**Decision:** No. SympAuthy's own `server.ssl.certificate-path` and `server.ssl.key-path`, read by a
configuration domain, and Micronaut's `micronaut.server.ssl` keys left undocumented.

**Options considered:**

- **Micronaut's keys, written by the deployment.**
- **SympAuthy's keys, named `server.tls.certificate` and `server.tls.key`.**
- **SympAuthy's keys, named after Micronaut's: `ssl`, `certificate-path`, `key-path`.**

**Rationale:**

The configuration standard leaves the keys a framework owns unchecked, so a missing file named
under Micronaut's keys would not be reported with the other errors: Micronaut reads the files when
the listener binds and ends the process on a missing one, before readiness can say anything. It also
moves HTTPS to `micronaut.server.ssl.port`, 8443 by default. Keys of the server's own go through its
configuration like any other, and following Micronaut's spelling keeps them where an operator who
knows Micronaut looks.

### What does the server answer while its certificate cannot be served?

**Decision:** HTTPS, with a certificate it signs itself at startup, while readiness is down —
whether a file is refused or, where TLS ends at the server, neither path is written.

**Options considered:**

- **Exiting.**
- **Answering nothing.**
- **Answering plain HTTP.**
- **Answering HTTPS with a self-signed certificate.**

**Rationale:**

Every other configuration error takes readiness down rather than ending the process, and a process
that exits is restarted in a loop with nothing answering its probes. Answering nothing has
liveness restart the server for the same result. Plain HTTP would send in the clear what the
deployment said ends TLS at the server. A self-signed certificate keeps the probes answered — a
Kubernetes probe over HTTPS does not check the certificate — while a proxy that checks it sends no
traffic, and the operator reads every error at once in the startup log.

### Are the certificate files read again while the configuration is refused?

**Decision:** No. A refused configuration, whatever it is refused for, serves what was read at
startup until a restart.

**Options considered:**

- **Reading the files again regardless, so that corrected files recover without a restart.**
- **Reading them again only while the configuration is valid.**

**Rationale:**

The reload is work the server repeats, and the configuration standard has such work ask readiness
before it runs. A refused configuration is fixed by a restart everywhere else, and a server that
recovered from one kind of refusal on its own while staying unready for every other would be one
more state for an operator to tell apart.

### Are the certificate files watched, or read on a period?

**Decision:** Read on a period, `server.ssl.refresh-interval`, an hour unless the deployment
changes it.

**Options considered:**

- **A watcher on the files.**
- **A period.**

**Rationale:**

A Kubernetes Secret is updated by swapping the `..data` link of the directory it is mounted in, so
the files the server names never change themselves, and a watcher looking for a change to them sees
none. A period sees every way a file is replaced. An hour is what Keycloak reloads on, and
cert-manager renews a certificate a third of its lifetime before it expires.

### Are the TLS versions and cipher suites configurable?

**Decision:** No. TLS 1.3 with the suites RFC 8446 §9.1 names, and TLS 1.2 with the four RFC 9325
§4.2 recommends.

**Options considered:**

- **A configurable list, defaulting to those.**
- **A fixed list.**

**Rationale:**

RFC 9325 is what BCP 195 holds a TLS server to, and a configurable list would let a deployment go
below it. The four TLS 1.2 suites cover a certificate with an RSA key and one with an ECDSA key,
which are the keys the server accepts. The FAPI 2.0 Security Profile constrains the same choice in
its §5.2, and whether the server conforms to it is decided with the rest of that profile.

## Logging

### Is an ERROR written per failure, or per change of state?

**Decision:** Per change of state. A dependency is a condition; its first failure degrades it and
writes one ERROR, the failures after it are counted, and it recovers — one line at INFO — on a
success followed by a quiet period without a failure.

**Options considered:**

- **An ERROR per failure** — what the code did, and the simplest thing to grep for.
- **An ERROR per failure, rate-limited** — a line at most every so often per logger or per message.
- **An ERROR per change of state, with a quiet period before recovery.**

**Rationale:**

An ERROR is written synchronously, so its cost is paid by the caller, and per failure that cost
scales with the traffic an outage meets: a provider down under a thousand requests a second is a
thousand synchronous writes a second, at the moment the server is least able to afford them.
Rate-limiting bounds the cost but keeps the shape wrong — an operator still reads one outage as a
stream of lines and is never told it ended. A condition says both ends once, and the count it
carries says what the stream would have.

Without the quiet period, a dependency failing one call in two flips on every call and writes the
per-failure line again by another route.

The survey behind this found no authorization server that deduplicates a repeated upstream error;
Keycloak's definition of ERROR, "a significant error or problem leading to the inability to process
requests", is the nearest to the meaning this one gives it.

### Is a failure no code names a WARN, or an ERROR written every time?

**Decision:** An ERROR, written every time it is met, saying it is most likely a bug in SympAuthy and
asking for an issue. A `5xx` the server gave a code to stays a WARN, and a failure a condition was
reported with is absorbed by it either way.

**Options considered:**

- **A WARN every time** — what every `5xx` was, and what a coded one still is.
- **An ERROR every time, asking for an issue.**
- **An ERROR once per failure, then counted** — a condition of its own for each bug.

**Rationale:**

A failure no code names is one nothing in the server anticipated, so it is most likely a bug rather
than something an operator can fix by acting on the deployment. A WARN reads as a failure to watch,
and the line that should reach the project instead stays in a deployment's log; an ERROR asking for
an issue says who has to act. Counting it as a condition would need to tell one bug from another,
and nothing identifies a bug short of reading its stack.

**What it costs.** The ERROR takes the synchronous path once per occurrence, so a caller who finds a
bug they can provoke at will can make the server wait on stdout per request. That departs from [the
logging standard](../standards/logging-standard.md#levels), and is accepted: the cost lasts until
the bug is fixed, and the line is what gets it fixed.

### Is an ERROR written through the log queue?

**Decision:** No. Every level below ERROR goes through the bounded queue in front of the console;
an ERROR is written to the console directly, on the caller's thread.

**Options considered:**

- **Everything through the queue** — one path, and nothing ever writes on a request's thread.
- **Everything through the queue, ERROR never dropped** — the queue blocks for an ERROR when full.
- **ERROR written directly, the rest queued.**

**Rationale:**

The queue is full exactly when the server is degraded, which is when an ERROR is written; through
the queue, the one line saying the server is in trouble is the one most likely to be dropped, and
one that is queued is lost with the process if a crash follows it. Blocking for it instead makes the
caller wait on the queue and on stdout both. Written directly, it waits on stdout alone, and only a
condition changing state takes that path — which is what makes a synchronous write affordable. A bug
is the one other line that takes it, at a cost [its own
entry](#is-a-failure-no-code-names-a-warn-or-an-error-written-every-time) accepts.

**What it costs.** An ERROR may appear before a line queued ahead of it, and a stdout that stops
being read blocks the caller writing one. [Logging](logging.md) names both.

### Does a full log queue make its caller wait?

**Decision:** No. INFO and below are dropped once the queue is four fifths full, a WARN once it is
full, and every drop is counted and reported by the console's condition.

**Options considered:**

- **Block when full** — what Keycloak's asynchronous logging does, and Quarkus's default.
- **Drop anything when full** — what the OpenTelemetry SDK's batch processors do.
- **Drop the lower levels first, and count.**

**Rationale:**

Blocking hands stdout's backpressure back to the request the queue took it off, on threads the
server cannot afford to stall. Dropping is safe here only because nothing critical is queued: an
ERROR never is. Dropping the lower levels first keeps room for a WARN through a burst of INFO, and
counting is what turns a silent gap in the log into backpressure an operator is told about — the
one thing none of the servers surveyed does.

### Does a degraded dependency take readiness down?

**Decision:** No. A degraded condition makes `/health` and readiness report `DEGRADED`, the
database cutting requests makes them report `UNAVAILABLE`, and both still answer `200`; liveness
does not report a condition. A deployment may map `UNAVAILABLE` to a `503` through the framework's
own `endpoints.health.status.http-mapping`, and the server ships no such mapping.

**Options considered:**

- **Readiness down while a condition is degraded.**
- **Readiness down while the database's breaker is open.**
- **`UNAVAILABLE` answered `503` by default.**
- **Liveness down while a condition is degraded.**
- **`/health` degraded, readiness and liveness untouched** — which takes replacing the framework's
  health endpoint, since it builds readiness from every indicator not marked for liveness.
- **`/health` and readiness degraded and answering `200`, liveness untouched.**

**Rationale:**

An external dependency fails for every instance at once. Readiness taken down by it pulls every
instance out of the load balancer, turning one broken sign-in method into an outage; liveness taken
down restarts every instance into the same outage. Spring Boot's own guidance keeps external systems
out of liveness for the same reason. Only the configuration takes readiness down, because a
corrected file and a restart is what fixes that, and nothing a restart fixes is reported by a
condition.

Keeping the condition out of readiness altogether would mean owning a copy of a framework class for
a difference no probe reading the status code can see: a degraded readiness still answers `200`.

The database is no exception, though its outage cuts requests rather than a feature. Every instance
sees the same database, so readiness down pulls every instance out at once, and discovery and the
key set, which need no database, stop answering with them. Answering `503` by default would make
that choice for every deployment; a status of its own lets the one that wants it map it.

### Is a circuit breaker a state of its condition, or one of its own?

**Decision:** A state of its condition. A dependency with a breaker goes operational, degraded on
its first failure, open after `failure-threshold` failures in a row, then degraded again after a
test call succeeds, and operational after the quiet period.

**Options considered:**

- **A breaker and a condition as two states**, each read on its own.
- **A condition degraded only once its breaker opens.**
- **A state of the condition.**

**Rationale:**

Two states give an operator two answers to whether a dependency is failing. Degrading only on
opening loses what the condition already says: a dependency failing one call in two never fails
five times in a row, so it would write no ERROR and never appear on `/health`, which it does from
its first failure. As a state of the condition, the ERROR, the recovery line, `/health` and the
gauge all read one answer, and an open breaker is told from a degraded one by the calls recorded as
`rejected`.

### Is a circuit breaker Micronaut's, or the server's own?

**Decision:** The server's own, inside `ConditionMonitor`, with its threshold and its open duration
in `advanced.circuit-breakers`.

**Options considered:**

- **Micronaut's `@CircuitBreaker` as it ships.**
- **The server's own, with numbers fixed as the quiet period is.**
- **The server's own, with numbers the operator sets.**

**Rationale:**

Micronaut's opens as soon as one call has used up its attempts, with no threshold, so one blip
would cut the database or a provider for everybody; and it retries every call three times by
default, which a provider's token call, sending a code that is used once, must not be. Fixed numbers
fail the other way: a breaker that opens too readily cuts the database for every request, and only
the operator knows the dependencies they run.

### Is a request cut at the door, or where it first needs the database?

**Decision:** Where it first needs the database. A request is answered `temporarily_unavailable` at
its first call the breaker refuses, and what it did before that call it has done.

**Options considered:**

- **A declaration, on each endpoint, of the dependencies it does not need.**
- **The first call the breaker refuses.**

**Rationale:**

A declaration gives the caller the same answer the refusal at the first call does, and is a list
that falls out of step with the code the day a route starts or stops reading the database.

---

## Password rules

### Is a password normalised before it is hashed, and to which form?

**Decision:** Always, to NFC, through UAX #15's process for stabilized strings: a password holding
an unassigned code point, or more than 30 combining marks in a row, is refused where it is chosen
and matches nothing at sign-in. The length rules read the normal form, and a password already
stored is not rewritten.

**Options considered:**

- **No normalisation**, the password hashed as received.
- **NFKC**, compatibility composition.
- **Plain NFC, accepting an unassigned code point.**
- **NFC through the process for stabilized strings.**
- **A ceiling on the length of the password as typed**, rather than on its runs of combining marks.
- **The length rules held to the password as typed.**
- **A password matching nothing verified a second time, in the form it was received.**
- **A configuration key turning normalisation off.**

**Rationale:**

Hashed as received, a password typed composed on one device and decomposed on another is two
passwords, and the person is refused as for a typo; NIST SP 800-63B (rev. 4, §3.1.1.2) asks for
NFC. NFKC would also merge characters that are only alike, which a person may have chosen as
distinct. Plain NFC would let a later Unicode version, assigning a code point as a combining mark,
change the normal form of a password already stored and lock its owner out at an upgrade. NFC
reorders a run of combining marks in time growing with the square of its length; a ceiling on the
whole password would bound that only by being a maximum every deployment has, where [the
maximum](passwords.md#what-a-chosen-password-is-held-to) is off unless one sets it, and sign-in
holds a password to no rule at all. Thirty marks in a row is UAX #15's own limit for a stream-safe
text, refuses nothing a person types, and bounds the cost at every step. The stored password is
the normalised one, so it is the one the rules are about. A second verification doubles the hashing
of every wrong guess while nothing limits attempts, and no release holds a password hashed in
another form: normalisation shipped before the first one. Nothing imports password hashes from
another system, so no deployment has a reason to opt out.

### What is a chosen password held to?

**Decision:** A minimum length always, and a maximum only where a deployment sets one, the same for
every audience and every client. A password longer than the maximum is refused rather than cut.

**Options considered:**

- **Composition rules** — an uppercase letter, a lowercase letter, a digit, a special character.
- **Length rules alone.**
- **A maximum of 64 by default**, or **no maximum at all.**
- **A maximum below 64 refused.**
- **Rules per audience, or per client.**
- **A password over the maximum cut to it.**

**Rationale:**

NIST SP 800-63B forbids composition rules, and they push people to predictable passwords that meet
them. A cap is something deployments ask for rather than something NIST asks for, so it is offered
and off; a maximum below 64 departs from NIST, and is the deployment's to choose, as a minimum below
15 is. An account and its password are the deployment's, so a rule per audience or per client would
refuse in one what another accepted for the same account. A password cut to the maximum would sign
the person up with a password other than the one they typed.

### What is the default minimum?

**Decision:** 15, shipped in the `default` environment, and required of a deployment running
without it whether or not password sign-in is on.

**Options considered:**

- **8.**
- **15 while `mfa.required` is `false`, and 8 while it is `true`.**
- **No minimum, the blank check the only floor**, written as `0`.
- **15, applied by the server where the key is absent.**
- **15, shipped in the `default` environment, and required only while password sign-in is on.**
- **15, shipped in the `default` environment, and required.**

**Rationale:**

Why 15 rather than 8 is the comment on the key in `application-default.yml`, which is where the
value is changed. Following `mfa.required` would change a deployment's minimum, unannounced, the
day it turns that key on. Once a blank password is refused, a minimum below 1 refuses nothing more,
so it is refused as a length below 1 is elsewhere in the configuration. A default the server applied
in code would be a second home for a value the shipped environment already states. Required only
while password sign-in is on, it would be the one shipped default the parser reads as optional,
against [where a default
lives](../standards/config-layer-code-standard.md#where-a-default-lives); a deployment running
without `default` already writes every other default it does not use.

### Where are the rules checked, and how is a refusal answered?

**Decision:** Where a password is chosen — sign-up and the reset's choice step — and not at
sign-in. A refusal carries the code of the rule broken, and each step publishes the rules as codes
in `password_rules`.

**Options considered:**

- **At sign-in too.**
- **Every broken rule reported at once.**
- **One code for every rule, carrying the limit.**
- **The server writing each rule's sentence.**
- **Two fixed fields, `min_length` and `max_length`, in the step's configuration.**
- **A list of codes, each with its type and value.**

**Rationale:**

Checked at sign-in, a tightened rule would lock out a person whose stored password it refuses, who
did nothing. A refusal names the first rule broken, in the order the rules are published, and a page
holding `password_rules` can check every one of them before the password is sent, so listing every
rule broken would tell it nothing it could not know already. One code for every rule would leave a
page reading the sentence to tell which broke; a code per rule answers in the vocabulary
`password_rules` publishes. A sentence the server wrote can only be in the languages its bundle
ships, while a page keys its own on the code. Two fixed fields would make each later rule a field
every page has to learn, where a list takes one without changing its shape.

## Password reset

### Is a password reset a flow of its own?

**Decision:** No. It is three gates — `PASSWORD_RESET`, `PASSWORD_RESET_VALIDATION` and
`PASSWORD_RESET_CHOICE` — put in front of the sign-in the person is already in when they ask for it
from the sign-in page, and the session carries on signed in once they are through.

**Options considered:**

- **A flow of its own, ending on a "sign in again" page.**
- **A link in the mail**, opening the page that chooses the new password.
- **A gate inside the authorization, proven by a code typed in the flow.**

**Rationale:**

A flow of its own drops the person out of the client they came from, and needs an entry point that
starts a flow for no client, which the engine deliberately does not have. A link opened on another
device arrives without the flow's signed state, so it would need a second credential carried in a
URL; a code typed in the flow keeps the proof in the browser that holds the state, and reuses the
validation codes there are. Inside the session, the code is one more way of proving a credential,
and everything after it — a second factor, the claims, the code handed back — is what a password
sign-in already leads to.

### What does a reset answer for an identifier no account holds?

**Decision:** The page answers every identifier alike, and an email address no account uses is
told so by mail.

**Options considered:**

- **The same answer for every identifier, and nothing more** — Keycloak's, Authentik's and
  Cognito's.
- **A code sent to any address, and the absence of an account said once it is typed** — Logto's
  and Azure AD B2C's.
- **"No such account" on the page** — Google's, Microsoft's and GitHub's.
- **The notice behind a switch, off by default** — Ory Kratos's.
- **The same answer for every identifier, and a notice to the address typed.**

**Rationale:**

The same answer and nothing more is safe, and leaves a person who mistyped waiting for a code that
never comes. Sending a code to any address and saying there is no account once it is typed makes the
same disclosure as the notice, a step later. Saying it on the page would make official on a second
page the leak sign-up has on its first, rather than close it. Behind a switch, off by default, the
notice leaves the trap where it is, and it opens no abuse a sign-up with email validation does not
already: that sends a code to any address anyone types. Told through the inbox typed, only whoever
reads it learns anything.

### Does a reset give an account created through a provider its first password?

**Decision:** No. Its proven address is told that it signs in through its providers, and no code is
sent.

**Options considered:**

- **A first password, set through the reset** — Logto's, and SuperTokens' with account linking.
- **A notice naming the providers.**

**Rationale:**

A reset replaces a credential an account already has. Minting one gives the account a durable way in
on the strength of its inbox alone, which is what linking a provider is gated behind
re-authentication for.

### Does a password reset revoke every grant of the account?

**Decision:** No. A grant records the password whose proof opened it, and replacing that password
revokes the grants it opened and no other.

**Options considered:**

- **Every grant of the account, but the one the reset opens.**
- **The grants the replaced passwords opened.**

**Rationale:**

A person resets because they believe the password leaked, and what it leaked is what it stood
behind. Revoking every grant signs the person out of the ones a provider's sign-in opened, which the
leaked password never reached; a person who wants everything withdrawn revokes their consent. Tying
the grant to its password costs a column, and gives an administrator marking a password compromised
the same reach later.

### Does a reset skip the second factor?

**Decision:** No. An account enrolled in one is challenged for it after the code, as after a
password sign-in.

**Rationale:**

The code proves the person reads the account's inbox, not that they hold its second factor.
Skipping the challenge would make the inbox enough for both factors.

### When is the mail saying a password changed sent?

**Decision:** Written inside the completion transaction, beside the writes it reports, and attempted
once that transaction has committed, by the request that committed it.

**Options considered:**

- **Queued inside the completion transaction, and handed to the sender at once.**
- **Its queue row written inside the transaction, and handed to the sender after the commit.**
- **The whole of it after the commit**, from a part of the terminal effect the engine ran after the
  commit.

**Rationale:**

Handed to the sender at once, a completion that rolls back — the request that lost the version check
— still tells the person their password changed. Queued whole after the commit, it was lost to a
process dying between the commit and the queue, a window of one round trip that was weighed against
a second call per sender while a mail was one attempt and then forgotten. Once a mail is retried for
as long as it is worth sending, the notice is a promise the server keeps, and the window is the one
way left to break it; and the second call went away, since [the queue nudges its own
mail](delivery.md#what-implements-it) when the transaction's connection closes, so the engine no
longer runs anything after the commit.

---

## Delivery

### Is an item written inside the transaction of the change it reports?

**Decision:** Always, whoever queues it, and it leaves only once that transaction has committed.

**Options considered:**

- **Queued after the commit**, as the password reset request and the notice that a password changed
  were.
- **A code in its own commit, and its mail right after it**, which kept a code drawn twice out of a
  transaction that aborts on it.
- **Inside or after the commit, chosen per kind of item.**
- **Inside the transaction, every time.**

**Rationale:**

After the commit, a process dying before the hand-off loses what it was about to send, and a code
committed alone reopens that window between the code and its mail. Choosing per kind gives a caller
a guarantee that depends on what it queues, and two answers to one question is how a validation
code came to be queued inside a transaction while a mail handed to its sender at once was attempted
before that transaction decided anything — the code sent, then the row it wrote sent again on the
next startup. Inside, always, an item nobody committed is never seen by a delivery. It waited on a
code drawn twice being drawn again inside the transaction rather than aborting it, which the
validation code's insert now does.

### Is an item attempted on a nudge, or only by the poll?

**Decision:** Both. The instance that committed an item attempts it as soon as the commit returns,
and every instance polls for what is due.

**Options considered:**

- **A poll alone.**
- **PostgreSQL `LISTEN/NOTIFY` waking the instances.**
- **A nudge, and a poll behind it.**

**Rationale:**

A poll alone has a person wait up to a poll for their code. `LISTEN/NOTIFY` has no H2 counterpart,
and both are supported. The nudge is what is fast and the stored item is what is safe, so a nudge
that never came costs one poll, and nothing else has to be reliable.

### Is an item leased, or is the backlog?

**Decision:** Each item, while it is attempted, renewed while its instance lives, and written held
by nobody.

**Options considered:**

- **One instance delivering the backlog at startup under a job lease**, as the mail queue did.
- **An item written already held by the instance writing it.**
- **A lease on an item of a fixed length.**
- **A lease on each item, renewed while its instance lives, written held by nobody.**

**Rationale:**

A lease over the backlog lasts as long as the backlog takes to drain, so an instance that froze
holding it and then woke can send any mail of it a second time; leased one by one, that narrows to
the item it was attempting, and a lease over the backlog would then only stop the instances sharing
the work. Written already held, an item whose nudge never came waits for that hold to lapse rather
than for the next poll. A fixed length shorter than a slow attempt lets a second instance send the
item, and a longer one makes a dead instance's items wait; renewed, it follows how long an instance
may go silent, as a job's lease does, and nobody guesses an attempt's length.

### Is the queue one table, or a table per destination?

**Decision:** One table for every destination. What the delivery reads is columns, and what only
one destination's deliverer reads is a JSON payload.

**Options considered:**

- **A table per destination**, each with the columns its items carry.
- **One table, every field of every kind a column.**
- **One table, the delivery's own fields columns and the rest a JSON payload.**

**Rationale:**

The claim, the lease, the retry and the gauges read none of what a mail carries. A table per
destination copies all of them per destination, and the second copy would have been written with
the client events, against a schema already released. A column per field of every kind leaves
every row mostly null and grows the table with each kind. The payload loses the database's checks
on a mail's fields, which one class writes and one reads. What a table per destination gave for
free, a slow destination unable to take another's slots, is a cap per destination in the claim,
left until a second destination arrives.

### Does the delivery guarantee an order?

**Decision:** No. Items go oldest due first where they can, and a retried item may arrive after one
queued later.

**Options considered:**

- **An order per destination.**
- **No order.**

**Rationale:**

An order needs one reader per destination, and one item that keeps failing blocks every one behind
it. None of the specifications the client events follow asks for one: RFC 8417 defines no means of
ordering SETs, and the one order OpenID Shared Signals asks for, events held while a stream is
paused, never applies: nothing pauses [a
stream](shared-signals.md#what-a-client-reads-of-its-stream).

---

## Mail

### Which failures of a mail are retried?

**Decision:** A mail server that is unwell or refuses this server's own session or sender, and a
temporary refusal of a recipient or of the mail, until the mail expires. A recipient or a mail
refused for good, whatever its status, a full mailbox and a mail that cannot be built are given up
at once.

**Options considered:**

- **Every failure, until the mail expires.**
- **Only a temporary refusal**, giving up a mail server that cannot be reached.
- **Giving up every `5xx`.**
- **Retrying a full mailbox.**
- **A temporary refusal counted as `refused` on `sympauthy.mail.sends`.**
- **Every policy status, `x.7.x`, taken as this server's sending.**
- **A recipient's permanent policy status, `5.7.x`, taken as this server's sending.**

**Rationale:**

A permanent refusal and a template that cannot be drawn fail the same way at every attempt. Giving
up an unreachable mail server loses every code sent during an outage of any length. Giving up every
`5xx` would give up every mail at DEBUG under a healthy condition when it is this server's sender or
relay that is refused, and the operator would never see a broken mail setup. A full mailbox stays
full for longer than a code lives, and the notice that a password changed would be tried for a week.
`refused` is kept for what the caller caused, and recovers the condition as a success does. A
greylisting reply is often `4.7.1`, so a temporary policy status is not this server's sending. A
permanent one at a recipient is not either: a domain rejecting under its own policy, `5.7.26` for
DMARC, would retry that mail until it expired — a week, for the notice that a password changed —
under a condition degraded by one recipient, while a relay this server may not use is a refusal
every mail meets the same way, which the operator sees from the sends refused under `5.7.1`.

---

### How long is the notice that a password changed worth sending?

**Decision:** A week.

**Options considered:**

- **For ever**, tried until the mail server takes it.
- **As long as the reset's code**, as the other notices of a reset are.
- **A week.**

**Rationale:**

The notice is the one way a person learns of a reset they did not make, so a code's minutes would
lose it to any outage longer than they are. Kept for ever, it waited for good on a mail server that
was removed, uncounted, and reached the person whenever one was configured again, which is the late
notice no mail is queued without a mail server to avoid; a full mailbox or a recipient's policy
refusal would also have retried it for good. A week outlasts a mail server down over a weekend.

---

## Telemetry

### Why the OpenTelemetry SDK rather than Micrometer?

**Decision:** Traces, metrics and log records all come from the OpenTelemetry SDK that Micronaut's
tracing module builds, exported over OTLP through one exporter.

**Options considered:**

- **Micrometer with its OTLP registry, beside the tracing SDK** — Micronaut's usual metrics stack.
- **A Prometheus scrape endpoint** — what most self-hosted servers expose.
- **The OpenTelemetry Java agent** — instrumentation attached to the JVM at startup.
- **The SDK alone**, its HTTP request durations recorded by the same instrumenters as the spans.

**Rationale:**

The tracing module's instrumenters already record the request durations, on the same resource and
under the same attributes as the spans. Micrometer beside them would put a second OTLP client in the
process, exporting a second resource, configured under a second prefix, to say the same thing about
one request in another attribute vocabulary. A scrape endpoint is a new surface, with an audience
and a gate of its own that a push needs none of. The agent attaches to a JVM, and the production
artifact is a native image: there is no JVM to attach it to.

### Is a query string redacted parameter by parameter?

**Decision:** No. A query is replaced whole with `REDACTED`, in `url.query` and in `url.full`, in
the attributes a request's span and its metrics are both recorded from.

**Options considered:**

- **The semantic conventions' default redaction** — the values of a short list of parameters,
  which are cloud signatures and none of this server's.
- **A list of this server's credential parameters, redacted by value.**
- **A list of the parameters safe to keep, the rest redacted.**
- **The whole query, replaced.**
- **Redacting spans on their way to the exporter.**

**Rationale:**

The default list names `sig` and `X-Amz-Signature`, not `code`, `state` or `invitation_token`. A
list of this server's own goes stale the next time a specification adds a parameter, and a list of
safe ones the next time a route adds one; either way the failure is a credential exported in
silence. The whole query costs nothing that matters, since the route names the endpoint and the path
says what was asked for.

Redacting spans at the exporter leaves the query in the metrics: a histogram's exemplar carries the
request's attributes its series is not keyed by. The attributes are redacted where they are gathered
so that no signal sees the query at all, and they are overwritten rather than removed because the
builder the instrumenter hands an extractor silently ignores a removal.

### Is telemetry turned off by leaving the exporters unset?

**Decision:** No. `application.yml` ships `micronaut.otel.enabled: false` beside every signal's
exporter set to OTLP, and a deployment turns telemetry on with the flag and an endpoint.

**Options considered:**

- **The exporters left unset**, each defaulting to `none` until a deployment names it.
- **The SDK's own switch, `otel.sdk.disabled`.**
- **Micronaut's flag, `micronaut.otel.enabled`.**

**Rationale:**

With no exporter, the integration is still built: every request opens a span and records its
duration for nothing to read, and turning it on takes a key per signal. The SDK's switch builds an
SDK that does nothing, under filters and an appender that still run. Micronaut's flag removes the
integration whole, so a server with telemetry off does no telemetry work at all, and every setting
that is the same for every deployment can ship already set, leaving a deployment two keys to write.

### Are traces shipped on, and what turns them off?

**Decision:** Off. `application.yml` ships `otel.traces.sampler: always_off` beside the trace
exporter, and a developer turns traces on with `otel.traces.sampler: parentbased_always_on`.

**Options considered:**

- **On, under the SDK's default sampler**, which samples every trace without a parent.
- **A key of the server's own, gating only the spans the server opens itself.**
- **`otel.traces.exporter: none`.**
- **`micronaut.otel.enabled: false`.**
- **`parentbased_always_off`**, which traces only a request whose caller sampled its trace.
- **An exclusion per route, the way `/health` is excluded.**
- **On, and filtered at the collector.**

**Rationale:**

A span says what one request waited on and in what order, and that is a question the people
developing the server ask. An operator runs it from aggregates, which the metrics and the log
records already are, and under the SDK's default every one of their servers built, queued and
exported a span per request, per call and per query for nobody to read.

The sampler is the one switch that stops a span being built. A key of the server's own would turn
off the few spans the server opens and leave the request, call and query spans, which are most of a
trace. With no exporter, the SDK still records every span and drops it only once it ends, and
turning traces on would take two keys. The integration's own flag takes the metrics and the log
records down with the spans. Following a sampled parent would let a header anybody can send decide
what an operator's server records. An exclusion removes a route whole, and every route would have
to be listed and kept listed. A filter at the collector is written by every deployment, after the
server has paid for every span.

### Are the runtime metrics read through OpenTelemetry's runtime instrumentation?

**Decision:** No. The server reads the heap pools, the threads, the CPU and each garbage collector
from the platform's management beans itself.

**Options considered:**

- **The runtime instrumentation, everything it registers.**
- **The runtime instrumentation, narrowed by views on the meter provider.**
- **The readings a native image fills, read by the server.**

**Rationale:**

A native image leaves most of the instrumentation's readings empty, and exporting a metric that is
always zero states something false about the server. A view can drop an instrument but not a
series, and the non-heap pool that is always zero is a series of the same instruments as the heap
pools; the instrumentation registers all of its readings or none of them. Read by the server, the
set is the same calls, written out once, and it is the one an operator gets on the JVM and on the
native image alike. The instrumentation's GC duration is built from notifications a native image
never sends, which is why the collectors' own count and time are read in its place.

### Is a technical metric named by this server or by an existing convention?

**Decision:** By an existing convention, with its unit and attributes: OpenTelemetry's semantic
conventions first, then OpenTelemetry's own instrumentation and JMX metrics, then a major library's,
such as Micrometer's. `sympauthy.` names the business metrics and those about this server's own
notions — a condition, a flow, a scheduled job.

**Options considered:**

- **`sympauthy.` for everything the semantic conventions do not name.**
- **The most used existing convention, falling back to `sympauthy.`.**

**Rationale:**

An operator who has read Netty's allocator or an executor's active threads before reads them here
with what they already know, and a dashboard built for the convention works unchanged. A name of
this server's own would be one more vocabulary for a reading that already has one. A business
metric has no convention to take, and an operator expects this server's own notions under its own
prefix.

### Is each kind of event a metric of its own, or one metric with an `event` attribute?

**Decision:** A metric per kind of event — token requests, access-token checks, flow sessions,
authentication attempts — each with the attributes that event has.

**Options considered:**

- **One counter for every event, with an `event` attribute**, as Keycloak counts them.
- **A metric per kind of event.**

**Rationale:**

A token request carries a grant type, a sign-in a method and a session a type of flow. In one
metric, each of those attributes would mean nothing for most of its series, and a duration could not
be recorded at all, since a counter and a histogram are different instruments.

### Does a metric count its failures beside its successes, or under an attribute?

**Decision:** Under an attribute. `outcome` is `success`, `refused` or `error`, and `error.type` is
the error code the caller was answered with.

**Options considered:**

- **Paired counters**, one for the events and one for their errors, as the community Keycloak
  extension and Janssen count them.
- **Reasons of the metric's own**, such as an unknown account apart from a wrong password.
- **`outcome` and `error.type` on one metric.**

**Rationale:**

Summing either of two paired counters says nothing about the total, where the semantic conventions
ask that summing a metric over its attributes count every event. `error.type` is the semantic
conventions' own attribute, so a backend groups by it unprompted, and the error codes are a closed
set the bundle test already holds closed. Reasons that are not error codes would be a second
vocabulary for one metric, and the one place they were wanted — the refusals of a password sign-in
— is where the server answers alike on purpose.

### Is `client_id` an attribute every deployment gets?

**Decision:** Yes, with no key to turn it off and no cap. It is recorded once the client has been
found in the configuration, and left out otherwise.

**Options considered:**

- **Off by default and capped**, as Keycloak keeps it, because a realm's clients can be created
  through its API.
- **Always recorded, the id a request sent included.**
- **Always recorded, once the client has been found.**

**Rationale:**

Here every client is declared in the configuration file, so the set is as large as the deployment
wrote it and changes only when the file does; a cap guards against a growth this server cannot
have. The id a request sent is chosen by whoever sent it, and recording it would let a scan create
a series per guess — what Ory Hydra and Zitadel each found when they let a request's path become
an attribute, and reverted.

### Is a use case counted by its controller or by its manager?

**Decision:** By its manager. The token endpoint's work past the HTTP layer moved into
`TokenRequestManager` so that a token request is counted there.

**Options considered:**

- **The controller**, which sees the whole request, the refusals of the HTTP layer included.
- **The manager running the use case.**

**Rationale:**

A manager is callable without an HTTP request, and a use case counted there is counted whichever
caller runs it; a controller is routing and status codes, and a metric recorded in it is one more
thing it does. What the manager never sees — a client that fails to authenticate, a refused DPoP
proof, a request naming no grant type or one the server does not support — is answered by the HTTP
layer, and `http.server.request.duration` already counts it by route and status. What is lost is the
grant type and the client on those refusals, and neither is known when the request is refused for
not naming them. A malformed request for a grant type the client is allowed is not among them: the
manager is what has it read, and records the refusal like any other.

### Are a condition and the calls reported to it one metric?

**Decision:** Two. `sympauthy.condition.degraded` publishes every condition, and
`sympauthy.remote_call.duration` times the calls made outside the process, each carrying the
`condition` it reported to.

**Options considered:**

- **One `sympauthy.dependency.*` family**, the gauge and the call histogram under one name.
- **A condition's metric and a remote call's metric.**

**Rationale:**

A condition is not always a dependency reached by a call: the console's queue is this server's own,
and degrades by dropping lines. Under one name, the queue reads as a dependency that is called and
never is, and the calls read as covering every condition when they cover only the remote ones. Both
key on `condition`, so a failing call and the condition it degraded are still read under one name.

### Is a mail sent counted on the call carrying it?

**Decision:** No. `sympauthy.mail.sends` counts each mail handed to the mail server, keyed by
`mail`, beside `sympauthy.remote_call.duration`, which times the call under `condition` as it does
every remote call.

**Options considered:**

- **`mail` on `sympauthy.remote_call.duration`**, which keeps to the standard as it stood.
- **A counter of its own, beside the call's.**
- **Fewer `mail` values**: claim validation, the reset, and its confirmation.

**Rationale:**

On the call's histogram, one of its dependencies would carry an attribute the others have not — the
sign of two events sharing one metric — and an operator looking for mail would look under a call.
The call says whether the dependency answers; the send says which person was sent what, which is
this server's own event. Folding the notices into the code they stand beside would hide the burst of
notices to addresses no account uses that a sweep through the reset makes.

### Is a query traced as a span, or read from the database's statistics?

**Decision:** A span per statement, a child of the span of the request it was made for.

**Options considered:**

- **No database spans, and `pg_stat_statements` for query latency.**
- **A span per repository call**, named in the server's own vocabulary.
- **A span per statement sent.**

**Rationale:**

`pg_stat_statements` says which statement is slow across the whole database and never which request
was waiting on it, so the operator matches the two by timestamp; H2 offers no equivalent. A span per
repository call names the call the way the code does, but a call sending several statements hides
which one was slow, and it is a span the semantic conventions do not describe. A span per statement
is what the conventions name, and a collector reads it with what it already knows.

### Are database spans OpenTelemetry's R2DBC instrumentation, or the server's own?

**Decision:** The server's own instrumenter, built on OpenTelemetry's instrumentation API and
called back by r2dbc-proxy, with the statement replaced by OpenTelemetry's SQL analyzer.

**Options considered:**

- **Micronaut's R2DBC tracing module.**
- **OpenTelemetry's R2DBC library, wired by the server.**
- **An instrumenter of the server's own over r2dbc-proxy**, the library OpenTelemetry's builds on.

**Rationale:**

Micronaut's module is conditioned on its own key alone, so with telemetry off it still wraps every
connection, around the no-op `OpenTelemetry`; and it takes no extractor. OpenTelemetry's library
describes a query by the conventions' current names only under a process-wide opt-in, read from a
system property once, when its class loads. Under that opt-in it leaves a bound statement as it was
sent, so a literal written into one leaves with it; it reads every double-quoted fragment as a
literal, so a generated statement reads `SELECT user_.? FROM ?`; it registers
`db.client.operation.duration`, a metric this server has not decided to export; and it opens a root
span for every query a job makes. Each could be worked around, by a system property set before the
framework starts, an extractor, a view and a sampler; the instrumenter that needs none of them is
smaller than the four.

### Is a query made outside a request traced?

**Decision:** No. A query opens a span only under a span already open.

**Options considered:**

- **Each scheduled job's queries as a trace of its own.**
- **A span only under a request.**

**Rationale:**

A job's own trace shows its queries at the cost of a trace per run, per instance, for the life of
the deployment, which would make the cleanup jobs the most-traced thing at the collector. Their
metrics already say what each run did and how long it took. The work at startup has no request to
belong to either, and the migration runs over a connection the tracing does not wrap.

### Is a statement exported with a query span?

**Decision:** Yes, with every value in it replaced by `?`, the values written into it as well as the
ones it binds.

**Options considered:**

- **The statement left out.**
- **The statement as sent**, since every value the server sends is bound.
- **The statement with every value replaced.**

**Rationale:**

Leaving it out removes the question of what a statement may carry, and with it the one attribute
that says which query a slow span was. Sent as it is, a statement carries whatever literal its
query writes, and nothing guarantees that every literal the next query writes is harmless — a
token's hash, an email address and a claim's value are what a query compares against. Replaced, it
says nothing the server's source does not, and still says which query it was.

### Is a span opened per method, or where a request waits?

**Decision:** A span where a request waits on something no other span measures, or passes a stage
its route does not name, opened by the server's own code, and none anywhere else.

**Options considered:**

- **A span per public method of every manager.**
- **A span for the manager method a controller calls.**
- **The framework's span annotations** on the methods worth one.
- **A span per wait and per stage**, named after what the request waited on.

**Rationale:**

Managers call each other, so a span per method turns a sign-in into a deep tree of spans that take
no time, and most methods take microseconds, about what their span costs. The method a controller
calls is almost always the route, which the server span already names. The annotations need a proxy,
so a private method or a call within one class gets no span, and they cannot reach a call a library
makes on its own thread, which is where a provider's key set is fetched; a span would also be named
after a method rather than after what the request waited on. Naming the waits and the stages leaves
the gaps a trace actually has, and work that is always short is left to the gap it leaves until a
trace shows it is worth a span.

### Is a flow session one trace, or a trace per request linked to the first?

**Decision:** A trace per request, each carrying the session's id and linking to the span of the
request that started the session.

**Options considered:**

- **One trace for the whole session**, each request's span a child of the request that started it.
- **A trace per request, linked to the first.**

**Rationale:**

One trace would last as long as the session, for minutes or for as long as a tab is left open, and a
collector's tail sampling and a backend's trace windows assume seconds. The parent would have to be
known when the request's span opens, before any route has read the session. The client's token
request arrives with its own trace context and no state, so the last step would split off anyway. A
link is how OpenTelemetry says that two traces tell one story, and the id makes the whole session
one search.

### Does the grant keep the span that started its session?

**Decision:** Yes. The grant a session opens keeps a copy of the trace and span id the session kept.

**Options considered:**

- **The session alone keeps it**, and a token request reads the session to link.
- **The grant keeps a copy**, written as it is opened from the session.

**Rationale:**

A session is collected minutes after it ends, and a grant is refreshed for weeks, so a refresh
reading the session would find it gone and link nowhere; reading it would also be a query on every
token request for the sake of a trace. The grant already keeps the session's id, which every token
request under it is traced with, and the two ids beside it are the same kind of record. The copy is
written once, in the transaction opening the grant, and never read for anything but the link.

## Branding

### Does the brand reach the apps in their configuration, or as a stylesheet they link?

**A stylesheet they link.** `sympauthy-design`'s `branding.md` proposed handing `ui.theme` to the
apps with the rest of their configuration, for `applyTheme` to set in JavaScript. The brand would
then arrive after the page boots, and SympAuthy's colours would flash first. A linked stylesheet is
in place before any script runs.

### Is there a stylesheet per app?

**No, one under `/branding`.** `GET /flow/theme.css` and `GET /admin/theme.css`, with a logo and a
favicon path per app, would serve the same bytes twice under two names, and turning the admin off
would remove half of them. `common`, `flow` and `admin` override sections would have nothing left to
override: the design system has one theme, whose `nav-*` roles only the admin reads and whose dark
roles only the flow reads.

### Does the server carry a copy of the design system, or take it at build time?

**At build time, from one declared version.** A copy could say neither which version it was nor
when it fell behind. Keeping the copy beside a declared version would let the two disagree, and a
check for that would fail every Renovate pull request until somebody copied the files by hand. The
version sits in the version catalog and the tag's GitHub archive is resolved as a dependency, so the
stylesheet still answers in a unit test and in a developer's `run`, and a build still reaches the
network only for its dependencies. Publishing the design system to GitHub Packages would have needed
a publishing step in `sympauthy-design` and a token for every build of this server.

The costs are that a fresh build has to reach github.com as well as the Maven repositories, so a
network mirroring only Maven fails on its first build, and that a bump's diff no longer shows which
tokens changed, so a reviewer reads the release notes. A test holds every role to a token, so a bump
renaming a role fails the build rather than a deployment's colour. Renovate merging the bumps was
not chosen: a red build is the only thing that would stop one, and the tests do not look at the
pages.

### Does the server derive the roles left out from `primary`?

**No.** A role left out keeps SympAuthy's value, even when `primary` is changed. Deriving them would
be a third copy of the design system's derivation, and the theme builder already writes the full
set. Doing so, and refusing weak contrast, can wait for a follow-up.

### Is a badly formatted colour ignored?

**No, it is refused.** `sympauthy-design`'s `branding.md` ignores one and keeps the default. The
server refuses wrong configuration everywhere else, and a colour silently not applying is what an
operator would spend time looking for.

### Can a deployment change the radii?

**No, only colours.** Spacing and sizes carry the design system's accessibility promises, such as
the touch target, and the status colours keep their meaning whatever the brand.

### Are the images loaded by the browser from their URL?

**No, the server fetches them at startup and answers from memory.** A browser asking the host itself
would tell a third party each time a sign-in starts.

### Must an image's URL be `https`?

**No.** The browser never sees the fetch, since the server answers from its own copy, and internal
asset hosts are often plain `http`. The cost is that somebody on that network path can swap the held
image until a restart, and the headers every image is answered with limit that to a wrong logo.

### Is a local file and a URL two keys?

**No, one value.** Separate `file` and `url` keys under each image would say what the value's own
form already says: one starting with `http://` or `https://` is fetched, and anything else is read
as a file.

### Is `/branding` revalidated by `Content-Digest`?

**No, by an `ETag`.** Browsers do not use `Content-Digest` to decide what to download again. The
paths never change either, so a long `max-age` would keep showing the old logo for days: every
answer carries `no-cache`, and a browser pays a `304` to learn nothing changed.

---

## The languages of a flow

### Who chooses the language a flow is shown in?

**Decision:** The pages. The authorize endpoint keeps the well-formed tags of `ui_locales` on the
session, as the client wrote them and in its order, dropping a malformed one and `*` without
refusing the request. `GET /api/v1/flow/context` hands them to the pages with the client, for any
session the state resolves to. The pages draw in the first one they translate, ahead of the
browser's languages, and send it as `Accept-Language` on every call, which is the locale the server
renders its own text in. The discovery document publishes no `ui_locales_supported`.

**Options considered:**

- **The server resolving a locale for the session**, ahead of `Accept-Language`, for its own text.
- **`ui_locales` on every step's `GET`**, beside `client`.
- **`ui_locales` as a query parameter on every page's address.**
- **A malformed `ui_locales` refused with `invalid_request`**, as every other unreadable parameter
  of the authorization request is.
- **The languages on the authorization's own record**, rather than on the session.
- **The context named `/api/v1/flow/configuration`.**
- **A `ui.locales` key a deployment writes**, published as `ui_locales_supported`.
- **The server's bundle languages** published as `ui_locales_supported`.

**Rationale:**

The pages know which languages they translate, and the server's bundles may hold a different set,
so a locale the server resolved for itself and the one the pages chose could put a page and the
server's text on it in two languages. One choice, made where the translations are known and said on
every call, keeps them in one. The administration panel already chooses its language among those it
translates and says it the same way.

What frames every page is loaded once, before drawing any of it, rather than learned from whichever
step a page reaches first; a step's response describes the step and carries no request data. A query
parameter would have to be added back on every redirect, the return from a provider included.

A language is a preference. Refusing one would stop a person from signing in over the wording of the
pages, OpenID Connect Core asks for no error when none of the languages is supported, and Keycloak
and Auth0 pass over a language they do not hold. Whether a tag names a language anybody translates
is the pages' to decide, so the server checks only that it is well-formed, and hands the client's
spelling over untouched.

The languages belong to the session the request starts, as its client and its hand-back do: a
refused request still sends the person to an error page that is the first page they see, and a
failed session reads no attached record.

`/api/v1/flow/configuration` was split into each step's own configuration on purpose, and the
context holds none of it; the old name would read as that endpoint returning. A `ui.locales` key
would publish a list the server cannot check against the pages a deployment runs, and the bundle
languages are not the languages those pages translate, so the optional member stays absent.

---

## Consent

### Who decides whether a client shares its audience's consent?

**Decision:** Each client, through `clients.<id>.kind`, `first-party` or `third-party`, which every
client states and no template can state for it. First-party clients share the audience's consent; a
third-party client holds one of its own.

**Options considered:**

- **The audience alone**, every client of an audience sharing its consent, as before.
- **A client first-party unless it says otherwise**, as Keycloak, Okta and Auth0 treat a client an
  administrator creates.
- **A template stating the kind** for the clients built from it.

**Rationale:**

An audience cannot tell its own applications from a partner's, so a partner's app declared in it
would read whatever the person gave the audience's own apps, and nobody would have asked the person
about the partner. Defaulting to first-party leaves that open for every operator who forgot to mark
a partner's app, and the gap is silent: the app works, with every consent the audience holds. A
template shared by several clients would make the kind a default again.

### Where is it decided whether a consent is asked?

**Decision:** An audience's `first-party-consent` decides it for the first-party clients sharing its
consent, `automatic` or `prompted`, and a third-party client is always asked.

**Options considered:**

- **A prompted-or-automatic switch on each client**, as Keycloak's *Consent required*.
- **An automatic consent for a third-party client too.**

**Rationale:**

With one consent shared by the audience's first-party clients, a client asking would be answered by
another that did not, and the next to ask would reuse what the first was told: the switch has to be
where the consent is. Sharing a person's data with an outside party is the person's decision, so no
setting removes the page for it; Auth0 offers no such option either.

### Which scopes is a person asked about again?

**Decision:** Only the consentable scopes the request asks for that the person has not accepted on
the page before, a scope consented automatically counting as not accepted.

**Options considered:**

- **Asking again on any difference from the scopes consented**, as authentik does.
- **Counting a scope consented automatically as consented.**

**Rationale:**

A narrower request than the one consented to would ask again for what the person already gave. An
automatically consented scope counted as consented would leave an operator who switches an audience
to `prompted` with consents nobody gave, never asked about until the client asks for a new scope.

### Where does the consent step stand in an authorization?

**Decision:** After the sign-in or the sign-up and the second factor, and before the claims step.

**Options considered:**

- **Last, right before completion.**
- **First, before the person signs in.**

**Rationale:**

The claims step collects the claims of the scopes consented, so placed last the consent page would
come after the claims were collected, before the person agreed. Which scopes are new depends on
whose account it is, so a page before the sign-in cannot know what to ask.

### Is a consent page required on every flow?

**Decision:** No. `flows.<id>.consent` is required only on a flow serving a third-party client or a
first-party client of a `prompted` audience; a request carrying `prompt=consent` and a consentable
scope is refused with `consent_required` on a flow declaring none.

**Options considered:**

- **Required on every flow.**

**Rationale:**

A deployment whose clients are never asked would build a page nobody sees, so the requirement
follows the clients a flow serves rather than the flow.

### How is `prompt=consent` refused where no consent page exists?

**Decision:** With `consent_required`, on a session created already failed, so the person is sent to
the error page and leaving it hands them back to the `redirect_uri`, ranked after every other
refusal.

**Options considered:**

- **`consent_required` sent straight to the `redirect_uri`**, as a refused `prompt=none` is.
- **`prompt=consent` served without a page** where the flow declares none.

**Rationale:**

Only `none` forbids the error page, and the cause here is the deployment's configuration, which an
operator reads on the session like any other refusal. Serving the request without a page would
answer a client that asked for the person to be prompted with a consent nobody gave.

### How is it recorded how a consent was given?

**Decision:** Per scope: a consent holds the scopes the person accepted on the page beside all its
scopes, and a grant is `consented_by: user` where every consentable scope it was opened under was
given on a page.

**Options considered:**

- **Once per consent**, as a grant's `consented_by` is.

**Rationale:**

A consent merges the scopes of several authorizations, so one value would either ask again for what
the person gave or claim they gave what was given automatically.

### Does a consent keep its identifier?

**Decision:** Yes, while it is active: an authorization adding scopes updates it in place, and only
moves when it was last updated, and the client recorded as prompting it, where it changes something.
An administrator revokes a consent by that identifier.

**Options considered:**

- **A new identifier on every authorization**, the old consent revoked and replaced, as before.

**Rationale:**

An identifier an administrator listed would be `not_found` after the person's next sign-in, and a
grant could not name the consent it was opened under. Revoking and replacing also moved every
consent to the end of a collection ordered on when it was given, so a walk through its pages could
skip one.

### Does a grant rest on the consent its client is declared to act under now?

**Decision:** No. A grant records the consent it was opened under, and keeps it whatever its
client's kind is later declared to be.

**Options considered:**

- **The consent the client's current kind names**, read afresh at every refresh and revocation.

**Rationale:**

A client whose kind changed would take its grants out of reach of the consent they were opened
under: a client made third-party would keep refreshing under the audience's consent after the person
revoked it, since its own consent would be what the refresh read. A client's kind is configuration,
as its audience is, and a grant records its audience for the same reason.

### Does revoking an audience's consent reach its third-party clients?

**Decision:** No. Revoking a consent revokes the grants resting on it, and the audience's third-party
clients rest on consents of their own.

**Options considered:**

- **Revoking the audience's consent reaching every client of the audience**, as before.

**Rationale:**

Third-party clients are separate parties, each with a consent of its own to revoke. A person
withdrawing what they gave the audience's applications has said nothing about a partner they
consented to separately.

---

## The `prompt` of an authorization

### How is `prompt` answered when no session is kept between authorizations?

**Decision:** `prompt=none` is refused with `login_required`, ranked after every other refusal, on a
session written already failed, and the browser is sent straight to the client's `redirect_uri` —
as is every other refusal of a request carrying `none` whose `redirect_uri` was validated. `none`
beside another value is refused with `invalid_request`. `login` and `select_account` are met by the
sign-in or the sign-up every authorization goes through, and passed on to an OpenID Connect provider
the person signs in through; `consent` shows [the consent
page](consent.md#when-a-person-is-asked), and any value not understood is ignored. The discovery
document lists `none`, `login`, `select_account`, `consent` and `create` under
`prompt_values_supported`.

**Options considered:**

- **No session written for `prompt=none`**, as for a request the database's circuit breaker cuts.
- **A `prompt=none` request refused for another parameter sent to the error page**, as every other
  refused request is.
- **`login_required` answered ahead of the other refusals.**
- **Any value not understood refused with `invalid_request`**, as OpenID Connect Prompt Create 1.0
  §4.1 recommends for a value missing from `prompt_values_supported`.
- **No `prompt_values_supported`**, as the document publishes no `ui_locales_supported`.

**Rationale:**

A request the breaker cuts writes no session only because the database cannot be written. Writing
none for `prompt=none` would hide every silent check from an operator and leave it out of the
sessions counted as started.

`none` forbids any page, and the error page is one: a client waiting in a hidden iframe would wait
on it until it gave up. So every refusal that can reach the client does, and only a client or a
`redirect_uri` that could not be validated still sends the person to the error page, since RFC 6749
§4.1.2.1 leaves nowhere else to answer it.

A request refused anyway is answered with the error the client can correct. Answering
`login_required` first would tell it to send the person through a flow that would then refuse it.

OpenID Connect Core recommends ignoring a value a server does not understand, and refusing one would
fail a client for a value a later release may serve, as `consent` was ignored until a consent page
existed. `ui_locales_supported` is withheld because the server cannot know which languages
the pages translate, while it knows which `prompt` values it serves, and a value served and not
listed cannot be found by a client reading the document.

### How is `prompt=create` served?

**Decision:** `create` sends the person to the sign-up page, served beside the sign-in the
authorization stands on, and the authorization does not keep it. Where the sign-up page offers no
way to sign up — the audience does not let a person sign up uninvited, neither signing up with a
password nor any provider is enabled, or the flow declares no sign-up page — it is served as if
absent and the person is shown the sign-in page. The discovery document lists it for the whole
server.

**Options considered:**

- **The authorization started on signing up**, as an invitation starts it.
- **`create` refused where the person may not sign up**, with an error page as Keycloak does, or
  with `invalid_request` as OpenID Connect Prompt Create 1.0 §4.1 recommends for a value a server
  does not list.
- **`create` listed only where signing up is allowed**, as Keycloak lists it per realm.

**Rationale:**

A person sent to sign up may already hold an account, and Prompt Create leaves open whether the
server creates an identity or helps the person authenticate one they have. An authorization started
on signing up offers no way to sign in, so that person would be stuck; one standing on signing in
with the sign-up page in front of it leaves them the link back. Where the audience does not allow
signing up, a session started on it would also loop on a sign-up page that sends the person to
where the session stands.

The discovery document is one for the whole server, while signing up is allowed audience by audience
and depends on the configuration, so a client reading `create` there cannot tell it is not served
for its own audience. Refusing it would fail that client for doing what the document told it, and an
error page would never return the person to the client; the sign-in page still answers the request.
There is no document per audience to list it in.

### Is a recent authentication asked of a third-party provider?

**Decision:** Only where the client asked for one. An OpenID Connect provider is sent the client's
`max_age`, `max_age=0` for `prompt=login`, and `prompt=select_account`, with `auth_time` asked for
as an essential claim; its callback is refused, recoverably, where its id token states no
`auth_time` within the age asked for, counted from when the person was sent there, and a plain
OAuth 2 provider is refused before the person is sent to it. Every provider sign-in's tokens are
dated by the `auth_time` the provider's checked id token states, and by its callback where it states
none; the account's last authentication is the callback.

**Options considered:**

- **Always ask the provider to re-authenticate** — `prompt=login` on every redirect, so that every
  authorization signs the person in anew through a provider too.
- **Forward what the client asked, and sign the person in whatever the provider answers** — the
  provider's own word taken for it.
- **Date a provider sign-in by its callback, whatever the provider states**, as it was.
- **Pass `prompt=login` on as it is**, beside or instead of `max_age=0`.
- **Move the account's last authentication to the provider's `auth_time` too**, as it moves to a
  token's `auth_time` for every other credential.

**Rationale:**

Asking every time would make a provider sign-in cost a password typed at the provider on every
authorization, which is what a person picks a provider to avoid, to answer a question only a client
sending `max_age` or `login` asks. Keycloak can pass the client's `prompt` and `max_age` on to the
provider it brokers to, Auth0 lets a connection forward them, and Ory Kratos sends `prompt=login` on
a forced re-authentication; none asks on every sign-in.

A provider is free to ignore both parameters, and providers have been reported answering
`prompt=login` from their own session regardless. Taking its answer on trust would leave a client
that sent `max_age=0` with a token stating an authentication nobody made. OpenID Connect Core
§3.1.2.1 has a provider sent `max_age` state `auth_time`, and §3.1.3.7 has the relying party check
it, which is the check made here. A plain OAuth 2 provider states nothing to check, so sending the
person to it could only end in the refusal; refusing before they leave spares them the round-trip.

The callback is when this server learned of a proof made elsewhere, not when it was made, and a
provider answering from a session days old would have every token state a sign-in of a moment ago.
A provider stating no `auth_time` leaves the callback as the best date there is.

`prompt=login` is only a recommendation in §3.1.2.1, while a `max_age` binds the provider and has it
state `auth_time`, so `max_age=0` asks the same with more force. Google documents `none`, `consent`
and `select_account` alone and refuses a value it does not serve, so passing `login` on would leave
the person on Google's error page rather than on a refusal they can recover from here; and Google
states `auth_time` only where the `claims` parameter asks for it.

An account's last authentication answers whether the person was present, which is what a dormant
account is found by. A person signing in every day through a provider session three months old was
present at every callback, and dating the account by the provider would have them read as dormant.
The tokens state when the credential was proven, which is what a resource server asking for a
recent authentication needs; the account states when the person was last here.

---

## Leaving a flow

### How does a person leave a flow?

**Decision:** Through `cancel_url`, which every step answering a `GET` carries and which leads to
`GET /api/v1/flow/cancel`. That ends a session still running as cancelled and redirects the browser
where the session hands the person back; a session that has already ended keeps its outcome. It
replaces `POST /api/v1/flow/cancel`, which answered with a `redirect_url`. An authorization that has
already completed offers no way out.

**Options considered:**

- **A `POST` answered with a `redirect_url`**, as the other flow operations answer.
- **A `GET` link, answered with a redirect.**
- **Both**, keeping the `POST` beside the link.
- **A way out of an authorization that has already completed.**

**Rationale:**

A URL the page navigates to works from every page — the error page included — without the page
sending a request first, which a `POST` requires of a page that may have nothing else to do. The
risk of ending a session on a `GET` is a request the person did not mean, and a link carries it: a
browser loads the target of a link nobody followed, for a long-press preview or a prefetch. So the
page goes to `cancel_url` when the person presses its way out rather than offering it as a link,
and the URL never appears in a mail. The state it carries is already in every URL a flow response
holds, and already outlives the flow.

Two ways out would be two paths to keep in agreement. An authorization that has completed handed its
code to the client, and OAuth2 defines no second answer that would not contradict it.

---

## Going back in a flow

### Is going back an undo on the session, or a history of the steps?

**Decision:** An undo. Going back undoes on the session what the person did on the step before — the
account signed in to, the second factor passed, the reset asked for — or records that they asked to
see a step again, and the step they are sent to is worked out from the session as every other step
is.

**Options considered:**

- **A stored list of the steps the person went through, popped on back.**
- **An undo of the fact the last action set on the session.**

**Rationale:**

A stored list would be a second answer to where the person stands, beside the one worked out from
the session, and the two would disagree the first time the session moved without a page being
visited — a second tab, a provider's callback. The person would then be sent somewhere the session
does not stand. An undo keeps one answer: each step says what its own action was, and the walk that
decides where a session stands decides where a back leads.

### Is going back a `GET` the page navigates to, as leaving is?

**Decision:** No. `back_url` leads to `POST /api/v1/flow/back`, which the page posts to with the
state as every flow `POST` sends it, and which answers with a `redirect_url`.

**Options considered:**

- **A `GET` the page navigates to, answered with a redirect**, as `cancel_url` is.
- **A `POST` to an action sub-path, answered with a `redirect_url`.**

**Rationale:**

Leaving is a `GET` because a page must be able to leave without sending a request first, and that
design names the cost: a browser loads the target of a link nobody followed, as a long-press preview
does. Going back is an action on a button press, so nothing asks for a `GET`, and a back fired by a
preview would sign the person out of the account they are looking at, or discard the one they just
signed up.

### Is going back offered once the person has signed up?

**Decision:** Yes. Going back past a sign-up discards the account it was signing up, in the request
going back, and the person may sign up again with the same identifier.

**Options considered:**

- **No back once the person has signed up.**
- **A back past the sign-up that keeps the account until the session is collected.**
- **A back past the sign-up that discards the account.**

**Rationale:**

A person who signed up with a mistyped identifier or through the wrong provider would otherwise have
to cancel the authorization and start again from the client. The account is provisional until the
session completes, so discarding it changes nothing anybody else can see; keeping it until the
collection would leave the session naming an account it no longer means to create.

### Does going back undo a confirmed second factor or a linked provider?

**Decision:** No. Going back stops at either: a back is not offered across a second factor
confirmed, even on an account being signed up, nor across a provider linked to an account that
already exists.

**Options considered:**

- **Undo the confirmed factor, or the link, on the way back.**
- **Stop at either.**

**Rationale:**

Both changed the account rather than the session, and undoing either is an operation on the account
with consequences of its own, not a page's way back. A factor confirmed on an account being signed
up stops back too: the person's authenticator now holds a key for that account, and discarding the
account would leave them a key for nothing without telling them. A person who wants out from there
cancels.

---

## A sign-in through a provider

### Is PKCE sent to every third-party provider?

**Decision:** Every provider, OAuth 2 and OpenID Connect alike, is sent an `S256` challenge, and its
code is redeemed with the verifier the session's provider record keeps. No setting turns it off.

**Options considered:**

- **A setting per provider, on by default**, for a provider that refuses the parameters — what
  [#188](https://github.com/sympauthy/sympauthy/issues/188) proposed, and the switch Keycloak offers
  on each identity provider it brokers to.
- **PKCE for a plain OAuth 2 provider alone**, leaving an OpenID Connect one bound by its nonce.
- **PKCE on every provider, with no setting.**

**Rationale:**

RFC 6749 §3.1 has an authorization server ignore a parameter it does not recognise, and RFC 7636 §5
relies on it: a provider serving no PKCE answers the challenge as if it had not been sent, and a
verifier it is then sent at its token endpoint is ignored the same way. A setting would therefore
buy nothing for a provider that follows the specification, and would let a deployment remove the one
binding a plain OAuth 2 provider's code has to the session that asked for it. A provider found to
refuse the parameters is what would reopen it.

The nonce binds an OpenID Connect provider's code only once it has been redeemed, and only where
the provider repeats it in its id token; PKCE has the provider itself refuse a code redeemed by
another session, before any token is issued. Sending both costs one query parameter.

---

## Attaching a provider at sign-in

### Is a provider sign-in asserting an existing account's identifier merged into it?

**Decision:** No. With `auth.user-merging-enabled`, the session gains `REAUTHENTICATION` and then
`LINK_PROVIDER` in front of every step of the authorization: the person signs in to the existing
account with one of its own credentials, and the provider is linked to it only then. Without it, the
sign-in is refused with `user.create_with_provider.existing_user`, as before.

**Options considered:**

- **A silent merge**, linking the provider to the account the asserted identifier values resolve
  to — what the setting did before.
- **A step of its own** for the attach, entered with no account fixed on the session and settling
  one before it links.
- **The steps a client-initiated link already runs**, put in front of the authorization's.
- **A second account for a person who declines.**

**Rationale:**

A silent merge proves nothing about who signed in. A provider that does not verify the addresses it
asserts, or an attacker registering one under somebody else's address, gets that person's account,
which is why Keycloak, Zitadel and Ory Kratos all make the person sign in to the account before
linking.

A step of its own would be a second step linking a provider, and two paths to keep in step.
What set this case apart is that no account is fixed when the collision is found, and fixing one is
exactly what a re-authentication proves: once it has, `LINK_PROVIDER` runs on a fixed account as it
always has.

A second account could hold none of the identifier values the provider asserted, since one value
belongs to one account. A person who declines leaves the flow.

### When is the account a re-authentication proves set on the session?

**Decision:** When it is proven. The gate names the account on its own record, and until a
credential proves it the session has no account at all.

**Options considered:**

- **When the collision is found**, so the gate confirms a session's account as it does for a link a
  client started.
- **When it is proven.**
- **At completion, in the gate's terminal effect.**

**Rationale:**

An account set when the collision is found is one the sign-in reads as settled before anybody proved
it, so a gate skipped, reordered or refactored away lets the flow run on to a second factor, the
claims and an authorization code on it — the takeover the attach exists to close. Held back, the
same mistake strands the person on the sign-in. Completion is too late: terminal effects wait for
every step to settle, and the sign-in never settles without an account. The password reset's code
sets its account at the same moment, for the same reason.

### Is the identity a sign-in found the collision with linked from what it asserted then?

**Decision:** No. `LINK_PROVIDER` sends the person through the provider a second time and links the
identity that comes back, through the callback that links every provider. The link is bound to the
identity the collision was found with, and another identity at the same provider is refused with
`flow.link_provider.wrong_subject`.

**Options considered:**

- **Linking from the claims kept since the first round trip**, saving the second.
- **Linking whichever identity the second round trip returns**, as a link a client started does.
- **Linking only the identity the collision was found with.**

**Rationale:**

Linking from the kept claims is a second way to write a link, beside the callback's, with a lock and
conflict checks of its own and the provider's claims held on the session meanwhile. The second round
trip is usually invisible, since the person has just signed in there, so one redirect is the cheaper
cost.

The person approved attaching the identity they signed in with. Another one coming back is a
surprise to them, and unbinds the proof from the identity it was for.

### Does the attach ask the person to confirm it before they sign in?

**Decision:** No. The sign-in step says, in `link_provider`, which provider it will link, and signing
in is the approval; leaving through `cancel_url` is the decline.

**Options considered:**

- **A `CONFIRM` gate in front of the re-authentication**, as a link a client started has.
- **The sign-in step naming the provider it will link.**

**Rationale:**

A `CONFIRM` gate approves an action a client or an administrator started on the person's behalf, and
records which; nobody started this one, and the person is already on a page that can say what it
does. A confirmation page would be one more step every custom interface has to draw, ahead of a
sign-in that asks the same question.

---

## Types and steps of a flow

### Is a session's type one of its steps?

**Decision:** No. A session runs one type of flow, decided when it starts — an authorization, an
enrollment, a provider link — and goes through steps, each one page. The type owns how the session
starts, where it hands the person back and what completing does for whoever started it; a step owns
a page and what settles it.

**Options considered:**

- **An initiating purpose**, the reason a session exists published among its purposes — what the
  authorization was, holding sign-in, sign-up, the claims and their validation as steps of its own.
- **Separating the type from the purposes, the authorization keeping its steps**, so it would be
  both a type and a purpose.
- **A type, and steps any type puts in its list.**

**Rationale:**

The authorization was the one initiating purpose that also had pages of its own, so an operator read
`oauth2_authorize` both as what a session was started for and as where a person stopped, and nothing
but an authorization could sign a person in or collect a claim: a profile update, or a sign-up an
invitation sends a person to on its own, would have had to start an authorization or copy its steps.
Separating the type while the authorization kept its pages would have left the second reading, and
the copies. With the type apart and the pages as steps, any type puts the steps it needs in its
list, and where a person stopped is always a step.

### Are signing in and signing up one step?

**Decision:** No. `sign_in` and `sign_up` are two steps, each settled once the session holds an
account, however it came to hold it, and told apart by the page each serves.

**Options considered:**

- **One step identifying the person**, serving the sign-in or the sign-up page.
- **Two steps settled by the same fact.**

**Rationale:**

One step could not be put in a type alone: a type that must sign an existing account in carries
`sign_in` without `sign_up`, and a sign-up an invitation sends a person to carries `sign_up` without
`sign_in`. Settled by the same fact, either still lets the person take the other way from its page —
sign up from the sign-in page, sign in from a sign-up served on the sign-in page — without the
session having to change which step it carries.

### May a step span several pages?

**Decision:** No. A step has one page; work that spans two pages is two steps.

**Options considered:**

- **Several pages per step** — the claims step serving the claims page and the claim validation
  page, the second factor its selection page and its method's, the password reset its three pages.
- **One page per step.**

**Rationale:**

A step spanning pages has to say which of them it presents, so a person stopped on it is stopped on
one of several pages the session does not name, and an operator reads the step rather than the page.
With one page per step the step a person stopped at is the page they stopped on, a step is one
handler, one controller and one manager, and the vocabulary is one word per thing. What a step
spanning two pages kept together — that a value changed on the claims page is the one the
validation page proves — holds as well with two steps in a row, since the second reads the value the
first wrote.

### Does the second factor come before or after the claims?

**Decision:** Before. It is a follow-up of the sign-in and of the sign-up, inserted right after the
one that settled the session's account, and the claims steps act on nothing until it is passed.

**Options considered:**

- **After the claims**, as the last thing a person passes before the code is issued.
- **Before the claims**, right after the account is established.

**Rationale:**

The claims page shows the values the account already holds, and the claim validation page sends a
code to one of them. After the claims, a person who knows an account's password reads its email, its
name and the rest, changes them, and has a code sent to its address, all before the server checks
the second factor the account was enrolled with. Before them, the second factor belongs to the
account just established, as a re-authentication already challenges it right after itself. No code
is issued before it is passed either way, since the code is issued once every step is settled. The
claims steps also refuse to act while it is pending, because a request reaching them in the moment
between the sign-in and the insertion of its follow-up would otherwise find no second factor in its
way.

### Is following a link between two pages a write?

**Decision:** No. A page reached by a link — the sign-up page from the sign-in page, the password
reset's from it, a method's page from the second factor's selection — is served beside the step the
session stands on, and submitting it is what records its step.

**Options considered:**

- **A `POST` that swaps or inserts the step on the session**, before the page is shown.
- **A plain link, and the step recorded on submit.**

**Rationale:**

Nothing is done on the page before the person submits it, so a write on the way there is a write for
no gain, and it breaks the browser's Back: the page before would no longer apply, and an optional
second factor could no longer be skipped once its method's page had been looked at. An operator
reading a session whose person followed the link and has not submitted reads the step the session
started with, and its `signed_up` field is what says a sign-up happened.

### Does a step keep its record in a manager of its own?

**Decision:** No. A type and a step have one manager each, and it alone reads and writes the record
the type or the step keeps; another step needing that record asks the owner's manager for it.

**Options considered:**

- **A manager for the record beside the step's own** — what the authorization and the password
  reset had, the record kept apart so the handler could read it without depending on what sends a
  code.
- **One manager owning the record and the step's work.**

**Rationale:**

Two managers per step split one thing the step owns, and a reader looking for who writes a table
had two classes to read, neither of them named for the step. With one, "only the owner's manager
touches its repository" is a rule a reader checks by looking at one class. The handler reading
through the manager that also sends codes depends on more than it reads, which is the price, and
reads no less purely for it.

### Is a flow table named for what it holds or for who owns it?

**Decision:** For who owns it: `interactive_flow_session_type_<type>`,
`interactive_flow_session_step_<step>`, and `interactive_flow_session_<part>` for a part several
steps share.

**Options considered:**

- **For what it holds** — `interactive_flow_session_oauth2`, `interactive_flow_session_confirm`.
- **For the type or the step owning it.**

**Rationale:**

Named for what it holds, a table left whose it was to the reader, and two steps could each have
reached for it. Named for its owner, the table, its entity, its repository, its package and the
manager allowed to write it all carry one name, and a step's record is found from the step.

---

## Applying a credential

### Is the current step read where each branch asks, or once per request?

**Decision:** Once, before the request's work, by the controller helper, in one read-only walk
answering the step and the page it presents. It is handed as a parameter to the controller, the
manager it calls and the component applying a credential.

**Options considered:**

- **Each branch asking the engine**, through `isCurrentPurpose` and `currentPurposeOrNull` — what
  the password manager, the provider manager and the sign-in page did.
- **A cache on the session.**
- **A cache in the engine**, held for the request.
- **One read before the work, handed down.**

**Rationale:**

Asking where each branch needs it walked the steps as often as a request branched — twice on the
sign-in page and on a provider's callback — and every walk asks each handler, which reads the
database. Two walks of one session can also disagree if another request moves it between them,
leaving one request deciding from two readings. The session is an immutable copy replaced on every
write, so a cache on it goes stale on the first insertion; a cache in the engine hides per-request
state in a singleton. A parameter is local and visible.

What it costs is a walk on every request [the gate on a route's
step](#is-a-route-answered-only-where-the-session-stands-on-its-step) answers, and on a provider's
callback, before its work: it stops at the step the session stands on, and reads everything that
step and the steps before it depend on; the walk that follows the work reads it again.

### Is what two steps share read by each of them, or once per walk?

**Decision:** Once per walk. The engine opens a context where a walk starts, which reads the
authorization's record, its client and the account's claims collected in the flow on first use, and
hands it to every handler it asks. A handler takes it as a required parameter.

**Options considered:**

- **Each step reading on its own** — what the claims step and the claim validation step did, each
  reading the same record and the same claims.
- **A context with a default value**, sparing the handlers that ignore it and their tests.
- **A cache in the two step managers**, keyed by session.
- **A cache held for the request.**
- **One handler covering both pages.**
- **A context per walk, required of every handler.**

**Rationale:**

Each step reading on its own doubled the reads on the path every flow request takes, and kept the
two steps answering from one list only as long as two reads agreed. A default would let a caller
leave the context out and read again without anything saying so, turning that guarantee back into
a convention. A cache in the managers puts state in a singleton, which then needs an expiry and an
invalidation whenever the claims page writes, while the engine already knows where a walk starts
and ends. Nothing in the server holds a value for the length of a request, so a request cache would
be new infrastructure that the admin listing and the read-only walk open and close by hand, and a
handler reading from it would not say so in its signature. One handler covering both pages breaks
[one page per step](#may-a-step-span-several-pages).

Nothing a walk does between two steps writes the record or a claim — it marks steps settled and
inserts follow-ups — so a value read once holds for the walk. What the admin detail describes is
read step by step outside any walk, each reading for itself.

### Is a credential applied by its step's handler?

**Decision:** No. Each step a credential can be applied under has a component of its own beside its
handler, resolved by the registry as the handler is, and one dispatch picks which applies.

**Options considered:**

- **A branch per step in each manager a credential goes through** — what the password manager, the
  provider manager and the sign-in controller each held, with its own copy of the order.
- **The handler**, gaining a member that applies a credential.
- **A component per step, beside the handler**, picked by one dispatch.

**Rationale:**

The meaning of a credential belongs to the step: a password proves a re-authentication's account
and establishes a sign-in's. Written in each manager, it was a branch per step in each, in an order
each had to keep the same. The handler is where the step already lives, but it is asked whenever the
steps are walked, by whichever request walks them, and a write from it would happen even where a
step earlier in the list still needs its page — the rule [a pure
handler](interactive-flow.md#a-handler-is-pure) keeps. A component is asked only for the step the
dispatch picked, on the request carrying the credential.

### Does verifying a provider's identity create the account it belongs to?

**Decision:** No. Verifying answers the identity and the account already linked to it, and creating
one is the sign-in's or the sign-up's, when the dispatch picks it.

**Options considered:**

- **Verifying creating the account**, so every step receives one.
- **The step applying the identity creating it**, where it establishes one.

**Rationale:**

A re-authentication refuses an identity linked to no account, and a link's identity belongs to no
account yet. Created during verification, either would be left with a provisional account it never
asked for, and an account nobody completes signing up is only collected once its session expires.

### Is a route answered only where the session stands on its step?

**Decision:** Yes, or on a step it is served beside. A route of the flow surface answers a running
session only where the step the session stands on is its own, or one listed once as served beside
it; everywhere else it applies nothing and answers the redirect to that step.

**Options considered:**

- **Each route keeping its own predicate beside the handler's** — what the pages did, each `GET`
  deciding again whether it applied and most actions deciding nothing.
- **Refusing an action made off its step with an error code.**
- **Serving a step on its own route only, with nothing beside it.**
- **One gate reading where the session stands, with the routes served beside each step listed
  once.**

**Rationale:**

Two answers to where a person stands drift, and a drift between them is a redirect loop, or worse
a route applying where it never should: the TOTP enrollment answered a session standing on the
second-factor challenge, handed out a new secret, and passed the challenge with the first factor
alone. Refusing an action off its step treats a stale tab or a double submit as the caller's
mistake, when nothing it sent was wrong, and leaves the person on an error rather than where they
can go on. Serving a step on its own route only takes away every link a page offers — sign-up from
sign-in, a sign-in while a reset waits for its code, correcting a claim while its code waits — so
the routes beside each step are listed, and only those a page links to while the step is still to
be settled. What it costs is a walk of the steps on every request a route under the gate answers,
before its work: each handler reads the database, and the walk `advance` takes after the work reads
it again.

---

## What a session's steps say

### Is a step's debug entry named by a label, a typed field, or a code?

**Decision:** By a code, with the type its value is rendered as and the value in that type. The
interface reading the session owns the label.

**Options considered:**

- **An English label and a string**, which nothing may switch on — what the entries were first.
- **A typed description per step beside the labels** — an `oauth2` object on the authorization, a
  field for each value.
- **One polymorphic `details` object keyed by the step.**
- **A code alone**, the interface choosing how to render each from the code.
- **A code, a type and a typed value.**

**Rationale:**

The administration panel draws a step with structure — scopes as tags, dates, the presence of a
`state` as a check — and translates what it shows, and a label is neither: it is a sentence the
panel would have to recognise before it could draw or translate what it names. A typed description
per step gives one step structure and leaves every other on labels, says each value twice, and grows
the published schema by a shape for every step that gains one — the polymorphic object costs the
same, and a generated client reads a variant poorly. A code with no type would make every new code
wait for a release of the panel before it rendered as more than a string. With the type beside it
the list stays one shape whatever it describes — a step, or the type of flow the session runs — and
a code the panel does not know yet is still drawn properly under its own name. A label beside the
code was not kept: it would be a second name the panel ignores, and a reason to switch on it. The
step itself followed: its label was an English constant on the enum, a second copy of the name the
session collection's capability document already reads from a bundle, so a step is published as its
value and named there.

---

## The audit record

### Is an event OCSF, or a catalogue of the server's own?

**Decision:** An event is the OCSF 1.9.0 event it is, identified by its class and its activity, and
the server keeps no event code of its own.

**Options considered:**

- **OCSF alone**, the classes as OCSF defines them with no profile applied.
- **A catalogue of the server's own codes**, rendered to OCSF for a SIEM and to Shared Signals for a
  client's risk platform.
- **A JSON line per event, in a shape of the server's own**, written by a log sink — what was first
  designed.

**Rationale:**

A SIEM reads OCSF without a parser written for this server, and an operator reads the same shape in
every SIEM. A catalogue of the server's own would be two names for each event and a mapping kept
between them, and the Shared Signals events a client is told of can be drawn from the OCSF event as
well as from a code. A JSON line is a log line, delivered through a queue that drops under pressure,
and a SIEM is reached through the collector every deployment exporting telemetry already names.

No profile is applied: the classes as OCSF defines them carry what the server records, and an
optional attribute filled broadly — `user.email_addr`, `user.full_name`, `updated_user` — is a
decision about a person's data of its own, the last carrying the claim values an Update leaves out.

### Can a deployment turn the record off?

**Decision:** No. The record is always written, and no key turns it off, or turns off a category of
its events.

**Options considered:**

- **Always written.**
- **A key turning it off.**
- **A key per category of events.**

**Rationale:**

A security record a configuration can silence is not one: whoever can change the file erases what
they do next from the record. What a deployment chooses is how long the record keeps an event, and
whether telemetry carries it to a SIEM.

### Which refusals are recorded?

**Decision:** A refused sign-in is recorded only against an account, each guess an event of its own,
and a refusal that is a client's bug or an ordinary answer is not recorded at all.

**Options considered:**

- **Every refused sign-in, an unknown identifier included as typed.**
- **Only refusals against an account.**
- **Every refused request**, an exchange or a claim write included.

**Rationale:**

An identifier no account holds names nobody, and keeping it would break the security context's
*nothing unidentified is kept* for what the sign-in metric already shows: how large a guessing run
is. Against an account, the record is what says which accounts were tried, from where and how often.

An exchange refused, a claim write refused or a sign-up whose identifier is taken is a client's bug
or an answer to an ordinary request, not a guess, and recording it would bury the guesses. An
account that is not enabled is refused without its password being checked, since it is refused
either way and the record says why.

### Is a provider's error a refused sign-in?

**Decision:** No. Only a provider identity resolving to another account, or to none, is a failed
Logon; whatever the provider answers, and a provider that cannot answer, records nothing.

**Options considered:**

- **A failed Logon for every re-authentication through a provider that does not prove the account.**
- **A failed Logon only for an identity that is not the account's.**

**Rationale:**

An `error` a provider redirects back with is the person declining at the provider, which is leaving,
or this server's request or the provider's outage, and none of them says anything of the account's
credentials. Recorded, a provider's outage would read in a SIEM as a run against every account that
re-authenticated meanwhile. An identity that is not the account's is somebody proving an identity
that does not belong to it.

### Which changes are recorded?

**Decision:** The events the audit record's table lists. Refreshes, reads, an authorization code
exchanged and a `client_credentials` token issued are not recorded, and a change somebody starts is
recorded when the person completes it.

**Options considered:**

- **Only the events first proposed** — sign-ins, revocations and second factors.
- **The events listed.**
- **Every token issued and refreshed beside them.**

**Rationale:**

Every event listed is one an operator may need to answer for. A refresh says nothing new about the
account, at the volume that would bury the rest; OCSF defines its ticket activities for Kerberos,
and a code exchange adds nothing to its sign-in's Logon and grant. An enrolment an administrator
starts or a link a client starts has not happened until the person finishes it, and it is the
person's act when they do.

### Is an event published after the commit, or written in its transaction?

**Decision:** An event is written in the transaction of the change it records, and leaves through
the delivery that carries a mail and a logout token.

**Options considered:**

- **Published after the commit, from buffers held in memory** — what was first designed.
- **Written in the transaction, as an item of the delivery.**
- **Read from the table by a cursor of its own and exported from there.**

**Rationale:**

A buffer in memory loses what it holds when the process is killed, and an event published after its
commit is lost with a process that dies before publishing it; no other server surveyed documents
what becomes of an event whose request is cancelled. Written in the transaction, a change that rolls
back takes its event with it and one that commits keeps it. What it costs is an insert per event on
the change's connection, and a revocation reaching many grants holds its transaction the longer for
its Logoffs, as it already does for its logout tokens.

A cursor of its own would rebuild what delivery already does: the retries, the expiry and the
sharing between instances. Every remote sink the surveyed servers feed — Auth0's log streams,
ZITADEL's and Authentik's webhooks — is fed from a durable record rather than from memory.

### Does the record point at the security context's places, or copy them?

**Decision:** It keeps its own copy of where each request came from.

**Options considered:**

- **A reference to the place the security context keeps** — what the security context first planned.
- **A copy on each event.**

**Rationale:**

The security context's places are merged per person and expire on their own retention, so a
reference would lead nowhere once a place had not been seen for a while, and would read the place as
it is now rather than as the request carried it. The record has to stand on its own until
`audit.retention` deletes it.

### How does an event say which request it came from?

**Decision:** By the trace and the span of the request, kept beside the event and exported on its
log record, read off the request the change runs under.

**Options considered:**

- **A request id and a flow session id on every event.**
- **The trace and the span, handed down from the route as parameters.**
- **The trace and the span, read off the request the change runs under**, with where it came from.

**Rationale:**

The trace and the span lead to the application's log lines for the request by OpenTelemetry's own
means, which a request id and a session id of the server's would only reproduce. A recorded change
passes through managers that have no other use for the request, and a parameter on each would say
nothing of the change; read where the event is written, a manager stays callable without a request
and records an event without them outside one.

### Is an event exported on its own, or with every event a poll took?

**Decision:** On its own: each attempt exports one event as one log record.

**Options considered:**

- **One export per poll, carrying every event it took.**
- **One export per event.**

**Rationale:**

A poll takes at most `advanced.queue.batch-size` items whatever the exports carry, so grouping them
sends no more records a second. One record the collector refuses would fail every record exported
beside it, and an export that fails leaves one item alone to be retried.

### Is the record exported through the SDK's log pipeline?

**Decision:** No. It is sent by an OTLP exporter of its own, copied from the one the SDK builds for
its logs, and reports to the collector's condition as a signal of its own.

**Options considered:**

- **Through the SDK's log pipeline**, beside the operational logs.
- **An exporter of its own, copied from the SDK's.**
- **An exporter of its own, under keys of its own.**

**Rationale:**

The SDK's pipeline drops a record under pressure, which the record cannot afford. Copied from the
SDK's exporter, the record reaches the collector the deployment names with the settings it already
wrote, and a deployment writes no key for it. The collector's answers are the SDK's to read: a
permanent refusal is retried until the item expires, and a partial success rejecting the record is
lost to the SIEM, rather than this server reading OTLP's answers itself.

### What becomes of an event queued when the export is turned off?

**Decision:** It waits, and is sent once the export is on again, or given up at its expiry. An event
written while the export is off is never sent.

**Options considered:**

- **Give up what waits when the export is turned off.**
- **Keep it, as delivery keeps the items of a destination that stops delivering.**

**Rationale:**

The copy in the SIEM is what has to be complete, and an export turned off for a moment would lose
what was waiting. What was written while it was off never entered the queue: the SIEM receives what
happened from the moment the export is on.

### Is an account's record pseudonymized when it is deleted?

**Decision:** Not by this record. The server deletes no account, and the rule is left to the change
that builds deletion.

**Options considered:**

- **Pseudonymize an account's events now**, ahead of a deletion.
- **Leave it to deletion.**

**Rationale:**

Nothing deletes an account, so nothing could trigger the rule. The change that builds deletion keeps
the account's events, records the deletion, and stops the events naming the account, so that nobody
erases their own tracks by deleting their account.

### Is a listed event OCSF, or the server's own format?

**Decision:** The server's own format, carrying OCSF's codes. An item is a summary — its type the
OCSF class and activity in lower case, its status OCSF's, its reason the event's `status_detail` —
and no code of the server's own.

**Options considered:**

- **The OCSF event as recorded.**
- **A summary carrying codes of the server's own** — `sign_in`, `grant_revocation`.
- **A summary carrying OCSF's codes.**

**Rationale:**

An administrator reading the list is not expected to know OCSF, and OCSF is not written for them,
so the event as recorded would leave the console to parse it. Codes of the server's own would be the
catalogue the record turned down, and a second spelling of each kind to keep in step with OCSF. The
summary adds a format and no vocabulary, and a console composes a row's label — a sign-in, a refused
one, a client's failed authentication — from the type, the status and what the event is about.

### Is a person in a listed event read as recorded, or as they are now?

**Decision:** As they are now. A person an event names is read from their account and embedded as a
grant embeds the person it was opened for.

**Options considered:**

- **The identifier recorded with the event.**
- **The account's identifier claims as they are now.**

**Rationale:**

The record holds one value per person, the first identifier claim the account held, without the
claim it belongs to, so every event already recorded would name a value with no claim, and a person
would have one shape here and another everywhere else on the administration surface. The cost is
that an event shows who the account is now rather than who it was: an account whose address changed
since a refused sign-in shows its new address against it.

### Does the security event collection read newest first?

**Decision:** No. Its own order is the moment an event was written, oldest first, as every
collection's is; a console reading newest first asks for `sort=-time` beside an upper bound on
`time` it fixes when the list loads.

**Options considered:**

- **Newest first as the collection's own order.**
- **Cursor paging**, which a list read from its newest end usually takes.
- **The standard's order, with the console fixing a bound.**

**Rationale:**

Newest first departs from the collection standard's rule that a new row appends at the tail, which
is what keeps a walk through the pages from shifting under its reader. The bound gives the console
the same guarantee without the departure: an event written while the administrator turns pages falls
outside it, and a refresh moves it. Cursor paging is a grammar the standard does not have, and the
console draws page numbers and a total.

### Is the security event collection read in memory, as the others are?

**Decision:** No. The database answers its criteria, its free text and its order, over columns
`audit_events` copies out of each event, in a statement reading the page and another counting the
total; only the events of the page are read whole.

**Options considered:**

- **In memory, as every other admin collection is.**
- **The time bound in the database, the rest in memory.**
- **Every criterion in the database, over columns copied out of the event.**

**Rationale:**

The other collections are read in memory because their rows stay in the thousands. The record does
not: it is written on every refused guess, and nothing limits how many a run against one account
makes, for as long as `audit.retention` keeps them. Reading it whole would cost what the record
holds rather than what the page shows, and narrowing only the time leaves "every event kept", which
the console offers, reading all of it. The JSON column is the one copy of each event, but querying
it would be spelled once per dialect, so the columns a criterion reaches are copied out of it as it
is written.

---

## A value the database cannot store

### Where is a value the database cannot store refused?

**Decision:** On its way to the driver: every statement, and every value bound to it, is checked
by the bind parameter converter of the r2dbc-proxy every connection already passes through, and one
holding a NUL character is refused before it is sent. The request it came from is answered
`400 value.invalid_character`.

**Options considered:**

- **A check per parameter**, where each value is read.
- **At the edge of the request**: a filter over the query, the form and the path, and a JSON
  deserializer for the strings of a body.
- **After the database refused it**, mapping PostgreSQL's SQLSTATE to a `400`.
- **On its way to the driver.**

**Rationale:**

A check per parameter has to be written again for every parameter that reaches a query, and the one
nobody wrote is a `500`; the ones written found a search, a token request's code and a flow's return
state only after the fact. The edge sees every value a caller sends, but it has to read a body the
framework has not read yet, and it refuses values that never reach the database — the `state` of a
logout is only sent back — so a logout would be refused and its grant left live, and the authorize
endpoint, whose refusal RFC 6749 hands back through the redirect URI, would need an exemption.
Mapping PostgreSQL's refusal leaves H2 storing what PostgreSQL refuses, so a caller is answered
differently by the two dialects. The driver sees exactly the values that are stored or compared,
on both dialects, whichever repository and whichever caller sent them. A value the server read from
a provider rather than from the caller is answered the same way, as a request that cannot be served.

---

## Code layout

### Is the code sliced by feature, or by layer and then by concept?

**Decision:** By layer, then by concept inside each layer, named in every layer as `business` names
it: `business.claim`, `config.claim`, `data.claim`, `api.admin.claim`. `api` is laid out by surface
first, and a surface whose routes are about the concepts of `business` then by concept. No package
is named for a role: a concept's package keeps its managers, models and mappers together, in
`business` as in every other layer.

**Options considered:**

- **A package per feature**, holding its controllers, managers and entities together.
- **The concept at the top of the tree, with the layers under it** — `claim.api`, `claim.business`,
  `claim.data`.
- **Grouping `business` by the audience that calls it.**
- **`business` by role, then by concept** — `business.manager.scope`, `business.model.scope`.
- **`config` and `data` by role** — `config.properties`, `data.model`, `data.repository` — the
  layout they had.
- **Role packages inside a concept's package of `config`, `data` or `api`, or of a step of the
  flow.**
- **A concept of `business` holding a package per role** — `business.scope.manager`,
  `business.scope.model` — the layout it had.
- **Every concept of `business` keeping its classes together**, as a step of the flow does.
- **A package per concept on a protocol surface too.**
- **A configuration domain's package named after its key** — `config.claims`.
- **By layer, then by concept.**

**Rationale:**

A feature slice would spread the admin surface over a dozen packages, and the parts most likely to
change — the flow engine and token issuance — would cut across slices exactly as they cut across
packages today. The concept at the top of the tree fails the same way, and also spreads each surface
and its gate over a package per concept, which [one tree per
surface](../standards/code-organization-standard.md#the-top-of-the-tree) exists to keep in one
place; with the layer no longer the first segment of an import, the dependency rules would need a
test before a reader could trust them. Grouping `business` by audience fails on its first manager:
`ConsentManager` is called from the admin surface, the client surface, the token refresh and the
authorization flow, and [the split stops at `api`](architecture.md#the-split-stops-at-api) because a
second copy of the domain would drift.

Inside each layer, the concept comes before the role because a change to a concept touches its
classes of every role together, and so does a reader following one: a setting changes a domain's
properties, parser, validator, factory and model, a column a table's entity, repository and each
dialect's implementation. The role first scattered them over up to five trees, and a table a step
owned repeated the step's package under each of four, one class to a folder. A class's suffix
already names its role, so inside a concept's package, in any layer, a package per role would hold
one or two classes and part them from what they work with — the cost [`platform`
dropped](#is-a-package-of-platform-laid-out-as-a-concept-of-business) for the same reason.

`business` keeps no role package either. [`config` may import the models of `business` and nothing
else of it](../standards/general-code-standard.md#dependency-rules), and a `model` package once let
that rule be read off the package; it is read off the class instead, since a model is no bean, so
the breach is an import of a `…Manager` or a `…Mapper`, which review catches as it catches any other
import. A protocol surface's routes are the endpoints its specification names, each reaching several
concepts, so a package per concept would put each endpoint in one of them by a guess a reader has to
repeat. A domain's package named after its key would sit beside `business.claim` under another name,
and a reader would translate between the two.

### Where do the OpenAPI document and Swagger UI go?

**Decision:** In a package of their own, `api.openapi`, while the admin console's controller joins
`api.admin`. The definition of the document stays at the root of `api`.

**Options considered:**

- **Beside the admin console** — the layout they had, as `api.operator.console`.
- **In a package of their own.**

**Rationale:**

The OpenAPI document describes every surface to whoever integrates against it, as the discovery
document describes the protocol's, and Swagger UI is that document rendered; an operator reads them
no more than a client's developer does. The admin console is the admin surface's own client, so a
reader changing what an operator sees opens one package for both. The definition of the document
declares the security schemes every surface's routes reference, so it is shared by every surface and
stays where [the code organization standard](../standards/code-organization-standard.md#api)
puts what they share.

### Are the surfaces of `api` grouped by audience, and do they sit under `api`?

**Decision:** Neither grouped nor lifted: each surface has a package at the root of `api`, named for
the surface — `api.oauth2`, `api.client`, `api.flow`, `api.admin`.

**Options considered:**

- **A package per audience grouping its surfaces** — `api.protocol`, `api.application`,
  `api.operator` — the layout they had.
- **A top-level package per surface or per audience**, beside `business`.
- **A package per surface at the root of `api`.**

**Rationale:**

A surface is what a route is gated by, what [a standard](../standards/collection-standard.md) is
scoped to and what a reader opens, and its name already says who calls it. A package per audience
held one to three surfaces, added a segment to every import and a level to every path, and told the
reader nothing the [table of surfaces](architecture.md#surfaces) does not; `admin` was the
operator's alone, and `flow` sat outside every group. At the top of the tree, every standard scoped
to `api/**` would list a path per surface, the rule that the HTTP boundary never imports `data`
would be stated once per surface, and the top level would mix the edge with the domain. Under `api`
the layer rule stays one rule, and the surfaces are the first thing `api` shows.

### Does a layer keep the filters and the database wiring it rests on, or does `platform`?

**Decision:** `platform`. `api` keeps the routes, resources and mappers of its surfaces, and `data`
the entities, the repositories and what they use. The CORS filters are `platform.cors`, the filter
reading where a request came from is `platform.telemetry`, and the dialect's condition and
datasource, the migrations' runner and the connection's monitoring are `platform.database`.

**Options considered:**

- **Each in the layer it serves** — `api.filter`, `data.postgresql`, `data.h2` and `data.migration`,
  the layout they had.
- **In `platform`.**

**Rationale:**

A filter answers before a route is chosen, and a datasource, a migration and a monitored connection
exist before any repository runs. None of them is about a surface's routes or a table's rows, and
no audience sees one, which is the test [a mechanism no audience
sees](architecture.md#a-mechanism-no-audience-sees) applies. Left in the layer, they sat beside the
classes a reader opens to change a route or a column, and a reader looking for how the server
connects or what every request passes had a layer to search rather than a package to open. What it
costs is a written exception: the CORS filters read the surface prefixes of `api` and the
configured flows' model, and the filter observing a request calls `SecurityContextUtil`, so [the
dependency rules](../standards/general-code-standard.md#dependency-rules) name both.

### Does a mail sit in a package of its own, or beside the use case that sends it?

**Decision:** Beside the use case. A mail's sender sits in the package of the concept
sending it, beside the interface it implements, and the brand a mail is drawn in in
`business.branding`. What queues, draws and delivers a mail is `platform.mail`.

**Options considered:**

- **A top-level `mail` package**, a subject of its own beside `business` — the layout it had.
- **All of it in `platform.mail`.**
- **The senders beside their use cases, the mechanism in `platform.mail`.**

**Rationale:**

A mail's sender reads the concept that sends it — a validation code, a reset's expiry — and changes
with it, so it sits where a reader changing that use case already is. The queue, the templates, the
deliverer and the reading of a failed attempt know no account and would work under another product,
which is the test [a mechanism no audience
sees](architecture.md#a-mechanism-no-audience-sees) applies; in a package of their own beside
`business`, they had a layer of role packages for one mechanism. All of it in `platform` would have
`platform` import the concepts it sends for. The brand is read through `MailBrandSource`, which
`platform.mail` declares and `business.branding` implements, so the mechanism names no concept.

### Does `OAuth2Exception` move into `business`, to end the carve-out?

**Decision:** No. It stays in `api.exception`, and [the
carve-out](../standards/exception-code-standard.md#the-oauth2-carve-out) with it.

**Options considered:**

- **Moving it into `business`.**
- **Keeping it in `api`.**

**Rationale:**

It carries an HTTP status and the access token scheme, so `business` would have to import
`security` and Micronaut's HTTP types to hold it. That is a wider breach than the carve-out it
would remove.

### Is `platform` a Gradle module, or a package?

**Decision:** A package, held by its row in [the dependency
rules](../standards/general-code-standard.md#dependency-rules).

**Options considered:**

- **A Gradle module**, which the compiler would hold to its dependencies.
- **Moving `platform`'s tables into it**, entities, repositories and migrations included.
- **A package.**

**Rationale:**

Kotlin keeps a sealed type's subtypes in one module, and `Condition`, `LockKey` and `LeasedJob` are
read on both sides of the boundary. Each module also needs its own annotation processing and its
own native-image resource metadata, and the one set of migrations would have to span modules. Its
tables stay in `data` for the same last reason: [a schema is one set of
migrations](architecture.md#one-schema-more-than-one-database). For one deployable, a package
boundary held by its dependency rule is enough.

### Where does a scheduled job go?

**Decision:** Every job is in `cron`, a job keeping a mechanism of `platform` running included —
`RenewJobLeaseCron`, `RenewQueueItemLeaseCron` and `MonitorConditionsCron` sit beside the sweeps.

**Options considered:**

- **Every job in `cron`.**
- **Every job in `platform`.**
- **Each job beside the cleaner it calls.**
- **Beside the mechanism it keeps alive, or in `cron`** — the layout the jobs of `platform` had.

**Rationale:**

A job is to the scheduler what a controller is to HTTP, which is why `cron` has its own row in [the
general standard's table](../standards/general-code-standard.md#what-a-feature-is-made-of), and
`platform`'s routes are already controllers in `api` rather than classes of the mechanism they
reach. A job beside its mechanism held while one job kept one mechanism running, and broke on the
first that did not: `MonitorConditionsCron` hands what the console's appender in `platform.log`
dropped to the conditions in `platform.health`, and belongs to neither. In `cron`, a job reaching
two mechanisms imports both without making either import the other, and every schedule the server
runs is read in one package.

### Is there a port per repository, or a use-case layer between the controllers and the managers?

**Decision:** Neither.

**Options considered:**

- **A port per persistence dependency**, the repository behind an interface `business` declares.
- **A use-case layer** between the controllers and the managers.
- **Managers depending on the repositories.**

**Rationale:**

A Micronaut Data repository is already the interface a manager depends on. The transaction
boundaries — the inner transaction of a code exchange, a lock held to the commit, a lease taken
outside any transaction — sit below a use case, so a layer above the managers would bring today's
managers back under another name.

### Is a package of `platform` laid out as a concept of `business`?

**Decision:** No. A package of `platform` is flat, every class at its root whatever its role.

**Options considered:**

- **As a concept of `business`**, with a `manager`, a `model` and a `mapper` package — the layout
  `platform` had.
- **Flat.**

**Rationale:**

The role packages assume a concept made of use cases over a model, and a mechanism mostly is not.
What it holds is largely what the framework calls — a logback appender, an SDK customizer, a health
indicator, a bean factory — which played no role and sat at the root anyway, while
the role packages held one or two classes each, parted from what they worked with: telemetry's
instruments were in a `manager` package though none is a use case or a transaction boundary. A
mechanism is small enough to read at a glance without them. What does play a role of `business`, as
`QueueManager` and `QueueItemMapper` do, is still held to [the `business` layer
standard](../standards/business-layer-code-standard.md)'s rules for it.

### Do the conditions, the log and what is exported share one package of `platform`?

**Decision:** No. Each is a package of its own — `platform.health`, `platform.log` and
`platform.telemetry` — and holds what the framework calls to put it in place, the SDK's wiring
included.

**Options considered:**

- **One `platform.monitoring`**, with what is exported under it — the layout it had.
- **The framework wiring in `platform.server`.**
- **A package per mechanism.**

**Rationale:**

They are read by different people and change for different reasons: the conditions are what
`/health` and the ERROR an operator watches answer, the log what the console writes, and telemetry
what a collector receives. Under one package, telemetry was a subpackage beside a root holding the
other two, and `monitoring` named none of them. They do report to one another — the collector's
exports and the console's queue each have a condition — so the three import each other, which
[their rows in the dependency rules](../standards/general-code-standard.md#dependency-rules) state.
Wiring in `platform.server` would give it a piece of every mechanism, and a reader changing how one
is exported would have two trees to open.

---

← [How the system works](index.md)
