package com.tritonterm.android.update

internal enum class UpdateChannel { STABLE, TESTING }

internal data class TestingAsset(val version: String, val versionCode: Long) {
    companion object {
        // The build's version name contains the image version and local build number.
        private val pattern = Regex("tritonterm-testing-([0-9]+(?:\\.[0-9]+)*-[0-9]+)-([1-9][0-9]{0,8})\\.apk")

        fun parse(name: String): TestingAsset? {
            val match = pattern.matchEntire(name) ?: return null
            return TestingAsset(match.groupValues[1], match.groupValues[2].toLong())
        }
    }
}
