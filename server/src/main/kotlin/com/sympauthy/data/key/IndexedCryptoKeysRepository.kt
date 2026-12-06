package com.sympauthy.data.key

import io.micronaut.data.repository.kotlin.CoroutineCrudRepository

interface IndexedCryptoKeysRepository : CoroutineCrudRepository<IndexedCryptoKeysEntity, Int> {

    suspend fun findByNameAndAlgorithm(name: String, algorithm: String): List<IndexedCryptoKeysEntity>
}
