package com.tritonterm.android.terminal

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GuestGraphicsTransferTest {
    @Test
    fun mapsGuestFileTmpAndSharedMemoryAndChecksReadBoundaries() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val sandbox = Files.createTempDirectory(context.cacheDir.toPath(), "kitty-transfer").toFile()
        try {
            val root = File(sandbox, "rootfs").apply { mkdir() }
            val temp = File(sandbox, "guest-tmp").apply { mkdir() }
            val shm = File(root, "tmp").apply { mkdir() }
            val shared = File(sandbox, "shared").apply { mkdir() }
            val payload = byteArrayOf(1, 2, 3, 4)
            val transfer = GuestGraphicsTransfer(root, temp, shared)

            val sharedFile = File(shared, "Download/image").apply {
                parentFile!!.mkdir()
                writeBytes(payload)
            }
            val sharedPath = "${ArchSharedFolders.HOME_STORAGE}/Download/${sharedFile.name}"
            assertThrows(IOException::class.java) { transfer.read('f', sharedPath, 0, 0, 16) }
            val binding = ArchSharedFolders.Binding(shared, ArchSharedFolders.HOME_STORAGE)
            val mountedTransfer = GuestGraphicsTransfer(root, temp, shared, androidFolders = listOf(binding))
            assertArrayEquals(payload, mountedTransfer.read('f', sharedPath, 0, 0, 16))

            val file = File(root, "image").apply { writeBytes(payload) }
            assertArrayEquals(byteArrayOf(2, 3), transfer.read('f', "/image", 1, 2, 16))
            assertTrue(file.exists())
            assertThrows(IOException::class.java) { transfer.read('f', "/image", 0, 0, 2) }
            assertThrows(IOException::class.java) { transfer.read('f', "/../guest-tmp/image", 0, 0, 16) }

            val exit = File(sandbox, "outside").apply { writeBytes(payload) }
            Files.createSymbolicLink(File(root, "link").toPath(), exit.toPath())
            assertThrows(IOException::class.java) { transfer.read('f', "/link", 0, 0, 16) }

            val unsafeTemp = File(temp, "image").apply { writeBytes(payload) }
            assertArrayEquals(payload, transfer.read('t', "/tmp/image", 0, 0, 16))
            assertTrue(unsafeTemp.exists())
            val temporary = File(temp, "tty-graphics-protocol-image").apply { writeBytes(payload) }
            assertArrayEquals(payload, transfer.read('t', "/tmp/${temporary.name}", 0, 0, 16))
            assertFalse(temporary.exists())
            val sharedMemory = File(shm, "kitty-shm").apply { writeBytes(payload) }
            assertArrayEquals(payload, transfer.read('s', "/kitty-shm", 0, 0, 16))
            assertFalse(sharedMemory.exists())
        } finally {
            sandbox.deleteRecursively()
        }
    }
}
