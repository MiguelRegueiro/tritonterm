package com.tritonterm.android.update

import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection

internal data class AppRelease(
    val version: String,
    val notes: String,
    val size: Long,
    val sha256: String,
    val tag: String = "v$version",
    val asset: String = "tritonterm.apk",
    val versionCode: Long? = null
) {
    val page get() = "$REPOSITORY/releases/tag/$tag"
    val download get() = "$REPOSITORY/releases/download/$tag/$asset"
    val cacheName get() = "$tag-$sha256.apk"

    companion object {
        private const val REPOSITORY = "https://github.com/MiguelRegueiro/tritonterm"
        private const val API = "https://api.github.com/repos/MiguelRegueiro/tritonterm/releases/latest"
        private const val TESTING_API = "https://api.github.com/repos/MiguelRegueiro/tritonterm/releases/tags/testing-latest"
        private const val MAX_METADATA_BYTES = 256 * 1024
        private const val MAX_APK_BYTES = 256L * 1024 * 1024
        private val digestPattern = Regex("sha256:[0-9a-f]{64}")
        private val downloadHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")

        fun fromMetadata(metadata: String, channel: UpdateChannel, installedVersion: String, installedCode: Long): AppRelease? {
            val json = JSONObject(metadata)
            require(!json.getBoolean("draft"))
            val tag = json.getString("tag_name")
            val assets = json.getJSONArray("assets")
            val candidates = (0 until assets.length()).map(assets::getJSONObject).filter {
                it.getString("state") == "uploaded"
            }
            val apk: JSONObject
            val version: String
            val versionCode: Long?
            if (channel == UpdateChannel.STABLE) {
                require(!json.getBoolean("prerelease") && tag.startsWith("v"))
                version = tag.removePrefix("v")
                if (requireNotNull(StableVersion.parse(version)) <= requireNotNull(StableVersion.parse(installedVersion))) return null
                apk = candidates.single { it.getString("name") == "tritonterm.apk" }
                versionCode = null
            } else {
                require(json.getBoolean("prerelease") && tag == "testing-latest")
                apk = candidates.single { TestingAsset.parse(it.getString("name")) != null }
                val testing = checkNotNull(TestingAsset.parse(apk.getString("name")))
                if (testing.versionCode <= installedCode) return null
                version = testing.version
                versionCode = testing.versionCode
            }
            val digest = apk.getString("digest")
            val size = apk.getLong("size")
            require(digestPattern.matches(digest) && size in 1..MAX_APK_BYTES)
            val notes = json.optString("body").takeUnless { json.isNull("body") }.orEmpty()
            return AppRelease(version, notes, size, digest.removePrefix("sha256:"), tag, apk.getString("name"), versionCode).also {
                require(apk.getString("browser_download_url") == it.download)
            }
        }

        fun fetchMetadata(channel: UpdateChannel): String? = try {
            request(if (channel == UpdateChannel.STABLE) API else TESTING_API, setOf("api.github.com"), "application/vnd.github+json") { connection ->
            connection.inputStream.use { input ->
                // Read one extra byte so an oversized response is rejected instead of truncated.
                val buffer = ByteArray(MAX_METADATA_BYTES + 1)
                var total = 0
                while (total < buffer.size) {
                    val count = input.read(buffer, total, buffer.size - total)
                    if (count < 0) break
                    total += count
                }
                check(total <= MAX_METADATA_BYTES)
                String(buffer, 0, total, Charsets.UTF_8)
            }
            }
        } catch (missing: ReleaseNotFound) {
            if (channel == UpdateChannel.TESTING) null else throw missing
        }

        fun <T> readApk(release: AppRelease, read: (HttpsURLConnection) -> T): T =
            request(release.download, downloadHosts, "application/octet-stream", read)

        private fun <T> request(
            address: String, hosts: Set<String>, accept: String, read: (HttpsURLConnection) -> T
        ): T {
            var url = URL(address)
            repeat(5) {
                check(url.protocol == "https" && url.host in hosts && url.userInfo == null && url.port in listOf(-1, 443))
                val connection = (url.openConnection() as HttpsURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 12_000
                    readTimeout = 20_000
                    setRequestProperty("Accept", accept)
                    setRequestProperty("User-Agent", "TritonTerm")
                }
                try {
                    when (val status = connection.responseCode) {
                        200 -> return read(connection)
                        404 -> throw ReleaseNotFound()
                        301, 302, 303, 307, 308 -> url = URL(url, checkNotNull(connection.getHeaderField("Location")))
                        else -> error("GitHub returned HTTP $status")
                    }
                } finally {
                    connection.disconnect()
                }
            }
            error("GitHub returned too many redirects")
        }

        private class ReleaseNotFound : Exception("GitHub release not found")
    }
}
