package com.v2ray.ang.enums.platform

import android.Manifest
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import com.v2ray.ang.R

/**
 * Permission types used in the app, handling API level differences.
 */
enum class PermissionType(@StringRes val labelRes: Int) {
    /** Camera permission (used for scanning QR codes) */
    CAMERA(R.string.permission_camera) {
        override fun getPermission(): String = Manifest.permission.CAMERA
    },

    /** Notification permission (Android 13+) */
    POST_NOTIFICATIONS(R.string.permission_notification) {
        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        override fun getPermission(): String = Manifest.permission.POST_NOTIFICATIONS
    },

    /** Local network access permission (Android 17+) */
    ACCESS_LOCAL_NETWORK(R.string.permission_local_network) {
        @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
        override fun getPermission(): String = Manifest.permission.ACCESS_LOCAL_NETWORK
    };

    /** Return the actual Android permission string */
    abstract fun getPermission(): String
}
