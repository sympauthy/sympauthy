package com.sympauthy.data.flow.step.reauthentication

import com.sympauthy.platform.database.DefaultDataSourceIsPostgreSQL
import io.micronaut.context.annotation.Requires
import io.micronaut.data.model.query.builder.sql.Dialect.POSTGRES
import io.micronaut.data.r2dbc.annotation.R2dbcRepository

@Suppress("unused")
@Requires(condition = DefaultDataSourceIsPostgreSQL::class)
@R2dbcRepository(dialect = POSTGRES)
interface PostgreSQLInteractiveFlowSessionStepReauthenticationRepository :
    InteractiveFlowSessionStepReauthenticationRepository
