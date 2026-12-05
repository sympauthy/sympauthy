package com.sympauthy.data.postgresql.repository.flow.step.linkprovider

import com.sympauthy.data.postgresql.DefaultDataSourceIsPostgreSQL
import com.sympauthy.data.repository.flow.step.linkprovider.InteractiveFlowSessionStepLinkProviderRepository
import io.micronaut.context.annotation.Requires
import io.micronaut.data.model.query.builder.sql.Dialect.POSTGRES
import io.micronaut.data.r2dbc.annotation.R2dbcRepository

@Suppress("unused")
@Requires(condition = DefaultDataSourceIsPostgreSQL::class)
@R2dbcRepository(dialect = POSTGRES)
interface PostgreSQLInteractiveFlowSessionStepLinkProviderRepository :
    InteractiveFlowSessionStepLinkProviderRepository
