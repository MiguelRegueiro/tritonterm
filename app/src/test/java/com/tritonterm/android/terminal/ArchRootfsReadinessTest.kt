package com.tritonterm.android.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ArchRootfsReadinessTest {
    @Test
    fun apkPinChangeKeepsACompletePreviousImageShellReady() {
        val directory = Files.createTempDirectory("tritonterm-rootfs-upgrade-").toFile()
        try {
            val root = File(directory, "archlinuxarm")
            val installing = File(directory, ".archlinuxarm.pr-cli-installing")
            val previousVersion = if (ArchRootfsRelease.pinnedVersion() == "2026.11.15.1") {
                "2026.11.14.16"
            } else {
                "2026.11.15.1"
            }
            fun write(path: String, contents: String) = File(root, path).apply {
                checkNotNull(parentFile).mkdirs()
                writeText(contents)
            }
            write("etc/os-release", "ID=archarm\n")
            write("etc/passwd", "triton:x:1000:1000::/home/triton:/usr/bin/fish\n")
            write("usr/bin/fish", "#!/bin/sh\n").setExecutable(true)
            val projectFile = write("home/triton/project.txt", "keep this file\n")
            val profile = write("root/.tritonterm-userland-profile-v1", "")
            val release = write("etc/tritonterm/rootfs-release", "$previousVersion\n")
            val metadata = write("etc/tritonterm/proot-userland-metadata-v1", "v1\n")

            assertFalse(previousVersion == ArchRootfsRelease.pinnedVersion())
            assertTrue(ArchRootfsReadiness.isInstalled(root, installing))
            assertEquals(previousVersion, ArchRootfsRelease.installedVersion(root))
            assertEquals("keep this file\n", projectFile.readText())
            assertEquals("$previousVersion\n", release.readText())

            installing.writeText("in progress")
            assertFalse(ArchRootfsReadiness.isInstalled(root, installing))
            check(installing.delete())
            check(profile.delete())
            assertFalse(ArchRootfsReadiness.isInstalled(root, installing))
            assertEquals(previousVersion, ArchRootfsRelease.installedVersion(root))
            metadata.writeText("v2\n")
            assertEquals(null, ArchRootfsRelease.installedVersion(root))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun extractedRootfsCanResumePreparationButIsNotShellReady() {
        val root = Files.createTempDirectory("tritonterm-rootfs-").toFile()
        try {
            val osRelease = java.io.File(root, "etc/os-release")
            checkNotNull(osRelease.parentFile).mkdirs()
            osRelease.writeText("ID=arch\n")
            val marker = java.io.File(checkNotNull(root.parentFile), ".archlinuxarm.pr-cli-installing")

            assertTrue(ArchRootfsReadiness.isExtracted(root, marker))
            assertFalse(ArchRootfsReadiness.isPrepared(root, marker))

            java.io.File(root, "root/.tritonterm-userland-profile-v1").apply {
                checkNotNull(parentFile).mkdirs()
                writeText("validated\n")
            }
            assertTrue(ArchRootfsReadiness.isPrepared(root, marker))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun incompleteExtractionIsNeverReadyOrResumable() {
        val root = Files.createTempDirectory("tritonterm-rootfs-partial-").toFile()
        val marker = java.io.File(checkNotNull(root.parentFile), ".archlinuxarm.pr-cli-installing")
        try {
            marker.writeText("in progress")
            java.io.File(root, "etc/os-release").apply {
                checkNotNull(parentFile).mkdirs()
                writeText("ID=arch\n")
            }

            assertFalse(ArchRootfsReadiness.isExtracted(root, marker))
            assertFalse(ArchRootfsReadiness.isPrepared(root, marker))
            assertTrue(ArchRootfsReadiness.isInterruptedExtractionRetryable(root, marker))
        } finally {
            marker.delete()
            root.deleteRecursively()
        }
    }

    @Test
    fun incompleteRootfsWithoutPrCliInstallMarkerIsNotAutomaticallyRetryable() {
        val root = Files.createTempDirectory("tritonterm-rootfs-unknown-").toFile()
        val marker = java.io.File(checkNotNull(root.parentFile), ".archlinuxarm.pr-cli-installing")
        try {
            assertFalse(ArchRootfsReadiness.isInterruptedExtractionRetryable(root, marker))
        } finally {
            root.deleteRecursively()
        }
    }
}
