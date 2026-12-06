package com.sympauthy.data.key

import io.micronaut.data.repository.kotlin.CoroutineCrudRepository

interface CryptoKeysRepository : CoroutineCrudRepository<CryptoKeysEntity, String> {

    suspend fun findByName(name: String): CryptoKeysEntity?
}
