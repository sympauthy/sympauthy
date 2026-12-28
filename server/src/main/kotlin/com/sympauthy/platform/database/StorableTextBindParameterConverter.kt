package com.sympauthy.platform.database

import com.sympauthy.platform.isStorableText
import io.r2dbc.proxy.callback.ProxyConfig
import io.r2dbc.proxy.core.BindInfo
import io.r2dbc.proxy.core.StatementInfo
import io.r2dbc.proxy.listener.BindParameterConverter
import io.r2dbc.proxy.listener.BindParameterConverter.BindOperation
import io.r2dbc.spi.Parameter
import io.r2dbc.spi.Statement

/**
 * Refuses, with an [UnstorableTextException], a statement whose text or bound value holds a character
 * [the database cannot store][isStorableText], before it reaches the driver.
 *
 * PostgreSQL refuses such a value whatever column it is meant for, and H2 stores it, so refusing it here is what
 * answers a caller alike on both. The text is checked too, since a literal written into the statement reaches the
 * database there rather than as a bound value.
 */
object StorableTextBindParameterConverter : BindParameterConverter {

    override fun onCreateStatement(query: String, info: StatementInfo): String {
        if (!isStorableText(query)) throw UnstorableTextException()
        return query
    }

    override fun onBind(info: BindInfo, proxyStatement: Statement, onBind: BindOperation) {
        if (!isStorable(info.binding.boundValue.value)) throw UnstorableTextException()
        onBind.proceed()
    }

    /**
     * Whether [value] holds no text the database cannot store, looking into the parameter, the array, the collection
     * and the map it may be bound as.
     */
    private fun isStorable(value: Any?): Boolean = when (value) {
        is CharSequence -> isStorableText(value.toString())
        is Parameter -> isStorable(value.value)
        is Array<*> -> value.all(::isStorable)
        is Iterable<*> -> value.all(::isStorable)
        is Map<*, *> -> value.all { (key, entry) -> isStorable(key) && isStorable(entry) }
        else -> true
    }
}

/**
 * Have every statement made on a connection this configuration proxies refused by [StorableTextBindParameterConverter]
 * where it holds a text the database cannot store, a statement whose fetch size is set included.
 */
fun ProxyConfig.refuseUnstorableText() {
    bindParameterConverter = StorableTextBindParameterConverter
    val factory = proxyFactory
    if (factory !is FetchSizeSafeProxyFactory) setProxyFactoryFactory { FetchSizeSafeProxyFactory(factory) }
}
