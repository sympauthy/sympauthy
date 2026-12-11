package com.sympauthy.it.feature

import com.sympauthy.api.client.api.AdminApi
import com.sympauthy.api.client.api.ClientApi
import com.sympauthy.api.client.model.AdminCreateInvitationInputResource
import com.sympauthy.api.client.model.AdminInvitationActorResourceKind
import com.sympauthy.api.client.model.AdminInvitationDetailResource
import com.sympauthy.api.client.model.AdminInvitationSummaryResource
import com.sympauthy.api.client.model.ClientCreateInvitationInputResource
import com.sympauthy.it.AbstractSympauthyIT
import com.sympauthy.it.Database
import com.sympauthy.testcontainers.Client
import com.sympauthy.testcontainers.SympauthyContainer
import com.sympauthy.testcontainers.flow.InteractiveFlowRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.fail
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.UUID

/**
 * Feature scenario — **an administrator reading an invitation sees who created it, who signed up with it and
 * who revoked it.**
 *
 * The first administrator signs up with the `first-admin` bootstrap invitation, which then reads as created by
 * that key and names the administrator as the person who signed up. An invitation the administrator creates
 * reads as theirs, and revoking it answers them as its revoker, both named by their address. An invitation a
 * client creates and then revokes through the client API reads as the client's both times, named by its display
 * name. Listed, an invitation names its creator without the person behind it.
 *
 * The sequence is what takes the whole instance: the bootstrap writes an invitation at startup, the flow
 * consumes it, and the administration and client APIs create, revoke and read the rest.
 *
 * Issue: [#818](https://github.com/sympauthy/sympauthy/issues/818).
 */
@Tag("feature")
class InvitationAdministrationFeatureIT : AbstractSympauthyIT() {

    @ParameterizedTest(name = "an invitation names who created, consumed and revoked it on {0}")
    @EnumSource(Database::class)
    fun namesWhoCreatedConsumedAndRevokedIt(database: Database) {
        withAdminAndApp(database) { sympauthy, admin ->
            val adminToken = signUpFirstAdmin(sympauthy, admin, ADMIN_EMAIL)

            val bootstrap = listInvitations(sympauthy, adminToken)
                .single { it.createdBy.kind == AdminInvitationActorResourceKind.BOOTSTRAP }
            assertEquals("first-admin", bootstrap.createdBy.id, "the bootstrap invitation should name its key")
            val consumed = getInvitation(sympauthy, adminToken, bootstrap.invitationId)
            val adminId = consumed.user?.userId ?: fail("the invitation should name who signed up with it")
            assertEquals(ADMIN_EMAIL, consumed.user?.claims?.get("email"), "and name them by their address")

            val created = withApiClient(sympauthy, token = adminToken) { ctx ->
                ctx.getBean(AdminApi::class.java)
                    .createInvitation(AdminCreateInvitationInputResource(audienceId = "default"))
                    .block()
                    ?.body()
            } ?: fail("the administrator should create an invitation")
            getInvitation(sympauthy, adminToken, created.invitationId).createdBy.let {
                assertAdmin(adminId, it.kind, it.id, it.user?.claims, "created")
            }

            val revoked = withApiClient(sympauthy, token = adminToken) { ctx ->
                ctx.getBean(AdminApi::class.java).revokeInvitation(created.invitationId).block()
            } ?: fail("the administrator should revoke the invitation")
            revoked.createdBy.let { assertAdmin(adminId, it.kind, it.id, it.user?.claims, "created") }
            val revokedBy = revoked.revokedBy ?: fail("the revocation should name who revoked it")
            assertAdmin(adminId, revokedBy.kind, revokedBy.id, revokedBy.user?.claims, "revoked")

            val clientToken = clientCredentialsToken(
                sympauthy, APP_CLIENT_ID, APP_CLIENT_SECRET, "invitations:read", "invitations:write"
            )
            val fromClient = withApiClient(sympauthy, token = clientToken) { ctx ->
                val clientApi = ctx.getBean(ClientApi::class.java)
                val invitation = clientApi.createInvitation1(ClientCreateInvitationInputResource()).block()?.body()
                    ?: fail("the client should create an invitation")
                clientApi.revokeInvitation1(invitation.invitationId).block()
                invitation.invitationId
            }
            val readFromClient = getInvitation(sympauthy, adminToken, fromClient)
            readFromClient.createdBy.let { assertClient(it.kind, it.id, it.displayName, it.user, "created") }
            (readFromClient.revokedBy ?: fail("the invitation should name who revoked it")).let {
                assertClient(it.kind, it.id, it.displayName, it.user, "revoked")
            }

            val listed = listInvitations(sympauthy, adminToken).associateBy { it.invitationId }
            assertEquals(3, listed.size, "every invitation should be listed: $listed")
            listed.values.forEach {
                assertNull(it.createdBy.user, "invitation ${it.invitationId} should be listed without a person")
            }
            assertEquals(APP_DISPLAY_NAME, listed.getValue(fromClient).createdBy.displayName)
            assertEquals(adminId, listed.getValue(bootstrap.invitationId).userId, "the list should keep user_id")
        }
    }

    /**
     * Takes the members of an actor rather than its model: the generated client answers a `created_by` and a
     * `revoked_by` in a model each, though the server answers both in one shape.
     */
    private fun assertAdmin(
        adminId: UUID,
        kind: AdminInvitationActorResourceKind,
        id: String,
        claims: Map<String, Any>?,
        what: String,
    ) {
        assertEquals(AdminInvitationActorResourceKind.ADMIN, kind, "an administrator $what the invitation")
        assertEquals(adminId.toString(), id, "the invitation should name who $what it")
        assertEquals(ADMIN_EMAIL, claims?.get("email"), "and name them by their address")
    }

    /** [assertAdmin] for the client that [what] an invitation. */
    private fun assertClient(
        kind: AdminInvitationActorResourceKind,
        id: String,
        displayName: String?,
        user: Any?,
        what: String,
    ) {
        assertEquals(AdminInvitationActorResourceKind.CLIENT, kind, "a client $what the invitation")
        assertEquals(APP_CLIENT_ID, id, "the invitation should name the client that $what it")
        assertEquals(APP_DISPLAY_NAME, displayName, "and name it by its display name")
        assertNull(user, "a client is no person")
    }

    /**
     * Starts a container holding the admin client of the registry it hands [block], and a confidential client
     * creating and revoking invitations through the client API.
     *
     * `features.grant-unhandled-scopes` is what hands the client its invitation scopes, there being no granting
     * rule for them. Its default scopes are emptied: the template's are not among the ones it allows, and a client
     * scope is never a default one. The `default` audience enables invitations, which an audience leaves off unless
     * told to.
     */
    private fun withAdminAndApp(
        database: Database,
        block: (SympauthyContainer, InteractiveFlowRegistry) -> Unit,
    ) {
        database.createFixture().use { fixture ->
            InteractiveFlowRegistry.forClient(Client.publicClient(ADMIN_CLIENT_ID)).use { admin ->
                val app = mapOf(
                    "features" to mapOf("grant-unhandled-scopes" to true),
                    "audiences" to mapOf("default" to mapOf("invitation-enabled" to true)),
                    "clients" to mapOf(
                        APP_CLIENT_ID to mapOf(
                            "public" to false,
                            "secret" to APP_CLIENT_SECRET,
                            "display-name" to APP_DISPLAY_NAME,
                            "audience" to "default",
                            "allowed-grant-types" to listOf("client_credentials"),
                            "allowed-scopes" to listOf("invitations:read", "invitations:write"),
                            "default-scopes" to emptyList<String>(),
                        ),
                    ),
                )
                container(fixture, passwordAuthConfig() and app, admin)
                    .withAdmin()
                    .withAdminClient(admin, "admin:invitations:read", "admin:invitations:write")
                    .use { sympauthy -> withStartedContainer(sympauthy) { block(it, admin) } }
            }
        }
    }

    private fun listInvitations(sympauthy: SympauthyContainer, token: String): List<AdminInvitationSummaryResource> =
        withApiClient(sympauthy, token = token) { ctx ->
            ctx.getBean(AdminApi::class.java).listInvitations().block()
        }?.invitations ?: fail("the invitations should be listed")

    private fun getInvitation(
        sympauthy: SympauthyContainer,
        token: String,
        invitationId: UUID,
    ): AdminInvitationDetailResource = withApiClient(sympauthy, token = token) { ctx ->
        ctx.getBean(AdminApi::class.java).getInvitation(invitationId).block()
    } ?: fail("invitation $invitationId should be read")

    private companion object {
        const val ADMIN_CLIENT_ID = "admin-console"
        const val ADMIN_EMAIL = "admin@example.com"
        const val APP_CLIENT_ID = "app"
        const val APP_CLIENT_SECRET = "invitation-administration-secret-value"
        const val APP_DISPLAY_NAME = "App"
    }
}
