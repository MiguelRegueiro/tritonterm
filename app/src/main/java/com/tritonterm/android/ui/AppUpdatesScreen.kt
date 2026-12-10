package com.tritonterm.android.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.tritonterm.android.BuildConfig
import com.tritonterm.android.update.AppUpdateState
import com.tritonterm.android.update.AppUpdates
import com.tritonterm.android.update.UpdateOperation
import com.tritonterm.android.update.UpdateChannel

internal val UpdateGold = Color(0xFFDEA016)

@Composable
internal fun AppUpdatesScreen(
    state: AppUpdateState,
    canInstall: Boolean,
    onDismiss: () -> Unit,
    onCheck: () -> Unit,
    onUpdate: () -> Unit
) {
    BackHandler(onBack = onDismiss)
    Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 16.dp)) {
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.CenterStart)) { Text("← Terminal") }
            Text("Updates", Modifier.align(Alignment.Center), color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium)
        }

        AppUpdatesContent(state, canInstall, onCheck, onUpdate)
    }
}

@Composable
private fun AppUpdatesContent(
    state: AppUpdateState,
    canInstall: Boolean,
    onCheck: () -> Unit,
    onUpdate: () -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val release = state.release
        val status = when {
            !AppUpdates.enabled -> "Updates unavailable"
            state.operation == UpdateOperation.CHECK -> "Checking for updates…"
            state.operation == UpdateOperation.DOWNLOAD -> "Downloading update…"
            state.operation == UpdateOperation.VERIFY -> "Verifying update…"
            state.failed && release == null -> "Couldn't check for updates"
            release != null && state.downloaded -> "Update ready to install"
            release != null -> "Update available"
            state.message != null -> state.message
            else -> "Check for updates"
        }
        Column(
            Modifier.fillMaxWidth().background(Color(0xFF1B1B1B), RoundedCornerShape(12.dp)).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(status, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                color = if (state.failed && release == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            Text(
                "Installed version ${BuildConfig.VERSION_NAME}" +
                    if (AppUpdates.channel == UpdateChannel.TESTING) " · Testing" else "",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (release != null) {
                Text(
                    "Available version ${release.version}" +
                        if (AppUpdates.channel == UpdateChannel.TESTING) " · Testing" else "",
                    color = UpdateGold, style = MaterialTheme.typography.bodyLarge
                )
            }
            if (state.operation == UpdateOperation.DOWNLOAD) {
                Text("${state.downloadPercent}%", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                val progress = (state.downloadPercent / 100f).coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))
                    .background(Color(0xFF454545)).progressSemantics(progress)) {
                    Box(Modifier.fillMaxWidth(progress).height(8.dp).background(UpdateGold))
                }
            }
            if (state.failed && release != null) {
                state.message?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
            if (release != null && state.operation != UpdateOperation.DOWNLOAD && state.operation != UpdateOperation.VERIFY) {
                val label = if (state.downloaded) "Continue update" else "Update · ${Formatter.formatFileSize(context, release.size)}"
                TritonActionButton(label, onUpdate, enabled = canInstall && state.operation == null)
                Text("Installing will restart TritonTerm and close terminal sessions.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                if (!canInstall) Text("Wait for Arch setup to finish before installing the update.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (AppUpdates.enabled) {
                TextButton(onClick = onCheck, enabled = state.operation == null) { Text("Check for updates") }
            }
        }

        if (release != null) {
            if (release.notes.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("What's new", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    release.notes.take(12_000).split(Regex("\\r?\\n\\s*\\r?\\n")).filter { it.isNotBlank() }.forEach { block ->
                        Text(
                            block.lineSequence().joinToString("\n") { line ->
                                when {
                                    line.startsWith("#") -> line.trimStart('#', ' ')
                                    line.startsWith("- ") -> "• " + line.removePrefix("- ")
                                    else -> line
                                }
                            }.trim(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                }
            }
            TextButton(onClick = { uriHandler.openUri(release.page) }) { Text("View on GitHub") }
        }
    }
}
