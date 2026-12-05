package com.sympauthy.data.h2.repository.flow.type.oauth2authorize

import com.sympauthy.data.h2.DefaultDataSourceIsH2
import com.sympauthy.data.repository.flow.type.oauth2authorize.InteractiveFlowSessionTypeOAuth2AuthorizeRepository
import io.micronaut.context.annotation.Requires
import io.micronaut.data.model.query.builder.sql.Dialect.H2
import io.micronaut.data.r2dbc.annotation.R2dbcRepository

@Suppress("unused")
@Requires(condition = DefaultDataSourceIsH2::class)
@R2dbcRepository(dialect = H2)
interface H2InteractiveFlowSessionTypeOAuth2AuthorizeRepository : InteractiveFlowSessionTypeOAuth2AuthorizeRepository
