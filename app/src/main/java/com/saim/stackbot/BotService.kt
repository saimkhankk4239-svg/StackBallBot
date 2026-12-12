package com.saim.stackbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.Toast

class BotService : AccessibilityService() {

    companion object {
        @Volatile var instance: BotService? = null

        // ====== TUNING ======
        const val STUCK_MS = 3000L
        const val SEG_MS = 100L
        const val TAP_COOLDOWN_MS = 1500L
        const val HOLD_X = 0.5f
        const val HOLD_Y = 0.75f
        const val TAP_X = 0.5f
        const val TAP_Y = 0.88f
    }

    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var wantHold = false
    private var fingerDown = false
    private var dispatching = false
    private var stroke: GestureDescription.StrokeDescription? = null
    private var dangerSince = 0L
    private var lastTap = 0L
    private var button: Button? = null
    private var sw = 0
    private var sh = 0

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        val dm = resources.displayMetrics
        sw = dm.widthPixels
        sh = dm.heightPixels
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val b = Button(this).apply {
            text = "START"
            setOnClickListener {
                if (!running) {
                    if (!CaptureService.active) {
                        Toast.makeText(
                            this@BotService,
                            "Pehle app mein Screen capture shuru karein",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        startBot()
                    }
                } else {
                    stopBot()
                }
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            y = 200
        }
        wm.addView(b, lp)
        button = b
    }

    private fun startBot() {
        running = true
        wantHold = false
        dangerSince = 0L
        lastTap = 0L
        button?.text = "STOP"
    }

    fun stopBot() {
        running = false
        wantHold = false
        button?.text = "START"
    }

    private fun holdPath(): Path = Path().apply { moveTo(sw * HOLD_X, sh * HOLD_Y) }

    private fun startStroke() {
        val s = GestureDescription.StrokeDescription(holdPath(), 0, SEG_MS, true)
        stroke = s
        fingerDown = true
        dispatching = true
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(s).build(), callback, null)
        if (!ok) {
            dispatching = false
            fingerDown = false
            stroke = null
        }
    }

    private val callback = object : GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            dispatching = false
            val s = stroke
            if (s == null) {
                if (running && wantHold) startStroke()
                return
            }
            if (running && wantHold) {
                val n = s.continueStroke(holdPath(), 0, SEG_MS, true)
                stroke = n
                dispatching = true
                dispatchGesture(GestureDescription.Builder().addStroke(n).build(), this, null)
            } else {
                val n = s.continueStroke(holdPath(), 0, 10, false)
                stroke = null
                fingerDown = false
                dispatching = true
                dispatchGesture(GestureDescription.Builder().addStroke(n).build(), this, null)
            }
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            dispatching = false
            fingerDown = false
            stroke = null
            if (running && wantHold) startStroke()
        }
    }

    private fun tapRestart() {
        wantHold = false
        handler.postDelayed({
            val p = Path().apply { moveTo(sw * TAP_X, sh * TAP_Y) }
            val st = GestureDescription.StrokeDescription(p, 0, 60)
            dispatchGesture(GestureDescription.Builder().addStroke(st).build(), null, null)
        }, 250)
    }

    fun onFrameInfo(danger: Boolean, idle: Boolean) {
        if (!running) return
        val now = SystemClock.uptimeMillis()
        if (idle) {
            if (now - lastTap > TAP_COOLDOWN_MS) {
                lastTap = now
                tapRestart()
            }
            return
        }
        if (danger) {
            if (dangerSince == 0L) dangerSince = now
            wantHold = now - dangerSince > STUCK_MS
        } else {
            dangerSince = 0L
            wantHold = true
        }
        if (wantHold && !fingerDown && !dispatching) startStroke()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        stopBot()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        try {
            button?.let {
                (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)
            }
        } catch (e: Exception) {
        }
        return super.onUnbind(intent)
    }
}
