package com.tritonterm.android.ui

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalOutput
import com.termux.view.TerminalView
import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalShiftLinkTapTest {
    @Test
    fun windowOpensOneLinkEvenIfTheShiftFingerLiftsFirst() = exercise(drag = false)

    @Test
    fun movingTheLinkFingerCancelsTheTap() = exercise(drag = true)

    private fun exercise(drag: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val url = "https://example.org"
            val terminal = TerminalView(instrumentation.targetContext, null).apply {
                setTextSize(20)
                layout(0, 0, 320, 192)
                mEmulator = TerminalEmulator(QuietOutput, 40, 6, 100, null)
                val bytes = url.toByteArray()
                mEmulator.append(bytes, bytes.size)
            }
            val opened = mutableListOf<String>()
            var shift = false
            var forwarded = 0
            val router = TerminalShiftLinkTap({ shift }, { terminal }, opened::add)
            val started = SystemClock.uptimeMillis()
            val keyboardFinger = Finger(4, 20f, 230f)
            val linkFinger = Finger(11, 35f, 12f)
            fun send(action: Int, vararg fingers: Finger) {
                val event = MotionEvent.obtain(
                    started, started + forwarded * 20L, action, fingers.size,
                    fingers.map { finger ->
                        MotionEvent.PointerProperties().apply {
                            id = finger.id
                            toolType = MotionEvent.TOOL_TYPE_FINGER
                        }
                    }.toTypedArray(),
                    fingers.map { finger ->
                        MotionEvent.PointerCoords().apply { x = finger.x; y = finger.y; pressure = 1f }
                    }.toTypedArray(),
                    0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
                )
                try {
                    router.dispatch(event) {
                        assertEquals(forwarded, (it.eventTime - started).toInt() / 20)
                        forwarded++
                        if (action == MotionEvent.ACTION_DOWN) shift = true
                        if (action == MotionEvent.ACTION_POINTER_UP) shift = false
                        true
                    }
                } finally {
                    event.recycle()
                }
            }

            send(MotionEvent.ACTION_DOWN, keyboardFinger)
            send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), keyboardFinger, linkFinger)
            if (drag) send(MotionEvent.ACTION_MOVE, keyboardFinger, linkFinger.copy(x = 100f))
            send(MotionEvent.ACTION_POINTER_UP, keyboardFinger, linkFinger)
            send(MotionEvent.ACTION_UP, linkFinger)
            assertEquals(if (drag) emptyList() else listOf(url), opened)
            assertEquals(if (drag) 5 else 4, forwarded)
        }
    }

    private data class Finger(val id: Int, val x: Float, val y: Float)

    private object QuietOutput : TerminalOutput() {
        override fun write(data: ByteArray, offset: Int, count: Int) = Unit
        override fun titleChanged(oldTitle: String?, newTitle: String?) = Unit
        override fun onCopyTextToClipboard(text: String?) = Unit
        override fun onPasteTextFromClipboard() = Unit
        override fun onBell() = Unit
        override fun onColorsChanged() = Unit
    }
}
