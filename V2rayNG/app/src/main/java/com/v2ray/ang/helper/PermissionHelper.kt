package com.v2ray.ang.helper

import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.v2ray.ang.R
import com.v2ray.ang.enums.platform.PermissionType
import com.v2ray.ang.extension.platform.toast

/**
 * Helper for requesting permissions.
 */
class PermissionHelper(private val activity: ComponentActivity) {
    private var permissionCallback: ((Boolean) -> Unit)? = null

    private val permissionLauncher: ActivityResultLauncher<String> =
        activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            permissionCallback?.invoke(isGranted)
            permissionCallback = null
        }

    /**
     * Check the permission and request it if not granted.
     *
     * @param permissionType the type of permission
     * @param onGranted called when permission is granted (called immediately if already granted)
     */
    fun request(permissionType: PermissionType, onGranted: () -> Unit) {
        val permission = permissionType.getPermission()
        if (ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED) {
            onGranted()
            return
        }
        permissionCallback = { isGranted ->
            if (isGranted) {
                onGranted()
            } else {
                activity.showPermissionDenied(permissionType)
            }
        }
        permissionLauncher.launch(permission)
    }
}

@Composable
internal fun rememberPermissionRequest(type: PermissionType, onResult: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val currentResult by rememberUpdatedState(onResult)
    var pending by rememberSaveable(type) { mutableStateOf(false) }
    val contract = remember { ActivityResultContracts.RequestPermission() }
    val launcher = rememberLauncherForActivityResult(contract) { granted ->
        pending = false
        if (!granted) context.showPermissionDenied(type)
        currentResult(granted)
    }
    return remember(type, launcher) {
        {
            if (!pending) {
                pending = true
                launcher.launch(type.getPermission())
            }
        }
    }
}

private fun Context.showPermissionDenied(type: PermissionType) {
    toast(getString(R.string.toast_permission_denied_for, getString(type.labelRes)))
}
