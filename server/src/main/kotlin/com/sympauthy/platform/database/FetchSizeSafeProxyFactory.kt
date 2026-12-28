package com.sympauthy.platform.database

import io.r2dbc.proxy.callback.ConnectionHolder
import io.r2dbc.proxy.callback.ProxyConfigHolder
import io.r2dbc.proxy.callback.ProxyFactory
import io.r2dbc.proxy.core.ConnectionInfo
import io.r2dbc.proxy.core.StatementInfo
import io.r2dbc.spi.Statement
import io.r2dbc.spi.Wrapped

/**
 * r2dbc-proxy's [ProxyFactory] — [delegate] — but for the statement it wraps, which answers every call meant to be
 * chained with itself.
 *
 * r2dbc-proxy answers [Statement.fetchSize] with the driver's statement rather than its proxy, and Micronaut Data binds
 * and executes the statement `fetchSize` answered for every query reading several rows: those values and that
 * execution would reach the driver around the proxy's listeners and its bind parameter converter.
 */
class FetchSizeSafeProxyFactory(
    private val delegate: ProxyFactory
) : ProxyFactory by delegate {

    override fun wrapStatement(
        statement: Statement,
        statementInfo: StatementInfo,
        connectionInfo: ConnectionInfo
    ): Statement = FetchSizeSafeStatement(delegate.wrapStatement(statement, statementInfo, connectionInfo))
}

/**
 * The statement [proxy] r2dbc-proxy wrapped, answering every call meant to be chained with itself, so that the next
 * call goes through [proxy] too.
 *
 * It is what [proxy] is besides a statement: the driver's statement unwraps from it, and so do the connection and the
 * configuration of the proxy.
 */
@Suppress("UNCHECKED_CAST")
private class FetchSizeSafeStatement(
    private val proxy: Statement
) : Statement by proxy,
    Wrapped<Statement> by proxy as Wrapped<Statement>,
    ConnectionHolder by proxy as ConnectionHolder,
    ProxyConfigHolder by proxy as ProxyConfigHolder {

    override fun add(): Statement = apply { proxy.add() }

    override fun bind(index: Int, value: Any): Statement = apply { proxy.bind(index, value) }

    override fun bind(name: String, value: Any): Statement = apply { proxy.bind(name, value) }

    override fun bindNull(index: Int, type: Class<*>): Statement = apply { proxy.bindNull(index, type) }

    override fun bindNull(name: String, type: Class<*>): Statement = apply { proxy.bindNull(name, type) }

    override fun fetchSize(rows: Int): Statement = apply { proxy.fetchSize(rows) }

    override fun returnGeneratedValues(vararg columns: String): Statement =
        apply { proxy.returnGeneratedValues(*columns) }
}
