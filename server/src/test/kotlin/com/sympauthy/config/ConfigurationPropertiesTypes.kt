package com.sympauthy.config

import com.sympauthy.compiledClassesOf
import io.micronaut.context.annotation.ConfigurationProperties
import io.micronaut.context.annotation.EachProperty

/**
 * The properties classes of every configuration domain, found by their annotation wherever their domain's
 * package puts them: each class carrying `@ConfigurationProperties` or `@EachProperty`, the classes nested in
 * one, and the types of the server's own they extend, which declare the fields of more than one owner and
 * carry no annotation themselves.
 */
internal val configurationPropertiesTypes: List<Class<*>> by lazy {
    val classes = compiledClassesOf("com.sympauthy.config")
    val owned = classes.filter { type -> generateSequence(type) { it.enclosingClass }.any(::isAnnotatedAsProperties) }
    val shared = owned.flatMap { it.interfaces.toList() + listOfNotNull(it.superclass) }.filter { it in classes }
    (owned + shared).distinct()
}

private fun isAnnotatedAsProperties(type: Class<*>): Boolean =
    type.isAnnotationPresent(ConfigurationProperties::class.java) || type.isAnnotationPresent(EachProperty::class.java)
