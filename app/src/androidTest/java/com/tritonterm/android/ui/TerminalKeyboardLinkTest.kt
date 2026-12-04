package com.tritonterm.android.ui

import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.platform.app.InstrumentationRegistry
import com.termux.view.TerminalView
import com.tritonterm.android.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

class TerminalKeyboardLinkTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    @Test
    fun builtinShiftAndSecondFingerTapLaunchTheBrowser() {
        var terminal: TerminalView? = null
        rule.waitUntil(timeoutMillis = 30_000) {
            rule.runOnUiThread {
                terminal = terminalViewIn(rule.activity.window.decorView)?.takeIf { it.mEmulator != null }
            }
            terminal != null
        }
        val url = "https://example.org"
        var link = Offset.Unspecified
        rule.runOnIdle {
            val view = checkNotNull(terminal)
            val bytes = "\u001b[2J\u001b[H$url".toByteArray()
            view.mEmulator.append(bytes, bytes.size)
            assertNotNull(view.getLinkAt(30f, 16f))
            val location = IntArray(2)
            view.getLocationInWindow(location)
            link = Offset(location[0] + 30f, location[1] + 16f)
        }
        val shift = rule.onNodeWithText("⇧").fetchSemanticsNode().boundsInWindow.center
        val root = rule.onRoot()
        val origin = root.fetchSemanticsNode().boundsInWindow.topLeft
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addDataScheme("https")
            addCategory(Intent.CATEGORY_BROWSABLE)
        }
        val monitor = Instrumentation.ActivityMonitor(filter, null, true)
        instrumentation.addMonitor(monitor)
        try {
            root.performTouchInput {
                down(0, shift - origin)
                advanceEventTime(50)
                down(1, link - origin)
                up(1)
                up(0)
            }
            rule.waitUntil(timeoutMillis = 5_000) { monitor.hits > 0 }
            rule.waitForIdle()
            assertEquals(1, monitor.hits)
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun terminalViewIn(view: View): TerminalView? {
        if (view is TerminalView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                terminalViewIn(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }
}
