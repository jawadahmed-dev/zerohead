package app.zerohead.mobile.platform

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun rememberAskToNotify(): suspend () -> Boolean {
    val context = LocalContext.current
    val permission = remember { RequestPermission() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), permission::deliver)
    return {
        // Before Android 13 an app may show them until the owner says otherwise.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) true
        else {
            val name = Manifest.permission.POST_NOTIFICATIONS
            context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED || permission.ask { launcher.launch(name) }
        }
    }
}
