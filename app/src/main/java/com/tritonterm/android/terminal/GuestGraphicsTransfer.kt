package com.tritonterm.android.terminal

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.termux.terminal.TerminalOutput
import java.io.File
import java.io.IOException

/** Maps the Arch client's file and shm names to the same files visible to Android. */
internal class GuestGraphicsTransfer(
    private val guestRoot: File,
    private val guestTmp: File,
    private val sharedStorage: File,
    private val androidFolders: List<ArchSharedFolders.Binding> = emptyList()
) : TerminalOutput.GraphicsTransfer {
    override fun read(medium: Char, path: String, offset: Long, size: Long, limit: Int): ByteArray {
        if (path.isEmpty() || path.indexOf('\u0000') >= 0) throw IOException("Invalid image path")
        val shm = File(guestRoot, "tmp")
        val androidFolder = androidFolders.firstOrNull { path.startsWith("${it.guest}/") }
        val (root, relative) = when {
            medium == 's' -> {
                val name = path.removePrefix("/")
                if (name.isEmpty() || '/' in name || name == "." || name == "..") {
                    throw IOException("Invalid shared memory name")
                }
                shm to name
            }
            path.startsWith("/dev/shm/") -> shm to path.removePrefix("/dev/shm/")
            path.startsWith("/tmp/") -> guestTmp to path.removePrefix("/tmp/")
            androidFolder != null -> androidFolder.host to path.removePrefix("${androidFolder.guest}/")
            path.startsWith("/sdcard/") -> sharedStorage to path.removePrefix("/sdcard/")
            path.startsWith("/storage/emulated/0/") -> sharedStorage to path.removePrefix("/storage/emulated/0/")
            path.startsWith("/storage/self/primary/") -> sharedStorage to path.removePrefix("/storage/self/primary/")
            path.startsWith("/") -> guestRoot to path.removePrefix("/")
            else -> throw IOException("Expected an absolute guest filename")
        }
        if (relative.split('/').any { it == ".." }) throw IOException("Invalid image path")
        val base = root.canonicalFile.toPath()
        val requested = File(root, relative)
        val temporary = medium == 't' &&
            (root == guestTmp || root == shm) && "tty-graphics-protocol" in requested.name
        // Files loaded by name can resolve within their binding. For files the protocol
        // consumes, open the exact requested name with O_NOFOLLOW.
        val pathInHost = if (temporary || medium == 's') {
            val parent = requested.parentFile ?: throw IOException("Invalid image path")
            File(parent.canonicalFile, requested.name)
        } else {
            requested.canonicalFile
        }
        val parent = pathInHost.parentFile ?: throw IOException("Invalid image path")
        if (pathInHost.toPath() == base || !pathInHost.toPath().startsWith(base)) throw IOException("Image path leaves the guest binding")
        try {
            // Pin the verified parent directory before reading or unlinking a client-supplied filename.
            val dir = Os.open(parent.path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0)
            try {
                if (!OsConstants.S_ISDIR(Os.fstat(dir).st_mode)) throw IOException("Image parent is not a directory")
                ParcelFileDescriptor.dup(dir).use { pinned ->
                    val pinnedPath = "/proc/self/fd/${pinned.fd}"
                    val openedParent = File(Os.readlink(pinnedPath)).toPath()
                    if (!openedParent.startsWith(base)) throw IOException("Image path leaves the guest binding")
                    val name = "$pinnedPath/${pathInHost.name}"
                    val file = Os.open(name, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or
                        OsConstants.O_NOFOLLOW or OsConstants.O_CLOEXEC, 0)
                    try {
                        val stat = Os.fstat(file)
                        if (!OsConstants.S_ISREG(stat.st_mode)) throw IOException("Image is not a regular file")
                        val length = if (size == 0L) stat.st_size - offset else size
                        if (length <= 0 || length > limit || length > stat.st_size - offset) {
                            throw IOException("Invalid image file size")
                        }
                        Os.lseek(file, offset, OsConstants.SEEK_SET)
                        val bytes = ByteArray(length.toInt())
                        ParcelFileDescriptor.dup(file).let { copy ->
                            ParcelFileDescriptor.AutoCloseInputStream(copy).use { input ->
                                var read = 0
                                while (read < bytes.size) {
                                    val count = input.read(bytes, read, bytes.size - read)
                                    if (count < 0) throw IOException("Image file changed during upload")
                                    read += count
                                }
                            }
                        }
                        if (temporary || medium == 's') {
                            val current = Os.lstat(name)
                            if (current.st_dev == stat.st_dev && current.st_ino == stat.st_ino) Os.remove(name)
                        }
                        return bytes
                    } finally {
                        Os.close(file)
                    }
                }
            } finally {
                Os.close(dir)
            }
        } catch (e: ErrnoException) {
            throw IOException("Could not read guest image file", e)
        }
    }
}
