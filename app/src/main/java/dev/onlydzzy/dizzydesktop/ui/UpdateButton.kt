package dev.onlydzzy.dizzydesktop.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.onlydzzy.dizzydesktop.R
import dev.onlydzzy.dizzydesktop.update.GitHubUpdates
import dev.onlydzzy.dizzydesktop.update.UpdateAsset
import dev.onlydzzy.dizzydesktop.update.UpdateCheck
import dev.onlydzzy.dizzydesktop.update.UpdateIntegrityException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private sealed interface UpdateDialog {
    data class Message(val resource: Int) : UpdateDialog
    data class Offer(val asset: UpdateAsset) : UpdateDialog
    data class Downloading(val percent: Int) : UpdateDialog
    data class Ready(val file: File, val permissionNeeded: Boolean = false) : UpdateDialog
}

@Composable
internal fun UpdateButton() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dialog by remember { mutableStateOf<UpdateDialog?>(null) }
    var operation by remember { mutableStateOf<Job?>(null) }

    fun dismiss() {
        operation?.cancel()
        dialog = null
    }

    OutlinedButton(
        shape = CutCornerShape(topEnd = 8.dp),
        onClick = {
            dialog = UpdateDialog.Message(R.string.update_checking)
            operation = scope.launch {
                dialog = try {
                    when (val result = GitHubUpdates.check(context.applicationContext)) {
                        UpdateCheck.NoRelease -> UpdateDialog.Message(R.string.update_no_release)
                        UpdateCheck.NoApk -> UpdateDialog.Message(R.string.update_no_apk)
                        UpdateCheck.UpToDate -> UpdateDialog.Message(R.string.update_current)
                        is UpdateCheck.Available -> UpdateDialog.Offer(result.asset)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.w("DizzyUpdate", "Update check failed", error)
                    UpdateDialog.Message(R.string.update_check_failed)
                }
            }
        },
    ) { Text(stringResource(R.string.update_check)) }

    val state = dialog ?: return
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(stringResource(R.string.update_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (state) {
                    is UpdateDialog.Message -> Text(stringResource(state.resource))
                    is UpdateDialog.Offer -> Text(
                        stringResource(R.string.update_available, state.asset.tag),
                    )
                    is UpdateDialog.Downloading -> {
                        Text(stringResource(R.string.update_downloading, state.percent))
                        LinearProgressIndicator(progress = { state.percent / 100f })
                    }
                    is UpdateDialog.Ready -> Text(
                        stringResource(
                            if (state.permissionNeeded) R.string.update_allow_install
                            else R.string.update_ready,
                        ),
                    )
                }
            }
        },
        confirmButton = {
            when (state) {
                is UpdateDialog.Offer -> TextButton(
                    onClick = {
                        dialog = UpdateDialog.Downloading(0)
                        operation = scope.launch {
                            dialog = try {
                                val file = GitHubUpdates.download(context.applicationContext, state.asset) {
                                    withContext(Dispatchers.Main) { dialog = UpdateDialog.Downloading(it) }
                                }
                                UpdateDialog.Ready(file)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: UpdateIntegrityException) {
                                Log.w("DizzyUpdate", "APK verification failed", error)
                                UpdateDialog.Message(R.string.update_integrity_failed)
                            } catch (error: Exception) {
                                Log.w("DizzyUpdate", "Update download failed", error)
                                UpdateDialog.Message(R.string.update_download_failed)
                            }
                        }
                    },
                ) { Text(stringResource(R.string.update_download)) }
                is UpdateDialog.Ready -> TextButton(
                    onClick = {
                        try {
                            if (!state.file.isFile) {
                                dialog = UpdateDialog.Message(R.string.update_file_missing)
                            } else if (!context.packageManager.canRequestPackageInstalls()) {
                                dialog = state.copy(permissionNeeded = true)
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.fromParts("package", context.packageName, null),
                                    ),
                                )
                            } else {
                                val uri = FileProvider.getUriForFile(
                                    context, "${context.packageName}.updates", state.file,
                                )
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW)
                                        .setDataAndType(uri, "application/vnd.android.package-archive")
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                )
                            }
                        } catch (error: Exception) {
                            Log.w("DizzyUpdate", "Could not open Android installer", error)
                            dialog = UpdateDialog.Message(R.string.update_install_failed)
                        }
                    },
                ) { Text(stringResource(R.string.update_install)) }
                else -> Unit
            }
        },
        dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.close)) } },
    )
}
