package com.sympauthy.platform.health


/**
 * What a subject implements to name the dependencies its configuration declares, so that `/health` publishes each
 * one's indicator from startup rather than from its first call.
 */
interface ConditionDeclarer {

    /**
     * The conditions of the dependencies the configuration declares, whether or not they have been called.
     */
    suspend fun listDeclared(): List<Condition>
}
