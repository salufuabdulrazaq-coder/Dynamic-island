package com.example.island

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.*
import android.content.res.Configuration
import android.graphics.*
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.*
import android.provider.Settings
import android.text.TextUtils
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.*

class IslandService : AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private lateinit var camera: CameraManager
    private lateinit var sessions: MediaSessionManager
    private lateinit var shape: ShapeView
    private lateinit var content: FrameLayout
    private lateinit var musicPanel: LinearLayout
    private lateinit var batteryPanel: LinearLayout
    private lateinit var torchView: TorchView
    private lateinit var compact: FrameLayout
    private lateinit var lockView: LockView
    private lateinit var faceView: FaceView
    private lateinit var strip: LinearLayout
    private lateinit var stripTorch: TorchIcon
    private lateinit var stripText: TextView
    private lateinit var stripPct: TextView
    private lateinit var stripIcon: BatteryView
    private lateinit var cardTitle: TextView
    private lateinit var cardInfo: TextView
    private lateinit var cardPct: TextView
    private lateinit var cardIcon: BatteryView
    private lateinit var miniArt: ImageView
    private lateinit var miniWave: WaveView
    private lateinit var bigArt: ImageView
    private lateinit var bigWave: WaveView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var elapsed: TextView
    private lateinit var remaining: TextView
    private lateinit var progress: ProgressView
    private lateinit var playIcon: IconView
    private lateinit var params: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())
    private val collapseTask = Runnable { collapse() }
    private val bannerEnd = Runnable { endBanner() }
    private val unlockEnd = Runnable { endUnlock() }
    private var animator: ValueAnimator? = null
    private var controller: MediaController? = null
    private var flashId: String? = null
    private var maxTorch = 1
    private var torchLevel = 1f
    private var listening = false
    private var playing = false
    private var expanded = false
    private var charging = false
    private var full = false
    private var banner = false
    private var bannerKind = "battery"
    private var cardKind = "music"
    private var locked = false
    private var unlocking = false
    private var percent = 100
    private var torchOn = false
    private var ready = false
    private var accent = Color.WHITE
    private val drop get() = prefs.getBoolean("drop", false)
    private val low get() = !charging && percent <= 15
    private val dropShape get() = drop && (expanded || !banner)
    private val red = Color.rgb(255, 69, 58)
    private val green = Color.rgb(48, 209, 88)
    private val lilac = Color.rgb(215, 205, 255)

    private val tick = object : Runnable {
        override fun run() {
            updateProgress()
            if (expanded) handler.postDelayed(this, 500)
        }
    }

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val wasPlugged = charging
            val wasLow = low
            val wasFull = full
            charging = plugged
            percent = level * 100 / scale
            full = plugged &&
                (status == BatteryManager.BATTERY_STATUS_FULL || percent >= 100)

            if ((charging && !wasPlugged) || (low && !wasLow) || (full && !wasFull)) {
                showBanner("battery")
            } else {
                if (wasPlugged && !plugged && banner && bannerKind == "battery") {
                    handler.removeCallbacks(bannerEnd)
                    banner = false
                }
                refresh()
            }
        }
    }

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> {
                    locked = keyguard.isKeyguardLocked
                    refresh()
                }
                Intent.ACTION_SCREEN_OFF -> {
                    handler.removeCallbacks(unlockEnd)
                    unlocking = false
                    locked = false
                    collapse()
                    refresh()
                }
                Intent.ACTION_USER_PRESENT -> showUnlock()
            }
        }
    }

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId != flashId) return
            torchOn = enabled
            if (!enabled && banner && bannerKind == "torch") {
                handler.removeCallbacks(bannerEnd)
                endBanner()
            }
            refresh()
        }
    }

    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onSessionDestroyed() = pick(null)
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }

    override fun onServiceConnected() {
        if (ready) return
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        camera = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        sessions = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        prefs = getSharedPreferences("island", Context.MODE_PRIVATE)
        runCatching {
            flashId = camera.cameraIdList.firstOrNull {
                camera.getCameraCharacteristics(it)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            val id = flashId
            if (id != null && Build.VERSION.SDK_INT >= 33) {
                maxTorch = camera.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL) ?: 1
            }
        }
        build()
        params = WindowManager.LayoutParams(
            0, 0,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        params.windowAnimations = 0
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(shape, params)
        ready = true
        settle()
        connectMusic()
        prefs.registerOnSharedPreferenceChangeListener(this)
        registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        camera.registerTorchCallback(torch, handler)
    }

    private fun label(size: Float, color: Int) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun artView(radius: Int) = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setBackgroundColor(Color.DKGRAY)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(radius).toFloat())
            }
        }
        clipToOutline = true
    }

    private fun icon(kind: String, action: () -> Unit) = IconView(kind).apply {
        setOnClickListener {
            action()
            expand(6000)
        }
    }

    private fun build() {
        bigArt = artView(12)
        bigWave = WaveView()
        title = label(16f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }
        artist = label(15f, Color.GRAY)
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
            addView(title)
            addView(artist)
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(bigArt, LinearLayout.LayoutParams(dp(56), dp(56)))
            addView(words, LinearLayout.LayoutParams(0, -2, 1f))
            addView(bigWave, LinearLayout.LayoutParams(dp(24), dp(28)))
        }

        elapsed = label(12f, Color.GRAY)
        remaining = label(12f, Color.GRAY).apply { gravity = Gravity.END }
        progress = ProgressView()
        val times = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(elapsed, LinearLayout.LayoutParams(dp(42), -2))
            addView(progress, LinearLayout.LayoutParams(0, dp(16), 1f))
            addView(remaining, LinearLayout.LayoutParams(dp(42), -2))
        }

        val prev = icon("prev") { controller?.transportControls?.skipToPrevious() }
        playIcon = icon("play") {
            if (playing) controller?.transportControls?.pause()
            else controller?.transportControls?.play()
        }
        val next = icon("next") { controller?.transportControls?.skipToNext() }
        val output = IconView("output").apply {
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                collapse()
            }
        }
        val controls = LinearLayout(this).apply {
            addView(View(context), LinearLayout.LayoutParams(0, dp(44), 1f))
            for (button in listOf(prev, playIcon, next, output)) {
                addView(button, LinearLayout.LayoutParams(0, dp(44), 1f))
            }
        }

        musicPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), 0)
            addView(header)
            addView(times, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }

        cardTitle = label(20f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }
        cardInfo = label(13f, Color.GRAY).apply { maxLines = 2 }
        cardPct = label(28f, green).apply { typeface = Typeface.DEFAULT_BOLD }
        cardIcon = BatteryView()
        val cardWords = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(cardTitle)
            addView(cardInfo)
        }
        batteryPanel = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(24), dp(24), 0)
            addView(cardWords, LinearLayout.LayoutParams(0, -2, 1f))
            addView(cardPct, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
            addView(cardIcon, LinearLayout.LayoutParams(dp(52), dp(26)))
        }

        torchView = TorchView()
        content = FrameLayout(this).apply {
            visibility = View.GONE
            addView(musicPanel, FrameLayout.LayoutParams(-1, -1))
            addView(batteryPanel, FrameLayout.LayoutParams(-1, -1))
            addView(torchView, FrameLayout.LayoutParams(-1, -1))
        }

        miniArt = artView(7)
        miniWave = WaveView()
        compact = FrameLayout(this).apply {
            visibility = View.GONE
            addView(miniArt)
            addView(miniWave)
        }

        stripTorch = TorchIcon()
        stripText = label(14f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }
        stripPct = label(14f, green).apply { typeface = Typeface.DEFAULT_BOLD }
        stripIcon = BatteryView()
        strip = LinearLayout(this).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), 0)
            addView(stripTorch, LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                rightMargin = dp(8)
            })
            addView(stripText, LinearLayout.LayoutParams(0, -2, 1f))
            addView(stripPct, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
            addView(stripIcon, LinearLayout.LayoutParams(dp(28), dp(14)))
        }

        lockView = LockView().apply { visibility = View.GONE }
        faceView = FaceView().apply { visibility = View.GONE }

        shape = ShapeView()
        shape.addView(compact)
        shape.addView(strip)
        shape.addView(lockView)
        shape.addView(faceView,
            FrameLayout.LayoutParams(dp(84), dp(84), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        shape.addView(content)
        shape.setOnClickListener { tap() }
        shape.setOnLongClickListener {
            longPress()
            true
        }
    }

    private fun hasSong() =
        controller?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) != null

    private fun nextCard(): String? = when {
        banner && bannerKind == "torch" -> "torch"
        banner && (charging || low) -> "battery"
        torchOn -> "torch"
        hasSong() -> "music"
        charging || low -> "battery"
        else -> null
    }

    private fun tap() {
        when {
            expanded -> collapse()
            unlocking -> return
            nextCard() != null -> expand(6000)
            else -> bubble()
        }
    }

    private fun longPress() {
        val id = flashId ?: return
        if (expanded || unlocking) return
        val turnOn = !torchOn
        if (runCatching { camera.setTorchMode(id, turnOn) }.isFailure) return
        torchOn = turnOn
        torchLevel = 1f
        if (turnOn) showBanner("torch")
        else {
            handler.removeCallbacks(bannerEnd)
            if (banner && bannerKind == "torch") endBanner() else refresh()
            bubble()
        }
    }

    private fun bubble() {
        shape.animate().cancel()
        shape.pivotX = shape.width / 2f
        shape.pivotY = 0f
        shape.animate().scaleX(1.08f).scaleY(1.08f).setDuration(110)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                shape.animate().scaleX(1f).scaleY(1f).setDuration(280)
                    .setInterpolator(OvershootInterpolator(3f)).start()
            }.start()
    }

    private fun resetBubble() {
        shape.animate().cancel()
        shape.scaleX = 1f
        shape.scaleY = 1f
    }

    private fun grow() {
        resetBubble()
        animator?.cancel()
        val oldW = shape.shapeW
        val oldH = shape.shapeH
        settle()
        val (w, h) = collapsedSize()
        shape.shapeW = oldW
        shape.shapeH = oldH
        morph(w, h, true)
    }

    private fun shrink() {
        val (w, h) = collapsedSize()
        morph(w, h, false)
    }

    private fun showBanner(kind: String) {
        if (!ready || unlocking) {
            refresh()
            return
        }
        banner = true
        bannerKind = kind
        handler.removeCallbacks(bannerEnd)
        handler.postDelayed(bannerEnd, 4000)
        refresh()
        if (expanded) return
        strip.alpha = 0f
        grow()
        strip.animate().alpha(1f).setStartDelay(150).setDuration(200).start()
    }

    private fun endBanner() {
        banner = false
        if (!ready || expanded || unlocking) return
        strip.visibility = View.GONE
        shrink()
    }

    private fun showUnlock() {
        if (!ready) return
        locked = false
        if (expanded) return
        handler.removeCallbacks(bannerEnd)
        handler.removeCallbacks(unlockEnd)
        banner = false
        unlocking = true
        grow()
        faceView.play()
        handler.postDelayed(unlockEnd, 1900)
    }

    private fun endUnlock() {
        unlocking = false
        if (!ready || expanded) return
        faceView.visibility = View.GONE
        shrink()
    }

    private fun batteryTitle() = when {
        full -> "Fully Charged"
        charging -> "Charging"
        low -> "Low Battery"
        else -> "Battery"
    }

    private fun chargeInfo(): String {
        if (full) return "You can unplug now"
        if (low) return "Connect your charger"
        if (Build.VERSION.SDK_INT >= 28) {
            val manager = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val ms = manager.computeChargeTimeRemaining()
            if (ms > 0) return "${ms / 60000} min until full"
        }
        return "Power connected"
    }

    private fun cameraRect(): Rect? {
        val cutout = when {
            Build.VERSION.SDK_INT >= 30 -> wm.maximumWindowMetrics.windowInsets.displayCutout
            Build.VERSION.SDK_INT >= 29 -> wm.defaultDisplay.cutout
            else -> null
        }
        return cutout?.boundingRects?.firstOrNull { it.top == 0 && !it.isEmpty }
    }

    private fun collapsedSize(): Pair<Int, Int> {
        if (unlocking) return Pair(dp(84), dp(84))
        val userH = dp(prefs.getInt("height", 32).coerceAtLeast(20))
        if (banner) {
            val wide = resources.displayMetrics.widthPixels
            return Pair(minOf(wide - dp(24), dp(340)), maxOf(userH, dp(38)))
        }
        if (drop) {
            val cam = cameraRect()
            val w = dp(150 + (prefs.getInt("dropW", 20) - 20) * 3)
                .coerceAtLeast((cam?.width() ?: 0) + dp(24))
            val h = (cam?.bottom ?: dp(30)) + dp(prefs.getInt("dropH", 20) - 20)
            return Pair(w, h.coerceAtLeast(dp(20)))
        }
        var w = dp(prefs.getInt("width", 120).coerceAtLeast(60))
        if (playing || locked) w = w.coerceAtLeast(dp(200))
        else if (charging || low || torchOn) w = w.coerceAtLeast(dp(160))
        return Pair(w, userH)
    }

    private fun place(w: Int, h: Int) {
        val x = when {
            expanded -> 0
            dropShape -> {
                val middle = resources.displayMetrics.widthPixels / 2
                (cameraRect()?.centerX()?.minus(middle) ?: 0) +
                    dp(prefs.getInt("dropX", 50) - 50)
            }
            banner -> 0
            else -> dp(prefs.getInt("x", 150) - 150)
        }
        val y = if (dropShape) 0 else dp(prefs.getInt("y", 6))
        if (params.width == w && params.height == h && params.x == x && params.y == y) return
        params.width = w
        params.height = h
        params.x = x
        params.y = y
        // A fresh window avoids Android's sideways resize animation
        wm.removeViewImmediate(shape)
        wm.addView(shape, params)
    }

    private fun centred(w: Int, h: Int) =
        FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.CENTER_HORIZONTAL)

    private fun settle() {
        val (w, h) = collapsedSize()
        content.visibility = View.GONE
        val idle = !banner && !unlocking && !locked

        if (idle && !drop && playing) {
            val size = (h - dp(8)).coerceAtLeast(dp(14))
            compact.layoutParams = centred(w, h)
            miniArt.layoutParams =
                FrameLayout.LayoutParams(size, size, Gravity.START or Gravity.CENTER_VERTICAL)
                    .apply { leftMargin = dp(8) }
            miniWave.layoutParams =
                FrameLayout.LayoutParams(dp(24), size, Gravity.END or Gravity.CENTER_VERTICAL)
                    .apply { rightMargin = dp(10) }
            compact.visibility = View.VISIBLE
        } else {
            compact.visibility = View.GONE
        }

        val power = charging || low
        if (banner || (idle && !drop && !playing && (power || torchOn))) {
            val torchStrip =
                if (banner) bannerKind == "torch" else torchOn && !power
            strip.layoutParams = centred(w, h)
            stripTorch.visibility = if (torchStrip) View.VISIBLE else View.GONE
            stripText.text = when {
                banner && torchStrip -> "Flashlight"
                banner -> batteryTitle()
                charging && !torchStrip -> "⚡"
                else -> ""
            }
            stripPct.text = if (torchStrip) "On" else "$percent%"
            stripPct.setTextColor(
                if (torchStrip) lilac else if (low) red else green)
            stripPct.visibility = if (torchStrip && !banner) View.GONE else View.VISIBLE
            stripIcon.visibility = if (torchStrip) View.GONE else View.VISIBLE
            stripIcon.invalidate()
            strip.visibility = View.VISIBLE
        } else {
            strip.visibility = View.GONE
        }

        if (locked && !banner && !unlocking) {
            lockView.layoutParams = centred(w, h)
            lockView.visibility = View.VISIBLE
        } else {
            lockView.visibility = View.GONE
        }
        faceView.visibility = if (unlocking) View.VISIBLE else View.GONE

        shape.shapeW = w.toFloat()
        shape.shapeH = h.toFloat()
        place(w + dp(32), h + dp(10))
        shape.invalidate()
    }

    private fun expand(time: Long) {
        if (!ready) return
        handler.removeCallbacks(collapseTask)
        handler.postDelayed(collapseTask, time)
        if (!listening) connectMusic()
        if (expanded) {
            refresh()
            return
        }
        cardKind = nextCard() ?: return
        expanded = true
        resetBubble()
        animator?.cancel()
        compact.visibility = View.GONE
        strip.visibility = View.GONE
        lockView.visibility = View.GONE
        faceView.visibility = View.GONE

        val wide = resources.displayMetrics.widthPixels
        val cardW = if (cardKind == "torch") dp(210) else wide - dp(24)
        val cardH = when (cardKind) {
            "torch" -> dp(260)
            "battery" -> dp(112)
            else -> dp(178)
        }
        content.layoutParams = centred(cardW, cardH)
        place(wide, cardH + dp(20))

        content.animate().cancel()
        content.visibility = View.VISIBLE
        content.alpha = 0f
        content.translationY = -dp(12).toFloat()
        content.animate().alpha(1f).translationY(0f)
            .setStartDelay(100).setDuration(220).start()
        morph(cardW, cardH, true)
        refresh()
    }

    private fun collapse() {
        if (!expanded) return
        expanded = false
        handler.removeCallbacks(tick)
        handler.removeCallbacks(collapseTask)
        content.animate().cancel()
        content.animate().alpha(0f).setStartDelay(0).setDuration(100)
            .withEndAction { content.visibility = View.GONE }.start()
        shrink()
    }

    private fun morph(w: Int, h: Int, opening: Boolean) {
        animator?.cancel()
        val startW = shape.shapeW
        val startH = shape.shapeH
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (opening) 420L else 260L
            interpolator =
                if (opening) OvershootInterpolator(0.9f) else DecelerateInterpolator()
            addUpdateListener {
                val f = it.animatedValue as Float
                shape.shapeW = startW + (w - startW) * f
                shape.shapeH = startH + (h - startH) * f
                shape.invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (!opening) handler.post {
                        if (!expanded && animator?.isRunning != true) settle()
                    }
                }
            })
            start()
        }
    }

    private fun connectMusic() {
        try {
            val name = ComponentName(this, MusicListener::class.java)
            sessions.addOnActiveSessionsChangedListener(sessionsListener, name, handler)
            listening = true
            pick(sessions.getActiveSessions(name))
        } catch (e: SecurityException) {
            listening = false
        }
    }

    private fun pick(list: List<MediaController>?) {
        controller?.unregisterCallback(mediaCallback)
        controller = list?.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: list?.firstOrNull()
        controller?.registerCallback(mediaCallback, handler)
        refresh()
    }

    private fun refresh() {
        if (!ready) return
        playing = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
        val data = controller?.metadata
        val cover = data?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: data?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: data?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        title.text = data?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        artist.text = data?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        bigArt.setImageBitmap(cover)
        miniArt.setImageBitmap(cover)
        accent = colorOf(cover)
        playIcon.kind = if (playing) "pause" else "play"
        playIcon.invalidate()
        bigWave.invalidate()
        miniWave.invalidate()

        cardPct.text = "$percent%"
        cardPct.setTextColor(if (low) red else green)
        cardTitle.text = batteryTitle()
        cardInfo.text = chargeInfo()
        cardIcon.invalidate()

        musicPanel.visibility = if (cardKind == "music") View.VISIBLE else View.GONE
        batteryPanel.visibility = if (cardKind == "battery") View.VISIBLE else View.GONE
        torchView.visibility = if (cardKind == "torch") View.VISIBLE else View.GONE
        torchView.invalidate()

        handler.removeCallbacks(tick)
        if (expanded) handler.post(tick)
        else if (animator?.isRunning != true) settle()
        shape.invalidate()
    }

    private fun colorOf(cover: Bitmap?): Int {
        if (cover == null) return Color.WHITE
        return runCatching {
            val pixel = Bitmap.createScaledBitmap(cover, 1, 1, true).getPixel(0, 0)
            val hsv = FloatArray(3)
            Color.colorToHSV(pixel, hsv)
            hsv[2] = 1f
            Color.HSVToColor(hsv)
        }.getOrDefault(Color.WHITE)
    }

    private fun updateProgress() {
        val state = controller?.playbackState
        val length = controller?.metadata
            ?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        var position = state?.position ?: 0L
        if (state != null && playing) {
            val passed = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
            position += (passed * state.playbackSpeed).toLong()
        }
        position = position.coerceIn(0L, if (length > 0) length else Long.MAX_VALUE)
        elapsed.text = clock(position)
        remaining.text = if (length > 0) "-" + clock(length - position) else "--:--"
        progress.fraction = if (length > 0) position.toFloat() / length else 0f
        progress.invalidate()
    }

    private fun clock(ms: Long): String {
        val seconds = ms / 1000
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }

    private fun applyTorch() {
        val id = flashId ?: return
        runCatching {
            if (torchLevel <= 0f) camera.setTorchMode(id, false)
            else if (Build.VERSION.SDK_INT >= 33 && maxTorch > 1) {
                val strength = Math.ceil((torchLevel * maxTorch).toDouble()).toInt()
                camera.turnOnTorchWithStrengthLevel(id, strength.coerceIn(1, maxTorch))
            } else camera.setTorchMode(id, true)
        }
    }

    private fun drawTorch(canvas: Canvas, paint: Paint, x: Float, top: Float, s: Float) {
        canvas.drawRoundRect(x - s * .5f, top, x + s * .5f, top + s * .45f,
            s * .12f, s * .12f, paint)
        val neck = Path()
        neck.moveTo(x - s * .5f, top + s * .55f)
        neck.lineTo(x + s * .5f, top + s * .55f)
        neck.lineTo(x + s * .28f, top + s * .95f)
        neck.lineTo(x - s * .28f, top + s * .95f)
        neck.close()
        canvas.drawPath(neck, paint)
        canvas.drawRoundRect(x - s * .28f, top + s * .9f, x + s * .28f, top + s * 2f,
            s * .14f, s * .14f, paint)
    }

    private inner class TorchIcon : View(this@IslandService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            paint.color = Color.rgb(90, 85, 110)
            canvas.drawCircle(width / 2f, height / 2f, width / 2f, paint)
            paint.color = Color.WHITE
            drawTorch(canvas, paint, width / 2f, height * .2f, height * .3f)
        }
    }

    private inner class TorchView : View(this@IslandService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var startY = 0f
        private var startLevel = 1f
        private var dragged = false

        override fun onDraw(canvas: Canvas) {
            val x = width / 2f
            val level = if (torchOn) torchLevel else 0f
            val lamp = height * .58f

            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2).toFloat()
            paint.color = Color.GRAY
            canvas.drawArc(RectF(x - dp(70), dp(52).toFloat(), x + dp(70), dp(150).toFloat()),
                230f, 80f, false, paint)
            canvas.drawCircle(x + dp(62), dp(70).toFloat(), dp(4).toFloat(), paint)

            paint.style = Paint.Style.FILL
            val beam = Path()
            beam.moveTo(x - dp(10), lamp)
            beam.lineTo(x - dp(65), dp(60).toFloat())
            beam.lineTo(x + dp(65), dp(60).toFloat())
            beam.lineTo(x + dp(10), lamp)
            beam.close()
            paint.shader = LinearGradient(0f, lamp, 0f, dp(60).toFloat(),
                Color.argb((200 * level).toInt(), 225, 220, 255), Color.TRANSPARENT,
                Shader.TileMode.CLAMP)
            canvas.drawPath(beam, paint)
            paint.shader = null

            val shade = 110 + (145 * level).toInt()
            paint.color = Color.rgb(shade, shade, shade)
            drawTorch(canvas, paint, x, lamp + dp(4), dp(30).toFloat())

            paint.color = Color.GRAY
            paint.textSize = dp(12).toFloat()
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("Swipe down to turn off", x, height - dp(14).toFloat(), paint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = event.rawY
                    startLevel = if (torchOn) torchLevel else 0f
                    dragged = false
                    handler.removeCallbacks(collapseTask)
                }
                MotionEvent.ACTION_MOVE -> {
                    val moved = event.rawY - startY
                    if (Math.abs(moved) > dp(8)) dragged = true
                    if (dragged) {
                        torchLevel = (startLevel - moved / dp(150)).coerceIn(0f, 1f)
                        torchOn = torchLevel > 0f
                        applyTorch()
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragged) collapse()
                    else handler.postDelayed(collapseTask, if (torchOn) 5000L else 700L)
                }
            }
            return true
        }
    }

    private inner class LockView : View(this@IslandService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val x = dp(22).toFloat()
            val y = height / 2f
            val s = dp(5).toFloat()
            paint.color = Color.LTGRAY
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(x - s, y - s * .3f, x + s, y + s * 1.3f, 4f, 4f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2).toFloat()
            canvas.drawArc(RectF(x - s * .65f, y - s * 1.4f, x + s * .65f, y + s * .3f),
                180f, 180f, false, paint)
        }
    }

    private inner class FaceView : View(this@IslandService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var started = 0L

        fun play() {
            started = SystemClock.uptimeMillis()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val t = (SystemClock.uptimeMillis() - started) / 1700f
            val x = width / 2f
            val y = height / 2f
            val r = width * .28f
            paint.color = green
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(3).toFloat()
            paint.strokeCap = Paint.Cap.ROUND

            if (t < .4f) {
                val c = r * .7f
                canvas.drawArc(RectF(x - r, y - r, x - r + c, y - r + c),
                    180f, 90f, false, paint)
                canvas.drawArc(RectF(x + r - c, y - r, x + r, y - r + c),
                    270f, 90f, false, paint)
                canvas.drawArc(RectF(x + r - c, y + r - c, x + r, y + r),
                    0f, 90f, false, paint)
                canvas.drawArc(RectF(x - r, y + r - c, x - r + c, y + r),
                    90f, 90f, false, paint)
                canvas.drawLine(x - r * .35f, y - r * .35f, x - r * .35f, y - r * .15f, paint)
                canvas.drawLine(x + r * .35f, y - r * .35f, x + r * .35f, y - r * .15f, paint)
                canvas.drawLine(x, y - r * .3f, x, y + r * .08f, paint)
                canvas.drawArc(RectF(x - r * .45f, y - r * .2f, x + r * .45f, y + r * .45f),
                    35f, 110f, false, paint)
            } else {
                canvas.drawCircle(x, y, r, paint)
                if (t < .7f) {
                    canvas.save()
                    canvas.rotate((t - .4f) * 1200f, x, y)
                    canvas.drawOval(RectF(x - r * .25f, y - r, x + r * .25f, y + r), paint)
                    canvas.restore()
                } else {
                    val check = Path()
                    check.moveTo(x - r * .45f, y)
                    check.lineTo(x - r * .1f, y + r * .35f)
                    check.lineTo(x + r * .48f, y - r * .3f)
                    canvas.drawPath(check, paint)
                }
            }
            if (t < 1f) postInvalidateOnAnimation()
        }
    }

    private inner class BatteryView : View(this@IslandService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val body = width - dp(3).toFloat()
            val tall = height.toFloat()
            val r = tall * 0.3f
            paint.color = if (low) red else green
            paint.alpha = 90
            canvas.drawRoundRect(0f, 0f, body, tall, r, r, paint)
            canvas.drawRoundRect(body + dp(1), tall * 0.33f, width.toFloat(), tall * 0.67f,
                2f, 2f, paint)
            paint.alpha = 255
            val fill = (body * percent / 100f).coerceAtLeast(dp(3).toFloat())
            canvas.drawRoundRect(0f, 0f, fill, tall, r, r, paint)
            if (charging && !full) {
                val start = fill * (SystemClock.uptimeMillis() % 1200) / 1200f
                paint.color = Color.argb(120, 255, 255, 255)
                canvas.drawRect(start, 0f, minOf(start + dp(5), fill), tall, paint)
                postInvalidateDelayed(40)
            }
        }
    }

    private inner class WaveView : View(this@IslandService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            paint.color = accent
            val bar = dp(2).toFloat()
            for (i in 0..5) {
                var tall = dp(3).toFloat()
                if (playing) {
                    val wave = Math.sin(SystemClock.uptimeMillis() / 140.0 + i * 1.7)
                    tall += Math.abs(wave).toFloat() * height * 0.6f
                }
                val x = i * bar * 2
                canvas.drawRoundRect(x, (height - tall) / 2, x + bar, (height + tall) / 2,
                    bar, bar, paint)
            }
            if (playing) postInvalidateDelayed(90)
        }
    }

    private inner class ProgressView : View(this@IslandService) {
        var fraction = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val top = height / 2f - dp(3)
            val bottom = height / 2f + dp(3)
            val r = dp(3).toFloat()
            paint.color = Color.DKGRAY
            canvas.drawRoundRect(0f, top, width.toFloat(), bottom, r, r, paint)
            paint.color = Color.LTGRAY
            canvas.drawRoundRect(0f, top, width * fraction, bottom, r, r, paint)
        }
    }

    private inner class IconView(var kind: String) : View(this@IslandService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        private fun triangle(canvas: Canvas, from: Float, tip: Float, half: Float) {
            val middle = height / 2f
            val path = Path()
            path.moveTo(from, middle - half)
            path.lineTo(tip, middle)
            path.lineTo(from, middle + half)
            path.close()
            canvas.drawPath(path, paint)
        }

        override fun onDraw(canvas: Canvas) {
            val x = width / 2f
            val y = height / 2f
            val s = dp(10).toFloat()
            paint.color = Color.WHITE
            paint.style = Paint.Style.FILL
            when (kind) {
                "play" -> triangle(canvas, x - s * 0.8f, x + s, s)
                "pause" -> {
                    canvas.drawRoundRect(x - s * 0.8f, y - s, x - s * 0.25f, y + s,
                        4f, 4f, paint)
                    canvas.drawRoundRect(x + s * 0.25f, y - s, x + s * 0.8f, y + s,
                        4f, 4f, paint)
                }
                "next" -> {
                    triangle(canvas, x - s * 1.3f, x, s * 0.7f)
                    triangle(canvas, x, x + s * 1.3f, s * 0.7f)
                }
                "prev" -> {
                    triangle(canvas, x, x - s * 1.3f, s * 0.7f)
                    triangle(canvas, x + s * 1.3f, x, s * 0.7f)
                }
                else -> {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = dp(1).toFloat() * 1.5f
                    for (part in listOf(0.4f, 0.75f, 1.1f)) {
                        val r = s * part
                        canvas.drawArc(RectF(x - r, y - r, x + r, y + r),
                            135f, 270f, false, paint)
                    }
                    paint.style = Paint.Style.FILL
                    val path = Path()
                    path.moveTo(x, y + s * 0.2f)
                    path.lineTo(x + s * 0.6f, y + s)
                    path.lineTo(x - s * 0.6f, y + s)
                    path.close()
                    canvas.drawPath(path, paint)
                }
            }
        }
    }

    private inner class ShapeView : FrameLayout(this@IslandService) {
        var shapeW = 0f
        var shapeH = 0f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            setWillNotDraw(false)
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val w = shapeW
            val h = shapeH
            val left = cx - w / 2
            val right = cx + w / 2
            paint.color = Color.BLACK
            val notch = dropShape && !expanded && !unlocking &&
                animator?.isRunning != true
            if (notch) {
                // iPhone 13 style: curved shoulders, rounded bottom corners
                val s = dp(8).toFloat()
                val r = minOf(dp(20).toFloat(), h - s)
                val path = Path()
                path.moveTo(left - s, 0f)
                path.quadTo(left, 0f, left, s)
                path.lineTo(left, h - r)
                path.quadTo(left, h, left + r, h)
                path.lineTo(right - r, h)
                path.quadTo(right, h, right, h - r)
                path.lineTo(right, s)
                path.quadTo(right, 0f, right + s, 0f)
                path.close()
                canvas.drawPath(path, paint)
                return
            }
            val r = minOf(h / 2, dp(if (unlocking) 28 else 44).toFloat())
            canvas.drawRoundRect(left, if (dropShape) -r else 0f, right, h, r, r, paint)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onSharedPreferenceChanged(p: SharedPreferences?, key: String?) {
        if (!listening) connectMusic()
        if (!expanded) {
            animator?.cancel()
            settle()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (ready && !expanded) settle()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        if (ready) {
            ready = false
            handler.removeCallbacksAndMessages(null)
            animator?.cancel()
            controller?.unregisterCallback(mediaCallback)
            sessions.removeOnActiveSessionsChangedListener(sessionsListener)
            prefs.unregisterOnSharedPreferenceChangeListener(this)
            unregisterReceiver(battery)
            unregisterReceiver(screen)
            camera.unregisterTorchCallback(torch)
            wm.removeView(shape)
        }
        super.onDestroy()
    }
}