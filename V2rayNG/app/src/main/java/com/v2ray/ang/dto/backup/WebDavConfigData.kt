package com.v2ray.ang.dto.backup

data class WebDavConfigData(
    val baseUrl: String,
    val username: String? = null,
    val password: String? = null,
    val remoteBasePath: String = "/",
    val timeoutSeconds: Long = 30,
)
