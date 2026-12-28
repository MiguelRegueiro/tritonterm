package com.tritonterm.android

import android.os.Bundle
import android.os.Build
import android.content.pm.PackageManager
import android.view.MotionEvent
import androidx.compose.runtime.mutableStateOf
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import com.tritonterm.android.terminal.ArchOpenWith
import com.tritonterm.android.ui.TritonTermApp
import com.tritonterm.android.ui.TerminalShiftLinkTap
import com.tritonterm.android.update.AppUpdates

class MainActivity : ComponentActivity() {
    private val notificationsPending = mutableStateOf(false)
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationsPending.value = false
    }
    internal var terminalShiftLinkTap: TerminalShiftLinkTap? = null

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        terminalShiftLinkTap?.dispatch(event) { super.dispatchTouchEvent(it) } ?: super.dispatchTouchEvent(event)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Keep the gesture-navigation area transparent over the black window background.
            window.setNavigationBarContrastEnforced(false)
        }
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        notificationsPending.value = Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        setContent { TritonTermApp(notificationsPending.value) }
        if (notificationsPending.value) {
            requestNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        ArchOpenWith.resumed(this)
        AppUpdates.check(this)
    }

    override fun onPause() {
        ArchOpenWith.paused(this)
        super.onPause()
    }
}
