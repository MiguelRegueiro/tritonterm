package com.tritonterm.android.terminal

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths

internal object ArchSharedFolders {
    const val GUEST_STORAGE = "/run/tritonterm-android"
    const val HOME_STORAGE = "${ArchGuestUser.HOME}/Shared"
    const val SCRIPT = "tritonterm-shared-folders.fish"

    private val publicFolders = mapOf(
        "Downloads" to "Download",
        "Documents" to "Documents",
        "Pictures" to "Pictures",
        "Music" to "Music",
        "Videos" to "Movies"
    )

    data class Binding(val host: File, val guest: String) {
        fun loginArgument() = "--custom-bind=${host.absolutePath}:$guest!"
    }

    fun hasPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    @Suppress("DEPRECATION")
    fun mountedStorage(context: Context): File? {
        if (!hasPermission(context) || Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) return null
        return Environment.getExternalStorageDirectory().takeIf { it.isDirectory }
    }

    fun prepareBindings(root: File, storage: File): List<Binding> = buildList {
        // Keep this target for existing XDG configs that point directly at shared storage.
        add(Binding(storage, GUEST_STORAGE))
        val homes = root.toPath().resolve("home")
        val home = homes.resolve(ArchGuestUser.NAME)
        if (!Files.isDirectory(root.toPath(), NOFOLLOW_LINKS) ||
            !Files.isDirectory(homes, NOFOLLOW_LINKS) || !Files.isDirectory(home, NOFOLLOW_LINKS)) return@buildList

        if (Files.notExists(home.resolve("Shared"), NOFOLLOW_LINKS)) {
            add(Binding(storage, HOME_STORAGE))
        }
        removeOldLink(home.resolve("Android"), GUEST_STORAGE)
        removeOldLink(home.resolve("DCIM"), "$GUEST_STORAGE/DCIM")
        for ((name, androidName) in publicFolders) {
            val source = storage.toPath().resolve(androidName)
            if (Files.notExists(source, NOFOLLOW_LINKS)) source.toFile().mkdir()
            removeOldLink(home.resolve(name), "$GUEST_STORAGE/$androidName")
        }
    }

    private fun removeOldLink(path: Path, legacyTarget: String) {
        try {
            if (Files.isSymbolicLink(path) && Files.readSymbolicLink(path) == Paths.get(legacyTarget)) {
                Files.deleteIfExists(path)
            }
        } catch (_: IOException) {
            // Preserve a path that changed or could not be migrated.
        }
    }
}
