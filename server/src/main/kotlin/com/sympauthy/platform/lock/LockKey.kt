package com.sympauthy.platform.lock

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.*

/**
 * An object two transactions may need to take turns over, named so that both of them name it the same
 * way.
 *
 * The subtypes below are what may be locked, and a caller wanting something else adds one here rather
 * than inventing a string at the call site. [LockManager] is what takes them.
 *
 * A key is a scope and a value, and the value is the one the check it protects compares on. It hashes to
 * one of [STRIPE_COUNT] rows, so two unrelated keys sometimes share a row and wait for each other — a few
 * milliseconds, and never a wrong answer. What that buys is a lock table the migration creates once: no row
 * is inserted at runtime, so nothing needs an upsert the dialects spell differently, nothing grows by one
 * row per value anyone ever submits, and nothing has to be collected afterwards.
 */
sealed class LockKey(
    private val scope: String,
    private val value: String
) {

    /**
     * An account, for a writer touching more than one of the tables it owns.
     *
     * It names what may be locked rather than who locks it. The abandoned-account sweep is the other
     * writer of those tables and takes nothing: it is a batch, which is what a claim exists for and what
     * "a lock names a bounded set of keys" refuses, and it re-asserts the provisionality its select
     * selected by instead.
     *
     * A transaction issuing tokens under a grant the account already holds, and one revoking that account's
     * grants, take it. The first checks that the grant and what it rests on still stand, then writes rows the
     * second judges the grant live by: a revocation that read the grant's tokens before those were committed
     * would leave a grant whose last token was expiring as lapsed, and the new tokens under it live.
     *
     * A transaction saving a consent, and one revoking it, take it too, for the reasons
     * [com.sympauthy.business.consent.ConsentManager.lockConsentForUser] gives.
     *
     * A promotion names it beside the identities it takes, since it writes the account's tables and the
     * consent written later in the completion transaction would otherwise be a second lock.
     */
    class User(userId: UUID) : LockKey("user", userId.toString())

    /**
     * The value of an identifier claim, held by an account or held by nobody yet.
     *
     * It is the case a constraint cannot express — see `docs/design/identifier-claims.md` — and the
     * competitor a caller has to exclude may have no committed row to lock.
     *
     * It is taken by a transaction about to make one of these values taken — committing the row that will
     * hold it, or refusing because an account already does. A value nobody holds yet has no row at all,
     * and a provisional account's rows are invisible to a committed reader, so nothing but a key both of
     * them name serialises them.
     *
     * It is not taken where the collision is settled elsewhere. A write to an account that is still
     * provisional takes none: that account's identifier is not one yet, two sign-ups may hold a value at
     * the same time, and the promotion committing one of them is where that is settled.
     *
     * The value is the folded one — the cleaned value as plain text, lowercased —
     * because that is the spelling the check compares on and not the one the row publishes. Two spellings
     * of one address are one value by then, so the writers claiming it take one stripe and are ordered
     * against each other rather than passing. A caller holding the business value asks
     * [com.sympauthy.business.claim.CollectedClaimManager] for that spelling before naming it here.
     */
    class IdentifierValue(value: String) : LockKey("identifier_value", value)

    /**
     * A third-party identity, named by the provider asserting it and the subject it carries.
     *
     * A transaction that is about to commit a link over one of these identities takes it. None of them
     * holds a row the others could have waited on — a provisional link is invisible to a committed reader,
     * and an identity nobody has linked yet has no row at all — so nothing but a key all of them name
     * serialises them. A transaction that only reads which account holds one, as a re-authentication does,
     * commits no link and takes nothing.
     *
     * The unique index PostgreSQL carries over `(provider_id, subject)` is a backstop behind this key, as
     * `docs/standards/locking-standard.md` has a partial index be. It is partial because two provisional links
     * may share a subject by the same design that lets two sign-ups share an address.
     *
     * The two halves are joined by the byte the digest already separates the scope with, so no pair of
     * them collides with another pair.
     */
    class ProviderSubject(providerId: String, subject: String) :
        LockKey("provider_subject", "$providerId\u0000$subject")

    /**
     * An interactive flow session, for a transaction about to send a mail the session paces: a validation code,
     * or the notice a password reset sends in place of one.
     *
     * It is taken before reading whether the session already sent one, or how long ago. What the transaction
     * competes with is a code no row holds until the competing transaction commits it, or a reset record both of
     * them read before either updates it, so no constraint excludes the second: nothing but a key both of them
     * name keeps each from sending its own.
     *
     * It is not [User]. The codes are the session's, and an account's key would order this behind every other
     * session of the person, and behind the grants, tokens and consents written under it; a reset also sends
     * before any account is established, and to an identifier no account holds.
     */
    class InteractiveFlowSession(sessionId: UUID) : LockKey("interactive_flow_session", sessionId.toString())

    /**
     * The kind of object this key names, which a metric records the lock under.
     */
    internal val kind: String
        get() = scope

    /**
     * The row of `object_locks` this key is taken over.
     *
     * SHA-256 rather than [Any.hashCode] because the mapping has to be the same in every instance and in
     * every version: two instances disagreeing about it would take two different rows and exclude
     * nothing. `LockKeyTest` holds it to the values it answers today. The scope and the value are
     * separated by a byte neither of them can contain, so no pair of them hashes as another pair.
     */
    internal val stripe: Int
        get() {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$scope\u0000$value".toByteArray(Charsets.UTF_8))
            return ByteBuffer.wrap(digest).int.mod(STRIPE_COUNT)
        }

    companion object {

        /**
         * The number of rows the migration creating `object_locks` inserts.
         *
         * Fixed for the life of the schema: two instances running different counts map one key to two
         * rows, so raising it is a change every instance has to be stopped for.
         */
        const val STRIPE_COUNT = 64
    }
}
