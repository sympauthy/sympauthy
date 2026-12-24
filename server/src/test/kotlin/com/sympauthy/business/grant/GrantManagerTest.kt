package com.sympauthy.business.grant

import com.sympauthy.api.exception.OAuth2Exception
import com.sympauthy.business.audit.AuditManager
import com.sympauthy.business.authorization.RequestedClaims
import com.sympauthy.business.client.Client
import com.sympauthy.business.client.ClientManager
import com.sympauthy.business.client.GrantType
import com.sympauthy.business.consent.ConsentedBy
import com.sympauthy.business.exception.BusinessException
import com.sympauthy.business.exception.businessExceptionOf
import com.sympauthy.business.flow.InteractiveFlowSession
import com.sympauthy.business.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2Authorize
import com.sympauthy.business.oauth2.OAuth2ErrorCode.INVALID_GRANT
import com.sympauthy.business.scope.granting.GrantedBy
import com.sympauthy.business.sharedsignals.SecurityEventManager
import com.sympauthy.business.token.AuthenticationToken
import com.sympauthy.business.token.LogoutTokenManager
import com.sympauthy.business.user.User
import com.sympauthy.business.user.UserManager
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.AuthorizationCodeConfig
import com.sympauthy.config.auth.ByPasswordConfig
import com.sympauthy.config.auth.EnabledAuthConfig
import com.sympauthy.config.auth.GrantConfig
import com.sympauthy.config.auth.InteractiveFlowConfig
import com.sympauthy.config.auth.TokenConfig
import com.sympauthy.data.grant.GrantEntity
import com.sympauthy.data.grant.GrantLifetimeEntity
import com.sympauthy.data.grant.GrantRepository
import com.sympauthy.data.lock.ObjectLockRepository
import com.sympauthy.platform.lock.HeldStripes
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.telemetry.LockMetrics
import com.sympauthy.platform.telemetry.SpanReference
import com.sympauthy.platform.telemetry.TokenMetrics
import io.micronaut.data.exceptions.DataIntegrityViolationException
import io.micronaut.data.exceptions.EntityExistsException
import io.micronaut.data.repository.jpa.criteria.PredicateSpecification
import io.mockk.CapturingSlot
import io.mockk.MockKMatcherScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.mockk.spyk
import io.mockk.verify
import io.opentelemetry.api.OpenTelemetry
import io.r2dbc.spi.R2dbcDataIntegrityViolationException
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import java.time.Duration
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import java.util.*

@ExtendWith(MockKExtension::class)
class GrantManagerTest {

    private val grantRepository = mockk<GrantRepository>()

    private val objectLockRepository = mockk<ObjectLockRepository>(relaxed = true)

    /** Relaxed: every account a grant names here is a promoted one, unless a test says otherwise. */
    private val userManager = mockk<UserManager>(relaxed = true)

    private val tokenMetrics = spyk(TokenMetrics(OpenTelemetry.noop()))

    private val logoutTokenManager = mockk<LogoutTokenManager>()

    private val clientManager = mockk<ClientManager>()

    private val auditManager = mockk<AuditManager>(relaxed = true)

    private val securityEventManager = mockk<SecurityEventManager>()

    private val web = mockk<Client>()

    private fun grantManager(grantExpiration: Duration? = null) = GrantManager(
        grantRepository = grantRepository,
        grantMapper = GrantMapper(),
        lockManager = LockManager(objectLockRepository, HeldStripes(), LockMetrics(OpenTelemetry.noop())),
        userManager = userManager,
        uncheckedAuthConfig = authConfig(grantExpiration),
        tokenMetrics = tokenMetrics,
        logoutTokenManager = logoutTokenManager,
        clientManager = clientManager,
        auditManager = auditManager,
        securityEventManager = securityEventManager
    )

    private fun authConfig(grantExpiration: Duration?): AuthConfig = EnabledAuthConfig(
        issuer = "https://issuer.example.com",
        token = TokenConfig(
            accessExpiration = Duration.ofHours(1),
            idExpiration = Duration.ofHours(1),
            refreshEnabled = true,
            refreshExpiration = Duration.ofDays(30),
            dpopRequired = false
        ),
        authorizationCode = AuthorizationCodeConfig(expiration = Duration.ofMinutes(30)),
        interactiveFlow = InteractiveFlowConfig(expiration = Duration.ofMinutes(30)),
        grant = GrantConfig(expiration = grantExpiration),
        identifierClaims = emptyList(),
        userMergingEnabled = false,
        byPassword = ByPasswordConfig(enabled = false, passwordRules = emptyList())
    )

    /** Stub the save to answer the row it was given, with the identifier the database would have set. */
    private fun captureSave(): CapturingSlot<GrantEntity> {
        val saved = slot<GrantEntity>()
        coEvery { grantRepository.save(capture(saved)) } answers {
            saved.captured.apply { id = UUID.randomUUID() }
        }
        return saved
    }

    /** A `client_credentials` token of the acting client, under the grant identified by [grantId]. */
    private fun mockActorToken(grantId: UUID, expirationDate: LocalDateTime?): AuthenticationToken = mockk {
        every { grant } returns mockk {
            every { id } returns grantId
            every { clientId } returns "acting-client"
        }
        every { this@mockk.expirationDate } returns expirationDate
    }

    private fun session(sessionId: UUID, startedBy: SpanReference? = null): InteractiveFlowSession = mockk {
        every { id } returns sessionId
        every { this@mockk.startedBy } returns startedBy
    }

    private fun oauth2(sessionId: UUID) = InteractiveFlowSessionTypeOAuth2Authorize(
        sessionId = sessionId,
        clientId = "client",
        redirectUri = "https://client.example.com/callback",
        requestedScopes = listOf("openid")
    )

    private fun mockGrant(userId: UUID?): Grant = mockk {
        every { id } returns UUID.randomUUID()
        every { this@mockk.userId } returns userId
        every { clientId } returns "client"
    }

    @Test
    fun `createAuthorizationCodeGrant - Open a grant holding what the request record holds`() = runTest {
        val userId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val authenticationDate = LocalDateTime.now().minusMinutes(5)
        val oauth2 = InteractiveFlowSessionTypeOAuth2Authorize(
            sessionId = sessionId,
            clientId = "client",
            redirectUri = "https://client.example.com/callback",
            requestedScopes = listOf("openid", "email"),
            requestedClaims = RequestedClaims.of(
                idTokenClaimIds = arrayOf("email"),
                userInfoClaimIds = arrayOf("name")
            ),
            authenticationDate = authenticationDate,
            consentedScopes = listOf("email"),
            consentedAt = authenticationDate,
            consentedBy = ConsentedBy.USER,
            grantedScopes = listOf("openid"),
            grantedAt = authenticationDate,
            grantedBy = GrantedBy.AUTO
        )
        val saved = captureSave()
        val startedBy = SpanReference("0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331")

        val consentId = UUID.randomUUID()

        val grant = grantManager().createAuthorizationCodeGrant(
            session(sessionId, startedBy), oauth2, userId, "audience", consentId
        )

        assertEquals(userId, grant.userId)
        assertEquals("client", grant.clientId)
        assertEquals("audience", grant.audienceId)
        assertEquals(GrantType.AUTHORIZATION_CODE, grant.grantType)
        assertEquals(listOf("openid"), grant.grantedScopes)
        assertEquals(GrantedBy.AUTO, grant.grantedBy)
        assertEquals(listOf("email"), grant.consentedScopes)
        assertEquals(ConsentedBy.USER, grant.consentedBy)
        assertEquals(consentId, grant.consentId)
        assertEquals(authenticationDate, grant.authenticationDate)
        assertEquals(oauth2.requestedClaims, grant.requestedClaims)
        assertEquals(sessionId, grant.sessionId)
        assertEquals(startedBy, grant.sessionStartedBy)
        assertNull(grant.actorGrantId)
        assertEquals("authorization_code", saved.captured.grantType)
        assertArrayEquals(arrayOf("email"), saved.captured.requestedIdTokenClaims)
    }

    @Test
    fun `createAuthorizationCodeGrant - Answer a session that already opened its grant as a lost completion`() =
        runTest {
            val sessionId = UUID.randomUUID()
            coEvery { grantRepository.save(any()) } throws EntityExistsException(
                "duplicate key", R2dbcDataIntegrityViolationException("23505")
            )

            val exception = assertThrows<BusinessException> {
                grantManager().createAuthorizationCodeGrant(
                    session(sessionId), oauth2(sessionId), UUID.randomUUID(), "audience", UUID.randomUUID()
                )
            }

            assertEquals("auth.interactive_flow_session.concurrent_modification", exception.detailsId)
            assertEquals(mapOf("sessionId" to sessionId.toString()), exception.values)
        }

    @Test
    fun `createAuthorizationCodeGrant - Let a refusal of another kind travel as it is`() = runTest {
        val sessionId = UUID.randomUUID()
        coEvery { grantRepository.save(any()) } throws DataIntegrityViolationException(
            "foreign key", R2dbcDataIntegrityViolationException("23503")
        )

        assertThrows<DataIntegrityViolationException> {
            grantManager().createAuthorizationCodeGrant(
                session(sessionId), oauth2(sessionId), UUID.randomUUID(), "audience", UUID.randomUUID()
            )
        }
    }

    @Test
    fun `createClientCredentialsGrant - Open a grant holding the client scopes and no person`() = runTest {
        captureSave()

        val grant = grantManager().createClientCredentialsGrant("client", "audience", listOf("users:read"))

        assertNull(grant.userId)
        assertEquals(GrantType.CLIENT_CREDENTIALS, grant.grantType)
        assertEquals(listOf("users:read"), grant.clientScopes)
        assertNull(grant.authenticationDate)
        assertNull(grant.sessionId)
    }

    @Test
    fun `createTokenExchangeGrant - Open a grant for the acting client recording the grant exchanged`() =
        runTest {
            val userId = UUID.randomUUID()
            val actorGrantId = UUID.randomUUID()
            val actorToken = mockActorToken(actorGrantId, expirationDate = null)
            captureSave()

            val grant = grantManager().createTokenExchangeGrant(userId, "audience", actorToken)

            assertEquals(userId, grant.userId)
            assertEquals("acting-client", grant.clientId)
            assertEquals(GrantType.TOKEN_EXCHANGE, grant.grantType)
            assertEquals(actorGrantId, grant.actorGrantId)
            assertEquals(emptyList<String>(), grant.allScopes)
            assertNull(grant.authenticationDate)
        }

    @Test
    fun `createTokenExchangeGrant - Expire the grant with the token exchanged where it expires first`() =
        runTest {
            val actorExpirationDate = LocalDateTime.now().plusMinutes(5)
            captureSave()

            val grant = grantManager(grantExpiration = Duration.ofHours(1)).createTokenExchangeGrant(
                UUID.randomUUID(), "audience", mockActorToken(UUID.randomUUID(), actorExpirationDate)
            )

            assertEquals(actorExpirationDate, grant.expirationDate)
        }

    @Test
    fun `createTokenExchangeGrant - Keep the configured lifetime where it ends before the token exchanged`() =
        runTest {
            captureSave()

            val grant = grantManager(grantExpiration = Duration.ofMinutes(5)).createTokenExchangeGrant(
                UUID.randomUUID(), "audience", mockActorToken(UUID.randomUUID(), LocalDateTime.now().plusHours(1))
            )

            assertEquals(grant.creationDate.plusMinutes(5), grant.expirationDate)
        }

    @Test
    fun `createGrant - Refuse an account a sign-up has not finished, before writing anything`() = runTest {
        val userId = UUID.randomUUID()
        val actorToken = mockActorToken(UUID.randomUUID(), expirationDate = null)
        coEvery { userManager.checkPromoted(userId) } throws businessExceptionOf("user.not_promoted")

        val exception = assertThrows<BusinessException> {
            grantManager().createTokenExchangeGrant(userId, "audience", actorToken)
        }

        assertEquals("user.not_promoted", exception.detailsId)
        coVerify(exactly = 0) { grantRepository.save(any()) }
    }

    @Test
    fun `createGrant - Give the grant the lifetime the configuration sets from when it was opened`() = runTest {
        captureSave()

        val grant = grantManager(grantExpiration = Duration.ofHours(1))
            .createClientCredentialsGrant("client", "audience", emptyList())

        assertEquals(grant.creationDate.plusHours(1), grant.expirationDate)
    }

    @Test
    fun `createGrant - Give the grant no lifetime of its own where the configuration sets none`() = runTest {
        captureSave()

        val grant = grantManager().createClientCredentialsGrant("client", "audience", emptyList())

        assertNull(grant.expirationDate)
    }

    /**
     * Select [live] among the grants [ids] name, and [exchanged] among the grants exchanged from them, at the date
     * the first select is asked for, and answer how many of the grants selected the update by id wrote, at that date
     * to the microsecond. Return the date.
     */
    private fun selected(
        ids: List<UUID>,
        live: List<UUID>,
        exchanged: List<UUID>,
        revokedBy: String,
        revokedById: UUID?,
        written: Int = live.size + exchanged.size
    ): CapturingSlot<LocalDateTime> {
        val revokedAt = slot<LocalDateTime>()
        coEvery { grantRepository.findLiveIdsByIdInAt(ids, capture(revokedAt)) } returns live
        coEvery {
            grantRepository.findLiveIdsByActorGrantIdInAt(ids, match { it == revokedAt.captured })
        } returns exchanged
        coEvery {
            grantRepository.updateRevokedAtByIdIn(
                live + exchanged,
                match { it == revokedAt.captured.truncatedTo(ChronoUnit.MICROS) },
                revokedBy,
                revokedById
            )
        } returns written
        return revokedAt
    }

    @Test
    fun `revokeGrant - Revoke the grant and the grants exchanged from it holding the lock over the account`() =
        runTest {
            val userId = UUID.randomUUID()
            val grant = mockGrant(userId)
            val ids = listOf(grant.id)
            selected(ids, live = ids, exchanged = emptyList(), "CLIENT", null)
            revokedRead()

            grantManager().revokeGrant(grant, GrantRevokedBy.CLIENT, null)

            coVerifyOrder {
                objectLockRepository.lock(LockKey.User(userId).stripe)
                grantRepository.findLiveIdsByIdInAt(ids, any())
                grantRepository.findLiveIdsByActorGrantIdInAt(ids, any())
                grantRepository.updateRevokedAtByIdIn(ids, any(), "CLIENT", null)
            }
        }

    @Test
    fun `revokeGrant - Take no lock for a grant no person is behind`() = runTest {
        val grant = mockGrant(null)
        val exchanged = listOf(UUID.randomUUID(), UUID.randomUUID())
        selected(listOf(grant.id), live = listOf(grant.id), exchanged = exchanged, "CLIENT", null)
        revokedRead()

        grantManager().revokeGrant(grant, GrantRevokedBy.CLIENT, null)

        coVerify(exactly = 0) { objectLockRepository.lock(any()) }
    }

    @Test
    fun `revokeGrant - Count the grant and the grants exchanged from it under its client`() = runTest {
        val grant = mockGrant(null)
        val exchanged = listOf(UUID.randomUUID(), UUID.randomUUID())
        selected(
            listOf(grant.id), live = listOf(grant.id), exchanged = exchanged, "AUTHORIZATION_CODE_REPLAYED", null
        )
        revokedRead()

        grantManager().revokeGrant(grant, GrantRevokedBy.AUTHORIZATION_CODE_REPLAYED, null)

        verify { tokenMetrics.recordRevocations("authorization_code_replayed", "client", 3) }
    }

    /** An `authorization_code` row of [userId], opened for [clientId]. */
    private fun authorizationCodeEntity(userId: UUID, clientId: String) = GrantEntity(
        userId = userId,
        clientId = clientId,
        audienceId = "audience",
        grantType = "authorization_code",
        grantedScopes = emptyArray(),
        consentedScopes = arrayOf("openid"),
        clientScopes = emptyArray(),
        sessionId = UUID.randomUUID(),
        creationDate = LocalDateTime.now().minusDays(1)
    ).apply { id = UUID.randomUUID() }

    /** Answer [first] to the first read of the grants a revocation matches, and [again] to the read under the lock. */
    private fun matching(first: List<GrantEntity>, again: List<GrantEntity>) {
        coEvery { grantRepository.findAll(any<PredicateSpecification<GrantEntity>>()) } returnsMany
            listOf(first.asFlow(), again.asFlow())
    }

    @Test
    fun `revokeGrants - Revoke the grants matched under the lock over every account named or found`() = runTest {
        val ana = UUID.randomUUID()
        val bob = UUID.randomUUID()
        val adminId = UUID.randomUUID()
        val anaWeb = authorizationCodeEntity(ana, "web")
        // Opened for an account the criteria name between the first read and the lock, so reached all the same.
        val bobWeb = authorizationCodeEntity(bob, "web")
        matching(first = listOf(anaWeb), again = listOf(anaWeb, bobWeb))
        val ids = listOf(anaWeb.id!!, bobWeb.id!!)
        val exchanged = UUID.randomUUID()
        selected(ids, live = ids, exchanged = listOf(exchanged), "ADMIN", adminId)
        revokedRead()

        val count = grantManager().revokeGrants(
            GrantRevocationCriteria(userIds = setOf(ana, bob), clientIds = setOf("web")),
            GrantRevokedBy.ADMIN,
            adminId
        )

        assertEquals(3, count)
        coVerify {
            objectLockRepository.lock(LockKey.User(ana).stripe)
            objectLockRepository.lock(LockKey.User(bob).stripe)
        }
        coVerifyOrder {
            objectLockRepository.lock(any())
            grantRepository.findLiveIdsByIdInAt(ids, any())
            grantRepository.updateRevokedAtByIdIn(ids + exchanged, any(), "ADMIN", adminId)
        }
    }

    @Test
    fun `revokeGrants - Leave a grant of an account opened since the first read to a later revocation`() = runTest {
        val ana = UUID.randomUUID()
        val anaWeb = authorizationCodeEntity(ana, "web")
        val clientCredentials = clientCredentialsEntity()
        val carlWeb = authorizationCodeEntity(UUID.randomUUID(), "web")
        matching(first = listOf(anaWeb, clientCredentials), again = listOf(anaWeb, clientCredentials, carlWeb))
        val ids = listOf(anaWeb.id!!, clientCredentials.id!!)
        selected(ids, live = ids, exchanged = emptyList(), "ADMIN", null)
        revokedRead()

        val count = grantManager().revokeGrants(
            GrantRevocationCriteria(clientIds = setOf("web", "client")),
            GrantRevokedBy.ADMIN,
            null
        )

        assertEquals(2, count)
    }

    @Test
    fun `revokeGrants - Revoke nothing where no grant matches`() = runTest {
        matching(first = emptyList(), again = emptyList())

        val count = grantManager().revokeGrants(
            GrantRevocationCriteria(grantIds = setOf(UUID.randomUUID())),
            GrantRevokedBy.ADMIN,
            null
        )

        assertEquals(0, count)
        coVerify(exactly = 0) { grantRepository.updateRevokedAtByIdIn(any(), any(), any(), any()) }
    }

    @Test
    fun `revokeGrantsByConsent - Revoke at the date given holding the lock over the account`() = runTest {
        val userId = UUID.randomUUID()
        val consentId = UUID.randomUUID()
        val adminId = UUID.randomUUID()
        val revokedAt = LocalDateTime.of(2026, 12, 10, 9, 30)
        val ids = List(3) { UUID.randomUUID() }
        coEvery {
            grantRepository.findLiveIdsByConsentIdAt(consentId, revokedAt)
        } returns ids
        coEvery { grantRepository.updateRevokedAtByIdIn(ids, revokedAt, "CONSENT_REVOKED", adminId) } returns 3
        revokedRead()

        val count = grantManager().revokeGrantsByConsent(
            userId = userId,
            consentId = consentId,
            revokedAt = revokedAt,
            revokedBy = GrantRevokedBy.CONSENT_REVOKED,
            revokedById = adminId
        )

        assertEquals(3, count)
        coVerifyOrder {
            objectLockRepository.lock(LockKey.User(userId).stripe)
            grantRepository.findLiveIdsByConsentIdAt(consentId, revokedAt)
            grantRepository.updateRevokedAtByIdIn(ids, revokedAt, "CONSENT_REVOKED", adminId)
        }
    }

    @Test
    fun `revokeGrantsByPasswords - Revoke what the passwords opened, holding the lock over the account`() = runTest {
        val userId = UUID.randomUUID()
        val passwordIds = listOf(UUID.randomUUID(), UUID.randomUUID())
        val revokedAt = LocalDateTime.of(2026, 12, 10, 9, 30)
        val ids = List(2) { UUID.randomUUID() }
        coEvery { grantRepository.findLiveIdsByPasswordIdInAt(passwordIds, revokedAt) } returns ids
        coEvery { grantRepository.updateRevokedAtByIdIn(ids, revokedAt, "PASSWORD_RESET", null) } returns 2
        revokedRead()

        val count = grantManager().revokeGrantsByPasswords(userId, passwordIds, revokedAt)

        assertEquals(2, count)
        coVerifyOrder {
            objectLockRepository.lock(LockKey.User(userId).stripe)
            grantRepository.findLiveIdsByPasswordIdInAt(passwordIds, revokedAt)
            grantRepository.updateRevokedAtByIdIn(ids, revokedAt, "PASSWORD_RESET", null)
        }
        verify { tokenMetrics.recordRevocations("password_reset", null, 2) }
    }

    @Test
    fun `revokeGrantsByPasswords - Revoke nothing for an account that held no password`() = runTest {
        assertEquals(0, grantManager().revokeGrantsByPasswords(UUID.randomUUID(), emptyList(), LocalDateTime.now()))

        coVerify(exactly = 0) { grantRepository.findLiveIdsByPasswordIdInAt(any(), any()) }
    }

    /** Answer [grants] to a revocation reading the grants it wrote. */
    private fun revokedRead(vararg grants: GrantEntity) {
        coEvery { grantRepository.findByIdIn(any()) } returns grants.toList()
    }

    /** An `authorization_code` row of [userId] opened for `web`, carrying `openid` where [openId]. */
    private fun openIdEntity(userId: UUID, openId: Boolean = true, expirationDate: LocalDateTime? = null) = GrantEntity(
        userId = userId,
        clientId = "web",
        audienceId = "audience",
        grantType = "authorization_code",
        grantedScopes = if (openId) arrayOf("openid") else emptyArray(),
        consentedScopes = emptyArray(),
        clientScopes = emptyArray(),
        sessionId = UUID.randomUUID(),
        creationDate = LocalDateTime.now().minusDays(1),
        expirationDate = expirationDate
    ).apply { id = UUID.randomUUID() }

    private fun lifetime(
        entity: GrantEntity,
        tokenCount: Long = 2,
        latestTokenExpirationDate: LocalDateTime? = null,
        unexpiringTokenCount: Long = 0,
        latestCodeExpirationDate: LocalDateTime? = null
    ) = GrantLifetimeEntity(
        grantId = entity.id!!,
        tokenCount = tokenCount,
        latestTokenExpirationDate = latestTokenExpirationDate,
        unexpiringTokenCount = unexpiringTokenCount,
        latestCodeExpirationDate = latestCodeExpirationDate
    )

    /**
     * Resolve `web` to a client whose revoked grants send a logout token where [web], and which has a stream where
     * [stream].
     */
    private fun sentFor(web: Boolean, stream: Boolean = false) {
        coEvery { clientManager.findClientByIdOrNull("web") } returns this.web
        coEvery { logoutTokenManager.isSentFor(this@GrantManagerTest.web) } returns web
        if (!web) every { securityEventManager.isSessionRevokedSentFor(this@GrantManagerTest.web) } returns stream
    }

    /** Revoke [entity] as its client would, the revocation selecting and then reading it by its identifier. */
    private suspend fun revokeAsClient(
        entity: GrantEntity,
        readBack: (LocalDateTime) -> GrantEntity = { revoked(entity, it, "CLIENT") }
    ) {
        val ids = listOf(entity.id!!)
        val revokedAt = selected(ids, live = ids, exchanged = emptyList(), "CLIENT", null)
        coEvery { grantRepository.findByIdIn(ids) } answers {
            listOf(readBack(revokedAt.captured.truncatedTo(ChronoUnit.MICROS)))
        }
        grantManager().revokeGrant(GrantMapper().toGrant(entity), GrantRevokedBy.CLIENT, null)
    }

    /** The logout tokens queued for [entity] as the revocation wrote it, each worth delivering until [until]. */
    private fun MockKMatcherScope.writtenFor(entity: GrantEntity, until: LocalDateTime?) =
        match<Map<Grant, Duration?>> { it.keys.single().id == entity.id && it.values.single().isUntil(until) }

    /**
     * Whether this time left, measured as a revocation measures it, runs out at [until], or never where it is null.
     */
    private fun Duration?.isUntil(until: LocalDateTime?): Boolean {
        if (this == null || until == null) return this == null && until == null
        return Duration.between(LocalDateTime.now().plus(this), until).abs() < Duration.ofMinutes(1)
    }

    /** [entity] as a revocation by [revokedBy] at [revokedAt] wrote it. */
    private fun revoked(entity: GrantEntity, revokedAt: LocalDateTime, revokedBy: String, revokedById: UUID? = null) =
        GrantEntity(
            userId = entity.userId,
            clientId = entity.clientId,
            audienceId = entity.audienceId,
            grantType = entity.grantType,
            grantedScopes = entity.grantedScopes,
            consentedScopes = entity.consentedScopes,
            clientScopes = entity.clientScopes,
            sessionId = entity.sessionId,
            actorGrantId = entity.actorGrantId,
            creationDate = entity.creationDate,
            expirationDate = entity.expirationDate,
            revokedAt = revokedAt,
            revokedBy = revokedBy,
            revokedById = revokedById
        ).apply { id = entity.id }

    @Test
    fun `revokeGrant - Queue a logout token for a grant carrying openid until it would have lapsed`() = runTest {
        val entity = openIdEntity(UUID.randomUUID())
        val latestToken = LocalDateTime.now().plusDays(30)
        sentFor(web = true)
        coEvery { grantRepository.findLifetimesByIdIn(listOf(entity.id!!)) } returns listOf(
            lifetime(
                entity,
                latestTokenExpirationDate = latestToken,
                latestCodeExpirationDate = latestToken.minusDays(29)
            )
        )
        coEvery {
            logoutTokenManager.queueLogoutTokens(web, writtenFor(entity, latestToken))
        } returns Unit

        revokeAsClient(entity)
    }

    @Test
    fun `revokeGrant - Hand the record a session told to its client's stream, until it would have lapsed`() =
        runTest {
            val entity = openIdEntity(UUID.randomUUID())
            val latestToken = LocalDateTime.now().plusDays(30)
            sentFor(web = false, stream = true)
            coEvery { grantRepository.findLifetimesByIdIn(listOf(entity.id!!)) } returns listOf(
                lifetime(entity, latestTokenExpirationDate = latestToken)
            )
            coEvery { logoutTokenManager.queueLogoutTokens(web, writtenFor(entity, latestToken)) } returns Unit

            revokeAsClient(entity)

            coVerify {
                auditManager.recordLogoffs(
                    any(), GrantRevokedBy.CLIENT, null, null,
                    match { it.keys == setOf(entity.id) && it.values.single().maxAge.isUntil(latestToken) }
                )
            }
        }

    @Test
    fun `revokeGrant - Queue a logout token until the lifetime of a grant holding a token that never expires`() =
        runTest {
            val grantExpiration = LocalDateTime.now().plusDays(90)
            val entity = openIdEntity(UUID.randomUUID(), expirationDate = grantExpiration)
            sentFor(web = true)
            coEvery { grantRepository.findLifetimesByIdIn(listOf(entity.id!!)) } returns listOf(
                lifetime(entity, latestTokenExpirationDate = LocalDateTime.now().plusHours(1), unexpiringTokenCount = 1)
            )
            coEvery {
                logoutTokenManager.queueLogoutTokens(web, writtenFor(entity, grantExpiration))
            } returns Unit

            revokeAsClient(entity)
        }

    @Test
    fun `revokeGrant - Queue a logout token for ever where a token never expires and the grant has no lifetime`() =
        runTest {
            val entity = openIdEntity(UUID.randomUUID())
            sentFor(web = true)
            coEvery { grantRepository.findLifetimesByIdIn(listOf(entity.id!!)) } returns listOf(
                lifetime(entity, unexpiringTokenCount = 1)
            )
            coEvery {
                logoutTokenManager.queueLogoutTokens(web, writtenFor(entity, null))
            } returns Unit

            revokeAsClient(entity)
        }

    @Test
    fun `revokeGrant - Queue no logout token for a grant whose code was never exchanged`() = runTest {
        val entity = openIdEntity(UUID.randomUUID())
        sentFor(web = true)
        coEvery { grantRepository.findLifetimesByIdIn(listOf(entity.id!!)) } returns listOf(
            lifetime(entity, tokenCount = 0, latestCodeExpirationDate = LocalDateTime.now().plusMinutes(1))
        )

        revokeAsClient(entity)

        coVerify(exactly = 0) { logoutTokenManager.queueLogoutTokens(any(), any()) }
    }

    @Test
    fun `revokeGrant - Queue no logout token for a grant without openid`() = runTest {
        val entity = openIdEntity(UUID.randomUUID(), openId = false)

        revokeAsClient(entity)

        coVerify(exactly = 0) { grantRepository.findLifetimesByIdIn(any()) }
    }

    @Test
    fun `revokeGrant - Read no lifetime for a client told neither by a logout token nor by its stream`() = runTest {
        val entity = openIdEntity(UUID.randomUUID())
        sentFor(web = false)

        revokeAsClient(entity)

        coVerify(exactly = 0) { grantRepository.findLifetimesByIdIn(any()) }
    }

    @Test
    fun `revokeGrant - Record a Logoff for the grants it wrote, revoked as the revocation says`() = runTest {
        val entity = openIdEntity(UUID.randomUUID(), openId = false)

        revokeAsClient(entity)

        coVerifyOrder {
            grantRepository.updateRevokedAtByIdIn(listOf(entity.id!!), any(), "CLIENT", null)
            auditManager.recordLogoffs(
                match { it.map(Grant::id) == listOf(entity.id) }, GrantRevokedBy.CLIENT, null, null, emptyMap()
            )
        }
    }

    @Test
    fun `revokeGrant - Record no Logoff and queue no logout token for a grant another revocation wrote first`() =
        runTest {
            val entity = openIdEntity(UUID.randomUUID())

            revokeAsClient(entity) { revoked(entity, it.minusSeconds(1), "ADMIN", UUID.randomUUID()) }

            coVerify { auditManager.recordLogoffs(emptyList(), GrantRevokedBy.CLIENT, null, null, emptyMap()) }
            coVerify(exactly = 0) { clientManager.findClientByIdOrNull(any()) }
        }

    @Test
    fun `revokeGrant - Record no revocation whose logout tokens could not be queued`() = runTest {
        val entity = openIdEntity(UUID.randomUUID())
        sentFor(web = true)
        coEvery { grantRepository.findLifetimesByIdIn(listOf(entity.id!!)) } returns listOf(lifetime(entity))
        coEvery { logoutTokenManager.queueLogoutTokens(web, any()) } throws IllegalStateException("No connection")

        assertThrows<IllegalStateException> { revokeAsClient(entity) }

        verify(exactly = 0) { tokenMetrics.recordRevocations(any(), any(), any()) }
    }

    @Test
    fun `revokeGrants - Select, write and read the grants it reaches in chunks`() = runTest {
        val entities = List(1001) { clientCredentialsEntity() }
        matching(first = entities, again = entities)
        val selects = mutableListOf<Collection<UUID>>()
        val updates = mutableListOf<List<UUID>>()
        val reads = mutableListOf<Collection<UUID>>()
        coEvery { grantRepository.findLiveIdsByIdInAt(capture(selects), any()) } answers { firstArg<List<UUID>>() }
        coEvery { grantRepository.findLiveIdsByActorGrantIdInAt(any(), any()) } returns emptyList()
        coEvery { grantRepository.updateRevokedAtByIdIn(capture(updates), any(), "ADMIN", null) } answers {
            firstArg<List<UUID>>().size
        }
        coEvery { grantRepository.findByIdIn(capture(reads)) } returns emptyList()

        val count = grantManager().revokeGrants(
            GrantRevocationCriteria(clientIds = setOf("client")),
            GrantRevokedBy.ADMIN,
            null
        )

        assertEquals(1001, count)
        assertEquals(listOf(1000, 1), selects.map { it.size })
        assertEquals(listOf(1000, 1), updates.map { it.size })
        assertEquals(listOf(1000, 1), reads.map { it.size })
    }

    @Test
    fun `revokeGrants - Count the grants the update wrote rather than the grants it selected`() = runTest {
        val actor = clientCredentialsEntity()
        matching(first = listOf(actor), again = listOf(actor))
        val ids = listOf(actor.id!!)
        // Another revocation took one of the grants exchanged from it out of service after the select.
        val exchanged = listOf(UUID.randomUUID(), UUID.randomUUID())
        selected(ids, live = ids, exchanged = exchanged, "ADMIN", null, written = 2)
        revokedRead()

        val count = grantManager().revokeGrants(
            GrantRevocationCriteria(clientIds = setOf("client")),
            GrantRevokedBy.ADMIN,
            null
        )

        assertEquals(2, count)
    }

    @Test
    fun `revokeGrants - Write a grant both matched and exchanged from one matched once`() = runTest {
        val actor = clientCredentialsEntity()
        val exchanged = clientCredentialsEntity()
        matching(first = listOf(actor, exchanged), again = listOf(actor, exchanged))
        val ids = listOf(actor.id!!, exchanged.id!!)
        coEvery { grantRepository.findLiveIdsByIdInAt(ids, any()) } returns ids
        coEvery { grantRepository.findLiveIdsByActorGrantIdInAt(ids, any()) } returns listOf(exchanged.id!!)
        coEvery { grantRepository.updateRevokedAtByIdIn(ids, any(), "ADMIN", null) } returns 2
        revokedRead()

        val count = grantManager().revokeGrants(
            GrantRevocationCriteria(clientIds = setOf("client")),
            GrantRevokedBy.ADMIN,
            null
        )

        assertEquals(2, count)
    }

    @Test
    fun `findByIdOrNull - Return null where there is no grant`() = runTest {
        val id = UUID.randomUUID()
        coEvery { grantRepository.findById(id) } returns null

        assertNull(grantManager().findByIdOrNull(id))
    }

    @Test
    fun `findByIdOrNull - Return the grant the row describes`() = runTest {
        val saved = captureSave()
        val created = grantManager().createClientCredentialsGrant("client", "audience", emptyList())
        coEvery { grantRepository.findById(created.id) } returns saved.captured

        assertEquals(created, grantManager().findByIdOrNull(created.id))
    }

    /** A `client_credentials` row, revoked where [revokedAt] is given and ending at [expirationDate]. */
    private fun clientCredentialsEntity(
        expirationDate: LocalDateTime? = null,
        revokedAt: LocalDateTime? = null
    ) = GrantEntity(
        userId = null,
        clientId = "client",
        audienceId = "audience",
        grantType = "client_credentials",
        grantedScopes = emptyArray(),
        consentedScopes = emptyArray(),
        clientScopes = emptyArray(),
        creationDate = LocalDateTime.now().minusDays(1),
        expirationDate = expirationDate,
        revokedAt = revokedAt,
        revokedBy = revokedAt?.let { GrantRevokedBy.ADMIN.name }
    ).apply { id = UUID.randomUUID() }

    @Test
    fun `getStatus - Read a grant a revocation would reach as live`() {
        val grant = GrantMapper().toGrant(clientCredentialsEntity())

        assertEquals(GrantStatus.LIVE, grantManager().getStatus(grant, live = true, LocalDateTime.now()))
    }

    @Test
    fun `getStatus - Read a revoked grant as revoked, even past its lifetime`() {
        val now = LocalDateTime.now()
        val grant = GrantMapper().toGrant(
            clientCredentialsEntity(expirationDate = now.minusMinutes(1), revokedAt = now.minusHours(1))
        )

        assertEquals(GrantStatus.REVOKED, grantManager().getStatus(grant, live = false, now))
    }

    @Test
    fun `getStatus - Read a grant past its lifetime as expired rather than lapsed`() {
        val now = LocalDateTime.now()
        val grant = GrantMapper().toGrant(clientCredentialsEntity(expirationDate = now.minusMinutes(1)))

        assertEquals(GrantStatus.EXPIRED, grantManager().getStatus(grant, live = false, now))
    }

    @Test
    fun `getStatus - Read a grant neither revoked nor past its lifetime, holding nothing, as lapsed`() {
        val now = LocalDateTime.now()
        val grant = GrantMapper().toGrant(clientCredentialsEntity(expirationDate = now.plusDays(1)))

        assertEquals(GrantStatus.LAPSED, grantManager().getStatus(grant, live = false, now))
    }

    @Test
    fun `listWithStatus - Read every grant, each live where a revocation now would reach it`() = runTest {
        val live = clientCredentialsEntity()
        val lapsed = clientCredentialsEntity()
        coEvery { grantRepository.findAll() } returns flowOf(live, lapsed)
        coEvery { grantRepository.findLiveIdsAt(any()) } returns listOf(live.id!!)

        val result = grantManager().listWithStatus()

        assertEquals(
            mapOf(live.id to GrantStatus.LIVE, lapsed.id to GrantStatus.LAPSED),
            result.associate { it.grant.id to it.status }
        )
    }

    @Test
    fun `findWithStatusByIdOrNull - Return null where there is no grant`() = runTest {
        val id = UUID.randomUUID()
        coEvery { grantRepository.findById(id) } returns null

        assertNull(grantManager().findWithStatusByIdOrNull(id))
    }

    @Test
    fun `findWithStatusByIdOrNull - Read the grant live where a revocation now would reach it`() = runTest {
        val entity = clientCredentialsEntity()
        coEvery { grantRepository.findById(entity.id!!) } returns entity
        coEvery { grantRepository.findLiveByIdAt(entity.id!!, any()) } returns entity

        assertEquals(GrantStatus.LIVE, grantManager().findWithStatusByIdOrNull(entity.id!!)?.status)
    }

    @Test
    fun `verifyOpenedFor - Accept a grant opened for the client and its audience`() {
        val result = grantManager().verifyOpenedFor(
            grantOpenedFor("client", "audience"),
            clientOf("client", "audience")
        )

        assertEquals(GrantOpenedForResult.Opened, result)
    }

    @Test
    fun `verifyOpenedFor - Refuse a grant opened for another client`() {
        val client = mockk<Client> { every { id } returns "another-client" }

        val result = grantManager().verifyOpenedFor(mockk { every { clientId } returns "client" }, client)

        assertEquals(GrantOpenedForResult.OpenedForAnotherClient("client", "another-client"), result)
    }

    @Test
    fun `verifyOpenedFor - Refuse a grant whose client has moved to another audience`() {
        val result = grantManager().verifyOpenedFor(
            grantOpenedFor("client", "audience"),
            clientOf("client", "another-audience")
        )

        assertEquals(GrantOpenedForResult.OpenedForAnotherAudience("audience", "client", "another-audience"), result)
    }

    @Test
    fun `toOAuth2Exception - Answer a refusal as invalid_grant under its own code and values`() {
        val exception = GrantOpenedForResult.OpenedForAnotherAudience("audience", "client", "another-audience")
            .toOAuth2Exception()

        assertEquals(INVALID_GRANT, exception.errorCode)
        assertEquals("grant.mismatching_audience", exception.detailsId)
        assertEquals("description.grant.mismatching_audience", exception.descriptionId)
        assertEquals("another-audience", exception.values["clientAudienceId"])
    }

    @Test
    fun `checkLive - Refuse a grant that was revoked`() {
        val grant = mockk<Grant> { every { revoked } returns true }

        val exception = assertThrows<OAuth2Exception> { grantManager().checkLive(grant) }

        assertEquals("grant.revoked", exception.detailsId)
    }

    @Test
    fun `checkLive - Refuse a grant past its lifetime`() {
        val grant = mockk<Grant> {
            every { revoked } returns false
            every { expired } returns true
        }

        val exception = assertThrows<OAuth2Exception> { grantManager().checkLive(grant) }

        assertEquals("grant.expired", exception.detailsId)
    }

    @Test
    fun `checkLive - Accept a grant neither revoked nor past its lifetime`() {
        val grant = mockk<Grant> {
            every { revoked } returns false
            every { expired } returns false
        }

        grantManager().checkLive(grant)
    }

    private fun grantOpenedFor(clientId: String, audienceId: String): Grant = mockk {
        every { this@mockk.clientId } returns clientId
        every { this@mockk.audienceId } returns audienceId
    }

    private fun clientOf(id: String, audienceId: String): Client = mockk {
        every { this@mockk.id } returns id
        every { audience.id } returns audienceId
    }

    /** A grant asked for nothing but the account it names. */
    private fun grantNaming(userId: UUID?): Grant = mockk { every { this@mockk.userId } returns userId }

    @Test
    fun `checkUserPromoted - Accept a grant naming an account a sign-up finished`() = runTest {
        val userId = UUID.randomUUID()
        coEvery { userManager.findByIdOrNull(userId) } returns mockk()

        grantManager().checkUserPromoted(grantNaming(userId))
    }

    @Test
    fun `checkUserPromoted - Refuse a grant naming an account no sign-up finished`() = runTest {
        val userId = UUID.randomUUID()
        coEvery { userManager.findByIdOrNull(userId) } returns null

        val exception = assertThrows<OAuth2Exception> { grantManager().checkUserPromoted(grantNaming(userId)) }

        assertEquals(INVALID_GRANT, exception.errorCode)
        assertEquals("grant.invalid_user", exception.detailsId)
        assertEquals("description.grant.invalid_user", exception.descriptionId)
    }

    @Test
    fun `checkUserPromoted - Accept a grant naming no user without reading an account`() = runTest {
        grantManager().checkUserPromoted(grantNaming(userId = null))

        coVerify(exactly = 0) { userManager.findByIdOrNull(any()) }
    }

}
