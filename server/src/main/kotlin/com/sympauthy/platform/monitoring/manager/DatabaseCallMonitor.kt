package com.sympauthy.platform.monitoring.manager

import com.sympauthy.platform.monitoring.model.Condition
import com.sympauthy.platform.monitoring.model.RefusedCallException
import io.r2dbc.proxy.ProxyConnectionFactory
import io.r2dbc.proxy.callback.ConnectionHolder
import io.r2dbc.proxy.callback.ProxyConfigHolder
import io.r2dbc.proxy.core.MethodExecutionInfo
import io.r2dbc.proxy.core.QueryExecutionInfo
import io.r2dbc.proxy.listener.ProxyExecutionListener
import io.r2dbc.spi.Connection
import io.r2dbc.spi.ConnectionFactory
import jakarta.inject.Singleton
import org.reactivestreams.Publisher
import reactor.core.publisher.Mono
import java.util.*

/**
 * Every call this server makes to the database: let through by the database's circuit breaker, and reported to its
 * [Condition], whose state [ConditionMonitor] holds.
 *
 * **A call runs from obtaining a connection to releasing it.** It fails on the first failure [Condition.Database]
 * recognises, whatever surfaced it — the connection that could not be obtained, a statement, a transaction, the
 * connection lost — and succeeds where the connection is released without one. Obtaining the connection is not a
 * success of its own: a database that accepts connections and fails every query on them would otherwise never open
 * its breaker. A failure that is the statement's own, such as a constraint the row breaks, is no failure of the
 * database.
 *
 * `docs/design/logging.md` is the design this implements.
 */
@Singleton
class DatabaseCallMonitor(
    private val conditionMonitor: ConditionMonitor
) {

    /**
     * The call each connection obtained through [proxy] is part of, by the connection the driver created, until the
     * connection is released.
     */
    private val calls: MutableMap<Connection, ConditionCall> = Collections.synchronizedMap(WeakHashMap())

    private val listener = CallListener()

    /**
     * [delegate] behind a proxy reporting what its connections meet to the call each is part of, which [connect]
     * starts. A [delegate] that already is such a proxy, as the one tracing database calls is, is handed the
     * listener and returned, rather than put behind a second proxy every statement and row would go through.
     */
    fun proxy(delegate: ConnectionFactory): ConnectionFactory {
        if (delegate !is ProxyConfigHolder) return ProxyConnectionFactory.builder(delegate).listener(listener).build()
        val listeners = delegate.proxyConfig.listeners.listeners
        if (listener !in listeners) delegate.proxyConfig.addListener(listener)
        return delegate
    }

    /**
     * Obtain a connection from [proxied], which [proxy] built, as a call to the database: refused with a
     * [RefusedCallException] where the database's breaker is open, and otherwise reported once the connection is
     * released, or once it fails.
     */
    fun connect(proxied: ConnectionFactory): Publisher<out Connection> = Mono.defer {
        val call = conditionMonitor.admit(Condition.Database)
        Mono.from(proxied.create())
            .doOnNext { connection -> calls[connection.driverConnection] = call }
            .doOnError { failure -> conditionMonitor.reportCallFailure(call, failure) }
            .doOnCancel { conditionMonitor.abandonCall(call) }
    }

    /**
     * Report [failure], which a connection the driver created as [connection] met, to the call that connection is
     * part of, where it is the database failing.
     */
    private fun reportFailure(connection: Connection?, failure: Throwable?) {
        if (connection == null || failure == null || failure is RefusedCallException) return
        if (!Condition.Database.isFailedBy(failure)) return
        val call = calls[connection] ?: return
        conditionMonitor.reportCallFailure(call, failure)
    }

    private inner class CallListener : ProxyExecutionListener {

        override fun afterQuery(execution: QueryExecutionInfo) {
            reportFailure(execution.connectionInfo?.originalConnection, execution.throwable)
        }

        /**
         * Report what a method of a connection threw, and end the call once the connection is closed. A call already
         * ended with a failure is not ended again.
         */
        override fun afterMethod(execution: MethodExecutionInfo) {
            val connection = execution.connectionInfo?.originalConnection ?: return
            reportFailure(connection, execution.thrown)
            if (execution.method.name != CLOSE) return
            calls.remove(connection)?.let(conditionMonitor::reportCallAnswered)
        }
    }

    private companion object {
        const val CLOSE = "close"

        /**
         * The connection the driver created, which the listener is handed, behind the proxy [proxy] put in front of
         * it.
         */
        val Connection.driverConnection: Connection
            get() = (this as? ConnectionHolder)?.unwrapConnection() ?: this
    }
}
