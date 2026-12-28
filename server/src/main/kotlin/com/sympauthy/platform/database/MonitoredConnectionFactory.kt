package com.sympauthy.platform.database

import com.sympauthy.platform.health.DatabaseCallMonitor
import io.micronaut.context.event.BeanCreatedEvent
import io.micronaut.context.event.BeanCreatedEventListener
import io.r2dbc.proxy.callback.ProxyConfigHolder
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import io.r2dbc.spi.ConnectionFactoryMetadata
import io.r2dbc.spi.Wrapped
import jakarta.inject.Inject
import jakarta.inject.Provider
import jakarta.inject.Singleton
import org.reactivestreams.Publisher

/**
 * The connection factory every repository obtains its connections from, making each use of a connection a call to
 * the database that [DatabaseCallMonitor] lets through the database's circuit breaker and reports to its condition.
 *
 * A connection that cannot be obtained is reported whatever the driver says went wrong, a refused password
 * included: the server cannot work without the database either way.
 *
 * A statement on those connections holding a text the database cannot store is refused before it is sent, by
 * [StorableTextBindParameterConverter].
 */
class MonitoredConnectionFactory(
    private val delegate: ConnectionFactory,
    private val databaseCallMonitor: DatabaseCallMonitor
) : ConnectionFactory, Wrapped<ConnectionFactory> {

    private val proxied = databaseCallMonitor.proxy(delegate).also {
        (it as ProxyConfigHolder).proxyConfig.refuseUnstorableText()
    }

    override fun create(): Publisher<out Connection> = databaseCallMonitor.connect(proxied)

    override fun getMetadata(): ConnectionFactoryMetadata = delegate.metadata

    override fun unwrap(): ConnectionFactory = delegate
}

/**
 * Puts a [MonitoredConnectionFactory] in front of every connection factory the context creates.
 */
@Singleton
class MonitoredConnectionFactoryListener(
    @Inject private val databaseCallMonitor: Provider<DatabaseCallMonitor>
) : BeanCreatedEventListener<ConnectionFactory> {

    override fun onCreated(event: BeanCreatedEvent<ConnectionFactory>): ConnectionFactory =
        MonitoredConnectionFactory(event.bean, databaseCallMonitor.get())
}

/**
 * The connection factory the driver created, under every factory wrapped in front of it.
 */
val ConnectionFactory.driverConnectionFactory: ConnectionFactory
    get() {
        var factory = this
        while (factory is Wrapped<*>) {
            factory = factory.unwrap() as? ConnectionFactory ?: break
        }
        return factory
    }
