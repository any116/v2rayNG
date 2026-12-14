package com.v2ray.ang.extension.platform

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.StringRes
import com.v2ray.ang.ui.components.AppSnackbarManager

private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

private fun runOnMain(block: () -> Unit) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
        block()
    } else {
        mainHandler.post(block)
    }
}

internal fun Context.toast(@StringRes message: Int) = toast(getString(message))

internal fun Context.toast(message: CharSequence) {
    if (AppSnackbarManager.show(message)) return
    val appContext = applicationContext
    runOnMain { Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show() }
}
