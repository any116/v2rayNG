package com.v2ray.ang.ui.base

import android.net.Uri
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import com.v2ray.ang.enums.platform.PermissionType
import com.v2ray.ang.helper.PermissionHelper
import com.v2ray.ang.helper.rememberPermissionRequest
import com.v2ray.ang.helper.rememberFileChooser

/**
 * Platform capabilities exposed to composables through [LocalPlatformActions], so no screen needs
 * an Activity reference or a `context as? XxxActivity` cast.
 */
interface PlatformActions {
    fun requestPermission(type: PermissionType, onGranted: () -> Unit)

    @Composable
    fun rememberPermissionRequester(type: PermissionType, onResult: (Boolean) -> Unit): () -> Unit

    @Composable
    fun rememberFilePicker(onResult: (Uri?) -> Unit): (String) -> Unit
}

/** No-op fallback used by hosts that do not implement [PlatformActions] (and by previews). */
internal object NoPlatformActions : PlatformActions {
    override fun requestPermission(type: PermissionType, onGranted: () -> Unit) = Unit

    @Composable
    override fun rememberPermissionRequester(type: PermissionType, onResult: (Boolean) -> Unit): () -> Unit =
        { onResult(false) }

    @Composable
    override fun rememberFilePicker(onResult: (Uri?) -> Unit): (String) -> Unit = { onResult(null) }
}

val LocalPlatformActions = staticCompositionLocalOf<PlatformActions> { NoPlatformActions }

/** Base Activity for screens needing file access and runtime permissions; scanning is an in-app destination. */
abstract class BaseHelperActivity : BaseActivity(), PlatformActions {

    private lateinit var permissionHelper: PermissionHelper

    override fun onCreate(savedInstanceState: Bundle?) {
        // The permission launcher must be registered before STARTED.
        permissionHelper = PermissionHelper(this)
        super.onCreate(savedInstanceState)
    }

    override fun requestPermission(type: PermissionType, onGranted: () -> Unit) =
        permissionHelper.request(type, onGranted)

    @Composable
    override fun rememberPermissionRequester(type: PermissionType, onResult: (Boolean) -> Unit): () -> Unit =
        rememberPermissionRequest(type, onResult)

    @Composable
    override fun rememberFilePicker(onResult: (Uri?) -> Unit): (String) -> Unit = rememberFileChooser(onResult)
}
