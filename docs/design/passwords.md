# Passwords

A password is one credential an account may hold, and the only one the person chooses themselves
rather than being issued. This document covers the form a password is compared in, what a chosen
password is held to, where that is checked and where it is not, and how a person who forgot theirs
resets it from the sign-in step. How a password checked at sign-in becomes an authentication, and
what the tokens it leads to carry, is [security](security.md); the steps a person goes through are
[the interactive flow](interactive-flow.md).

## Two spellings of one text are one password

**Every password the server hashes or checks is first put into Unicode Normalization Form C
(NFC).** Unicode spells many letters two ways — `é` is one code point, U+00E9, or an `e` followed by
the combining accent U+0301 — and a keyboard, an input method or a paste picks one without the
person knowing which. Sign-up, [the reset's choice step](#a-forgotten-password) and sign-in,
re-authentication included, each normalise the password before hashing it, as [NIST SP
800-63B](https://pages.nist.gov/800-63-4/sp800-63b.html) (rev. 4, §3.1.1.2) asks, so a person who
signed up from one device signs in from another whatever spelling each sends. A password of ASCII
alone is already in NFC, and unchanged.

**Normalisation is always on, and no key turns it off.** Nothing imports password hashes from
another system, so no deployment holds a hash that only the unnormalised password would match.
[The design FAQ](design-faq.md#is-a-password-normalised-before-it-is-hashed-and-to-which-form)
holds the shapes that lost.

**The form is canonical composition, and never compatibility composition.** NFKC would also merge
characters that are only alike — a full-width `Ｃ` with `C`, the ligature `ﬁ` with `fi`, a
superscript `²` with `2` — which a person may have chosen as distinct. NIST names NFC, and so does
[RFC 8265](https://www.rfc-editor.org/rfc/rfc8265#section-4.2)'s OpaqueString profile for
passwords.

**A password holding a surrogate that is not half of a pair is refused where it is chosen**, with
`flow.password.unpaired_surrogate` at sign-up and at the reset's choice step alike, and the person
stays on the step. Such a string is no Unicode text, so it has no normal form, and a JDK encoder
left to its default puts U+FFFD in its place: hashed through one, every password differing from it
only there would match one stored hash. No keyboard produces one; it reaches the server only as a
JSON escape such as `\ud800`.

**A password holding a code point the server's Unicode version leaves unassigned is refused where
it is chosen**, with `flow.password.unassigned_code_point` at sign-up and at the reset's choice step
alike, and the person stays on the step. The normalisation NIST names is UAX #15's [process for
stabilized
strings](https://www.unicode.org/reports/tr15/#Normalization_Process_for_Stabilized_Strings),
which aborts on such a code point: a later Unicode version can assign it as a combining mark that
NFC reorders or composes with its neighbour, and a password stored today would stop matching its own
hash once the server runs on that version. The version is the one the server's runtime carries, so
a character newer than it — a recent emoji, most likely — is refused until the server runs on a
version assigning it.

**A password holding more than 30 combining marks in a row is refused where it is chosen**, with
`flow.password.too_many_combining_marks` at both steps. NFC reorders a run of marks at a cost that
grows with the square of its length, so without a limit one request would hold a thread for as long
as its sender chose. Thirty is the limit UAX #15 sets on [a stream-safe
text](https://www.unicode.org/reports/tr15/#Stream_Safe_Text_Format), and no writing system stacks
that many on one letter.

**At sign-in, a password refused for any of these reasons matches nothing, whatever the account
stores**, and is answered `flow.password.sign_in.invalid`, as [every other
miss is](telemetry.md#what-an-authorization-server-counts): the normalisation stops before there is
anything to hash.

## What a chosen password is held to

**A password a person chooses is held to a minimum length, and to a maximum where the deployment
sets one.** A deployment declares both under `auth.by-password`, and one set holds for every
audience and every client: an account signs in with one password wherever it signs in, so a rule
set per audience or per client would refuse in one what another accepted for the same account. The
rules follow [NIST SP 800-63B](https://pages.nist.gov/800-63-4/sp800-63b.html) (rev. 4, §3.1.1.2),
which sets a floor on length and forbids composition rules: requiring a digit or a capital leads
people to `Password1!`, and buys less than a few more characters do. [The design
FAQ](design-faq.md#what-is-a-chosen-password-held-to) holds the shapes that lost.

**The minimum is always in force, and the maximum is off unless a deployment sets one.** Without
one, what a password holds is bounded by [the size of a
request](../standards/api-standard.md#verbs-and-status-codes). A password longer than the maximum is
refused rather than cut, so nobody is signed up with a password other than the one they typed. A
length counts Unicode code points, as NIST has it, and counts them in [the normal
form](#two-spellings-of-one-text-are-one-password), since that is the password stored: 😀 counts
once though it takes two UTF-16 units, an `e` typed with a combining accent counts once, as the `é`
it composes into, and a letter followed by an accent it has no composed form with counts twice.

**The minimum ships in the `default` environment, and the comment on the key says why it is the
value it is.** It is required, as [every shipped default
is](../standards/config-layer-code-standard.md#where-a-default-lives), so a deployment running
without that environment writes `min-length` itself, whether it signs people in with a password or
not, and is refused readiness until it does.

**The rules hold where a password is chosen, and nowhere else.** Sign-up and [the reset's choice
step](#a-forgotten-password) check them; signing in does not. A password already stored keeps
signing in after a deployment tightens its rules, since refusing it there would lock out a person
who did nothing.

**A blank password is refused at both steps, before anything else is asked of it.** A password
absent, empty or of nothing but whitespace is `flow.password.sign_up.missing_password` at sign-up
and `flow.password.reset.missing_password` at the reset. Sign-in refuses a blank password before
looking up an account, so one accepted at sign-up would make an account whose password can never
sign it in. Refusing whitespace alone departs from NIST, which says a verifier should accept the
space character, for that reason. A blank password is blank in either form, so the check reads the
one typed.

**The password's own checks run in one order at both steps**: a blank password, an unpaired
surrogate, an unassigned code point, too many combining marks in a row, and the length rules.

**A sign-up breaking several refusals is answered with the first of them**, in this order: an
identifier value its claim refuses, a sign-up the audience does not allow, a missing identifier
claim, the password's own checks, and a taken identifier. The password's checks come before the
identifier is looked up, so a refused password says nothing of which accounts exist. A post
repeated on a session that has already signed up creates nothing, and is answered before any of
them but the first, which is asked as the request is read.

**A password the rules refuse is answered under the code of the rule it broke, and the person stays
on the step.** `flow.password.too_short` and `flow.password.too_long` are the same at sign-up and at
the reset, and recoverable, as [the exception
standard](../standards/exception-code-standard.md#the-question-that-tells-the-business-failures-apart)
has it for something the caller can send differently. Both steps publish the rules in force as
`password_rules`, [as codes a page words](interactive-flow.md#writing-a-page-endpoint), so a page
can check a password before it is sent, putting it into NFC first; the sign-in step publishes none,
since a page holding a sign-in password to them would refuse one the server still accepts.

## A forgotten password

**A person who forgets their password resets it from the sign-in step, and comes out signed in.**
They type the identifier they sign in with, then the code mailed to the account's proven address,
then a new password, and the authorization they came from carries on to its code as after a
password sign-in. The client sees nothing new. The reset is the `PASSWORD_RESET` gate, put in front
of the authorization when the person asks for it, since a choice a person makes is neither the
session nor the configuration — see [the interactive
flow](interactive-flow.md#what-this-document-does-not-settle). A flow offers it when it names its
three reset pages, this server can send mail and a person may sign in with a password at all, and
its sign-in step then carries the link to the first. [The design
FAQ](design-faq.md#is-a-password-reset-a-flow-of-its-own) holds the shapes that lost.

**Every identifier is answered alike.** Whatever was typed, the person reaches the code page, and a
code typed for an identifier no code went to is refused as a wrong one is, under
`flow.password.reset.invalid_code`; how soon another may be asked for counts from the request,
whatever it sent. The same wait holds an identifier typed again on the first page, or a script
asking in a loop would mail any address at the rate it asks: asked too soon, nothing is sent, and
an identifier other than the last is kept for the resend. What differs is only what reaches an
inbox:

| The identifier typed is | What is sent |
| --- | --- |
| an enabled account whose email address is proven and which holds a password | a code, to that address |
| an enabled account whose email address is proven and which holds no password | a notice there, naming the providers it signs in with |
| an email address no account uses | a notice to that address, saying none does |
| anything else | nothing |

**The page says nothing about which accounts exist, and the address typed learns what the page does
not.** A person who mistyped, or signed up with another address, is told at once and only through
the inbox they typed. That opens no door already shut: a sign-up with email validation sends a code
to any address anyone types. [The design
FAQ](design-faq.md#what-does-a-reset-answer-for-an-identifier-no-account-holds) weighs the answers
that lost.

**A code goes only to an address the account has proven, by email, and is typed in the flow.** An
unproven address may be a typo, and a code sent there hands the account to whoever owns it. A code
rather than a link keeps the proof in the browser holding the flow's signed state. It is a
validation code, so `advanced.validation-code` sets its length, its lifetime and how soon another
may be asked for, and one asked for again leaves the earlier one good, [as a claim's
does](claims.md#a-value-and-what-is-known-about-it).

**A reset replaces a password, and gives none to an account that has none.** An account created
through a provider is told it signs in there: a password minted for it would be a durable
credential, which is what linking a provider is gated behind re-authentication for. A disabled
account is sent nothing, as a password sign-in refuses one.

**The code proves the account as a password does.** It establishes the session's user, marks the
place the request came from as one a credential was proven at, and is the moment
[`auth_time`](security.md#when-the-person-authenticated) states. A second factor the account is
enrolled in still follows: the code proves the person reads the inbox, and skipping the factor would
make the inbox enough for both.

**What a reset changes is applied as the session completes, and not before.** The new password
replaces every one the account holds, expired or not, the grants those opened are
[revoked](grants.md#how-a-revocation-reaches-a-grant), and once that has committed the account's
proven address is told its password changed — the one way a person learns of a reset they did not
make. A session abandoned or failed after the code, a second factor not passed, leaves the account
as it was, and sends nothing. The replacement is serialised on the account, so two resets
completing at once leave one password rather than both.

**A reset the person goes back out of is withdrawn, and keeps its wait.** Going back from the new
password page, or from the first page once an identifier was typed, [takes the reset's steps
out](interactive-flow.md#going-back-to-the-page-before): the account its code proved and the
password chosen are dropped, and nothing of it is applied. How soon another code may be asked for
still counts from the last request in the session, whatever it sent, so going back and asking again
in a loop mails no more than asking again on the first page does. The identifier typed and the
account the code went to are kept with that wait, so the same identifier typed again within it
leads back to the code page: a code not yet typed still proves the account there, and one that
proved it already proves nothing again.

## What implements it

**`PasswordManager.hashPassword` is how a chosen password reaches storage, and `PasswordRule` is
what the rules are.** It refuses a blank password under the code of the step choosing it, puts the
rest into NFC, holds that form to the rules and hashes it, so no step stores a password it did not
check. `findMatchingPasswordIdOrNull` compares the same form at sign-in. `NormalizedPassword` is
that form, and the rules, the comparison and the hash take nothing else, so a password that skipped
normalisation reaches none of them. Sign-up
hashes before it looks the identifier up, so a taken identifier takes as long to answer as a free
one. The configuration builds the list of rules once, in the order a password is checked against it.

**`PasswordResetInteractiveFlowStepManager` decides what each identifier is sent, and
`PasswordResetChoiceInteractiveFlowStepHandler` applies the reset.** The new password waits, hashed,
on the session's own reset record until then, and the mails go through `PasswordResetMessageSender`,
which `PasswordResetMailSender` implements beside it.

## What this document does not settle

**It does not limit password attempts.** Nothing limits how many times any credential may be tried,
a password included, and [security](security.md#what-this-document-does-not-settle) holds that gap
for all of them.

**It does not check a chosen password against breached or common passwords.** NIST asks a verifier
to, and [the rules](#what-a-chosen-password-is-held-to) hold a password to its length alone.

**It does not apply RFC 8265's other rules for passwords.** A space other than U+0020 is not mapped
to it, and a control character is not refused: [the normal
form](#two-spellings-of-one-text-are-one-password) is the only thing done to a password before it is
hashed.

**It does not publish the server's Unicode version.** A page checking a password before sending it
cannot tell which code points the server leaves unassigned, and learns of one from the refusal.

**It does not record the form a stored password was hashed in, nor rehash one at sign-in.** Every
password is hashed in NFC, and nothing released holds one hashed otherwise.

**It does not force the change of a password known to be compromised.** Nothing marks a password
that way, and a person whose password leaked replaces it through [a reset](#a-forgotten-password)
only if they think to.

**It does not change a password a person still knows, and no administrator resets one.** A password
changes only through [a reset](#a-forgotten-password), which proves the account through its inbox
rather than through the password it replaces. A signed-in person changing theirs would be a flow
gated by re-authentication, and an administrator starting a reset a surface of its own; neither is
built.

---

← [How the system works](index.md)
