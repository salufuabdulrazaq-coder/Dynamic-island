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
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*

class MainActivity : Activity() {

    private class Entry(
        val id: String, val tab: Int, val icon: String, val title: String, val about: String
    )

    private lateinit var prefs: SharedPreferences
    private lateinit var page: LinearLayout
    private var scroll: ScrollView? = null
    private var preview: PreviewView? = null
    private var tab = 2
    private var open: String? = null
    private var shown = ""

    private val back = Color.rgb(241, 241, 245)
    private val ink = Color.rgb(28, 28, 30)
    private val grey = Color.rgb(99, 99, 104)
    private val line = Color.rgb(229, 229, 234)
    private val tabs = listOf(
        "Home" to "home", "Activities" to "grid",
        "Settings" to "sliders", "Appearance" to "globe"
    )

    private val entries = listOf(
        Entry("style", 2, "camera", "Front Camera & Cutout",
            "Dynamic Island or notch attached over the camera"),
        Entry("geometry", 2, "frame", "Geometry", "Size and position"),
        Entry("touch", 2, "touch", "Interaction & Tactile",
            "Vibration, tap behaviour and banner time"),
        Entry("rules", 2, "eye", "Display rules", "Hide the island in landscape"),
        Entry("gestures", 2, "gesture", "Island Gestures", "Taps, holds and swipes"),
        Entry("assistant", 2, "spark", "Assistant", "Double tap the resting island"),
        Entry("status", 2, "status", "Status bar", "System icons, clock, battery and network"),
        Entry("animation", 2, "play", "Animation Settings", "Speed and bounce"),
        Entry("shadow", 3, "shadow", "Island Shadow", "Soft shadow behind the island"),
        Entry("color", 3, "palette", "Color & glow", "Accent colour, glow and solidness")
    )

    private class Item(
        val id: String, val key: String, val icon: String, val title: String,
        val about: String, val test: String?, val color: Int
    )

    private val green = Color.rgb(48, 209, 88)
    private val blue = Color.rgb(0, 122, 255)
    private val red = Color.rgb(255, 69, 58)
    private val orange = Color.rgb(255, 159, 10)

    private val activities = listOf(
        Item("music", "f_music", "music", "Music",
            "Player, waves and lighting", null, blue),
        Item("call", "f_call", "phone", "Call", "Incoming and ongoing calls", null, green),
        Item("timer", "f_timer", "timer", "Timer", "Countdown on the island",
            "timerset", orange),
        Item("charge", "f_charge", "bolt", "Charging",
            "Charging and low battery", "charge", green),
        Item("note", "f_notif", "bell", "Notification",
            "Messages and alerts", "note", blue),
        Item("net", "f_net", "network", "Network",
            "Live connection status", "net", orange),
        Item("torch", "f_torch", "torch", "Flashlight",
            "Hold the island to switch it on", "torch", blue),
        Item("unlock", "f_unlock", "lock", "Unlock", "Unlock animation", "unlock", blue),
        Item("volume", "f_volume", "volume", "Volume", "Volume bar", "volume", blue),
        Item("ring", "f_ring", "bell", "Ringer", "Silent and ring", "silent", red),
        Item("device", "f_device", "headphones", "Headphones",
            "Connection pop-up", "device", blue),
        Item("live", "f_live", "live", "Live", "Downloads and navigation", null, green)
    )

    private var chosen = "music"
    private var expanded = false
    private var tileScroll = 0
    private var tiles: HorizontalScrollView? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    @Suppress("DEPRECATION")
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
        tab = savedInstanceState?.getInt("tab", 2) ?: 2
        open = savedInstanceState?.getString("open")
        window.statusBarColor = back
        window.navigationBarColor = back
        // Dark icons on the light background
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        build()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
        outState.putString("open", open)
    }

    override fun onResume() {
        super.onResume()
        if (::prefs.isInitialized) build()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (::prefs.isInitialized && open != null) {
            open = null
            build()
        } else super.onBackPressed()
    }

    private fun go(id: String?) {
        open = id
        build()
    }

    // ---------- Screens ----------

    private fun build() {
        val here = "$tab/$open"
        val keep = if (here == shown) scroll?.scrollY ?: 0 else 0
        shown = here
        preview = null
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(120))
        }
        val id = open
        if (id == null) {
            heading(if (tab == 0) "Dynamic Island" else tabs[tab].first)
            when (tab) {
                0 -> home()
                1 -> activitiesTab()
                2 -> {
                    small("Live Preview")
                    livePreview()
                    rows(2)
                }
                else -> {
                    small("Live Preview")
                    livePreview()
                    rows(3)
                }
            }
        } else detail(id)

        val view = ScrollView(this).apply { addView(page) }
        scroll = view
        val root = FrameLayout(this)
        root.setBackgroundColor(back)
        root.addView(view, FrameLayout.LayoutParams(-1, -1, Gravity.TOP))
        if (id == null) {
            root.addView(taskBar(), FrameLayout.LayoutParams(-1, dp(84), Gravity.BOTTOM))
        }
        setContentView(root)
        view.post { view.scrollTo(0, keep) }
    }

    private fun home() {
        val kinds = listOf("music", "charge", "note")
        val view = previewCard("music", false, 150)
        val hint = label(view.first, "Tap to see another activity", 13f, grey, false)
        hint.gravity = Gravity.CENTER
        view.second.setOnClickListener {
            val next = kinds[(kinds.indexOf(view.second.kind) + 1) % kinds.size]
            view.second.kind = next
            view.second.invalidate()
        }
        small("Essential setup")
        val service = enabled("enabled_accessibility_services")
        val listener = enabled("enabled_notification_listeners")
        val pair = LinearLayout(this)
        pair.addView(setupTile("Accessibility", service,
            if (service) "Active" else "Tap to allow") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, 0, dp(6), 0) })
        pair.addView(setupTile("Notifications", listener,
            if (listener) "Granted" else "Tap to allow") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(6), 0, 0, 0) })
        page.addView(pair, space(0))
        val ready = service && listener
        val banner = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = shape(if (ready) Color.rgb(160, 226, 178)
                else Color.rgb(255, 224, 178), 24)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        banner.addView(IconView(this, if (ready) "check" else "alert",
            if (ready) Color.rgb(20, 150, 60) else Color.rgb(180, 100, 0)),
            LinearLayout.LayoutParams(dp(30), dp(30)))
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        label(words, if (ready) "Island Active & Ready" else "Finish the setup", 17f, ink, true)
        label(words, if (ready) "Notifications, media and live activities are ready."
            else "Allow both items above.", 13f, ink, false)
        banner.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        page.addView(banner, space(12))
        small("Reset")
        row("sliders", "Restore default settings", "Brings back the system icons too", "", false) {
            if (canHide()) hideIcons(false)
            prefs.edit().clear().apply()
            build()
        }
    }

    private fun setupTile(title: String, good: Boolean, state: String, act: () -> Unit) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(Color.WHITE, 20, line)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { act() }
            label(this, title, 13f, grey, false)
            val row = LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, 0)
            }
            row.addView(View(this@MainActivity).apply {
                background = shape(if (good) green else orange, 6)
            }, LinearLayout.LayoutParams(dp(8), dp(8)).apply { setMargins(0, 0, dp(8), 0) })
            label(row, state, 15f, ink, true)
            addView(row)
        }

    private fun activitiesTab() {
        val item = activities.first { it.id == chosen }
        label(page, item.title, 24f, ink, true).setPadding(0, dp(10), 0, 0)
        label(page, item.about, 14f, grey, false)
        val strip = LinearLayout(this)
        activities.forEach { a ->
            val on = a.id == chosen
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = shape(if (on) faded(a.color) else Color.WHITE, 18,
                    if (on) a.color else line)
                setOnClickListener {
                    tileScroll = tiles?.scrollX ?: 0
                    chosen = a.id
                    expanded = false
                    build()
                }
            }
            cell.addView(IconView(this, a.icon, if (on) a.color else ink),
                LinearLayout.LayoutParams(dp(28), dp(28)))
            cell.addView(TextView(this).apply {
                text = a.title
                textSize = 11f
                gravity = Gravity.CENTER
                setSingleLine()
                setTextColor(if (on) a.color else ink)
                setPadding(0, dp(8), 0, 0)
            })
            strip.addView(cell, LinearLayout.LayoutParams(dp(86), dp(86)).apply {
                setMargins(0, 0, dp(10), 0)
            })
        }
        val scroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(strip)
        }
        tiles = scroller
        page.addView(scroller, space(12))
        val at = tileScroll
        scroller.post { scroller.scrollTo(at, 0) }

        val view = previewCard(item.id, true, 190)
        view.second.show(if (expanded) 2 else 1)
        val sizes = card()
        chips(sizes, listOf("Compact", "Expanded"), if (expanded) 1 else 0) {
            expanded = it == 1
            view.second.show(if (expanded) 2 else 1)
            build()
        }
        val card = card()
        switchRow(card, "Show in Dynamic Island",
            "Display this activity on the island", item.key, true)
        if (item.id == "music") {
            divider(card)
            switchRow(card, "Lighting & waves",
                "Moving glow in the album colour", "f_glowwave", true)
        }
        if (item.id == "note") {
            divider(card)
            label(card, "Your reply emoji (up to 6, with spaces between)", 14f, grey, false)
            field(card, "emojis", IslandService.DEFAULT_EMOJIS, false)
        }
        if (item.test != null) {
            chips(card, listOf("Try it on the island"), -1) {
                prefs.edit().putString("cmd", "${item.test}:${System.nanoTime()}").apply()
            }
        }
    }

    private fun faded(color: Int) =
        Color.argb(40, Color.red(color), Color.green(color), Color.blue(color))

    // Returns the holder and the preview inside it
    private fun previewCard(kind: String, dark: Boolean, tall: Int):
        Pair<LinearLayout, PreviewView> {
        val holder = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (dark) intArrayOf(Color.rgb(26, 58, 100), Color.rgb(52, 62, 125))
                else intArrayOf(Color.rgb(220, 230, 245), Color.WHITE)
            ).apply {
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), line)
            }
            setPadding(0, dp(8), 0, dp(14))
        }
        val view = PreviewView(this, prefs, kind, dark)
        preview = view
        holder.addView(view, LinearLayout.LayoutParams(-1, dp(tall)))
        page.addView(holder, space(10))
        return holder to view
    }

    private fun rows(which: Int) {
        entries.filter { it.tab == which }.forEach { e ->
            val badge = when (e.id) {
                "style" -> if (prefs.getBoolean("drop", false)) "Notch" else "Island"
                "geometry" -> "${prefs.getInt("width", 120)} × ${prefs.getInt("height", 34)}"
                "touch" -> if (prefs.getBoolean("haptics", true)) "On" else "Off"
                "rules" -> if (prefs.getBoolean("hideLand", false)) "On" else "Off"
                "status" -> if (prefs.getBoolean("sbOn", false)) "On" else "Off"
                "assistant" -> if (!prefs.getBoolean("f_ai", true)) "Off"
                    else if (prefs.getString("aiKey", "").isNullOrBlank()) "Add key" else "Ready"
                "shadow" -> if (!prefs.getBoolean("shadow", true)) "Off"
                    else "${prefs.getInt("shadowI", 65)}%"
                "color" -> "${prefs.getInt("opacity", 100)}%"
                else -> ""
            }
            val lit = badge.isNotEmpty() && badge != "Off"
            row(e.icon, e.title, e.about, badge, lit) { go(e.id) }
        }
    }

    private fun detail(id: String) {
        val title = entries.firstOrNull { it.id == id }?.title ?: "Search"
        topBar(title)
        if (id == "search") {
            search()
            return
        }
        if (id != "gestures" && id != "rules" && id != "assistant") livePreview()
        val card = card()
        when (id) {
            "style" -> {
                label(card, "Shape", 18f, ink, false)
                val drop = prefs.getBoolean("drop", false)
                chips(card, listOf("Dynamic Island", "Notch"), if (drop) 1 else 0) {
                    prefs.edit().putBoolean("drop", it == 1).apply()
                    build()
                }
                if (drop) {
                    divider(card)
                    slider(card, "Extra width", "Zero fits the island size",
                        "dropW", 0, 60, 20) { "${it - 20}" }
                    divider(card)
                    slider(card, "Extra depth", "Make it reach further down",
                        "dropH", 0, 60, 20) { "${it - 20}" }
                    divider(card)
                    slider(card, "Move over camera", "Left or right",
                        "dropX", 0, 100, 50) { "${it - 50}" }
                }
            }
            "geometry" -> {
                slider(card, "Width", null, "width", 60, 220, 120) { "$it" }
                divider(card)
                slider(card, "Height", null, "height", 20, 60, 34) { "$it" }
                if (!prefs.getBoolean("drop", false)) {
                    divider(card)
                    slider(card, "Up / Down", null, "y", 0, 80, 6) { "$it" }
                    divider(card)
                    slider(card, "Left / Right", null, "x", 0, 300, 150) { "${it - 150}" }
                }
            }
            "touch" -> {
                switchRow(card, "Vibrate on long press", null, "haptics", true)
                divider(card)
                switchRow(card, "Tap opens the app", "Hold the island to expand it",
                    "tapOpens", false)
                divider(card)
                slider(card, "Banner time", "How long messages stay",
                    "seconds", 1, 10, 4) { "${it}s" }
            }
            "rules" -> switchRow(card, "Hide in landscape",
                "Keeps videos and games clear", "hideLand", false)
            "gestures" -> label(card, "Double tap the empty island: assistant\n\n" +
                "Swipe a notification sideways: remove it\n\n" +
                "Hold the empty island: flashlight\n\n" +
                "Swipe down on the island: set a timer\n\n" +
                "Tap or hold an activity: expand\n\nSwipe sideways: switch or hide\n\n" +
                "Tap the empty island: bounce and restore hidden\n\nSwipe up: close",
                16f, ink, false)
            "status" -> statusBar(card)
            "assistant" -> assistantPage(card)
            "animation" -> {
                slider(card, "Duration", "Lower is faster", "speed", 150, 900, 420) { "$it ms" }
                divider(card)
                slider(card, "Bounciness", null, "bounce", 0, 30, 10) { "$it" }
            }
            "shadow" -> shadowPage(card)
            "color" -> {
                label(card, "Accent colour", 18f, ink, false)
                colours(card)
                divider(card)
                switchRow(card, "Glowing outline", null, "glow", false)
                divider(card)
                slider(card, "Solidness", null, "opacity", 20, 100, 100) { "$it%" }
            }
        }
    }

    private fun shadowPage(card: LinearLayout) {
        switchRow(card, "Island Shadow",
            "Soft blurred shadow behind the island", "shadow", true)
        divider(card)
        label(card, "Presets", 18f, grey, true)
        val presets = listOf(35 to 60, 50 to 80, 65 to 100, 85 to 100)
        val now = prefs.getInt("shadowI", 65) to prefs.getInt("shadowS", 100)
        chips(card, listOf("Light", "Balanced", "Deep", "Strong"), presets.indexOf(now)) {
            prefs.edit().putInt("shadowI", presets[it].first)
                .putInt("shadowS", presets[it].second).apply()
            build()
        }
        divider(card)
        slider(card, "Intensity", "How dark the shadow appears",
            "shadowI", 0, 100, 65) { "$it%" }
        divider(card)
        slider(card, "Softness", "How far the shadow spreads and fades",
            "shadowS", 0, 100, 100) { "$it%" }
        divider(card)
        switchRow(card, "Show when idle",
            "Keep the shadow around the island while idle", "shadowIdle", true)
    }

    private fun statusBar(card: LinearLayout) {
        switchRow(card, "Island status bar",
            "Stays solid until the system icons are hidden", "sbOn", false)
        divider(card)
        switchRow(card, "Black icons", "For light screens", "sbDark", false)
        divider(card)
        switchRow(card, "Always solid", null, "sbSolid", false)
        divider(card)
        switchRow(card, "Percentage inside battery", null, "sbPct", true)
        divider(card)
        slider(card, "Side spacing", null, "sbPad", 0, 50, 22) { "$it" }
        divider(card)
        if (canHide()) {
            chips(card, listOf("Hide system icons", "Restore icons"), -1) {
                hideIcons(it == 0)
            }
        } else {
            val command = "adb shell pm grant $packageName " +
                "android.permission.WRITE_SECURE_SETTINGS"
            label(card, "To hide the system icons, run this once with wireless " +
                "debugging, then reopen this app:\n\n$command", 14f, grey, false)
            chips(card, listOf("Copy command"), -1) {
                val clip = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clip.setPrimaryClip(ClipData.newPlainText("adb", command))
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun assistantPage(card: LinearLayout) {
        switchRow(card, "Assistant", "Double tap the resting island to open it",
            "f_ai", true)
        divider(card)
        label(card, "Gemini API key", 17f, ink, false)
        label(card, "Create a free key at aistudio.google.com, then paste it here. " +
            "It stays on this phone.", 14f, grey, false)
        field(card, "aiKey", "Paste key here", true)
        divider(card)
        label(card, "Model", 17f, ink, false)
        label(card, "Leave empty to use gemini-3.8-flash", 14f, grey, false)
        field(card, "aiModel", "gemini-3.8-flash", false)
        divider(card)
        label(card, "On the free plan Google can use what you send, including any " +
            "notifications you ask it to read, to improve its products. Do not share " +
            "passwords or private details. Google requires key holders to be 18 or older.",
            14f, grey, false)
        chips(card, listOf("Open AI Studio", "Try the assistant"), -1) {
            if (it == 0) {
                startActivity(Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://aistudio.google.com/apikey")))
            } else {
                prefs.edit().putString("cmd", "ai:${System.nanoTime()}").apply()
            }
        }
    }

    // A text box that saves as you type
    private fun field(to: LinearLayout, key: String, hint: String, secret: Boolean) {
        val input = EditText(this)
        input.hint = hint
        input.setHintTextColor(grey)
        input.setTextColor(ink)
        input.textSize = 15f
        input.setSingleLine()
        if (secret) {
            input.inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        input.setText(prefs.getString(key, ""))
        input.background = shape(Color.rgb(242, 242, 242), 16)
        input.setPadding(dp(14), dp(12), dp(14), dp(12))
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                prefs.edit().putString(key, s?.toString() ?: "").apply()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        to.addView(input, space(8))
    }

    private fun search() {
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill(words: String) {
            results.removeAllViews()
            entries.filter { "${it.title} ${it.about}".contains(words.trim(), true) }
                .forEach { e ->
                    row(e.icon, e.title, e.about, "", false, results) {
                        tab = e.tab
                        go(e.id)
                    }
                }
        }
        val field = EditText(this).apply {
            hint = "Search settings"
            setTextColor(ink)
            setHintTextColor(grey)
            background = shape(Color.WHITE, 18)
            setPadding(dp(18), dp(14), dp(18), dp(14))
            setSingleLine()
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    fill(s?.toString() ?: "")
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        page.addView(field, space(0))
        page.addView(results)
        fill("")
    }

    // ---------- Building blocks ----------

    private fun shape(fill: Int, radius: Int, border: Int = 0) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (border != 0) setStroke(dp(1), border)
    }

    private fun space(top: Int) =
        LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(top), 0, 0) }

    private fun label(
        to: LinearLayout, value: String, size: Float, color: Int, bold: Boolean
    ): TextView {
        val view = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
        to.addView(view)
        return view
    }

    private fun heading(value: String) {
        label(page, value, 30f, ink, true).setPadding(0, dp(12), 0, dp(8))
    }

    private fun small(value: String) {
        label(page, value, 16f, grey, true).setPadding(0, dp(16), 0, dp(10))
    }

    private fun card(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = shape(Color.WHITE, 28)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        page.addView(card, space(14))
        return card
    }

    private fun divider(to: LinearLayout) {
        to.addView(View(this).apply { setBackgroundColor(line) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { setMargins(0, dp(14), 0, dp(14)) })
    }

    private fun circleButton(icon: String, act: () -> Unit) = FrameLayout(this).apply {
        background = shape(Color.WHITE, 30, line)
        elevation = dp(3).toFloat()
        addView(IconView(this@MainActivity, icon, ink),
            FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        setOnClickListener { act() }
    }

    private fun topBar(title: String) {
        val bar = FrameLayout(this)
        bar.addView(circleButton("back") { go(null) },
            FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START))
        bar.addView(TextView(this).apply {
            text = title
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            gravity = Gravity.CENTER
            setSingleLine()
        }, FrameLayout.LayoutParams(-2, dp(48), Gravity.CENTER))
        page.addView(bar, space(0))
    }

    private fun livePreview() {
        val (holder, view) = previewCard("music", false, 176)
        val pill = TextView(this).apply {
            text = "${view.name()} · Tap to switch"
            textSize = 14f
            setTextColor(grey)
            background = shape(Color.rgb(214, 218, 227), 22)
            setPadding(dp(20), dp(10), dp(20), dp(10))
            setOnClickListener { view.show((view.state + 1) % 3) }
        }
        view.onState = { pill.text = "$it · Tap to switch" }
        view.setOnClickListener { view.show((view.state + 1) % 3) }
        holder.addView(pill, LinearLayout.LayoutParams(-2, -2))
    }

    private fun row(
        icon: String, title: String, about: String, badge: String, lit: Boolean,
        to: LinearLayout = page, act: () -> Unit
    ) {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = shape(Color.rgb(233, 234, 237), 24,
                if (lit) Color.rgb(160, 218, 175) else line)
            setPadding(dp(14), dp(14), dp(12), dp(14))
            setOnClickListener { act() }
        }
        val tile = FrameLayout(this).apply {
            background = shape(Color.rgb(207, 228, 214), 16)
        }
        tile.addView(IconView(this, icon, if (lit) GREEN else Color.rgb(60, 60, 67)),
            FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        row.addView(tile, LinearLayout.LayoutParams(dp(48), dp(48)))
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        label(words, title, 17f, ink, true)
        label(words, about, 13f, grey, false)
        row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        if (badge.isNotEmpty()) {
            row.addView(TextView(this).apply {
                text = badge
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (lit) Color.rgb(20, 150, 60) else grey)
                background = shape(if (lit) Color.rgb(199, 232, 208)
                    else Color.rgb(214, 214, 219), 20)
                setPadding(dp(12), dp(7), dp(12), dp(7))
            })
        }
        row.addView(IconView(this, "chevron", grey),
            LinearLayout.LayoutParams(dp(20), dp(20)))
        to.addView(row, space(12))
    }

    private fun switchRow(
        to: LinearLayout, title: String, about: String?, key: String, start: Boolean,
        icon: String? = null
    ) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        if (icon != null) {
            row.addView(IconView(this, icon, GREEN),
                LinearLayout.LayoutParams(dp(26), dp(26)).apply { setMargins(0, 0, dp(14), 0) })
        }
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(12), 0)
        }
        label(words, title, 17f, ink, false)
        if (about != null) label(words, about, 14f, grey, false)
        row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(ToggleView(this, prefs.getBoolean(key, start)) {
            prefs.edit().putBoolean(key, it).apply()
            preview?.invalidate()
        }, LinearLayout.LayoutParams(dp(62), dp(30)))
        to.addView(row)
    }

    private fun slider(
        to: LinearLayout, title: String, about: String?, key: String,
        low: Int, high: Int, start: Int, show: (Int) -> String
    ) {
        val top = LinearLayout(this)
        top.addView(TextView(this).apply {
            text = title
            textSize = 17f
            setTextColor(ink)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val number = TextView(this).apply {
            text = show(prefs.getInt(key, start))
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(GREEN)
        }
        top.addView(number)
        to.addView(top)
        to.addView(SliderView(this, low, high, prefs.getInt(key, start)) {
            number.text = show(it)
            prefs.edit().putInt(key, it).apply()
            preview?.invalidate()
        }, LinearLayout.LayoutParams(-1, dp(44)))
        if (about != null) label(to, about, 14f, grey, false)
    }

    private fun chips(to: LinearLayout, names: List<String>, chosen: Int, act: (Int) -> Unit) {
        val row = LinearLayout(this)
        names.forEachIndexed { i, name ->
            row.addView(TextView(this).apply {
                text = name
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(if (i == chosen) Color.WHITE else ink)
                background = shape(if (i == chosen) GREEN else Color.rgb(242, 242, 242), 24,
                    Color.rgb(214, 214, 219))
                setOnClickListener { act(i) }
            }, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                setMargins(dp(4), dp(8), dp(4), 0)
            })
        }
        to.addView(row)
    }

    private fun colours(to: LinearLayout) {
        val row = LinearLayout(this).apply { setPadding(0, dp(12), 0, 0) }
        val accent = prefs.getInt("accent", Color.rgb(100, 210, 255))
        listOf("#64D2FF", "#30D158", "#FF9F0A", "#FF375F", "#BF5AF2", "#FFFFFF").forEach {
            val color = Color.parseColor(it)
            val cell = FrameLayout(this)
            cell.addView(View(this).apply {
                background = shape(color, 20,
                    if (color == accent) ink else Color.rgb(199, 199, 204))
                setOnClickListener {
                    prefs.edit().putInt("accent", color).apply()
                    build()
                }
            }, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
            row.addView(cell, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        to.addView(row)
    }

    // The floating bar that switches between groups of settings
    private fun taskBar(): View {
        val bar = LinearLayout(this).apply { setPadding(dp(14), 0, dp(14), dp(12)) }
        val pill = LinearLayout(this).apply {
            background = shape(Color.argb(248, 252, 252, 253), 36, line)
            elevation = dp(6).toFloat()
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        tabs.forEachIndexed { i, item ->
            val chosen = i == tab
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                if (chosen) background = shape(Color.rgb(225, 227, 229), 32)
                setOnClickListener {
                    tab = i
                    build()
                }
            }
            cell.addView(IconView(this, item.second, if (chosen) GREEN else ink),
                LinearLayout.LayoutParams(dp(24), dp(24)))
            cell.addView(TextView(this).apply {
                text = item.first
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (chosen) GREEN else ink)
                gravity = Gravity.CENTER
                setSingleLine()
            })
            pill.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
        }
        bar.addView(pill, LinearLayout.LayoutParams(0, dp(68), 1f))
        bar.addView(circleButton("search") { go("search") },
            LinearLayout.LayoutParams(dp(64), dp(64)).apply { setMargins(dp(10), dp(2), 0, 0) })
        return bar
    }

    // ---------- System ----------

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
        if (worked) prefs.edit().putBoolean("iconsHidden", hide).apply()
        Toast.makeText(this, if (worked) "Done" else "Your phone refused this",
            Toast.LENGTH_SHORT).show()
    }

    private fun enabled(key: String) =
        Settings.Secure.getString(contentResolver, key)?.contains(packageName) == true
}
