package com.v2ray.ang.helper

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.extension.platform.toast
import com.v2ray.ang.util.LogUtil

@Composable
internal fun rememberFileChooser(onResult: (Uri?) -> Unit): (String) -> Unit {
    val context = LocalContext.current
    val currentOnResult by rememberUpdatedState(onResult)
    val contract = remember { ActivityResultContracts.StartActivityForResult() }
    val launcher = rememberLauncherForActivityResult(contract) { result ->
        currentOnResult(if (result.resultCode == Activity.RESULT_OK) result.data?.data else null)
    }
    return remember(context, launcher) {
        { mimeType ->
            val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = mimeType
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            try {
                launcher.launch(Intent.createChooser(intent, context.getString(R.string.title_file_chooser)))
            } catch (ex: ActivityNotFoundException) {
                LogUtil.e(AppConfig.TAG, "File chooser activity not found", ex)
                context.toast(R.string.toast_require_file_manager)
                currentOnResult(null)
            }
        }
    }
}
