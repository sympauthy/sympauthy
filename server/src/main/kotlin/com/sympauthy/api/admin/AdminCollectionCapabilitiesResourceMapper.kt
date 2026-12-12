package com.sympauthy.api.admin

import com.sympauthy.business.collection.CollectionCapabilities
import com.sympauthy.business.collection.CollectionField
import com.sympauthy.business.collection.CollectionFieldValue
import com.sympauthy.business.collection.CollectionOperator
import com.sympauthy.business.collection.CollectionSortKey
import com.sympauthy.platform.server.AdminMessages
import com.sympauthy.platform.server.DisplayMessages
import com.sympauthy.platform.wireName
import io.micronaut.context.MessageSource
import jakarta.inject.Inject
import jakarta.inject.Singleton
import java.math.BigDecimal
import java.time.Duration
import java.util.Locale

/**
 * Renders what a collection accepts into the document it publishes about itself.
 *
 * It is the one mapper every collection's capability endpoint goes through, so a field a collection adds
 * reaches a caller without anything being written here.
 */
@Singleton
class AdminCollectionCapabilitiesResourceMapper(
    @Inject @param:AdminMessages private val adminMessageSource: MessageSource,
    @Inject @param:DisplayMessages private val displayMessageSource: MessageSource
) {

    fun toResource(
        capabilities: CollectionCapabilities,
        locale: Locale
    ) = AdminCollectionCapabilitiesResource(
        search = capabilities.searchFields
            .takeIf(List<CollectionField>::isNotEmpty)
            ?.let { fields -> AdminCollectionSearchResource(fields.map(CollectionField::name)) },
        filters = capabilities.filterFields.map { toFilterResource(it, locale) },
        sorts = capabilities.sortFields.map {
            AdminCollectionSortResource(field = it.name, name = nameOf(it, locale))
        },
        defaultSort = capabilities.defaultSort
            .takeIf(List<CollectionSortKey>::isNotEmpty)
            ?.joinToString(",", transform = CollectionSortKey::spelling),
        time = capabilities.time?.let {
            AdminCollectionTimeResource(field = it.field.name, retention = it.retention?.let(::toIsoDuration))
        }
    )

    /**
     * [duration] as an ISO-8601 duration in the largest unit dividing it: `P90D`, `PT36H`, `PT90M`, `PT45S`, and
     * seconds with a fraction where it is not a whole number of seconds, `PT1.5S`.
     *
     * Not [Duration.toString], which never counts days, so a retention a deployment wrote as `90d` would read back
     * as `PT2160H`.
     */
    internal fun toIsoDuration(duration: Duration): String {
        val seconds = duration.seconds
        return when {
            duration.nano != 0 -> {
                val fractional = BigDecimal.valueOf(seconds)
                    .add(BigDecimal.valueOf(duration.nano.toLong(), NANO_DIGITS))
                    .stripTrailingZeros()
                    .toPlainString()
                "PT${fractional}S"
            }
            seconds % SECONDS_PER_DAY == 0L -> "P${seconds / SECONDS_PER_DAY}D"
            seconds % SECONDS_PER_HOUR == 0L -> "PT${seconds / SECONDS_PER_HOUR}H"
            seconds % SECONDS_PER_MINUTE == 0L -> "PT${seconds / SECONDS_PER_MINUTE}M"
            else -> "PT${seconds}S"
        }
    }

    private fun toFilterResource(
        field: CollectionField,
        locale: Locale
    ) = AdminCollectionFilterResource(
        field = field.name,
        name = nameOf(field, locale),
        type = field.type.wireName,
        operators = field.operators.map(CollectionOperator::wireName),
        values = field.values?.map {
            AdminCollectionFilterValueResource(value = it.value, name = nameOf(it, locale))
        }
    )

    private fun nameOf(field: CollectionField, locale: Locale): String =
        nameOf("${field.key}.name", field.name, locale)

    private fun nameOf(value: CollectionFieldValue, locale: Locale): String =
        nameOf("${value.key}.name", value.defaultName, locale)

    /**
     * The name [key] is read under, in [locale], falling back to [default].
     *
     * **The administrator's bundle is read first and the display one after it**, because a field that
     * is something this deployment configured is named by that thing's own key — a claim by
     * `claims.<id>.name`, which is the name an end-user is shown for it — and a deployment that named
     * a claim once has named it here too.
     */
    private fun nameOf(key: String, default: String, locale: Locale): String = adminMessageSource
        .getMessage(key, locale)
        .orElseGet { displayMessageSource.getMessage(key, default, locale) }

    private companion object {
        const val SECONDS_PER_MINUTE = 60L
        const val SECONDS_PER_HOUR = 3_600L
        const val SECONDS_PER_DAY = 86_400L
        const val NANO_DIGITS = 9
    }
}
