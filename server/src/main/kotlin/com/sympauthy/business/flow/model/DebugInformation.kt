package com.sympauthy.business.flow.model

import com.sympauthy.business.flow.model.DebugInformationType.DATE
import com.sympauthy.business.flow.model.DebugInformationType.PRESENCE
import com.sympauthy.business.flow.model.DebugInformationType.TEXT
import com.sympauthy.business.flow.model.DebugInformationType.TEXT_LIST
import java.time.LocalDateTime

/**
 * One thing a flow or a purpose has to say about where a session stands, written by the handler that owns it for
 * an operator to read.
 *
 * A handler emits a list of these rather than a map: the order is the handler's, and it is the order the
 * operator reads in.
 *
 * **[code] is a key**: renaming or removing one breaks a caller the way renaming a wire field does. Each
 * subtype is one [type]. See `docs/design/interactive-flow.md`.
 */
sealed class DebugInformation {
    /**
     * How [value] is rendered.
     */
    abstract val type: DebugInformationType

    /**
     * What this value is, in snake_case and unique within the flow or the purpose it describes:
     * `primary_credential_proven_at` for `primaryCredentialProvenDate`. It names the field it came from closely
     * enough to grep for, because the operator reading it is on their way into the source.
     */
    abstract val code: String

    /**
     * The value as it stands, or null where the field exists and holds nothing. The code is what says the field
     * is there, so an unset value is published as an absent one rather than as an omitted entry — a field that
     * has gone from the list and a field that is empty are different things.
     */
    abstract val value: Any?

    data class Text(override val code: String, override val value: String?) : DebugInformation() {
        override val type get() = TEXT
    }

    data class TextList(override val code: String, override val value: List<String>?) : DebugInformation() {
        override val type get() = TEXT_LIST
    }

    data class Date(override val code: String, override val value: LocalDateTime?) : DebugInformation() {
        override val type get() = DATE
    }

    /**
     * Whether the session holds a value it does not publish. The handler emitting it says why the value itself
     * is withheld.
     */
    data class Presence(override val code: String, override val value: Boolean?) : DebugInformation() {
        override val type get() = PRESENCE
    }
}

/**
 * How the value of a [DebugInformation] is rendered.
 */
enum class DebugInformationType {
    TEXT,
    TEXT_LIST,
    DATE,
    PRESENCE
}
