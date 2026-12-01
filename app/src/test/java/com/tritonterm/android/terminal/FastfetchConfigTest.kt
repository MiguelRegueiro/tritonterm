package com.tritonterm.android.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FastfetchConfigTest {
    @Test
    fun usesTheSnapdragonNameForTheKnownSocId() {
        assertEquals("Snapdragon 7s Gen 2", FastfetchConfig.socMarketingName("SM7435"))
        assertEquals("Snapdragon 7s Gen 2", FastfetchConfig.socMarketingName("sm7435-ab"))
        assertNull(FastfetchConfig.socMarketingName("SM7450"))
        assertNull(FastfetchConfig.socMarketingName(null))
    }

    @Test
    fun distinguishesHyperOsFromMiuiAndFallsBackToAndroidSystemUi() {
        val fullVersion = mapOf("ro.mi.os.version.incremental" to "OS3.0.303.0.WNREUXM")
        val miui = mapOf("ro.miui.ui.version.name" to "V14")
        assertEquals("HyperOS 3.0.303.0.WNREUXM", desktop("Xiaomi", "V816", fullVersion))
        assertEquals("HyperOS 3.0.303.0.WNREUXM", desktop("Xiaomi", "OS3.0.303.0.WNREUXM", emptyMap()))
        assertEquals("MIUI 14.0.1.0", desktop("Xiaomi", "V14.0.1.0", miui))
        assertEquals("Android System UI", desktop("Xiaomi", "release", emptyMap()))
        assertEquals("Android System UI", desktop("Google", "release", fullVersion))
    }

    private fun desktop(manufacturer: String, firmwareVersion: String, properties: Map<String, String>): String =
        FastfetchConfig.androidDesktopEnvironment(manufacturer, firmwareVersion) { properties[it].orEmpty() }
}
