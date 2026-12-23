package com.sympauthy.it

import com.sympauthy.testcontainers.SympauthyContainer
import org.testcontainers.DockerClientFactory
import org.testcontainers.containers.Network
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import java.util.concurrent.atomic.AtomicInteger

/** A database backing a [SympauthyContainer] for a single test run. */
enum class Database(private val fixtureFactory: () -> DatabaseFixture) {

    /** SympAuthy's default in-memory H2 datasource — nothing extra to start. */
    H2({ DatabaseFixture.H2 }),

    /** A database of its own on the PostgreSQL container the run shares. */
    POSTGRES({ DatabaseFixture.Postgres() });

    fun createFixture(): DatabaseFixture = fixtureFactory()
}

/**
 * Wires a database into a [SympauthyContainer] before it starts, and owns whatever it created for it. Close it
 * (after the SympAuthy container) to release those resources.
 */
sealed interface DatabaseFixture : AutoCloseable {

    /** Applies datasource/network settings to [container] before startup, returning it for chaining. */
    fun applyTo(container: SympauthyContainer): SympauthyContainer

    /** Default in-memory H2 (the container's own default): nothing to wire, nothing to close. */
    data object H2 : DatabaseFixture {
        override fun applyTo(container: SympauthyContainer): SympauthyContainer = container
        override fun close() = Unit
    }

    /** A database created for this fixture on the PostgreSQL container the run shares, and dropped on [close]. */
    class Postgres : DatabaseFixture {

        private val name = "scenario_${created.incrementAndGet()}"

        init {
            sharedPostgres.execute("CREATE DATABASE $name")
        }

        override fun applyTo(container: SympauthyContainer): SympauthyContainer =
            sharedPostgres.applyTo(container, name)

        override fun close() {
            sharedPostgres.execute("DROP DATABASE $name")
        }

        private companion object {
            val created = AtomicInteger()
        }
    }

    /**
     * A PostgreSQL container of its own, which a scenario can [stop] under a running SympAuthy without stopping
     * any other scenario's database.
     */
    class OwnPostgres : DatabaseFixture {

        private val postgres = PostgresContainer()

        override fun applyTo(container: SympauthyContainer): SympauthyContainer =
            postgres.applyTo(container, PostgresContainer.DATABASE)

        /**
         * Stops the database without removing it, so that SympAuthy can no longer reach it and [restart] brings it
         * back with its rows.
         */
        fun stop() {
            DockerClientFactory.instance().client().stopContainerCmd(postgres.containerId).exec()
        }

        /** Starts the database [stop] stopped, under the same alias. */
        fun restart() {
            DockerClientFactory.instance().client().startContainerCmd(postgres.containerId).exec()
        }

        override fun close() = postgres.close()
    }
}

/** Testcontainers removes it, and its network, once the test JVM exits. */
private val sharedPostgres by lazy { PostgresContainer() }

/**
 * A started PostgreSQL container on a dedicated network; SympAuthy joins the same network and connects via the
 * [ALIAS] network alias (host `localhost` port mappings are not reachable between containers).
 */
private class PostgresContainer : AutoCloseable {

    private val network: Network = Network.newNetwork()

    private val container: PostgreSQLContainer = PostgreSQLContainer(DockerImageName.parse(IMAGE))
        .withNetwork(network)
        .withNetworkAliases(ALIAS)
        .withDatabaseName(DATABASE)
        .withUsername(USERNAME)
        .withPassword(PASSWORD)
        .apply { start() }

    val containerId: String get() = container.containerId

    /** Points [sympauthy] at [database] on this container. */
    fun applyTo(sympauthy: SympauthyContainer, database: String): SympauthyContainer = sympauthy
        .withNetwork(network)
        .withDatasource("r2dbc:postgresql://$ALIAS:$PORT/$database", USERNAME, PASSWORD)

    /**
     * Runs [statement] through `psql` inside the container, which spares the suite a JDBC driver; fails when
     * PostgreSQL refuses it.
     */
    fun execute(statement: String) {
        val result = container.execInContainer(
            "psql", "-U", USERNAME, "-d", DATABASE, "-v", "ON_ERROR_STOP=1", "-c", statement,
        )
        check(result.exitCode == 0) { "PostgreSQL refused '$statement': ${result.stderr}" }
    }

    override fun close() {
        container.stop()
        network.close()
    }

    companion object {
        const val IMAGE = "postgres:17-alpine"
        const val ALIAS = "postgres"
        const val PORT = 5432
        const val DATABASE = "sympauthy"
        const val USERNAME = "sympauthy"
        const val PASSWORD = "sympauthy"
    }
}
