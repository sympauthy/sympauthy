package com.sympauthy.api.flow.mapper

import com.sympauthy.api.flow.resource.LocaleResource
import com.sympauthy.business.claim.model.Language
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LocaleResourceMapperTest {

    private val mapper = LocaleResourceMapper()

    @Test
    fun `toResources - Name each language in its own language, ordered by tag`() {
        val languages = listOf("fr", "de", "en-US").map { Language.parseOrNull(it)!! }

        val resources = mapper.toResources(languages)

        assertEquals(listOf("de", "en-US", "fr"), resources.map(LocaleResource::id))
        assertEquals(listOf("Deutsch", "English (United States)", "français"), resources.map(LocaleResource::name))
    }
}
