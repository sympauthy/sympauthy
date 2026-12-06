package com.sympauthy.business.provider.config

import com.jayway.jsonpath.JsonPath
import com.sympauthy.business.provider.ProviderUserInfoPathKey
import java.net.URI

data class ProviderUserInfoConfig(
    val uri: URI,
    val paths: Map<ProviderUserInfoPathKey, JsonPath>
)
