package com.tritonterm.android.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.FileObserver
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.Locale

/** Exchanges file clipboard requests with the guest through the private cache. */
internal object ArchClipboardBridge {
    const val SCRIPT = "tritonterm-clipboard.py"
    private const val CLIP_LABEL = "TritonTerm files"
    private val readyName = Regex("[0-9a-f]{32}\\.ready")
    private val queryName = Regex("[0-9a-f]{32}\\.query")
    private var observer: FileObserver? = null

    fun root(context: Context) = File(ProotTempDirectory.forApp(context), "tritonterm-clipboard")

    fun isFileClip(context: Context, clip: ClipData): Boolean =
        clip.description.label.toString() == CLIP_LABEL &&
            clip.itemCount in 1..64 &&
            (0 until clip.itemCount).all {
                clip.getItemAt(it).uri?.authority == "${context.packageName}.clipboard.documents"
            }

    @Synchronized
    @Suppress("DEPRECATION")
    fun start(context: Context) {
        if (observer != null) return
        val app = context.applicationContext
        val directory = root(app)
        if (!directory.mkdirs() && !directory.isDirectory) return
        observer = object : FileObserver(directory.absolutePath, MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path == null) return
                when {
                    readyName.matches(path) -> publish(app, directory, path)
                    queryName.matches(path) -> {
                        if (!File(directory, path).delete()) return
                        val batch = runCatching { currentBatch(app, directory) }.getOrNull()
                        reply(directory, path.removeSuffix(".query"), batch.orEmpty())
                    }
                }
            }
        }.also { it.startWatching() }
    }

    private fun publish(context: Context, root: File, batch: String) {
        val published = runCatching {
            val source = File(root, batch)
            val groups = source.listFiles()?.sortedBy { it.name.toIntOrNull() }
                ?.takeIf { it.isNotEmpty() && it.size <= 64 } ?: return@runCatching false
            val documents = groups.mapIndexed { index, group ->
                if (group.name != index.toString()) return@runCatching false
                val item = group.list()?.singleOrNull() ?: return@runCatching false
                val id = "$batch/${group.name}/$item"
                ArchClipboardDocuments.resolve(root, id)
                DocumentsContract.buildDocumentUri("${context.packageName}.clipboard.documents", id)
            }
            val resolver = context.contentResolver
            val clip = ClipData.newUri(resolver, CLIP_LABEL, documents.first())
            for (document in documents.drop(1)) clip.addItem(resolver, ClipData.Item(document))
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            true
        }.getOrDefault(false)
        reply(root, batch.removeSuffix(".ready"), if (published) "ok" else "error")
        if (published) {
            // Keep the previous clip available briefly for a paste already in progress.
            root.listFiles()?.filter { it.name != batch && readyName.matches(it.name) }
                ?.sortedByDescending(File::lastModified)?.drop(1)?.forEach { old ->
                    runCatching {
                        Files.walk(old.toPath()).use { entries ->
                            entries.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
                        }
                    }
                }
        }
    }

    private fun currentBatch(context: Context, root: File): String? {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        if (clipboard.primaryClipDescription?.label?.toString() != CLIP_LABEL) return null
        val clip = clipboard.primaryClip ?: return null
        if (!isFileClip(context, clip)) return null
        var batch: String? = null
        for (index in 0 until clip.itemCount) {
            val uri = clip.getItemAt(index).uri ?: return null
            val id = DocumentsContract.getDocumentId(uri)
            val name = id.substringBefore('/')
            if (!readyName.matches(name) || (batch != null && batch != name)) return null
            val item = ArchClipboardDocuments.resolve(root, id)
            if (id != "$name/$index/${item.name}") return null
            batch = name
        }
        if (File(root, batch ?: return null).list()?.size != clip.itemCount) return null
        return batch
    }

    private fun reply(root: File, token: String, value: String) {
        val reply = File(root, "$token.reply")
        val temporary = File(root, "${reply.name}.tmp")
        runCatching {
            temporary.writeText(value)
            temporary.renameTo(reply)
        }
    }
}

/** Read-only Android documents for selected snapshots, with no browsable provider root. */
class ArchClipboardDocuments : DocumentsProvider() {
    override fun onCreate() = true

    override fun queryRoots(projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: arrayOf(DocumentsContract.Root.COLUMN_ROOT_ID))

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: columns).apply { addDocument(documentId, file(documentId)) }

    override fun queryChildDocuments(
        parentDocumentId: String, projection: Array<out String>?, sortOrder: String?
    ): Cursor = MatrixCursor(projection ?: columns).apply {
        val directory = file(parentDocumentId)
        for (child in directory.listFiles().orEmpty()) {
            val childId = "$parentDocumentId/${child.name}"
            val validated = runCatching { file(childId) }.getOrNull() ?: continue
            addDocument(childId, validated)
        }
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean =
        documentId.startsWith("$parentDocumentId/") &&
            runCatching { file(parentDocumentId).isDirectory && file(documentId).exists() }.getOrDefault(false)

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        signal?.throwIfCanceled()
        val source = file(documentId)
        if (mode != "r" || !Files.isRegularFile(source.toPath(), NOFOLLOW_LINKS)) {
            throw FileNotFoundException(documentId)
        }
        val expected = ArchClipboardBridge.root(checkNotNull(context)).canonicalFile.toPath().resolve(documentId)
        try {
            val descriptor = Os.open(source.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or
                OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0)
            try {
                if (!OsConstants.S_ISREG(Os.fstat(descriptor).st_mode)) throw FileNotFoundException(documentId)
                val reader = ParcelFileDescriptor.dup(descriptor)
                try {
                    if (Os.readlink("/proc/self/fd/${reader.fd}") != expected.toString()) {
                        throw FileNotFoundException(documentId)
                    }
                    return reader
                } catch (failure: Exception) {
                    reader.close()
                    throw failure
                }
            } finally {
                Os.close(descriptor)
            }
        } catch (failure: ErrnoException) {
            throw FileNotFoundException(documentId).apply { initCause(failure) }
        }
    }

    private fun file(documentId: String): File =
        resolve(ArchClipboardBridge.root(checkNotNull(context)), documentId)

    private fun MatrixCursor.addDocument(id: String, file: File) {
        val mime = if (file.isDirectory) Document.MIME_TYPE_DIR else
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT))
                ?: "application/octet-stream"
        newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, id)
            add(Document.COLUMN_DISPLAY_NAME, file.name)
            add(Document.COLUMN_MIME_TYPE, mime)
            add(Document.COLUMN_FLAGS, 0)
            add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
            add(Document.COLUMN_SIZE, if (file.isDirectory) null else file.length())
        }
    }

    companion object {
        private val batchName = Regex("[0-9a-f]{32}\\.ready")
        private val groupName = Regex("0|[1-9][0-9]?")
        private val columns = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_SIZE
        )

        internal fun resolve(root: File, documentId: String): File {
            val parts = documentId.split('/')
            if (parts.size < 3 || !batchName.matches(parts[0]) || !groupName.matches(parts[1]) ||
                parts.any { it.isEmpty() || it == "." || it == ".." || '\u0000' in it }) {
                throw FileNotFoundException(documentId)
            }
            var path = root.toPath()
            if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw FileNotFoundException(documentId)
            for (part in parts) {
                path = path.resolve(part)
                if (Files.isSymbolicLink(path)) throw FileNotFoundException(documentId)
            }
            if (!Files.isDirectory(path, NOFOLLOW_LINKS) && !Files.isRegularFile(path, NOFOLLOW_LINKS)) {
                throw FileNotFoundException(documentId)
            }
            return path.toFile()
        }
    }
}
