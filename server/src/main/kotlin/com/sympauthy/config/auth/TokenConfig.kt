package com.sympauthy.config.auth

import java.time.Duration

data class TokenConfig(
    val accessExpiration: Duration,
    val idExpiration: Duration,
    val refreshEnabled: Boolean,
    val refreshExpiration: Duration?,
    val dpopRequired: Boolean
)
