package com.sympauthy.data.h2.repository.flow.step.reauthentication

import com.sympauthy.data.h2.DefaultDataSourceIsH2
import com.sympauthy.data.repository.flow.step.reauthentication.InteractiveFlowSessionStepReauthenticationRepository
import io.micronaut.context.annotation.Requires
import io.micronaut.data.model.query.builder.sql.Dialect.H2
import io.micronaut.data.r2dbc.annotation.R2dbcRepository

@Suppress("unused")
@Requires(condition = DefaultDataSourceIsH2::class)
@R2dbcRepository(dialect = H2)
interface H2InteractiveFlowSessionStepReauthenticationRepository : InteractiveFlowSessionStepReauthenticationRepository
