package com.sympauthy.api.flow.mapper

import com.sympauthy.api.flow.resource.LocaleResource
import com.sympauthy.business.claim.model.Language
import jakarta.inject.Singleton
import java.util.concurrent.ConcurrentHashMap

@Singleton
class LocaleResourceMapper {

    /**
     * The resource of each language, by tag. A name is read off the runtime's locale data, which does not
     * change while the server runs, so each is looked up once.
     */
    private val resourcesByTag = ConcurrentHashMap<String, LocaleResource>()

    fun toResources(languages: List<Language>): List<LocaleResource> {
        return languages
            .map(::toResource)
            .sortedBy(LocaleResource::id)
    }

    fun toResource(language: Language): LocaleResource {
        return resourcesByTag.getOrPut(language.tag) {
            LocaleResource(
                id = language.tag,
                name = language.locale.getDisplayName(language.locale),
            )
        }
    }
}
