package com.tritonterm.android.ui

import android.view.MotionEvent
import android.view.ViewConfiguration
import com.termux.view.TerminalView

/** Watches the window's touch stream before Compose and the terminal split it by target view. */
internal class TerminalShiftLinkTap(
    private val isShiftHeld: () -> Boolean,
    private val terminal: () -> TerminalView?,
    private val openLink: (String) -> Unit
) {
    private data class Tap(
        val view: TerminalView,
        val url: String,
        val pointerId: Int,
        val x: Float,
        val y: Float,
        val started: Long,
        val touchSlop: Int,
        var moved: Boolean = false
    )

    private var tap: Tap? = null
    private val location = IntArray(2)

    fun dispatch(event: MotionEvent, forward: (MotionEvent) -> Boolean): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) tap = null
        if (tap == null && action == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount == 2 && isShiftHeld()) {
            val index = event.actionIndex
            if (event.getToolType(index) == MotionEvent.TOOL_TYPE_FINGER) {
                val view = terminal() ?: return forward(event)
                val x = event.getX(index)
                val y = event.getY(index)
                val url = linkAt(view, x, y)
                if (url != null) {
                    tap = Tap(view, url, event.getPointerId(index), x, y, event.eventTime,
                        ViewConfiguration.get(view.context).scaledTouchSlop)
                }
            }
        }

        val current = tap ?: return forward(event)
        val index = event.findPointerIndex(current.pointerId)
        if (index >= 0) {
            if (outsideSlop(current, event.getX(index), event.getY(index))) current.moved = true
            for (history in 0 until event.historySize) {
                if (outsideSlop(current, event.getHistoricalX(index, history), event.getHistoricalY(index, history))) {
                    current.moved = true
                }
            }
        }
        val released = index >= 0 && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) &&
            index == event.actionIndex
        val finished = released || action == MotionEvent.ACTION_CANCEL || index < 0
        try {
            // Keep forwarding to the keyboard so Shift receives its own release normally.
            current.view.setLinkTouchHandledByWindow(true)
            forward(event)
        } finally {
            current.view.setLinkTouchHandledByWindow(false)
            if (finished) tap = null
        }
        if (released && !current.moved &&
            event.eventTime - current.started < ViewConfiguration.getLongPressTimeout() &&
            terminal() === current.view && linkAt(current.view, event.getX(index), event.getY(index)) == current.url
        ) {
            openLink(current.url)
        }
        return true
    }

    private fun outsideSlop(tap: Tap, x: Float, y: Float): Boolean {
        val dx = x - tap.x
        val dy = y - tap.y
        return dx * dx + dy * dy > tap.touchSlop * tap.touchSlop
    }

    private fun linkAt(view: TerminalView, x: Float, y: Float): String? {
        view.getLocationInWindow(location)
        val localX = x - location[0]
        val localY = y - location[1]
        if (localX < 0 || localY < 0 || localX >= view.width || localY >= view.height) return null
        return view.getLinkAt(localX, localY)
    }
}
