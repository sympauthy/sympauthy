# The provisional user

A flow is many requests, and signing up with a third-party provider leaves the server entirely and
comes back. No database transaction can span that, so the account, its password, its claims, its
provider links and its second factor are written as the person goes — before consent, before claim
validation, before MFA. Someone who walks away halfway leaves a real account behind that passed
none of it.

This document is what holds that back: how a row a sign-up writes is kept from counting, what
makes it count, what discards it when the person goes back past the sign-up, and what collects it
when nothing ever does. The session the work hangs off is
[the interactive flow](interactive-flow.md), and the engine completing one is what promotes
whatever it signed up.

## A row that does not count yet

**A row a sign-up writes carries the id of the session writing it, and does not count until the
session completes.** Every table an account is made of carries a nullable `session_id`, and
`SessionScoped` is the interface each of them implements, so its implementations are the tables that
carry it. On success the column is cleared
— one transaction, every table — and on abandonment the rows are collected with the session. It is
a long-running transaction emulated with a tombstone and compensating cleanup, which is what one
does when a real transaction cannot span the work.

**A row is provisional exactly when its user is.** Every row an account owns takes its session id
from the account rather than from the session the request happens to be serving, so a committed
account cannot grow a provisional row and a provisional account cannot grow a committed one. Nothing
at a call site decides it.

**Only a query that reaches an account without holding its id excludes the provisional ones.** That
invariant is what makes the rest of the reads safe as they are: a read keyed by a user id is already
exactly as visible as its user. The queries that do filter are the ones that could hand a caller an
account the server has not finished creating — the user collections, the identifier-claim lookups,
the provider-subject lookup, and the readers taking an id from outside. The flow reads its own
account through the session manager, the one reader entitled to a provisional one.

## Becoming an account

Promotion is the transaction that turns a provisional account into a real one. Most of what follows
is about the part it cannot settle alone: which of several sign-ups racing for the same identifier
gets to keep it.

### When uniqueness is settled

**The identifier uniqueness of an account being signed up is settled when it is promoted, not when
it is written.** Nothing in the schema enforces it — what that uniqueness is, and why it spans every
configured identifier claim rather than each one in turn, is
[its own document](identifier-claims.md#one-value-one-account) — and the check at sign-up sees
committed rows only. Two sign-ups may therefore hold one email address
at the same time, and neither blocks the other, which is what stops an abandoned flow squatting an
address until the cleaner runs. The check runs again inside the promotion, and the first flow to
complete wins; the second fails non-recoverably, because at that point every step has settled
and no page is left to retry.

**What makes the first of them the only one is a lock over the values themselves.** The promotion
names every identifier value and every provider subject it is about to make committed as a
[named lock](../standards/locking-standard.md), holds them across its re-check and its writes, and
so answers against what the winner committed rather than against the rows it read before the winner
existed. Both halves are serialised on every dialect; the unique index PostgreSQL carries over a
provider subject is a backstop behind the lock rather than the rule, since H2 spells no partial
index and a partial index is what two provisional links sharing a subject requires.

### What else takes the same key

**A promotion is not the only writer of those keys.** A value or a subject it is about to make
committed may be taken meanwhile by something that is not a sign-up at all, and none of those
writers holds a row the others could have waited on. The key is what puts them in order: whoever
arrives second waits, reads again what the first committed, and is refused against that rather than
against the rows it saw before the first existed. Which writers take `LockKey.IdentifierValue` and
`LockKey.ProviderSubject` is the sealed type's KDoc to say — [the locking
standard](../standards/locking-standard.md) makes that list the authority, and a writer is added
there rather than here.

**A write to an account that is still provisional takes no key and checks nothing.** Its identifier
is not one yet, and this is where it becomes one: locking there would serialise sign-ups against
each other, which is the thing the provisional row exists to avoid, and it would put a second lock
in transactions that already hold one.

**The loser of one of these races is answered where it can still act on it.** A promotion that finds
a value or a subject taken fails non-recoverably: every step has settled, and no page is left
for the person to retry. A writer that loses earlier in a flow still has one, and is answered
recoverably where going through that step again reaches the outcome the person came for. Which
failure each of them raises is written at the writer.

### What the completion transaction commits

**Promotion is the first thing the completion transaction does, and its locks outlive it.** They are
held until that transaction commits, terminal effects included, so no terminal effect may wait on
anything outside the database while it is applied — a flow whose identity hashes to the same stripe
would wait as long, under [the rule against holding a lock across
I/O](../standards/locking-standard.md). What an effect has to ask elsewhere, it asks before the
transaction opens: the OAuth2 effect decides its scopes there, the client's authorization webhook
included.

**The promotion names the account's own key beside its identities, so the rest of the transaction
writes under it.** A consent or a grant written after it is written under `LockKey.User`, and [a
transaction makes one lock call](../standards/locking-standard.md#the-named-lock), so the promotion
takes that key with the identity keys rather than leaving it to a second call that would be refused.
An account holding no identity — no identifier claim configured, no provider linked — has nothing to
race over and takes no key, and the rest of the transaction then takes the account's key itself.

**Deciding needs nothing the promotion makes real; writing does.** The account keeps its id when it
is promoted, and its claims are rows it owns, which a read by that id sees while it is still
provisional — so the decision can be taken first. The consent and the consumed invitation attach to
the account, so they are written after the promotion, inside. [The interactive
flow](interactive-flow.md#the-engine) owns that split for every step and every type.

**An invitation is consumed at completion rather than at sign-up**, for the same reason the
promotion is there. An invitation is spent on an account that comes to exist, so an abandoned
invited sign-up leaves it pending and the invitee's link still works.

## Discarding one the person went back past

**Going back past the sign-up discards the account it was signing up, in the request going back.**
A person who signed up with a mistyped identifier, or through the wrong provider, [goes
back](interactive-flow.md#going-back-to-the-page-before) to the sign-in or the sign-up, and nothing
of the first attempt is left to collide with: the same identifier is free for the next sign-up in
the same session. Waiting for the collection would keep the account until the session is gone, the
session naming it all the while.

**The session lets go of the account before the account goes.** The session refers to the account
it holds, so the account is unset there first, then deleted with every row it owns and the codes it
was sent in the session — which the collection would skip it for, since they are the session's own —
in the transaction going back. Each delete still keeps to provisional rows, so a committed account
is never reached from here.

**An invitation that brought the person is not touched.** It is [consumed at
completion](#what-the-completion-transaction-commits) rather than at sign-up, so there is nothing
to give back.

## Collecting one that never will

**Collecting an abandoned account is a cleaner of its own, not a step of the one expiring the
sessions.** It keys on the session being *gone* rather than on the sessions any one run expired, so
it needs nothing from the run that removed them and has a cron of its own. Two things follow from
keeping them apart: it reads an absence every other transaction can see rather than one only its own
has written, and it never holds a session's lock while waiting for an account's — a completing flow
takes those two in the opposite order, and together they would deadlock.

**Its deletes carry the predicate its select selected by.** A flow may promote one of the accounts
between the read that listed it and the deletes that collect it, and an id names a row whatever
became of it since. Each statement names the session id instead, so a database that blocked on the
promotion re-checks the account as the promotion left it and skips a promoted one. The guarantee on
the other side — that a flow whose session the cleaner expired cannot complete — is the flow's, and
the sweep does not lean on it.

**A table that references `users` is classified when it is added.** Collecting an abandoned account
means deleting it, and a foreign key that delete breaks would abort the whole sweep — again every
quarter of an hour, indefinitely. Each such table is owned by the account and deleted with it, named
in the guard that skips an account something still refers to, or one never written against a
provisional account at all — a row recorded only once a flow has completed, which promoted whatever
it signed up first. The query the collection selects by is where each table's answer is written.

## What this document does not settle

**How long an abandoned account lives.** It is collected once its session is gone, so the session
expiry decides it and no setting is its own. Whether a half-finished sign-up deserves a life of its
own is open in both directions: longer, so that somebody returning to a stale tab keeps what they
typed, and shorter, so that a value one of them is sitting on frees up sooner.

**Whether a sign-up that got as far as promotion can be resumed.** A completion that fails takes
the promotion down with it, and the person starts again from nothing. That is the same question as
resuming across sessions, which [the interactive
flow](interactive-flow.md#what-this-document-does-not-settle) leaves open too, and neither document
is the one to settle it alone.

---

← [How the system works](index.md)
