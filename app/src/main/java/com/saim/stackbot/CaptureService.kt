package com.saim.stackbot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class CaptureService : Service() {

    companion object {
        @Volatile var active = false

        // ====== TUNING ======
        const val DX0 = 0.40f
        const val DX1 = 0.60f
        const val DY0 = 0.54f
        const val DY1 = 0.64f
        const val DARK_MAX = 80
        const val DARK_SAT = 28
        const val DANGER_RATIO = 0.05f
        const val IDLE_MS = 1200L
        const val CHANGE_LIMIT = 1.5f
        const val SCALE = 4
        const val GX = 24
        const val GY = 48
    }

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private var bg: Handler? = null
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var danger = false
    @Volatile private var lastChange = 0L
    private var prev: IntArray? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel("cap", "Capture", NotificationManager.IMPORTANCE_LOW)
        )
        val notif = Notification.Builder(this, "cap")
            .setContentTitle("StackBall Bot")
            .setContentText("Screen dekh raha hai")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)

        val code = intent.getIntExtra("code", 0)
        val data = intent.getParcelableExtra<Intent>("data")
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val mp = mpm.getMediaProjection(code, data)
        projection = mp

        val t = HandlerThread("cap")
        t.start()
        thread = t
        val handler = Handler(t.looper)
        bg = handler

        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stopSelf()
            }
        }, handler)

        val dm = resources.displayMetrics
        val w = dm.widthPixels / SCALE
        val h = dm.heightPixels / SCALE
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        reader = r
        display = mp.createVirtualDisplay(
            "stackcap", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            r.surface, null, handler
        )
        r.setOnImageAvailableListener({ rd ->
            val img = rd.acquireLatestImage()
            if (img != null) {
                try {
                    analyze(img)
                } finally {
                    img.close()
                }
            }
        }, handler)

        lastChange = SystemClock.uptimeMillis()
        active = true
        handler.post(ticker)
        return START_NOT_STICKY
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!active) return
            push()
            bg?.postDelayed(this, 100)
        }
    }

    private fun push() {
        val idle = SystemClock.uptimeMillis() - lastChange > IDLE_MS
        val d = danger
        main.post { BotService.instance?.onFrameInfo(d, idle) }
    }

    private fun analyze(img: Image) {
        val plane = img.planes[0]
        val buf = plane.buffer
        val rs = plane.rowStride
        val ps = plane.pixelStride
        val w = img.width
        val h = img.height

        var dark = 0
        var tot = 0
        val x0 = (w * DX0).toInt()
        val x1 = (w * DX1).toInt().coerceAtMost(w - 1)
        val y0 = (h * DY0).toInt()
        val y1 = (h * DY1).toInt().coerceAtMost(h - 1)
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val o = y * rs + x * ps
                val r = buf.get(o).toInt() and 0xFF
                val g = buf.get(o + 1).toInt() and 0xFF
                val b = buf.get(o + 2).toInt() and 0xFF
                val mx = max(r, max(g, b))
                val mn = min(r, min(g, b))
                if (mx < DARK_MAX && (mx - mn) < DARK_SAT) dark++
                tot++
                x += 2
            }
            y += 2
        }
        danger = tot > 0 && dark.toFloat() / tot > DANGER_RATIO

        val sig = IntArray(GX * GY)
        var i = 0
        for (gy in 0 until GY) {
            val yy = ((0.15f + 0.75f * gy / GY) * h).toInt().coerceIn(0, h - 1)
            for (gx in 0 until GX) {
                val xx = ((gx + 0.5f) / GX * w).toInt().coerceIn(0, w - 1)
                val o = yy * rs + xx * ps
                val r = buf.get(o).toInt() and 0xFF
                val g = buf.get(o + 1).toInt() and 0xFF
                val b = buf.get(o + 2).toInt() and 0xFF
                sig[i++] = (r + g + b) / 3
            }
        }
        val p = prev
        if (p != null) {
            var s = 0L
            for (k in sig.indices) s += abs(sig[k] - p[k])
            if (s.toFloat() / sig.size > CHANGE_LIMIT) lastChange = SystemClock.uptimeMillis()
        }
        prev = sig
        push()
    }

    override fun onDestroy() {
        active = false
        try { display?.release() } catch (e: Exception) { }
        try { reader?.close() } catch (e: Exception) { }
        try { projection?.stop() } catch (e: Exception) { }
        thread?.quitSafely()
        main.post { BotService.instance?.stopBot() }
        super.onDestroy()
    }
}
