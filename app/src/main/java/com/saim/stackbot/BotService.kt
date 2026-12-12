package com.saim.stackbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button

class BotService : AccessibilityService() {

    // ====== TUNING (yahan se setting badlein) ======
    private val BALL_Y = 0.33f
    private val SCAN_FROM = 0.04f
    private val SCAN_TO = 0.16f
    private val DARK_LIMIT = 40
    private val DANGER_RATIO = 0.03f
    private val LOOP_MS = 120L
    private val HOLD_MS = 450L
    // ===============================================

    private val handler = Handler(Looper.getMainLooper())
    private var running = false
    private var busy = false
    private var button: Button? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val b = Button(this).apply {
            text = "START"
            setOnClickListener {
                running = !running
                text = if (running) "STOP" else "START"
                if (running) handler.post(loop)
            }
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            y = 150
        }
        wm.addView(b, lp)
        button = b
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!running) return
            if (!busy) {
                busy = true
                grabAndDecide()
            }
            handler.postDelayed(this, LOOP_MS)
        }
    }

    private fun grabAndDecide() {
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                try {
                    val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                    val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                    result.hardwareBuffer.close()
                    if (bmp != null) {
                        if (isSafe(bmp)) hold(bmp.width, bmp.height)
                        bmp.recycle()
                    }
                } catch (e: Exception) {
                }
                busy = false
            }

            override fun onFailure(errorCode: Int) {
                busy = false
            }
        })
    }

    private fun isSafe(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        val y0 = ((BALL_Y + SCAN_FROM) * h).toInt()
        val y1 = ((BALL_Y + SCAN_TO) * h).toInt().coerceAtMost(h - 1)
        val x0 = (w * 0.30f).toInt()
        val x1 = (w * 0.70f).toInt()
        var dark = 0
        var total = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val c = bmp.getPixel(x, y)
                if (Color.red(c) < DARK_LIMIT && Color.green(c) < DARK_LIMIT && Color.blue(c) < DARK_LIMIT) dark++
                total++
                x += 8
            }
            y += 8
        }
        return total == 0 || dark.toFloat() / total < DANGER_RATIO
    }

    private fun hold(w: Int, h: Int) {
        val p = Path().apply { moveTo(w * 0.5f, h * 0.75f) }
        val stroke = GestureDescription.StrokeDescription(p, 0, HOLD_MS)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() { running = false }
}
