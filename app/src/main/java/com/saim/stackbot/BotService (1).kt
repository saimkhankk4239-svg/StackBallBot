package com.saim.stackbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// ===================== TUNING (yahan se setting badlein) =====================
object Cfg {
    // ungli kahan rakhni hai (screen ka hissa, 0..1)
    const val HOLD_X = 0.50f
    const val HOLD_Y = 0.90f
    // menu / game over par tap kahan karna hai ("TAP TO PLAY" likha hota hai)
    const val TAP_X = 0.50f
    const val TAP_Y = 0.70f

    // ball ke neeche wali patti (screen ka hissa)
    const val BAND_X0 = 0.40f
    const val BAND_X1 = 0.60f
    const val START_Y = 0.40f        // agar ball na mile to yahan se dekhna shuru
    const val BALL_H = 0.055f        // ball ki lambai (screen ka hissa)
    const val PILLAR_MIN = 185       // safed sutoon (pillar) ki roshni
    const val END_Y = 0.97f

    // kaala rang pehchan
    const val DARK_MAX = 80
    const val DARK_SAT = 28
    const val ROW_DARK = 0.25f

    // raftar aur safai
    const val SPEED = 0.40f          // ball ki girne ki raftar (screen height per second). Kam karein = tez magar khatra zyada
    const val SAFETY_MS = 60L        // kaale se itna pehle rukna
    const val MIN_HOLD_MS = 50L
    const val MAX_AHEAD_MS = 1000L   // ek dafa mein zyada se zyada 1 second aage ka plan
    const val SEG_MS = 80L

    // fire (aag) mode
    const val FIRE_HOLD_MS = 2200L
    const val FIRE_FRAC = 0.004f

    // menu / game over (safed "TAP TO ..." likhai)
    const val MENU_WHITE = 0.003f
    const val TAP_COOLDOWN_MS = 1000L

    // lag se bachao
    const val LAG_MS = 1000L
    const val PAUSE_MS = 4000L
    const val FROZEN_DIFF = 0.6f
    const val MIN_SHOT_GAP = 340L
}
// ============================================================================

class BotService : AccessibilityService() {

    companion object {
        const val ACTION_START = "com.saim.stackbot.START"
        const val ACTION_STOP = "com.saim.stackbot.STOP"
        const val CHANNEL = "autopilot"
        const val NOTIF_ID = 7
        @Volatile var instance: BotService? = null
    }

    private class Frame(
        val menu: Boolean,
        val fire: Boolean,
        val clear: Float,
        val sig: IntArray
    )

    private val handler = Handler(Looper.getMainLooper())
    private var worker: HandlerThread? = null
    private var workerHandler: Handler? = null
    private val exec = Executor { r -> workerHandler?.post(r) }

    private var running = false
    private var status = "Ruka hua. START dabayen"

    // ungli ka hissa
    private var holdUntil = 0L
    private var stroke: GestureDescription.StrokeDescription? = null
    private var dispatching = false
    private var fingerDown = false

    // screenshot loop
    private var shotAt = 0L
    private var failCount = 0
    private var pausedUntil = 0L
    private var prevSig: IntArray? = null
    private var lastPlannedHold = 0L
    private var frozen = 0
    private var waitStatic = 0

    // fire / menu
    private var fireUntil = 0L
    private var fireCooldownUntil = 0L
    private var lastTap = 0L

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            when (i?.action) {
                ACTION_START -> startBot()
                ACTION_STOP -> stopBot()
            }
        }
    }

    private val loopRunnable = Runnable {
        if (running) {
            val now = SystemClock.uptimeMillis()
            if (now < pausedUntil) scheduleNext(pausedUntil - now) else requestShot()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        val t = HandlerThread("autopilot-worker")
        t.start()
        worker = t
        workerHandler = Handler(t.looper)

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Auto Pilot", NotificationManager.IMPORTANCE_LOW)
        )
        val f = IntentFilter().apply {
            addAction(ACTION_START)
            addAction(ACTION_STOP)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, f)
        }
        notifyState()
    }

    // ---------------------------------------------------------------- control

    fun startBot() {
        if (running) return
        running = true
        holdUntil = 0L
        pausedUntil = 0L
        fireUntil = 0L
        fireCooldownUntil = 0L
        prevSig = null
        frozen = 0
        waitStatic = 0
        failCount = 0
        status = "Chal raha hai"
        notifyState()
        scheduleNext(200)
    }

    fun stopBot() {
        running = false
        holdUntil = 0L
        handler.removeCallbacks(loopRunnable)
        status = "Ruka hua. START dabayen"
        notifyState()
    }

    private fun pause(reason: String) {
        holdUntil = 0L
        fireUntil = 0L
        prevSig = null
        frozen = 0
        pausedUntil = SystemClock.uptimeMillis() + Cfg.PAUSE_MS
        status = "Game lag ($reason): thori der ruka hua"
        notifyState()
        scheduleNext(Cfg.PAUSE_MS)
    }

    private fun scheduleNext(delayMs: Long) {
        handler.removeCallbacks(loopRunnable)
        handler.postDelayed(loopRunnable, max(0L, delayMs))
    }

    private fun notifyState() {
        val nm = getSystemService(NotificationManager::class.java)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val startPi = PendingIntent.getBroadcast(
            this, 1, Intent(ACTION_START).setPackage(packageName), flags
        )
        val stopPi = PendingIntent.getBroadcast(
            this, 2, Intent(ACTION_STOP).setPackage(packageName), flags
        )
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("StackBall Auto Pilot")
            .setContentText(status)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_play),
                    "START", startPi
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_media_pause),
                    "STOP", stopPi
                ).build()
            )
        nm.notify(NOTIF_ID, b.build())
    }

    // -------------------------------------------------------------- screenshot

    private fun requestShot() {
        shotAt = SystemClock.uptimeMillis()
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, exec, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val recv = SystemClock.uptimeMillis()
                    var frame: Frame? = null
                    try {
                        val hb = result.hardwareBuffer
                        val hw = Bitmap.wrapHardwareBuffer(hb, result.colorSpace)
                        val soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        hb.close()
                        hw?.recycle()
                        if (soft != null) {
                            frame = analyze(soft)
                            soft.recycle()
                        }
                    } catch (e: Exception) {
                    }
                    val f = frame
                    handler.post { onShot(f, recv) }
                }

                override fun onFailure(errorCode: Int) {
                    handler.post { onShotFailed(errorCode) }
                }
            })
        } catch (e: Exception) {
            scheduleNext(500)
        }
    }

    private fun onShotFailed(code: Int) {
        if (!running) return
        if (code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
            scheduleNext(150)
            return
        }
        failCount++
        if (failCount >= 4) {
            failCount = 0
            pause("screenshot")
        } else {
            scheduleNext(300)
        }
    }

    // ---------------------------------------------------------------- analysis

    private fun analyze(bm: Bitmap): Frame {
        val w = bm.width
        val h = bm.height
        val step = max(3, w / 180)

        // 1) menu / game over: safed likhai neeche-beech mein
        var white = 0
        var total = 0
        var y = (h * 0.60f).toInt()
        val yEnd = (h * 0.84f).toInt()
        val mx0 = (w * 0.15f).toInt()
        val mx1 = (w * 0.85f).toInt()
        while (y < yEnd) {
            var x = mx0
            while (x < mx1) {
                val c = bm.getPixel(x, y)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (min(r, min(g, b)) > 235) white++
                total++
                x += step
            }
            y += step
        }
        val menu = total > 0 && white.toFloat() / total > Cfg.MENU_WHITE

        // 2) fire (aag): pillar ke upar naranji lau
        var fireCount = 0
        var fireTotal = 0
        y = (h * 0.18f).toInt()
        val fEnd = (h * 0.44f).toInt()
        val fx0 = (w * 0.40f).toInt()
        val fx1 = (w * 0.60f).toInt()
        while (y < fEnd) {
            var x = fx0
            while (x < fx1) {
                val c = bm.getPixel(x, y)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (r > 200 && g > 60 && g < 200 && b < 90 && (r - b) > 140) fireCount++
                fireTotal++
                x += step
            }
            y += step
        }
        val fire = fireTotal > 0 && fireCount.toFloat() / fireTotal > Cfg.FIRE_FRAC

        // 3) ball kahan hai? Safed sutoon (pillar) jahan khatam hota hai wahan ball hai
        val stepY = max(3, h / 500)
        val cx = w / 2
        var pillarRows = 0
        var gap = 0
        var ballTop = -1
        var py = (h * 0.14f).toInt()
        val pEnd = (h * 0.75f).toInt()
        while (py < pEnd) {
            var bright = 0
            for (k in -2..2) {
                val c = bm.getPixel(cx + k * step, py)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (min(r, min(g, b)) >= Cfg.PILLAR_MIN) bright++
            }
            if (bright >= 3) {
                pillarRows++
                gap = 0
            } else if (pillarRows >= 10) {
                gap++
                if (gap >= 4) {
                    ballTop = py - 4 * stepY
                    break
                }
            }
            py += stepY
        }
        val startFrac = if (ballTop > 0) {
            ((ballTop.toFloat() / h) + Cfg.BALL_H).coerceIn(0.25f, 0.62f)
        } else {
            Cfg.START_Y
        }

        // 4) ball ke neeche pehla kaala rang kitni door hai
        val bx0 = (w * Cfg.BAND_X0).toInt()
        val bx1 = (w * Cfg.BAND_X1).toInt()
        val startY = (h * startFrac).toInt()
        val endY = (h * Cfg.END_Y).toInt()
        var consecutive = 0
        var firstBlack = -1
        y = startY
        while (y < endY) {
            var dark = 0
            var n = 0
            var x = bx0
            while (x < bx1) {
                val c = bm.getPixel(x, y)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val mxv = max(r, max(g, b))
                val mnv = min(r, min(g, b))
                if (mxv < Cfg.DARK_MAX && (mxv - mnv) < Cfg.DARK_SAT) dark++
                n++
                x += step
            }
            if (n > 0 && dark.toFloat() / n > Cfg.ROW_DARK) {
                consecutive++
                if (consecutive >= 2) {
                    firstBlack = y - stepY
                    break
                }
            } else {
                consecutive = 0
            }
            y += stepY
        }
        val clear = if (firstBlack < 0) {
            (endY - startY).toFloat() / h
        } else {
            max(0, firstBlack - startY).toFloat() / h
        }

        // 5) chhota "hash" (screen badli ya nahi dekhne ke liye)
        val gx = 16
        val gy = 32
        val sig = IntArray(gx * gy)
        var i = 0
        for (j in 0 until gy) {
            val yy = ((0.15f + 0.75f * j / gy) * h).toInt().coerceIn(0, h - 1)
            for (k in 0 until gx) {
                val xx = ((k + 0.5f) / gx * w).toInt().coerceIn(0, w - 1)
                val c = bm.getPixel(xx, yy)
                sig[i++] = (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3
            }
        }
        return Frame(menu, fire, clear, sig)
    }

    // ------------------------------------------------------------- decision

    private fun onShot(f: Frame?, recv: Long) {
        if (!running) return
        val now = SystemClock.uptimeMillis()
        if (f == null) {
            failCount++
            if (failCount >= 4) {
                failCount = 0
                pause("frame")
            } else {
                scheduleNext(300)
            }
            return
        }
        failCount = 0

        val latency = recv - shotAt
        val captured = shotAt + latency / 2
        if (latency > Cfg.LAG_MS) {
            pause("slow")
            return
        }

        // menu / game over / naya round: tap karo
        if (f.menu) {
            holdUntil = 0L
            fireUntil = 0L
            prevSig = null
            frozen = 0
            if (now - lastTap > Cfg.TAP_COOLDOWN_MS) {
                lastTap = now
                handler.postDelayed({ if (running) tap(Cfg.TAP_X, Cfg.TAP_Y) }, 150)
            }
            status = "Naya round shuru kar raha hai"
            notifyState()
            scheduleNext(900)
            return
        }

        // game atka hua (freeze) to ruk jao
        val ps = prevSig
        var diff = 99f
        if (ps != null && ps.size == f.sig.size) {
            var s = 0L
            for (k in ps.indices) s += abs(ps[k] - f.sig[k])
            diff = s.toFloat() / ps.size
            if (lastPlannedHold >= 400 && diff < Cfg.FROZEN_DIFF) frozen++ else frozen = 0
            if (frozen >= 2) {
                frozen = 0
                pause("freeze")
                return
            }
        }
        prevSig = f.sig

        // fire mode: kaala nahi dekhna, ~2.2 second dabaye rakhna
        if (f.fire && now > fireCooldownUntil) {
            fireUntil = captured + Cfg.FIRE_HOLD_MS
            fireCooldownUntil = fireUntil + 700
        }
        if (now < fireUntil) {
            holdUntil = fireUntil
            waitStatic = 0
            status = "Chal raha hai (fire mode)"
        } else {
            val clearMs = (f.clear / Cfg.SPEED * 1000f).toLong()
            val plan = captured + min(clearMs, Cfg.MAX_AHEAD_MS) - Cfg.SAFETY_MS
            if (plan - now >= Cfg.MIN_HOLD_MS) {
                holdUntil = plan
                waitStatic = 0
                status = "Chal raha hai"
            } else {
                holdUntil = 0L
                status = "Chal raha hai (kaale ka intezar)"
                // agar tower bilkul nahi hil raha to ek chhota risk lo
                if (diff < Cfg.FROZEN_DIFF) waitStatic++ else waitStatic = 0
                if (waitStatic >= 12) {
                    waitStatic = 0
                    holdUntil = now + 300
                }
            }
        }
        lastPlannedHold = max(0L, holdUntil - now)
        ensureHold()
        scheduleNext(Cfg.MIN_SHOT_GAP - (SystemClock.uptimeMillis() - shotAt))
    }

    // ----------------------------------------------------------------- gestures

    private fun holdPath(): Path {
        val dm = resources.displayMetrics
        return Path().apply { moveTo(dm.widthPixels * Cfg.HOLD_X, dm.heightPixels * Cfg.HOLD_Y) }
    }

    private fun tap(xf: Float, yf: Float) {
        holdUntil = 0L
        val dm = resources.displayMetrics
        val p = Path().apply { moveTo(dm.widthPixels * xf, dm.heightPixels * yf) }
        val st = GestureDescription.StrokeDescription(p, 0, 30)
        dispatchGesture(GestureDescription.Builder().addStroke(st).build(), null, null)
    }

    private fun ensureHold() {
        if (running && !fingerDown && !dispatching &&
            holdUntil - SystemClock.uptimeMillis() > Cfg.MIN_HOLD_MS
        ) {
            dispatchSeg(null)
        }
    }

    private fun dispatchSeg(prev: GestureDescription.StrokeDescription?) {
        val remaining = holdUntil - SystemClock.uptimeMillis()
        val last = remaining <= Cfg.SEG_MS
        val dur = if (last) max(remaining, 30L) else Cfg.SEG_MS
        val path = holdPath()
        val s = if (prev == null) {
            GestureDescription.StrokeDescription(path, 0, dur, !last)
        } else {
            prev.continueStroke(path, 0, dur, !last)
        }
        stroke = if (last) null else s
        fingerDown = true
        dispatching = true
        val ok = dispatchGesture(GestureDescription.Builder().addStroke(s).build(), gcb, null)
        if (!ok) {
            dispatching = false
            fingerDown = false
            stroke = null
        }
    }

    private val gcb = object : GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            dispatching = false
            val s = stroke
            if (s == null) {
                fingerDown = false
                ensureHold()
            } else {
                dispatchSeg(s)
            }
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            dispatching = false
            fingerDown = false
            stroke = null
            ensureHold()
        }
    }

    // ----------------------------------------------------------------- system

    // Emergency stop: bot chalte waqt Volume Down dabayen
    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (running && event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.action == KeyEvent.ACTION_DOWN) stopBot()
            return true
        }
        return super.onKeyEvent(event)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {
        stopBot()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        running = false
        holdUntil = 0L
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(receiver) } catch (e: Exception) { }
        try { getSystemService(NotificationManager::class.java).cancel(NOTIF_ID) } catch (e: Exception) { }
        worker?.quitSafely()
        instance = null
        return super.onUnbind(intent)
    }
}
