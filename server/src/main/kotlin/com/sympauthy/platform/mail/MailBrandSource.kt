package com.sympauthy.platform.mail

/**
 * The brand a mail is drawn in and signed under, read when the mail is sent. The mail kit
 * (`views/mails/kit.ftl`) reads the model [resolve] answers as its `brand`.
 */
interface MailBrandSource {

    /**
     * The name a mail is signed under.
     */
    val displayName: String

    /**
     * The `brand` model of a mail, read at every mail.
     */
    fun resolve(): Map<String, Any>
}
