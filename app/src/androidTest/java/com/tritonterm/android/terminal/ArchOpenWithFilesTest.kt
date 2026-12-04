package com.tritonterm.android.terminal

import android.content.Context
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArchOpenWithFilesTest {
    @Test
    fun providesOnlyTheSelectedFileEvenIfItsPathIsReplaced() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = context.contentResolver
        val directory = File(context.cacheDir, UUID.randomUUID().toString()).canonicalFile
        assertTrue(directory.mkdir())
        val file = File(directory, "selected file.txt").apply { writeText("selected contents") }
        val id = UUID.randomUUID().toString()
        val uri = ArchOpenWithFiles.uri(context, id, file.name)
        try {
            ArchOpenWithFiles.retain(id, file, file.name, "text/plain")
            assertTrue(file.renameTo(File(directory, "old.txt")))
            file.writeText("replacement contents")

            assertEquals("text/plain", resolver.getType(uri))
            resolver.query(uri, null, null, null, null)!!.use { rows ->
                assertTrue(rows.moveToFirst())
                assertEquals(file.name, rows.getString(rows.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
                assertEquals(17L, rows.getLong(rows.getColumnIndexOrThrow(OpenableColumns.SIZE)))
            }
            resolver.openInputStream(uri)!!.use { first ->
                assertEquals('s'.code, first.read())
                assertEquals("selected contents", resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })
                assertEquals('e'.code, first.read())
            }
            assertNull(resolver.getType(ArchOpenWithFiles.uri(context, id, "another.txt")))
            assertThrows(FileNotFoundException::class.java) { resolver.openFileDescriptor(uri, "rw") }
        } finally {
            ArchOpenWithFiles.forget(id)
            directory.deleteRecursively()
        }
    }
}
