package com.sympauthy.api.flow.mapper

import com.sympauthy.api.flow.resource.LocaleResource
import com.sympauthy.business.claim.model.Language
import jakarta.inject.Singleton

@Singleton
class LocaleResourceMapper {

    fun toResources(languages: List<Language>): List<LocaleResource> {
        return languages
            .map(::toResource)
            .sortedBy(LocaleResource::id)
    }

    fun toResource(language: Language): LocaleResource {
        return LocaleResource(
            id = language.tag,
            name = language.locale.getDisplayName(language.locale),
        )
    }
}
