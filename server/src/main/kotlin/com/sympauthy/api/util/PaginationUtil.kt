package com.sympauthy.api.util

import com.sympauthy.api.exception.recoverableHttpExceptionOf
import com.sympauthy.business.collection.model.PageParams
import com.sympauthy.config.advanced.AdvancedConfig
import com.sympauthy.config.advanced.orThrow
import io.micronaut.http.HttpStatus.BAD_REQUEST
import jakarta.inject.Inject
import jakarta.inject.Singleton

const val DEFAULT_PAGE = 0

/**
 * Resolves the paging query parameters for every paged endpoint, so that all of them answer a caller
 * who sends nothing, and a caller who sends something impossible, the same way.
 *
 * It is a bean rather than a function because the bounds it enforces are a deployment's to set.
 */
@Singleton
class PaginationUtil(
    @Inject private val advancedConfig: AdvancedConfig
) {

    /**
     * Resolve the [page] and [size] a caller sent, substituting the configured defaults for the ones
     * left null, and refuse a pair no collection can be read with.
     *
     * A negative [page] is `collection.page.negative`, a [size] below one is
     * `collection.size.too_small`, a [size] above the configured maximum is
     * `collection.size.too_large`, and a [page] whose offset into the collection does not fit in an
     * `Int` is `collection.page.too_large`.
     *
     * That last one is not reachable by asking for an absurd size, since the maximum has already
     * refused it — it is reachable by asking for an ordinary size of an enormous page, and the
     * multiplication is what overflows. It is computed in a `Long` for that reason.
     */
    fun resolvePageParams(
        page: Int?,
        size: Int?
    ): PageParams {
        val pagination = advancedConfig.orThrow().pagination
        val resolvedPage = page ?: DEFAULT_PAGE
        val resolvedSize = size ?: pagination.defaultSize

        if (resolvedPage < 0) {
            throw recoverableHttpExceptionOf(
                BAD_REQUEST, "collection.page.negative", "description.collection.page.negative",
                "page" to resolvedPage.toString()
            )
        }
        if (resolvedSize < 1) {
            throw recoverableHttpExceptionOf(
                BAD_REQUEST, "collection.size.too_small", "description.collection.size.too_small",
                "size" to resolvedSize.toString()
            )
        }
        if (resolvedSize > pagination.maxSize) {
            throw recoverableHttpExceptionOf(
                BAD_REQUEST, "collection.size.too_large", "description.collection.size.too_large",
                "size" to resolvedSize.toString(),
                "maxSize" to pagination.maxSize.toString()
            )
        }

        val maxPage = Int.MAX_VALUE.toLong() / resolvedSize
        if (resolvedPage > maxPage) {
            throw recoverableHttpExceptionOf(
                BAD_REQUEST, "collection.page.too_large", "description.collection.page.too_large",
                "page" to resolvedPage.toString(),
                "size" to resolvedSize.toString(),
                "maxPage" to maxPage.toString()
            )
        }

        return PageParams(
            page = resolvedPage,
            size = resolvedSize
        )
    }
}
