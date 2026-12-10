package com.tritonterm.android.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TestingAssetTest {
    @Test
    fun parsesTestingAssetWithAndroidVersionCode() {
        assertEquals(TestingAsset("2026.12.01.1-26", 92880001),
            TestingAsset.parse("tritonterm-testing-2026.12.01.1-26-92880001.apk"))
    }

    @Test
    fun rejectsInvalidOrAmbiguousNames() {
        for (name in listOf("tritonterm.apk", "tritonterm-testing-2026.12.01.1-26.apk",
            "tritonterm-testing-2026.12.01.1-26-0.apk", "../tritonterm-testing-1-2-3.apk",
            "tritonterm-testing-1-2-1000000000.apk")) {
            assertNull(name, TestingAsset.parse(name))
        }
    }
}
