package com.sympauthy.api.resource

import com.sympauthy.business.claim.model.StandardClaimGroup
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import org.junit.jupiter.api.Assertions.assertTrue
import kotlin.reflect.KClass
import kotlin.reflect.full.memberProperties
import kotlin.reflect.jvm.javaGetter

/**
 * The values [property] of [resource] declares it admits, in the order the document lists them: those
 * of its own schema, or of its items where it is a list declared with an [ArraySchema].
 *
 * Read off the getter, which is where a resource writes its schema: `@get:Schema` is what survives to the
 * property the document is generated from.
 */
internal fun allowableValuesOf(resource: KClass<*>, property: String): List<String> {
    val getter = resource.memberProperties.single { it.name == property }.javaGetter
    val values = getter?.getAnnotation(ArraySchema::class.java)?.schema?.allowableValues
        ?: getter?.getAnnotation(Schema::class.java)?.allowableValues
    return values?.toList().orEmpty()
}

/**
 * The description [property] of [resource] carries in its schema, read off the getter as
 * [allowableValuesOf] reads its values, or an empty one where it has none.
 */
internal fun descriptionOf(resource: KClass<*>, property: String): String =
    resource.memberProperties.single { it.name == property }.javaGetter
        ?.getAnnotation(Schema::class.java)
        ?.description
        .orEmpty()

/**
 * Assert the description of the `group` property of every [resources] names each [StandardClaimGroup] as
 * its identifier in backticks: a group is an open set, so the standard ones are named in prose rather than
 * declared as the values it admits.
 */
internal fun assertEveryStandardClaimGroupDescribed(vararg resources: KClass<*>) {
    resources.forEach { resource ->
        val description = descriptionOf(resource, "group")
        StandardClaimGroup.entries.forEach {
            assertTrue("`${it.id}`" in description, "${resource.simpleName}.group names ${it.id}")
        }
    }
}
