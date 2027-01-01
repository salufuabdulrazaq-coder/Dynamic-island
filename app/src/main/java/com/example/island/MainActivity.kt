package com.example.island

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var page: LinearLayout
    private lateinit var box: LinearLayout
    private val bg = Color.rgb(10, 10, 12)
    private val panel = Color.rgb(28, 28, 30)
    private val grey = Color.rgb(142, 142, 147)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val accent get() = prefs.getInt("accent", Color.rgb(100, 210, 255))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val crash = getSharedPreferences("crash", Context.MODE_PRIVATE)
        crash.getString("log", null)?.let { log ->
            crash.edit().clear().apply()
            setContentView(ScrollView(this).apply {
                addView(TextView(this@MainActivity).apply {
                    text = log
                    setTextIsSelectable(true)
                    setPadding(32, 96, 32, 96)
                })
            })
            return
        }
        prefs = getSharedPreferences("island", Context.MODE_PRIVATE)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        build()
    }

    override fun onResume() {
        super.onResume()
        if (::prefs.isInitialized) build()
    }

    private fun build() {
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(18), dp(24), dp(18), dp(40))
        }
        label(page, "Dynamic Island", 30f, Color.WHITE, true)
        label(page, "Make it yours", 14f, grey, false)

        section("SETUP")
        link("Island service", enabled("enabled_accessibility_services"),
            Settings.ACTION_ACCESSIBILITY_SETTINGS)
        link("Music, calls & alerts", enabled("enabled_notification_listeners"),
            Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

        section("STYLE")
        val modes = LinearLayout(this)
        listOf("Dynamic Island" to false, "Notch" to true).forEach { (name, value) ->
            val chosen = prefs.getBoolean("drop", false) == value
            modes.addView(chip(name, if (chosen) accent else Color.rgb(44, 44, 46),
                if (chosen) Color.BLACK else Color.WHITE) {
                prefs.edit().putBoolean("drop", value).apply()
                build()
            }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        box.addView(modes)
        val colors = LinearLayout(this).apply { setPadding(0, dp(14), 0, 0) }
        listOf("#64D2FF", "#30D158", "#FF9F0A", "#FF375F", "#BF5AF2", "#FFFFFF").forEach {
            val color = Color.parseColor(it)
            val dot = View(this).apply {
                background = shape(color, 20).apply {
                    if (color == accent) setStroke(dp(3), Color.GRAY)
                }
                setOnClickListener {
                    prefs.edit().putInt("accent", color).apply()
                    build()
                }
            }
            val cell = FrameLayout(this)
            cell.addView(dot, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
            colors.addView(cell, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        box.addView(colors)
        toggle("Glowing outline", "glow", false)

        val notch = prefs.getBoolean("drop", false)
        section("SIZE & POSITION")
        slider("Width", "width", 220, 120)
        slider("Height", "height", 60, 34)
        if (notch) {
            slider("Notch extra width (20 = none)", "dropW", 60, 20)
            slider("Notch extra depth (20 = none)", "dropH", 60, 20)
            slider("Move over camera", "dropX", 100, 50)
        } else {
            slider("Up / Down", "y", 80, 6)
            slider("Left / Right", "x", 300, 150)
        }
        slider("Solidness", "opacity", 100, 100)

        section("SHADOW")
        toggle("Shadow behind the island", "shadow", true)
        slider("Shadow size", "shadowSize", 30, 14)
        slider("Shadow darkness", "shadowDark", 30, 14)

        statusBarSection()

        section("ANIMATION")
        slider("Duration (ms)", "speed", 900, 420)
        slider("Bounciness", "bounce", 30, 10)
        slider("Banner time (seconds)", "seconds", 10, 4)
        toggle("Vibrate on long press", "haptics", true)
        toggle("Tap opens the app (hold to expand)", "tapOpens", false)
        toggle("Hide in landscape", "hideLand", false)

        section("FEATURES")
        listOf(
            "Music" to "f_music", "Charging & low battery" to "f_charge",
            "Flashlight" to "f_torch", "Timer" to "f_timer",
            "Unlock animation" to "f_unlock", "Calls" to "f_call",
            "Notifications" to "f_notif", "Live progress" to "f_live",
            "Volume bar" to "f_volume", "Silent / Ring" to "f_ring",
            "Headphones" to "f_device"
        ).forEach { toggle(it.first, it.second, true) }

        section("TRY IT (turn the island service on first)")
        listOf(
            "Charging" to "charge", "Silent / Ring" to "silent", "Volume" to "volume",
            "Headphones" to "device", "Unlock" to "unlock", "Notification" to "note",
            "1-minute timer" to "timer", "Flashlight" to "torch",
            "Set timer" to "timerset"
        ).chunked(2).forEach { pair ->
            val row = LinearLayout(this)
            pair.forEach { (name, command) ->
                row.addView(chip(name, Color.rgb(44, 44, 46), Color.WHITE) {
                    prefs.edit().putString("cmd", "$command:${System.nanoTime()}").apply()
                }, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                })
            }
            box.addView(row)
        }

        section("GESTURES")
        label(box, "Hold empty island: flashlight\nSwipe down on the island: set a timer\n" +
            "Tap or hold an activity: expand\nSwipe sideways: switch or hide\n" +
            "Tap empty island: bounce and restore hidden\nSwipe up: close",
            14f, Color.LTGRAY, false)

        section("RESET")
        box.addView(chip("Restore default settings", Color.rgb(70, 20, 20), Color.WHITE) {
            if (canHide()) hideIcons(false)
            prefs.edit().clear().apply()
            build()
        }, LinearLayout.LayoutParams(-1, dp(44)))

        val old = findViewById<ScrollView>(1)?.scrollY ?: 0
        val scroll = ScrollView(this).apply {
            id = 1
            setBackgroundColor(bg)
            addView(page)
        }
        setContentView(scroll)
        scroll.post { scroll.scrollTo(0, old) }
    }

    private fun statusBarSection() {
        section("STATUS BAR")
        toggle("Show island status bar", "sbOn", false)
        toggle("Black icons (for light screens)", "sbDark", false)
        toggle("Solid background", "sbSolid", false)
        toggle("Percentage inside battery", "sbPct", true)
        slider("Side spacing", "sbPad", 50, 22)
        if (canHide()) {
            val row = LinearLayout(this)
            listOf("Hide system icons" to true, "Restore icons" to false).forEach {
                row.addView(chip(it.first, Color.rgb(44, 44, 46), Color.WHITE) {
                    hideIcons(it.second)
                }, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                    setMargins(dp(3), dp(6), dp(3), 0)
                })
            }
            box.addView(row)
        } else {
            val command = "adb shell pm grant $packageName " +
                "android.permission.WRITE_SECURE_SETTINGS"
            label(box, "To hide the system icons, run this once with wireless " +
                "debugging, then reopen this app:\n\n$command", 13f, Color.LTGRAY, false)
            box.addView(chip("Copy command", Color.rgb(44, 44, 46), Color.WHITE) {
                val clip = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clip.setPrimaryClip(ClipData.newPlainText("adb", command))
            }, LinearLayout.LayoutParams(-1, dp(44)))
        }
    }

    private fun canHide() =
        checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    private fun hideIcons(hide: Boolean) {
        val icons = "clock,battery,wifi,mobile,airplane,bluetooth,alarm_clock,volume," +
            "zen,vpn,hotspot,rotate,location,data_saver,nfc,headset"
        val worked = runCatching {
            Settings.Secure.putString(
                contentResolver, "icon_blacklist", if (hide) icons else "")
        }.getOrDefault(false)
        Toast.makeText(this, if (worked) "Done" else "Your phone refused this",
            Toast.LENGTH_SHORT).show()
    }

    private fun enabled(key: String) =
        Settings.Secure.getString(contentResolver, key)?.contains(packageName) == true

    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun label(to: LinearLayout, value: String, size: Float, color: Int, bold: Boolean) {
        to.addView(TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        })
    }

    private fun section(name: String) {
        label(page, name, 12f, grey, true)
        val title = page.getChildAt(page.childCount - 1)
        title.setPadding(dp(8), dp(22), 0, dp(8))
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(panel, 18)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        page.addView(box)
    }

    private fun chip(name: String, fill: Int, ink: Int, act: () -> Unit) =
        TextView(this).apply {
            text = name
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(ink)
            background = shape(fill, 14)
            setOnClickListener { act() }
        }

    private fun link(name: String, on: Boolean, action: String) {
        box.addView(TextView(this).apply {
            text = "$name   ${if (on) "✓ On" else "Tap to allow ›"}"
            textSize = 15f
            setTextColor(if (on) Color.rgb(48, 209, 88) else Color.WHITE)
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener { startActivity(Intent(action)) }
        })
    }

    private fun toggle(name: String, key: String, start: Boolean) {
        box.addView(Switch(this).apply {
            text = name
            textSize = 15f
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean(key, start)
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(key, on).apply() }
        })
    }

    private fun slider(name: String, key: String, limit: Int, start: Int) {
        val title = TextView(this).apply {
            text = "$name: ${prefs.getInt(key, start)}"
            setTextColor(Color.LTGRAY)
        }
        box.addView(title)
        box.addView(SeekBar(this).apply {
            max = limit
            progress = prefs.getInt(key, start)
            setPadding(dp(12), dp(8), dp(12), dp(14))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    title.text = "$name: $value"
                    if (fromUser) prefs.edit().putInt(key, value).apply()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        })
    }
}
