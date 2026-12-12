package com.sympauthy.business.audit

import com.sympauthy.platform.PublishedUnderAnotherName

/**
 * What a recorded security event says happened: an OCSF 1.9.0 class and one of its activities. Which events are
 * recorded under each is `docs/design/audit.md`.
 */
enum class AuditActivity(
    val ocsfClass: OcsfClass,
    val activityId: Int,
    val activityName: String
) : PublishedUnderAnotherName {
    LOGON(OcsfClass.AUTHENTICATION, 1, "Logon"),
    LOGOFF(OcsfClass.AUTHENTICATION, 2, "Logoff"),
    ACCOUNT_SWITCH(OcsfClass.AUTHENTICATION, 7, "Account Switch"),
    CREATE_USER(OcsfClass.USER_MANAGEMENT, 1, "Create"),
    UPDATE_USER(OcsfClass.USER_MANAGEMENT, 2, "Update"),
    PASSWORD_RESET(OcsfClass.USER_MANAGEMENT, 9, "Password Reset"),
    ENABLE_MFA_FACTORS(OcsfClass.USER_MANAGEMENT, 12, "Enable MFA Factors"),
    DISABLE_MFA_FACTORS(OcsfClass.USER_MANAGEMENT, 13, "Disable MFA Factors"),
    ASSIGN_PRIVILEGES(OcsfClass.USER_MANAGEMENT, 14, "Assign Privileges"),
    REMOVE_PRIVILEGES(OcsfClass.USER_MANAGEMENT, 15, "Remove Privileges"),
    CREATE_ENTITY(OcsfClass.ENTITY_MANAGEMENT, 1, "Create"),
    DEACTIVATE_ENTITY(OcsfClass.ENTITY_MANAGEMENT, 11, "Deactivate");

    /**
     * The OCSF `type_uid`: the class's uid times a hundred, plus the activity's id.
     */
    val typeUid: Long
        get() = ocsfClass.classUid * 100L + activityId

    /**
     * The OCSF `type_name`, the class's name and the activity's.
     */
    val typeName: String
        get() = "${ocsfClass.className}: $activityName"

    /**
     * The class's and the activity's names in lower case, their words joined by underscores —
     * `authentication.logon` — which is what the administration API lists an event of this activity as.
     */
    override val publishedName: String
        get() = "${ocsfClass.className.toSnakeCase()}.${activityName.toSnakeCase()}"

    /**
     * The name the log record exporting an event of this activity carries: `ocsf.`, then [publishedName].
     */
    val eventName: String
        get() = "ocsf.$publishedName"
}

/**
 * The OCSF 1.9.0 classes the record holds events of, all of the Identity & Access Management category.
 */
enum class OcsfClass(
    val classUid: Int,
    val className: String
) {
    AUTHENTICATION(3002, "Authentication"),
    ENTITY_MANAGEMENT(3004, "Entity Management"),
    USER_MANAGEMENT(3007, "User Management");

    val categoryUid: Int
        get() = 3

    val categoryName: String
        get() = "Identity & Access Management"
}

private fun String.toSnakeCase(): String = lowercase().replace(' ', '_')
