package com.v2ray.ang.contracts

enum class ServiceStartNotice {
    ProxySharingWarning,
    Starting
}

sealed interface ServiceStartResult {
    val notice: ServiceStartNotice?
    val accepted: Boolean

    data class Accepted(override val notice: ServiceStartNotice?) : ServiceStartResult {
        override val accepted: Boolean = true
    }

    data class Rejected(
        override val notice: ServiceStartNotice?,
        val reason: String?
    ) : ServiceStartResult {
        override val accepted: Boolean = false
    }

    data object Skipped : ServiceStartResult {
        override val notice: ServiceStartNotice? = null
        override val accepted: Boolean = false
    }
}
