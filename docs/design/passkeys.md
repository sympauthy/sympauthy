# Passkeys

A passkey is a WebAuthn credential a person's device keeps and unlocks with a fingerprint, their
face or a PIN. Here it is two things at once: a second factor an account enrolls beside TOTP, and a
way to sign in with nothing typed. This document covers what a deployment turns on, where a person
enrolls one and uses it, what makes a ceremony acceptable, and what removing one does. Where the
second factor sits among the steps of a flow is [the interactive
flow](interactive-flow.md#the-roles-a-step-plays)'s, and what a password is,
[passwords](passwords.md).

## What a deployment turns on

**`mfa.passkey.enabled` puts a passkey among the second factors and on the sign-in page.** It is off
by default, so a deployment that writes nothing sees nothing change. `mfa.required` may then be
satisfied by a passkey alone, and is refused only where neither TOTP nor passkeys are enabled.

**A passkey is created for one domain, `mfa.passkey.rp-id`, and is used only from a page on it or
under it.** It defaults to the host of `urls.root`. A browser refuses a ceremony from any other
page, so a configured flow whose sign-in page or passkey pages sit outside that domain is refused at
startup, the bundled flow included, rather than shipped with a page no passkey could ever be used
from. One domain for every flow is also what lets a passkey created through one flow sign in
through another.

**Turning passkeys off keeps them and accepts none.** A passkey presented while they are off is
refused with `flow.passkey.disabled`, and an account whose only second factor is a passkey counts as
enrolled in none, as an account holding TOTP does while TOTP is off. Turning passkeys back on makes
every stored one usable again.

## Where a person enrolls one

**A passkey is enrolled where a second factor is chosen: right after a sign-up, and where
`mfa.required` asks an account enrolled in nothing to enroll one.** The person has just proven a
credential of the account in the same session, which is what entitles a browser to be handed a
credential that also signs in. [The interactive
flow](interactive-flow.md#a-second-factor-may-be-enrolled-twice) holds how the choice of a method is
offered, and the second choice offered once one is enrolled.

**An enrollment a client or an administrator starts offers TOTP alone.** That flow confirms the
person meant to start it and proves nothing about who drives the browser, which a second factor can
afford because it only adds a factor; a passkey signs in, and minting one there would hand a sign-in
credential to a browser nobody proved. Such a start is refused while TOTP is off, whatever passkeys
are set to. [The design
FAQ](design-faq.md#may-an-enrollment-a-client-or-an-administrator-starts-offer-a-passkey) holds the
gated enrollment that would lift this.

**The authenticator names the passkey as the TOTP enrollment names its authenticator entry**: this
server by the host of `auth.issuer`, the account by the first value it holds among
`auth.identifier-claims`, falling back to its id. The account itself is handed to the authenticator
as the bytes of its id, which name nobody outside this server.

**A passkey is created discoverable, with ES256, EdDSA or RS256.** Discoverable is what lets the
browser offer it before anything is typed, and the three algorithms are the ones platform
authenticators register with. A registration that does not verify is refused with
`flow.passkey.enrollment.invalid`, and the person stays on the page to try again.

## Signing in with one

**The sign-in page offers the passkeys the browser holds for this server before an identifier is
typed.** The passkey names its account, so the person types nothing, and the page asks for no
identifier first because asking for one account's passkeys would say which accounts exist — the
rule [the reset](passwords.md#a-forgotten-password) follows. Every refusal answers
`flow.passkey.sign_in.invalid` alike, a passkey of an account that is not enabled included.

**Unlocking a passkey proves the credential and the second factor at once.** A passkey requiring
user verification is already two factors, the device held and the gesture unlocking it, so no
challenge follows it even where the account also holds TOTP and `mfa.required` is true. A code after
it would be the friction passkeys exist to remove. [The design
FAQ](design-faq.md#is-a-passkey-sign-in-followed-by-a-second-factor) holds the shapes that lost.

**The moment it verified is when the person authenticated**, the `auth_time` every token under the
grant states, as for [every other credential](security.md#when-the-person-authenticated). The grant
records the passkey, as it records a password.

**A re-authentication accepts the account's passkey, and only its passkeys are asked for.** A
passkey of another account that verified is refused with `flow.reauthentication.wrong_account`, as
another account's correct password is, and a passkey there passes the fresh second factor too, so a
re-authentication with one is as strong as the account's own sign-in.

**After a password or provider sign-in, a passkey answers the second factor as a TOTP code does.**
The challenge asks for the passkeys of the session's account alone, and refuses any other answer
with `flow.passkey.challenge.invalid`. The grant then records the password or nothing, never the
passkey that answered its second factor.

## What makes a ceremony acceptable

**Every ceremony requires user verification.** A registration and an assertion made without it are
refused wherever a passkey is used — at sign-in, at the challenge and at a re-authentication —
because passing the second factor rests on that verification.

**A WebAuthn challenge belongs to the session that issued it.** It is issued on the first page that
needs one and answered again on every load, a reload and a second tab included, until a ceremony
with it verifies or the session ends: a new one on every load would refuse the passkey a first tab
was about to use, with nothing saying why. This is how [a TOTP secret waiting to be
confirmed](interactive-flow.md#the-session) is kept, and for the same reason. One challenge serves
every ceremony of a session, since what the browser signs says whether it registered or
authenticated.

**A ceremony is accepted only from the pages of the configured flow serving the session.** That is
narrower than [the flow surface](security.md#the-flow-surface), which takes calls from the pages of
every configured flow.

**Attestation is not verified, and the signature counter is not checked.** The server asks for no
attestation and trusts no authenticator more than another, and a synced passkey reports a counter of
0 on every use, so a counter that does not increase says nothing about it.

## Removing one

**An administrator lists and removes an account's passkeys beside its TOTP enrollment**, whatever
`mfa.passkey.enabled` says. A person removing their own is not built.

**Removing a passkey revokes the grants it opened, and no other**, as [the
grants](grants.md#how-a-revocation-reaches-a-grant) hold: a person whose device was lost has it
removed so that whoever holds it is signed out.

**Enrolling, removing, signing in with and refusing a passkey are recorded** as [the audit
record](audit.md#which-events-are-recorded) describes, each carrying a WebAuthn factor, and each
enrollment and removal is told to a client's risk platform as [a
`credential-change`](shared-signals.md#which-events-exist-and-who-hears-of-each).

## What implements it

**`PasskeyManager` verifies every ceremony, through [webauthn4j](technology.md#webauthn4j), and
answers for the passkeys of a committed account.** A row keeps the credential id the browser names
the passkey by and the attested credential data holding its public key, and it carries the session
id a sign-up's rows carry until [the account is promoted](provisional-user.md), which
`ProvisionalAccountManager` clears or deletes along with the account's other rows. `PasskeyManager`
also removes a passkey with the grants it opened.

**`InteractiveFlowSessionPasskeyManager` holds what a session's ceremonies share**: the challenge in
`interactive_flow_session_passkey_challenge`, the options a page hands the browser, and the origins
a ceremony is accepted from. The options and the answers travel in the JSON WebAuthn serializes
them as rather than in this API's own spelling, so a page hands them to the browser untouched — [the
design FAQ](design-faq.md#is-the-json-of-a-webauthn-ceremony-spelled-as-this-api-spells-its-own)
holds why.

**The steps are `PASSKEY_ENROLLMENT` and `PASSKEY_CHALLENGE`, and a passkey signing in is a
`VerifiedCredential`** applied as a password is, through [the credential
dispatch](interactive-flow.md#a-credential-is-applied-beside-the-handler).

## What this document does not settle

**It does not create an account with a passkey alone.** A person losing the device would have no way
back, since [a reset gives no account its first
credential](design-faq.md#does-a-reset-give-an-account-created-through-a-provider-its-first-password);
it waits for recovery to be designed.

**It does not let a person list, name or remove their own passkeys**, and it does not offer a
passkey right after a password sign-in. Each is work of its own.

**It does not publish `amr` or `acr`**, so a client cannot tell a passkey sign-in apart: this server
publishes no vocabulary of authentication strengths.

**It does not serve sign-in pages on several domains.** WebAuthn's related origins and
`/.well-known/webauthn` are not built, so every page a passkey is used from sits under one domain.

**It does not verify attestation or limit which authenticators may register**, and it does not limit
passkey attempts, which [the security document](security.md#what-this-document-does-not-settle)
leaves open for every credential.

**It does not set a passkey policy per client or per audience.** MFA policy is global.

---

← [How the system works](index.md)
