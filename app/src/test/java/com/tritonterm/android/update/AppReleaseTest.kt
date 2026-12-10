package com.tritonterm.android.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AppReleaseTest {
    private val digest = "sha256:" + "a".repeat(64)
    private val base = "https://github.com/MiguelRegueiro/tritonterm/releases/download"

    private fun metadata(tag: String, asset: String, prerelease: Boolean) = """
        {"draft":false,"prerelease":$prerelease,"tag_name":"$tag","body":"notes",
         "assets":[{"name":"$asset","state":"uploaded","digest":"$digest","size":123,
                    "browser_download_url":"$base/$tag/$asset"}]}
    """.trimIndent()

    @Test
    fun testingChannelUsesAndroidVersionCodeAndRejectsStableReleases() {
        val name = "tritonterm-testing-2026.12.01.1-26-12345.apk"
        val data = metadata("testing-latest", name, true)
        val release = checkNotNull(AppRelease.fromMetadata(data, UpdateChannel.TESTING, "2026.12.01.1-25", 12344))
        assertEquals("2026.12.01.1-26", release.version)
        assertEquals(12345L, release.versionCode)
        assertEquals("$base/testing-latest/$name", release.download)
        assertNull(AppRelease.fromMetadata(data, UpdateChannel.TESTING, "2026.12.01.1-26", 12345))
        assertThrows(IllegalArgumentException::class.java) {
            AppRelease.fromMetadata(metadata("v2.0.0", "tritonterm.apk", false), UpdateChannel.TESTING, "1-1", 1)
        }
    }

    @Test
    fun stableChannelRejectsTestingAndStillParsesStableRelease() {
        val stable = metadata("v2.0.0", "tritonterm.apk", false)
        assertEquals("2.0.0", AppRelease.fromMetadata(stable, UpdateChannel.STABLE, "1.0.0", 1)?.version)
        assertThrows(IllegalArgumentException::class.java) {
            AppRelease.fromMetadata(metadata("testing-latest", "tritonterm-testing-1-2-3.apk", true), UpdateChannel.STABLE, "1.0.0", 1)
        }
    }
}
