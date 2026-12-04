package com.tritonterm.android.terminal

import android.app.Activity
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.system.Os
import android.system.OsConstants
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.lang.ref.WeakReference
import java.util.UUID

internal object ArchOpenWith {
    const val GUEST_DIRECTORY = "/tmp/tritonterm-open-with"
    private const val TAG = "ArchOpenWith"
    private const val MAX_REQUEST_BYTES = 16_384
    private val requestPattern = Regex("[0-9a-f]{32}\\.request")
    private val mimePattern = Regex("[a-zA-Z0-9][a-zA-Z0-9.+_-]*/[a-zA-Z0-9][a-zA-Z0-9.+_-]*")
    private val main = Handler(Looper.getMainLooper())
    private var foreground = WeakReference<Activity>(null)
    private var observer: FileObserver? = null
    @Volatile private var mounts = listOf<ArchSharedFolders.Binding>()

    fun resumed(activity: Activity) {
        foreground = WeakReference(activity)
    }

    fun paused(activity: Activity) {
        if (foreground.get() === activity) foreground.clear()
    }

    @Synchronized
    @Suppress("DEPRECATION")
    fun install(context: Context, root: File, shared: List<ArchSharedFolders.Binding>) {
        val app = context.applicationContext
        val temp = ProotTempDirectory.forApp(app)
        val bridge = File(temp.canonicalFile, GUEST_DIRECTORY.substringAfterLast('/'))
        val requests = File(bridge, "requests")
        val executable = File(bridge, "bin/gio")
        mounts = (shared + ArchSharedFolders.Binding(temp, "/tmp") +
            ArchSharedFolders.Binding(root, "")).sortedByDescending { it.guest.length }
        runCatching {
            for (directory in listOf(requests, File(bridge, "applications"), executable.parentFile!!)) {
                check(directory.mkdirs() || directory.isDirectory)
                check(directory.canonicalFile == directory)
            }
            val staged = File.createTempFile("gio-", ".tmp", executable.parentFile)
            try {
                app.assets.open("tritonterm-open-with.py").use { asset ->
                    staged.outputStream().use { asset.copyTo(it) }
                }
                check(staged.setExecutable(true, true) && staged.renameTo(executable))
            } finally {
                staged.delete()
            }
            if (observer == null) {
                observer = object : FileObserver(requests.absolutePath, MOVED_TO) {
                    override fun onEvent(event: Int, path: String?) {
                        if (path != null && requestPattern.matches(path)) receive(app, File(requests, path))
                    }
                }.also { it.startWatching() }
            }
        }.onFailure { Log.w(TAG, "Could not install Android Open With integration", it) }
    }

    private fun receive(context: Context, request: File) {
        val reply = File(request.parentFile, request.nameWithoutExtension + ".reply")
        try {
            val json = readRequest(request)
            val mime = json.getString("mime")
            require(mime.length <= 255 && mimePattern.matches(mime))
            when (json.getString("op")) {
                "list" -> {
                    val uri = ArchOpenWithFiles.uri(context, "list")
                    val apps = JSONArray()
                    val pm = context.packageManager
                    for (activity in handlers(context, uri, mime)) {
                        val component = ComponentName(activity.packageName, activity.name)
                        apps.put(JSONObject()
                            .put("component", component.flattenToString())
                            .put("label", activity.applicationInfo.loadLabel(pm).toString()))
                    }
                    respond(reply, JSONObject().put("apps", apps))
                }
                "open" -> {
                    val component = requireNotNull(ComponentName.unflattenFromString(json.getString("component")))
                    val file = resolveFile(json.getString("path"))
                    val name = json.getString("name")
                    require(name.isNotEmpty() && '/' !in name && '\u0000' !in name)
                    prepareLaunch(context, component, mime, file, name, request, reply)
                }
                else -> respond(reply, JSONObject())
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not process Android Open With request", error)
            respond(reply, JSONObject())
        }
    }

    private fun readRequest(file: File): JSONObject {
        require(file.parentFile!!.canonicalFile == file.parentFile)
        val flags = OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK
        val fd = Os.open(file.absolutePath, flags, 0)
        val descriptor = try {
            require(OsConstants.S_ISREG(Os.fstat(fd).st_mode))
            ParcelFileDescriptor.dup(fd)
        } finally {
            Os.close(fd)
        }
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { stream ->
            val bytes = ByteArray(MAX_REQUEST_BYTES + 1)
            var size = 0
            while (size < bytes.size) {
                val count = stream.read(bytes, size, bytes.size - size)
                if (count < 0) break
                size += count
            }
            require(size in 1..MAX_REQUEST_BYTES)
            JSONObject(String(bytes, 0, size, Charsets.UTF_8))
        }
    }

    private fun respond(file: File, json: JSONObject) {
        runCatching {
            val directory = requireNotNull(file.parentFile)
            check(directory.canonicalFile == directory)
            val temporary = File.createTempFile("reply-", ".tmp", directory)
            try {
                temporary.writeText(json.toString())
                check(temporary.renameTo(file))
            } finally {
                temporary.delete()
            }
        }.onFailure { Log.w(TAG, "Could not reply to Android Open With request", it) }
    }

    private fun handlers(context: Context, uri: Uri, mime: String) =
        context.packageManager.queryIntentActivities(viewIntent(uri, mime), PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo }
            .filter { it.exported && it.packageName != context.packageName &&
                (it.permission == null || context.checkSelfPermission(it.permission) == PackageManager.PERMISSION_GRANTED) }
            .distinctBy { ComponentName(it.packageName, it.name) }

    private fun viewIntent(uri: Uri, mime: String) = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)

    private fun resolveFile(guest: String): File {
        require(guest.startsWith('/') && guest.split('/').drop(1).none { it in listOf("", ".", "..") })
        require(listOf("/dev", "/proc", "/sys", GUEST_DIRECTORY).none { guest == it || guest.startsWith("$it/") })
        val mount = mounts.first { guest.startsWith("${it.guest}/") }
        val parent = mount.host.canonicalFile
        val file = File(parent, guest.removePrefix(mount.guest).drop(1))
        require(file.canonicalFile == file)
        return file
    }

    private fun prepareLaunch(
        context: Context, component: ComponentName, mime: String, file: File, name: String,
        request: File, reply: File
    ) {
        val id = UUID.randomUUID().toString()
        val uri = ArchOpenWithFiles.uri(context, id, name)
        require(handlers(context, uri, mime).any { ComponentName(it.packageName, it.name) == component })
        ArchOpenWithFiles.retain(id, file, name, mime)
        val intent = viewIntent(uri, mime).setComponent(component).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        main.post {
            val activity = foreground.get()
            // A timed-out request or a background terminal must not launch an activity.
            if (!request.isFile || activity == null || activity.isFinishing || activity.isDestroyed) {
                ArchOpenWithFiles.forget(id)
                if (request.isFile) respond(reply, JSONObject().put("ok", false))
                return@post
            }
            val opened = runCatching { activity.startActivity(intent) }
                .onFailure { Log.w(TAG, "Could not open file in Android", it) }
                .isSuccess
            if (!opened) ArchOpenWithFiles.forget(id)
            respond(reply, JSONObject().put("ok", opened))
        }
    }
}

/** Provides one read-only, seekable file per Android URI grant. */
class ArchOpenWithFiles : ContentProvider() {
    private data class SharedFile(val fd: ParcelFileDescriptor, val name: String, val mime: String, val size: Long)

    companion object {
        private val files = LinkedHashMap<String, SharedFile>()

        internal fun uri(context: Context, id: String, name: String? = null): Uri =
            Uri.Builder().scheme("content").authority("${context.packageName}.open-with").appendPath(id)
                .apply { if (name != null) appendPath(name) }.build()

        @Synchronized
        internal fun retain(id: String, file: File, name: String, mime: String) {
            val flags = OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK
            val fd = Os.open(file.absolutePath, flags, 0)
            try {
                val stat = Os.fstat(fd)
                require(OsConstants.S_ISREG(stat.st_mode))
                val descriptor = ParcelFileDescriptor.dup(fd)
                try {
                    require(Os.readlink("/proc/self/fd/${descriptor.fd}") == file.absolutePath)
                    files[id] = SharedFile(descriptor, name, mime, stat.st_size)
                } catch (error: Exception) {
                    descriptor.close()
                    throw error
                }
                if (files.size > 32) forget(files.keys.first())
            } finally {
                Os.close(fd)
            }
        }

        @Synchronized
        internal fun forget(id: String) {
            files.remove(id)?.fd?.close()
        }
    }

    override fun onCreate() = true

    private fun sharedFile(uri: Uri): SharedFile? {
        val segments = uri.pathSegments
        if (segments.size != 2) return null
        return files[segments[0]]?.takeIf { it.name == segments[1] }
    }

    override fun getType(uri: Uri): String? =
        synchronized(Companion) { sharedFile(uri)?.mime }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = synchronized(Companion) {
        val file = sharedFile(uri) ?: return null
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        MatrixCursor(columns).apply {
            addRow(columns.map {
                when (it) {
                    OpenableColumns.DISPLAY_NAME -> file.name
                    OpenableColumns.SIZE -> file.size
                    else -> null
                }
            })
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = synchronized(Companion) {
        val file = sharedFile(uri)?.takeIf { mode == "r" }
            ?: throw FileNotFoundException()
        // A new open has its own file offset and still points at the selected inode.
        ParcelFileDescriptor.open(File("/proc/self/fd/${file.fd.fd}"), ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()
}
