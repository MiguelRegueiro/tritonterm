package com.tritonterm.android.update

import android.content.Context
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.FileProvider
import com.tritonterm.android.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

internal enum class UpdateOperation { CHECK, DOWNLOAD, VERIFY }

internal data class AppUpdateState(
    val release: AppRelease? = null,
    val operation: UpdateOperation? = null,
    val downloadPercent: Int = 0,
    val downloaded: Boolean = false,
    val message: String? = null,
    val failed: Boolean = false
)

internal object AppUpdates {
    val channel = when {
        BuildConfig.BUILD_TYPE == "release" && BuildConfig.APPLICATION_ID == "com.tritonterm.android" &&
            StableVersion.parse(BuildConfig.VERSION_NAME) != null -> UpdateChannel.STABLE
        BuildConfig.BUILD_TYPE == "phoneTesting" && BuildConfig.APPLICATION_ID == "com.tritonterm.android.testing" -> UpdateChannel.TESTING
        else -> null
    }
    val enabled = channel != null
    private const val TAG = "AppUpdates"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(AppUpdateState())
    val state = mutableState.asStateFlow()

    fun check(context: Context) {
        if (!enabled || state.value.operation != null) return
        val app = context.applicationContext
        val selectedChannel = checkNotNull(channel)
        val installedVersion = BuildConfig.VERSION_NAME
        val installedCode = BuildConfig.VERSION_CODE.toLong()
        perform(UpdateOperation.CHECK) {
            val cached = withContext(Dispatchers.IO) {
                val prefs = preferences(app)
                val metadata = prefs.getString("release", null)
                val release = metadata?.let {
                    runCatching { AppRelease.fromMetadata(it, selectedChannel, installedVersion, installedCode) }.getOrNull()
                }
                cleanCache(app, release)
                CachedRelease(release, readyFile(app, release))
            }
            mutableState.value = AppUpdateState(
                release = cached.release, downloaded = cached.downloaded,
                operation = UpdateOperation.CHECK
            )

            val result = withContext(Dispatchers.IO) {
                val metadata = AppRelease.fetchMetadata(selectedChannel)
                val release = metadata?.let { AppRelease.fromMetadata(it, selectedChannel, installedVersion, installedCode) }
                preferences(app).edit().putString("release", metadata).apply()
                cleanCache(app, release)
                AppUpdateState(release = release, downloaded = readyFile(app, release),
                    message = if (release == null) "No updates available" else null)
            }
            mutableState.value = result
        }
    }

    fun download(context: Context) {
        val release = state.value.release ?: return
        val app = context.applicationContext
        perform(UpdateOperation.DOWNLOAD) {
            withContext(Dispatchers.IO) { fetchApk(app, release) }
            mutableState.value = AppUpdateState(release = release, downloaded = true)
        }
    }

    fun prepareInstall(context: Context, launchInstaller: (Intent) -> Unit) {
        val release = state.value.release ?: return
        val app = context.applicationContext
        perform(UpdateOperation.VERIFY) {
            val apk = File(cache(app), release.cacheName)
            val intent = withContext(Dispatchers.IO) {
                try {
                    check(apk.length() == release.size && sha256(apk) == release.sha256)
                    verifyPackage(app, release, apk)
                } catch (failure: Exception) {
                    apk.delete()
                    mutableState.value = state.value.copy(downloaded = false)
                    throw failure
                }
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", apk)
                @Suppress("DEPRECATION")
                Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .apply {
                        clipData = ClipData.newRawUri("TritonTerm update", uri)
                        putExtra(Intent.EXTRA_RETURN_RESULT, true)
                    }
            }
            launchInstaller(intent)
        }
    }

    private fun perform(operation: UpdateOperation, block: suspend () -> Unit) {
        if (!enabled || state.value.operation != null) return
        mutableState.value = state.value.copy(operation = operation, message = null, failed = false, downloadPercent = 0)
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "Update operation $operation failed", failure)
                val message = when (operation) {
                    UpdateOperation.CHECK -> "Couldn’t check for updates. Try again."
                    UpdateOperation.DOWNLOAD -> "Couldn’t download or verify the update. Try again."
                    UpdateOperation.VERIFY -> "Couldn’t open the installer. Try again."
                }
                mutableState.value = state.value.copy(message = message, failed = true)
            } finally {
                mutableState.value = state.value.copy(operation = null)
            }
        }
    }

    private fun fetchApk(context: Context, release: AppRelease) {
        val directory = cache(context)
        check(directory.isDirectory || directory.mkdirs())
        val partial = File.createTempFile("download-", ".apk", directory)
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            AppRelease.readApk(release) { connection ->
                connection.inputStream.use { input ->
                    partial.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        var percent = -1
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            check(total <= release.size)
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            val next = (total * 100 / release.size).toInt()
                            if (next != percent) {
                                percent = next
                                mutableState.value = state.value.copy(downloadPercent = percent)
                            }
                        }
                        check(total == release.size)
                    }
                }
            }
            check(digest.digest().hex() == release.sha256)
            verifyPackage(context, release, partial)
            check(partial.renameTo(File(directory, release.cacheName)))
        } finally {
            partial.delete()
        }
    }

    @Suppress("DEPRECATION")
    private fun verifyPackage(context: Context, release: AppRelease, apk: File) {
        val pm = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val current = pm.getPackageInfo(context.packageName, flags)
        val incoming = checkNotNull(pm.getPackageArchiveInfo(apk.absolutePath, flags))
        val currentSigners = current.signingInfo?.apkContentsSigners?.toSet().orEmpty()
        check(currentSigners.isNotEmpty())
        check(incoming.packageName == current.packageName && incoming.versionName == release.version &&
            (release.versionCode == null || incoming.longVersionCode == release.versionCode) &&
            incoming.longVersionCode > current.longVersionCode &&
            incoming.signingInfo?.apkContentsSigners?.toSet() == currentSigners)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().hex()
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private fun readyFile(context: Context, release: AppRelease?): Boolean =
        release != null && File(cache(context), release.cacheName).length() == release.size

    private fun cleanCache(context: Context, keep: AppRelease?) {
        cache(context).listFiles()?.filter { it.name != keep?.cacheName }?.forEach { it.delete() }
    }

    private fun cache(context: Context) = File(context.cacheDir, "app-updates")
    private fun preferences(context: Context) = context.getSharedPreferences("app-updates", Context.MODE_PRIVATE)

    private data class CachedRelease(val release: AppRelease?, val downloaded: Boolean)
}
