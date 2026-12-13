package com.saim.stackbot

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var statusText: TextView

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun card(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#1C2430"))
        bg.cornerRadius = dp(16).toFloat()
        l.background = bg
        l.setPadding(dp(18), dp(16), dp(18), dp(16))
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        lp.topMargin = dp(14)
        l.layoutParams = lp
        return l
    }

    private fun text(s: String, size: Float, color: String, bold: Boolean = false): TextView {
        val t = TextView(this)
        t.text = s
        t.textSize = size
        t.setTextColor(Color.parseColor(color))
        if (bold) t.setTypeface(null, Typeface.BOLD)
        return t
    }

    private fun button(label: String, color: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.setTextColor(Color.WHITE)
        b.isAllCaps = false
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor(color))
        bg.cornerRadius = dp(12).toFloat()
        b.background = bg
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(52)
        )
        lp.topMargin = dp(10)
        b.layoutParams = lp
        b.setOnClickListener { onClick() }
        return b
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Color.parseColor("#0E131B"))
        root.setPadding(dp(18), dp(40), dp(18), dp(24))

        val title = text("StackBall Auto Pilot", 26f, "#FFFFFF", true)
        val sub = text("Screen capture ki zaroorat nahi. Prism ke saath chalta hai.", 14f, "#8FA1B8")
        root.addView(title)
        root.addView(sub)

        val c1 = card()
        c1.addView(text("Haalat", 13f, "#8FA1B8"))
        statusText = text("", 18f, "#FFFFFF", true)
        c1.addView(statusText)
        root.addView(c1)

        val c2 = card()
        c2.addView(text("Kaise chalayen", 16f, "#FFFFFF", true))
        c2.addView(
            text(
                "1) Neeche button se Accessibility mein 'StackBall Auto Pilot' ON karein.\n" +
                    "2) Stack Ball game kholein.\n" +
                    "3) Upar se notification shade kheench kar 'StackBall Auto Pilot' mein START dabayen.\n" +
                    "4) Rokne ke liye notification mein STOP dabayen, ya Volume Down dabayen.",
                14f, "#C9D4E3"
            )
        )
        root.addView(c2)

        root.addView(button("Accessibility Settings kholen", "#2F6BFF") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(button("Notification ki ijazat dein", "#2A3646") {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        })

        val tip = text(
            "Tip: Phone ki Battery settings mein is app ko 'No restriction' par rakhein, taake 3-4 ghante chalti rahe.",
            12f, "#6F8099"
        )
        val tlp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        tlp.topMargin = dp(16)
        tip.layoutParams = tlp
        tip.gravity = Gravity.START
        root.addView(tip)

        val scroll = ScrollView(this)
        scroll.addView(root)
        scroll.setBackgroundColor(Color.parseColor("#0E131B"))
        setContentView(scroll)
        scroll.visibility = View.VISIBLE
    }

    override fun onResume() {
        super.onResume()
        val enabled = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: ""
        val on = enabled.contains("$packageName/")
        statusText.text = if (on) "Accessibility ON. Notification se START karein." else "Accessibility abhi OFF hai"
        statusText.setTextColor(Color.parseColor(if (on) "#3DDC84" else "#FF6B6B"))
    }
}
