package com.tritonterm.android.update

internal data class StableVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<StableVersion> {
    override fun compareTo(other: StableVersion): Int =
        compareValuesBy(this, other, StableVersion::major, StableVersion::minor, StableVersion::patch)

    companion object {
        private val pattern = Regex("(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})\\.(0|[1-9][0-9]{0,8})")

        fun parse(value: String): StableVersion? {
            val match = pattern.matchEntire(value) ?: return null
            val (major, minor, patch) = match.destructured
            return StableVersion(major.toInt(), minor.toInt(), patch.toInt())
        }
    }
}
