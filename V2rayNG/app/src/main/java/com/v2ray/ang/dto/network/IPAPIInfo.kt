package com.v2ray.ang.dto.network

data class IPAPIInfo(
    val ip: String? = null,
    val clientIp: String? = null,
    val ip_addr: String? = null,
    val query: String? = null,
    val country: String? = null,
    val country_code: String? = null,
    val countryCode: String? = null,
    val location: LocationBean? = null
) {
    data class LocationBean(
        val country_code: String? = null
    )
}
