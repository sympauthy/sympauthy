package com.sympauthy.data.h2.repository.flow.step.linkprovider

import com.sympauthy.data.h2.DefaultDataSourceIsH2
import com.sympauthy.data.repository.flow.step.linkprovider.InteractiveFlowSessionStepLinkProviderRepository
import io.micronaut.context.annotation.Requires
import io.micronaut.data.model.query.builder.sql.Dialect.H2
import io.micronaut.data.r2dbc.annotation.R2dbcRepository

@Suppress("unused")
@Requires(condition = DefaultDataSourceIsH2::class)
@R2dbcRepository(dialect = H2)
interface H2InteractiveFlowSessionStepLinkProviderRepository : InteractiveFlowSessionStepLinkProviderRepository
