package com.v2ray.ang.helper

import android.content.Context
import com.v2ray.ang.R
import com.v2ray.ang.contracts.ServiceStartNotice
import com.v2ray.ang.contracts.ServiceStartResult
import com.v2ray.ang.extension.platform.toast

object ServiceStartFeedback {
    fun show(context: Context, result: ServiceStartResult) {
        when (result.notice) {
            ServiceStartNotice.ProxySharingWarning -> context.toast(R.string.toast_warning_pref_proxysharing_short)
            ServiceStartNotice.Starting -> context.toast(R.string.toast_services_start)
            null -> Unit
        }
        if (result is ServiceStartResult.Rejected) {
            result.reason?.takeIf(String::isNotBlank)?.let { context.toast(it) }
        }
    }
}
