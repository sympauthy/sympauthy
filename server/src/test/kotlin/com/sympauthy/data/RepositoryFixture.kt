package com.sympauthy.data

import com.sympauthy.business.claim.ClaimValueMapper
import com.sympauthy.data.authorization.AuthorizationCodeEntity
import com.sympauthy.data.authorization.AuthorizationCodeRepository
import com.sympauthy.data.claim.CollectedClaimEntity
import com.sympauthy.data.claim.CollectedClaimRepository
import com.sympauthy.data.flow.InteractiveFlowSessionEntity
import com.sympauthy.data.flow.InteractiveFlowSessionRepository
import com.sympauthy.data.grant.GrantEntity
import com.sympauthy.data.grant.GrantRepository
import com.sympauthy.data.mfa.PasskeyEntity
import com.sympauthy.data.mfa.PasskeyRepository
import com.sympauthy.data.mfa.TotpEnrollmentEntity
import com.sympauthy.data.mfa.TotpEnrollmentRepository
import com.sympauthy.data.password.PasswordEntity
import com.sympauthy.data.password.PasswordRepository
import com.sympauthy.data.provider.ProviderUserInfoEntity
import com.sympauthy.data.provider.ProviderUserInfoEntityId
import com.sympauthy.data.provider.ProviderUserInfoRepository
import com.sympauthy.data.token.AuthenticationTokenEntity
import com.sympauthy.data.token.AuthenticationTokenRepository
import com.sympauthy.data.user.UserEntity
import com.sympauthy.data.user.UserRepository
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.reactive.awaitFirst
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import reactor.core.publisher.Mono
import java.time.LocalDateTime
import java.util.*

/** The instant every fixture dates its rows from, so no assertion turns on the clock. */
val BASE_DATE: LocalDateTime = LocalDateTime.of(2026, 1, 1, 12, 0, 0)

/**
 * Runs [block] against [database], deleting the rows it created once it ends.
 *
 * Throwing from the `finally` is deliberate, and what the `@Suppress` is for: a cleanup that failed
 * silently would leave the next run reading another run's rows.
 */
@Suppress("ThrowingExceptionFromFinally")
fun withFixture(database: Database, block: suspend RepositoryFixture.() -> Unit) {
    val fixture = RepositoryFixture(database)
    runTest {
        var failure: Throwable? = null
        try {
            fixture.block()
        } catch (thrown: Throwable) {
            failure = thrown
            throw thrown
        } finally {
            // Attached rather than thrown: a cleanup that fails while the test was already failing must
            // not replace the assertion that explains why.
            runCatching { fixture.deleteCreatedRows() }
                .onFailure { failure?.addSuppressed(it) ?: throw it }
        }
    }
}

/**
 * The rows one test created, and the parents it needed to create them.
 *
 * Deletion runs in reverse order of registration, so a row registered after the row it references is
 * removed before it and no foreign key is left dangling.
 */
class RepositoryFixture(val database: Database) {

    /**
     * Resolved here rather than on first use: it starts the context, which for PostgreSQL pulls an
     * image and migrates a schema, and neither belongs inside the coroutine test's timeout.
     */
    private val users = database.bean<UserRepository>()

    private val deletions = ArrayDeque<suspend () -> Unit>()

    inline fun <reified T : Any> repository(): T = database.bean()

    /** Registers [delete] to run when the test ends, ahead of everything registered before it. */
    fun deleteOnEnd(delete: suspend () -> Unit) = deletions.addFirst(delete)

    /**
     * Saves a user to hang rows off, and returns the identifier the database generated. Pass [sessionId]
     * to save one that is still provisional for that session.
     */
    suspend fun newUser(status: String = "enabled", sessionId: UUID? = null): UUID = users
        .save(UserEntity(status = status, creationDate = BASE_DATE, sessionId = sessionId))
        .id!!
        .also { id -> deleteOnEnd { users.deleteById(id) } }

    /**
     * Saves a session to hang rows off. It expires an hour from now rather than after [BASE_DATE],
     * which is long past: a session dated from there is already expired against the database's clock,
     * and any query gated on one still being valid would be handed the opposite of what it asked for.
     */
    suspend fun newSession(
        steps: Array<String> = arrayOf("SIGN_IN"),
        flowType: String = "OAUTH2_AUTHORIZE",
        expirationDate: LocalDateTime = LocalDateTime.now().plusHours(1),
        userId: UUID? = null,
        initiatingClientId: String? = null,
        uiLocales: Array<String> = emptyArray()
    ): InteractiveFlowSessionEntity {
        val sessions = database.bean<InteractiveFlowSessionRepository>()
        return sessions.save(
            InteractiveFlowSessionEntity(
                steps = steps,
                flowType = flowType,
                sessionDate = BASE_DATE,
                flowId = "flow",
                expirationDate = expirationDate,
                userId = userId,
                initiatingClientId = initiatingClientId,
                uiLocales = uiLocales
            )
        ).also { session -> deleteOnEnd { sessions.deleteById(session.id!!) } }
    }

    /**
     * Saves the authorization code an authorization handed back, under the grant [grantId] it opened.
     */
    suspend fun newCode(
        grantId: UUID,
        code: String,
        expirationDate: LocalDateTime = BASE_DATE.plusMinutes(10),
        exchangeDate: LocalDateTime? = null
    ) {
        val codes = database.bean<AuthorizationCodeRepository>()
        codes.save(
            AuthorizationCodeEntity(
                grantId = grantId,
                code = code,
                codeChallenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
                codeChallengeMethod = "S256",
                nonce = null,
                creationDate = BASE_DATE,
                expirationDate = expirationDate,
                exchangeDate = exchangeDate
            )
        )
        deleteOnEnd { codes.deleteById(grantId) }
    }

    /**
     * Saves a grant opened for [userId] by [clientId], for [audienceId], and returns the identifier the
     * database generated. Every column a test does not name holds what an authorization code exchange would
     * have written.
     */
    @Suppress("LongParameterList")
    suspend fun newGrant(
        userId: UUID?,
        clientId: String = "client",
        audienceId: String = "audience",
        grantType: String = "authorization_code",
        sessionId: UUID? = UUID.randomUUID(),
        actorGrantId: UUID? = null,
        authenticationDate: LocalDateTime? = null,
        passwordId: UUID? = null,
        passkeyId: UUID? = null,
        consentId: UUID? = null,
        grantedScopes: Array<String> = emptyArray(),
        consentedScopes: Array<String> = arrayOf("openid"),
        clientScopes: Array<String> = emptyArray(),
        requestedIdTokenClaims: Array<String> = emptyArray(),
        requestedUserinfoClaims: Array<String> = emptyArray(),
        expirationDate: LocalDateTime? = null,
        revokedAt: LocalDateTime? = null,
        revokedBy: String? = null
    ): UUID {
        val grants = database.bean<GrantRepository>()
        return grants.save(
            GrantEntity(
                userId = userId,
                clientId = clientId,
                audienceId = audienceId,
                grantType = grantType,
                grantedScopes = grantedScopes,
                consentedScopes = consentedScopes,
                consentId = consentId,
                clientScopes = clientScopes,
                authenticationDate = authenticationDate,
                passwordId = passwordId,
                passkeyId = passkeyId,
                requestedIdTokenClaims = requestedIdTokenClaims,
                requestedUserinfoClaims = requestedUserinfoClaims,
                sessionId = sessionId,
                actorGrantId = actorGrantId,
                creationDate = BASE_DATE,
                expirationDate = expirationDate,
                revokedAt = revokedAt,
                revokedBy = revokedBy
            )
        ).id!!.also { id -> deleteOnEnd { grants.deleteById(id) } }
    }

    /** Saves a token issued under the grant [grantId], and returns the identifier the database generated. */
    suspend fun newToken(
        grantId: UUID,
        expirationDate: LocalDateTime? = null,
        type: String = "ACCESS",
        grantType: String = "authorization_code"
    ): UUID {
        val tokens = database.bean<AuthenticationTokenRepository>()
        return tokens.save(
            AuthenticationTokenEntity(
                type = type,
                grantId = grantId,
                grantType = grantType,
                issueDate = BASE_DATE,
                expirationDate = expirationDate
            )
        ).id!!.also { id -> deleteOnEnd { tokens.deleteById(id) } }
    }

    /** Saves a password for [userId], provisional when [sessionId] is given, and returns its identifier. */
    suspend fun newPassword(
        userId: UUID,
        sessionId: UUID? = null,
        salt: ByteArray = byteArrayOf(1),
        hashedPassword: ByteArray = byteArrayOf(2)
    ): UUID {
        val passwords = database.bean<PasswordRepository>()
        return passwords.save(
            PasswordEntity(
                userId = userId,
                salt = salt,
                hashedPassword = hashedPassword,
                creationDate = BASE_DATE,
                expirationDate = null,
                sessionId = sessionId
            )
        ).id!!.also { id -> deleteOnEnd { passwords.deleteById(id) } }
    }

    /**
     * Collects [claim] for [userId] holding [value], provisionally when [sessionId] is given, and returns its
     * identifier. [value] is the business value, written the way the mappers write one: encoded into the
     * column, and hashed into the key the row is found by. A [verified] claim is verified as it is collected.
     */
    @Suppress("LongParameterList")
    suspend fun newClaim(
        userId: UUID,
        claim: String,
        value: String?,
        sessionId: UUID? = null,
        collectionDate: LocalDateTime = BASE_DATE,
        verified: Boolean? = null
    ): UUID {
        val claims = database.bean<CollectedClaimRepository>()
        val values = database.bean<ClaimValueMapper>()
        return claims.save(
            CollectedClaimEntity(
                userId = userId,
                claim = claim,
                value = value?.let { values.toEntity(it) },
                foldedEqualityHash = values.toFoldedEqualityHash(value),
                verified = verified,
                collectionDate = collectionDate,
                verificationDate = if (verified == true) collectionDate else null,
                sessionId = sessionId
            )
        ).id!!.also { id -> deleteOnEnd { claims.deleteById(id) } }
    }

    /**
     * Enrolls a second factor for [userId], provisionally when [sessionId] is given, and returns its
     * identifier. It is pending in [enrollingSessionId] until a [confirmedDate] confirms it.
     */
    suspend fun newTotpEnrollment(
        userId: UUID,
        sessionId: UUID? = null,
        confirmedDate: LocalDateTime? = null,
        enrollingSessionId: UUID? = null,
        secret: ByteArray = byteArrayOf(3)
    ): UUID {
        val enrollments = database.bean<TotpEnrollmentRepository>()
        return enrollments.save(
            TotpEnrollmentEntity(
                userId = userId,
                secret = secret,
                creationDate = BASE_DATE,
                confirmedDate = confirmedDate,
                enrollingSessionId = enrollingSessionId,
                sessionId = sessionId
            )
        ).id!!.also { id -> deleteOnEnd { enrollments.deleteById(id) } }
    }

    /**
     * Registers a passkey for [userId] under [credentialId], provisionally when [sessionId] is given, and
     * returns its identifier.
     */
    suspend fun newPasskey(
        userId: UUID,
        sessionId: UUID? = null,
        credentialId: ByteArray = UUID.randomUUID().toString().toByteArray(),
        attachment: String? = null,
        attestedCredentialData: ByteArray = byteArrayOf(4)
    ): UUID {
        val passkeys = database.bean<PasskeyRepository>()
        return passkeys.save(
            PasskeyEntity(
                userId = userId,
                credentialId = credentialId,
                attestedCredentialData = attestedCredentialData,
                authenticatorAttachment = attachment,
                creationDate = BASE_DATE,
                sessionId = sessionId
            )
        ).id!!.also { id -> deleteOnEnd { passkeys.deleteById(id) } }
    }

    /**
     * Links a user to a provider under [subject], provisionally when [sessionId] is given, and returns the
     * key of the link.
     */
    suspend fun newProviderLink(
        providerId: String,
        userId: UUID,
        subject: String,
        sessionId: UUID? = null
    ): ProviderUserInfoEntityId {
        val links = database.bean<ProviderUserInfoRepository>()
        return links.save(
            ProviderUserInfoEntity(
                id = ProviderUserInfoEntityId(providerId = providerId, userId = userId),
                linkDate = BASE_DATE,
                fetchDate = BASE_DATE,
                changeDate = BASE_DATE,
                subject = subject,
                sessionId = sessionId
            )
        ).id.also { deleteOnEnd { links.deleteByProviderIdAndUserId(providerId, userId) } }
    }

    /**
     * Runs [block] while a transaction of its own holds what [statements] took, for a statement under test to
     * run into. The transaction opens on a connection of its own and runs [statements] in turn; [block] may end
     * it, and whatever it left open is rolled back once [block] ends.
     */
    suspend fun <T> holding(vararg statements: String, block: suspend HeldTransaction.() -> T): T {
        val held = HeldTransaction(database.bean<ConnectionFactory>().create().awaitFirst())
        try {
            held.begin()
            statements.forEach { held.run(it) }
            return held.block()
        } finally {
            held.end()
        }
    }

    /**
     * Runs every registered deletion before rethrowing, so one failure does not leak the rows behind it
     * into a database the whole run shares.
     */
    suspend fun deleteCreatedRows() {
        var failure: Throwable? = null
        deletions.forEach { delete ->
            runCatching { delete() }.onFailure { failure?.addSuppressed(it) ?: run { failure = it } }
        }
        failure?.let { throw it }
    }
}

/**
 * A transaction left open on a connection of its own, which [RepositoryFixture.holding] runs a test inside.
 */
class HeldTransaction(private val connection: Connection) {

    private var open = false

    internal suspend fun begin() {
        connection.beginTransaction().awaitFirstOrNull()
        open = true
    }

    /** Runs [sql] in this transaction, reading every row it answers so each one it locks is held. */
    suspend fun run(sql: String) {
        connection.createStatement(sql).execute().awaitFirst()
            .flatMap { Mono.empty<Unit>() }
            .awaitFirstOrNull()
    }

    /**
     * Keeps the transaction open for as long as a statement running into it is given to show it waits: long
     * enough that one returning inside it never waited, and well under the two seconds H2 waits for a row
     * before giving up.
     */
    suspend fun holdOpen() = withContext(Dispatchers.IO) { delay(HOLD_MILLIS) }

    suspend fun commit() {
        connection.commitTransaction().awaitFirstOrNull()
        open = false
    }

    suspend fun rollback() {
        connection.rollbackTransaction().awaitFirstOrNull()
        open = false
    }

    internal suspend fun end() {
        try {
            if (open) rollback()
        } finally {
            connection.close().awaitFirstOrNull()
        }
    }

    private companion object {
        const val HOLD_MILLIS = 400L
    }
}
