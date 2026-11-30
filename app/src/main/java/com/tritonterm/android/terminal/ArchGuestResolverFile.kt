package com.tritonterm.android.terminal

import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.PosixFilePermissions

/** The shared resolver file used by both Arch runtimes. */
internal object ArchGuestResolverFile {
    private const val HEADER = "# Managed by TritonTerm: updated from Android network DNS. Delete this line to keep your own servers.\n"
    private const val PR_CLI_HEADER = "# Managed by pr-cli: refreshed at login from the active network's DNS. Delete this line to keep your own servers.\n"
    private val legacyDefaults = setOf(
        "nameserver 8.8.8.8\nnameserver 8.8.4.4\n",
        "nameserver 8.8.8.8\nnameserver 1.1.1.1\n",
    )

    fun contents(servers: List<String>, domains: List<String>): String = buildString {
        append(HEADER)
        if (domains.isNotEmpty()) appendLine("search ${domains.joinToString(" ")}")
        for (server in servers) appendLine("nameserver $server")
    }

    fun update(root: Path, contents: String) {
        val etc = root.resolve("etc")
        if (!Files.isDirectory(root, NOFOLLOW_LINKS) || !Files.isDirectory(etc, NOFOLLOW_LINKS)) return
        val path = etc.resolve("resolv.conf")
        val original = readManaged(path) ?: return
        if (original == contents) return
        val mode = if (original.isEmpty()) PosixFilePermissions.fromString("rw-r--r--")
            else Files.getPosixFilePermissions(path, NOFOLLOW_LINKS)
        val temporary = Files.createTempFile(etc, ".tritonterm-resolv-", ".tmp")
        try {
            Files.write(temporary, contents.toByteArray())
            Files.setPosixFilePermissions(temporary, mode)
            // Recheck in case a guest command edited the file while the new one was prepared.
            if (readManaged(path) == original) Files.move(temporary, path, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    /** Empty denotes a missing file. An empty user-created file is left alone. */
    private fun readManaged(path: Path): String? {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return ""
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
        val buffer = ByteBuffer.allocate(4097)
        Files.newByteChannel(path, READ, NOFOLLOW_LINKS).use { channel ->
            while (buffer.hasRemaining() && channel.read(buffer) > 0) Unit
        }
        if (!buffer.hasRemaining()) return null
        val contents = buffer.array().decodeToString(endIndex = buffer.position(), throwOnInvalidSequence = true)
        return contents.takeIf { it.startsWith(HEADER) || it.startsWith(PR_CLI_HEADER) || it in legacyDefaults }
    }
}
