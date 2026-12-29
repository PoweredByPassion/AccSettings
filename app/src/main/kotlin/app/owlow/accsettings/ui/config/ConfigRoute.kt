package app.owlow.accsettings.ui.config

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import app.owlow.accsettings.ChargeLimitReceiver
import app.owlow.accsettings.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

@Composable
fun ConfigRoute(
    configViewModel: ConfigViewModel = viewModel(
        factory = ConfigViewModel.factory()
    )
) {
    val uiState by configViewModel.uiState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) configViewModel.onFieldChanged(ChargeLimitReceiver.FIELD, "true")
        else Toast.makeText(context, R.string.notify_denied, Toast.LENGTH_LONG).show()
    }

    ConfigScreen(
        state = uiState,
        onFieldChanged = { key, value ->
            if (key == ChargeLimitReceiver.FIELD && value == "true" && Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else configViewModel.onFieldChanged(key, value)
        },
        onDiscard = { configViewModel.discardDraft() },
        onApply = { configViewModel.applyChanges() }
    )
}
