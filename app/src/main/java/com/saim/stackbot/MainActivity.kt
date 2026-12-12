package com.saim.stackbot

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val REQ = 42

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        val info = TextView(this).apply {
            textSize = 17f
            text = "1) Accessibility Settings kholen aur 'StackBall Bot' ON karein.\n" +
                "2) Wapas aa kar 'Screen capture shuru karein' dabayen aur Start Now dabayen.\n" +
                "3) Stack Ball game kholen.\n" +
                "4) Screen par START button dabayen.\n" +
                "5) Rokne ke liye wohi button dobara dabayen.\n"
        }
        val b1 = Button(this).apply {
            text = "1) Accessibility Settings kholen"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        val b2 = Button(this).apply {
            text = "2) Screen capture shuru karein"
            setOnClickListener {
                val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(mpm.createScreenCaptureIntent(), REQ)
            }
        }
        val b3 = Button(this).apply {
            text = "Capture band karein"
            setOnClickListener {
                stopService(Intent(this@MainActivity, CaptureService::class.java))
            }
        }
        layout.addView(info)
        layout.addView(b1)
        layout.addView(b2)
        layout.addView(b3)
        setContentView(layout)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ && resultCode == RESULT_OK && data != null) {
            val i = Intent(this, CaptureService::class.java)
                .putExtra("code", resultCode)
                .putExtra("data", data)
            startForegroundService(i)
            Toast.makeText(this, "Capture shuru ho gaya", Toast.LENGTH_SHORT).show()
        }
    }
}
