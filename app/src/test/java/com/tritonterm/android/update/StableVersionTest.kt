package com.tritonterm.android.update

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StableVersionTest {
    @Test
    fun ordersStableReleasesNumerically() {
        assertTrue(version("1.10.0") > version("1.9.9"))
        assertTrue(version("2.0.0") > version("1.999.999"))
        assertTrue(version("1.0.10") > version("1.0.9"))
    }

    @Test
    fun rejectsTestingBuildsAndMalformedStableTags() {
        for (invalid in listOf("1.1.0-rc.1", "2026.12.01.1-22", "1.01.0", "9999999999.1.0", "v1.1.0", "1.1")) {
            assertNull(invalid, StableVersion.parse(invalid))
        }
    }

    private fun version(value: String) = checkNotNull(StableVersion.parse(value))
}
