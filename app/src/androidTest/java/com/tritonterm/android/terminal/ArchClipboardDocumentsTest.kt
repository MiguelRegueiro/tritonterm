package com.tritonterm.android.terminal

import android.content.ClipData
import android.content.Context
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.io.FileNotFoundException
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArchClipboardDocumentsTest {
    @Test
    fun providesCopiedDirectoriesAndFilesAsAndroidDocuments() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = context.contentResolver
        val authority = "${context.packageName}.clipboard.documents"
        val batch = UUID.randomUUID().toString().replace("-", "") + ".ready"
        val root = ArchClipboardBridge.root(context)
        val folder = File(root, "$batch/0/Copied Folder").apply { mkdirs() }
        val reference = "$batch/0/Copied Folder"
        val folderUri = DocumentsContract.buildDocumentUri(authority, reference)
        val childUri = DocumentsContract.buildDocumentUri(authority, "$reference/notes.txt")
        val childrenUri = DocumentsContract.buildChildDocumentsUri(authority, reference)
        try {
            File(folder, "notes.txt").writeText("from elio")
            Files.createSymbolicLink(File(folder, "link").toPath(), context.filesDir.toPath())

            assertTrue(DocumentsContract.isDocumentUri(context, folderUri))
            val fileClip = ClipData.newUri(resolver, "TritonTerm files", folderUri)
            assertTrue(ArchClipboardBridge.isFileClip(context, fileClip))
            assertFalse(ArchClipboardBridge.isFileClip(context, ClipData.newPlainText("TritonTerm files", "text")))
            assertEquals(Document.MIME_TYPE_DIR, resolver.getType(folderUri))
            resolver.query(childrenUri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)!!.use { rows ->
                assertEquals(1, rows.count)
                assertTrue(rows.moveToFirst())
                assertEquals("notes.txt", rows.getString(0))
            }
            assertEquals("from elio", resolver.openInputStream(childUri)!!.bufferedReader().use { it.readText() })
            assertThrows(FileNotFoundException::class.java) {
                ArchClipboardDocuments.resolve(root, "$reference/../notes.txt")
            }
            assertThrows(FileNotFoundException::class.java) {
                ArchClipboardDocuments.resolve(root, "$reference/link")
            }
        } finally {
            Files.deleteIfExists(File(folder, "link").toPath())
            File(root, batch).deleteRecursively()
        }
    }
}
