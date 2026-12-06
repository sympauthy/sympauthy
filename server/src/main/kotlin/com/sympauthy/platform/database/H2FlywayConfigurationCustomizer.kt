package com.sympauthy.platform.database

import io.micronaut.context.annotation.Context
import io.micronaut.context.annotation.Requires
import jakarta.inject.Named

@Context
@Named("default")
@Requires(condition = DefaultDataSourceIsH2::class)
class H2FlywayConfigurationCustomizer : DriverFlywayConfigurationCustomizer("h2")
