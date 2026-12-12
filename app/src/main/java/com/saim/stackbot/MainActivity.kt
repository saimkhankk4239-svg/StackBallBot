package com.saim.stackbot

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        val info = TextView(this).apply {
            textSize = 17f
            text = "1) Neeche button dabayen.\n" +
                "2) Accessibility mein 'StackBall Bot' ko ON karein.\n" +
                "3) Stack Ball game kholen.\n" +
                "4) Screen ke upar wale START button ko dabayen.\n" +
                "5) Rokne ke liye wohi button dobara dabayen."
        }
        val btn = Button(this).apply {
            text = "Accessibility Settings kholen"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        layout.addView(info)
        layout.addView(btn)
        setContentView(layout)
    }
}
