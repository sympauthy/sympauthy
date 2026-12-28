package com.sympauthy.platform

import com.sympauthy.config.exception.ConfigurationException
import com.sympauthy.exception.LocalizedException
import io.micronaut.context.MessageSource
import io.micronaut.data.exceptions.EntityExistsException
import java.util.*

/**
 * Extracts a key and a localized error message from the [Exception] and return a pair consisting of:
 * - The key that identifies or represents the error.
 * - A localized message that provides additional details about the error, or null if unavailable.
 *
 * For [LocalizedException], the method retrieves a custom key from the [Exception]'s values and uses the details ID
 * to fetch a localized message.
 * For [ConfigurationException], it uses the exception's key and message ID for localization.
 * For generic exceptions, it defaults to the class name of the exception and its message.
 */
fun Exception.getKeyAndLocalizedMessage(messageSource: MessageSource): Pair<String, String?> {
    return when (this) {
        is LocalizedException -> {
            val key = values["key"] ?: "unknown"
            key to messageSource.render(detailsId, values)
        }

        is ConfigurationException -> key to messageSource.render(messageId, values)

        else -> javaClass.name to message
    }
}

/**
 * Whether the write was refused because a row for the key it carried is already there, which is the
 * violation `docs/standards/locking-standard.md` has the manager writing the row translate.
 *
 * This is narrower than the integrity failures the driver raises one exception for: a foreign key with
 * nothing behind it and a column refusing null are this server writing a row it should not have, and
 * they travel on rather than being answered as something the caller sent twice.
 *
 * The cause chain is walked rather than the type matched, because the failure reaches a manager through
 * a transaction interceptor and a coroutine bridge — either of which may wrap it, and a wrapped one a
 * manager did not recognise would silently lose the translation.
 */
internal fun Throwable.isRowAlreadyThere(): Boolean = causeChain().any { it is EntityExistsException }

/**
 * The first failure of type [T] in this failure's chain of causes, itself included, or null where there is none.
 *
 * The chain is walked rather than the type matched, because a failure reaches its reader wrapped by whatever it
 * crossed on its way up.
 */
inline fun <reified T : Throwable> Throwable.causeOfTypeOrNull(): T? = causeChain().filterIsInstance<T>().firstOrNull()

/**
 * This failure and its causes, outermost first, as far as [CAUSE_DEPTH] of them.
 */
fun Throwable.causeChain(): Sequence<Throwable> = generateSequence(this, Throwable::cause).take(CAUSE_DEPTH)

/** Bounded, so an exception whose cause is itself cannot hold the walk open. */
private const val CAUSE_DEPTH = 10

/**
 * Renders the message [messageId] names in [locale], interpolating [values] into its placeholders,
 * or returns null when the bundle holds no such message. [values] admits no null, for the reason
 * `docs/standards/general-code-standard.md` gives.
 */
internal fun MessageSource.renderOrNull(
    messageId: String,
    locale: Locale,
    values: Map<String, Any>
): String? = getMessage(messageId, locale, values).orElse(null)

/**
 * Renders the message [messageId] names for a reader with no locale of their own — an operator
 * reading a log or a health check — and falls back to [messageId] itself when the bundle holds no
 * such message.
 */
internal fun MessageSource.render(messageId: String, values: Map<String, Any>): String =
    renderOrNull(messageId, DEFAULT_LOCALE, values) ?: messageId
