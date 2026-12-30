package com.sympauthy.business.password

import com.sympauthy.business.exception.recoverableBusinessExceptionOf
import com.sympauthy.business.user.User
import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.advanced.orThrow
import com.sympauthy.config.auth.AuthConfig
import com.sympauthy.config.auth.orThrow
import com.sympauthy.data.password.PasswordEntity
import com.sympauthy.data.password.PasswordRepository
import com.sympauthy.platform.lock.LockKey
import com.sympauthy.platform.lock.LockManager
import com.sympauthy.platform.random.RandomGenerator
import jakarta.inject.Inject
import jakarta.inject.Singleton
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.time.LocalDateTime.now
import java.util.*

@Singleton
class PasswordManager(
    @Inject private val hashGenerator: PasswordHashGenerator,
    @Inject private val randomGenerator: RandomGenerator,
    @Inject private val passwordRepository: PasswordRepository,
    @Inject private val lockManager: LockManager,
    @Inject private val uncheckedAdvancedConfig: AdvancedConfig,
    @Inject private val uncheckedAuthConfig: AuthConfig
) {

    /**
     * The rules a password a person chooses is held to, as `auth.by-password` configures them.
     */
    fun getPasswordRules(): List<PasswordRule> = uncheckedAuthConfig.orThrow().byPassword.passwordRules

    /**
     * Throw where [password] breaks one of [getPasswordRules], with the recoverable failure of the first it breaks:
     * `flow.password.too_short` or `flow.password.too_long`.
     *
     * A length counts the Unicode code points of the normal form, so a character outside the Basic Multilingual Plane
     * counts once although it takes two UTF-16 units.
     */
    internal fun validatePassword(password: NormalizedPassword) {
        val length = password.value.codePointCount(0, password.value.length)
        getPasswordRules().forEach { rule ->
            when (rule) {
                is PasswordRule.MinLength -> if (length < rule.value) {
                    throw recoverableBusinessExceptionOf(
                        detailsId = "flow.password.too_short",
                        descriptionId = "description.flow.password.too_short",
                        "minLength" to "${rule.value}"
                    )
                }

                is PasswordRule.MaxLength -> if (length > rule.value) {
                    throw recoverableBusinessExceptionOf(
                        detailsId = "flow.password.too_long",
                        descriptionId = "description.flow.password.too_long",
                        "maxLength" to "${rule.value}"
                    )
                }
            }
        }
    }

    /**
     * Store [password] as a new password of the [user], and return the identifier of the row holding it.
     */
    suspend fun createPassword(user: User, password: HashedPassword): UUID = savePassword(user, password)

    /**
     * Hash the [password] a person chose under a salt of its own, as it would be stored, without storing it.
     *
     * The password hashed is the [NormalizedPassword] of [password], so that two spellings of one text are one
     * password.
     *
     * Throws the recoverable [missingDetailsId], described by [missingDescriptionId], where [password] is absent or
     * blank: each step choosing a password refuses one under a code of its own. Throws the recoverable
     * `flow.password.unpaired_surrogate`, `flow.password.unassigned_code_point` or
     * `flow.password.too_many_combining_marks` where [NormalizedPassword.of] refuses it, and whatever
     * [validatePassword] refuses its normal form with otherwise.
     * Every refusal comes before any salt is drawn, so a password refused costs no hash.
     */
    suspend fun hashPassword(
        password: String?,
        missingDetailsId: String,
        missingDescriptionId: String
    ): HashedPassword {
        // Sign-in refuses a blank password before looking up an account, so one stored here would be a password
        // that can never sign its account in.
        if (password.isNullOrBlank()) {
            throw recoverableBusinessExceptionOf(detailsId = missingDetailsId, descriptionId = missingDescriptionId)
        }
        val normalizedPassword = when (val normalization = NormalizedPassword.of(password)) {
            is PasswordNormalization.Normalized -> normalization.password
            PasswordNormalization.Refused.UNPAIRED_SURROGATE -> throw recoverableBusinessExceptionOf(
                detailsId = "flow.password.unpaired_surrogate",
                descriptionId = "description.flow.password.unpaired_surrogate"
            )

            PasswordNormalization.Refused.UNASSIGNED_CODE_POINT -> throw recoverableBusinessExceptionOf(
                detailsId = "flow.password.unassigned_code_point",
                descriptionId = "description.flow.password.unassigned_code_point"
            )

            PasswordNormalization.Refused.TOO_MANY_COMBINING_MARKS -> throw recoverableBusinessExceptionOf(
                detailsId = "flow.password.too_many_combining_marks",
                descriptionId = "description.flow.password.too_many_combining_marks",
                "maxCombiningMarks" to "${NormalizedPassword.MAX_COMBINING_MARKS_IN_A_ROW}"
            )
        }
        validatePassword(normalizedPassword)

        val hashConfig = uncheckedAdvancedConfig.orThrow().hashConfig
        val salt = randomGenerator.generate(hashConfig.saltLengthInBytes)
        val hashedPassword = hashGenerator.hash(normalizedPassword, salt, PasswordHashGenerator.CREATE)
        return HashedPassword(salt = salt, hash = hashedPassword)
    }

    /**
     * Make [newPassword] the only password the committed [user] signs in with, and return what was replaced: the
     * identifier of the row now holding [newPassword], and those of the passwords it replaced, which are deleted
     * whether they had expired or not.
     *
     * The passwords are read under the account's [LockKey.User], held until the caller's transaction ends, so two
     * replacements of one account are serialised: without it each reads the same passwords, deletes them, and
     * leaves its own beside the other's.
     */
    suspend fun replacePasswords(user: User, newPassword: HashedPassword): PasswordReplacement =
        lockManager.withLock(listOf(LockKey.User(user.id))) {
            val replacedIds = passwordRepository.findByUserId(user.id).mapNotNull(PasswordEntity::id)
            if (replacedIds.isNotEmpty()) {
                passwordRepository.deleteByIdIn(replacedIds)
            }
            PasswordReplacement(
                passwordId = savePassword(user, newPassword),
                replacedPasswordIds = replacedIds
            )
        }

    /**
     * Return true where the password identified by [passwordId] is still one of [user]'s, expired or not, and false
     * where it was replaced since.
     *
     * It is read under the account's [LockKey.User], held until the caller's transaction ends, so a replacement
     * either committed before it and is seen, or waits for that transaction and finds what it wrote.
     */
    suspend fun isPasswordStored(user: User, passwordId: UUID): Boolean =
        lockManager.withLock(listOf(LockKey.User(user.id))) {
            passwordRepository.findByUserId(user.id).any { it.id == passwordId }
        }

    private suspend fun savePassword(user: User, password: HashedPassword): UUID {
        val entity = PasswordEntity(
            userId = user.id,
            salt = password.salt,
            hashedPassword = password.hash,
            creationDate = now(),
            expirationDate = null,
            sessionId = user.sessionId
        )
        return passwordRepository.save(entity).id!!
    }

    /**
     * A stored password is usable if it never expires or its expiration is still in the future.
     */
    private fun PasswordEntity.isUsable(): Boolean =
        expirationDate == null || expirationDate.isAfter(now())

    /**
     * Return true if the [user] has any non-expired password stored — i.e. a password
     * credential that [findMatchingPasswordIdOrNull] could match against. Used to offer the password method only when
     * the account actually has one (e.g. during re-authentication).
     *
     * Where [includesExpired] is true, an expired password counts too: the account has a password to replace, if
     * none to sign in with.
     */
    suspend fun hasPassword(user: User, includesExpired: Boolean = false): Boolean {
        return passwordRepository.findByUserId(user.id).any { includesExpired || it.isUsable() }
    }

    /**
     * Return the identifier of the non-expired password stored for the [user] that [password] matches, or null
     * where it matches none.
     *
     * [password] is compared as its [NormalizedPassword], the form [hashPassword] stores. One [NormalizedPassword.of]
     * refuses has no normal form to compare, and matches nothing whatever is stored.
     */
    suspend fun findMatchingPasswordIdOrNull(user: User, password: String): UUID? = coroutineScope {
        val normalization = NormalizedPassword.of(password) as? PasswordNormalization.Normalized
            ?: return@coroutineScope null
        val normalizedPassword = normalization.password
        val usable = passwordRepository.findByUserId(user.id).filter { it.isUsable() }
        usable.map { async { isPasswordMatching(it, normalizedPassword) } }
            .let { awaitAll(*it.toTypedArray()) }
            .zip(usable)
            .firstOrNull { (matching, _) -> matching }
            ?.second
            ?.id
    }

    /**
     * Return true if the [password] matches the one in the [entity].
     *
     * To perform the test, the [password] is hashed using the salt of the password stored in the [entity].
     * Then the resulting hash and the hashed password stored in the [entity] are compared.
     */
    internal suspend fun isPasswordMatching(entity: PasswordEntity, password: NormalizedPassword): Boolean {
        val hashPassword = hashGenerator.hash(password, entity.salt, PasswordHashGenerator.VERIFY)
        return hashPassword.contentEquals(entity.hashedPassword)
    }

    /**
     * What [replacePasswords] replaced: the identifier of the password now stored, [passwordId], and those of
     * the passwords it took the place of, [replacedPasswordIds].
     */
    class PasswordReplacement(
        val passwordId: UUID,
        val replacedPasswordIds: List<UUID>
    )
}
