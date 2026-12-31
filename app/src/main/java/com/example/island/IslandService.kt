package com.example.island

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.*
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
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
    private lateinit var idlePanel: LinearLayout
    private lateinit var batteryPanel: LinearLayout
    private lateinit var compact: FrameLayout
    private lateinit var strip: LinearLayout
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
    private lateinit var idleText: TextView
    private lateinit var torchButton: TextView
    private lateinit var ring: RingView
    private lateinit var params: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())
    private val collapseTask = Runnable { collapse() }
    private val bannerEnd = Runnable { endBanner() }
    private var animator: ValueAnimator? = null
    private var controller: MediaController? = null
    private var flashId: String? = null
    private var listening = false
    private var playing = false
    private var expanded = false
    private var charging = false
    private var full = false
    private var banner = false
    private var batteryCard = false
    private var percent = 100
    private var torchOn = false
    private var ready = false
    private var accent = Color.WHITE
    private val drop get() = prefs.getBoolean("drop", false)
    private val low get() = !charging && percent <= 15
    private val dropShape get() = drop && (expanded || !banner)
    private val red = Color.rgb(255, 69, 58)
    private val green = Color.rgb(48, 209, 88)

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
                showBanner()
            } else {
                if (wasPlugged && !plugged && banner) {
                    handler.removeCallbacks(bannerEnd)
                    banner = false
                }
                refresh()
            }
        }
    }

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == flashId) {
                torchOn = enabled
                refresh()
            }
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
        flashId = runCatching {
            camera.cameraIdList.firstOrNull {
                camera.getCameraCharacteristics(it)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull()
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

        ring = RingView()
        idleText = label(16f, Color.WHITE)
        torchButton = label(15f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(Color.rgb(44, 44, 46))
            }
            setOnClickListener {
                flashId?.let { runCatching { camera.setTorchMode(it, !torchOn) } }
                expand(6000)
            }
        }
        idlePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(36), 0, 0)
            addView(ring, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(idleText, LinearLayout.LayoutParams(-2, -2))
            addView(torchButton, LinearLayout.LayoutParams(dp(160), dp(44)).apply {
                topMargin = dp(8)
            })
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

        content = FrameLayout(this).apply {
            visibility = View.GONE
            addView(musicPanel, FrameLayout.LayoutParams(-1, -1))
            addView(idlePanel, FrameLayout.LayoutParams(-1, -1))
            addView(batteryPanel, FrameLayout.LayoutParams(-1, -1))
        }

        miniArt = artView(7)
        miniWave = WaveView()
        compact = FrameLayout(this).apply {
            visibility = View.GONE
            addView(miniArt)
            addView(miniWave)
        }

        stripText = label(14f, Color.WHITE).apply { typeface = Typeface.DEFAULT_BOLD }
        stripPct = label(14f, green).apply { typeface = Typeface.DEFAULT_BOLD }
        stripIcon = BatteryView()
        strip = LinearLayout(this).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(12), 0)
            addView(stripText, LinearLayout.LayoutParams(0, -2, 1f))
            addView(stripPct, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
            addView(stripIcon, LinearLayout.LayoutParams(dp(28), dp(14)))
        }

        shape = ShapeView()
        shape.addView(compact)
        shape.addView(strip)
        shape.addView(content)
        shape.setOnClickListener { if (expanded) collapse() else expand(6000) }
    }

    private fun showBanner() {
        if (!ready) return
        banner = true
        handler.removeCallbacks(bannerEnd)
        handler.postDelayed(bannerEnd, 5000)
        if (expanded) {
            refresh()
            return
        }
        animator?.cancel()
        val oldW = shape.shapeW
        val oldH = shape.shapeH
        refresh()
        val (w, h) = collapsedSize()
        shape.shapeW = oldW
        shape.shapeH = oldH
        strip.alpha = 0f
        strip.animate().alpha(1f).setStartDelay(150).setDuration(200).start()
        morph(w, h, true)
    }

    private fun endBanner() {
        banner = false
        if (!ready || expanded) return
        strip.visibility = View.GONE
        val (w, h) = collapsedSize()
        morph(w, h, false)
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
        val userH = dp(prefs.getInt("height", 32).coerceAtLeast(20))
        if (banner) {
            val screen = resources.displayMetrics.widthPixels
            return Pair(minOf(screen - dp(24), dp(340)), maxOf(userH, dp(38)))
        }
        if (!drop) {
            var w = dp(prefs.getInt("width", 120).coerceAtLeast(60))
            if (playing) w = w.coerceAtLeast(dp(200))
            else if (charging || low) w = w.coerceAtLeast(dp(160))
            return Pair(w, userH)
        }
        val cam = cameraRect()
        val w = (cam?.width() ?: dp(32)) + dp(prefs.getInt("dropW", 20) - 12)
        val h = (cam?.bottom ?: dp(30)) + dp(prefs.getInt("dropH", 20) - 14)
        return Pair(w.coerceAtLeast(dp(16)), h.coerceAtLeast(dp(16)))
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

    private fun settle() {
        val (w, h) = collapsedSize()
        content.visibility = View.GONE

        if (!banner && !drop && playing) {
            val size = (h - dp(8)).coerceAtLeast(dp(14))
            compact.layoutParams =
                FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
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

        if (banner || (!drop && !playing && (charging || low))) {
            strip.layoutParams =
                FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            stripText.text = if (banner) batteryTitle() else if (charging) "⚡" else ""
            strip.visibility = View.VISIBLE
        } else {
            strip.visibility = View.GONE
        }

        shape.shapeW = w.toFloat()
        shape.shapeH = h.toFloat()
        val windowW = if (banner) w + dp(16) else if (drop) w * 2 else w
        place(windowW, h)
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
        val hasSong =
            controller?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) != null
        batteryCard = (charging || low) && (banner || !hasSong)
        expanded = true
        animator?.cancel()
        compact.visibility = View.GONE
        strip.visibility = View.GONE

        val screen = resources.displayMetrics.widthPixels
        val cardW = screen - dp(24)
        val cardH = if (batteryCard) dp(112) else dp(178)
        content.layoutParams =
            FrameLayout.LayoutParams(cardW, cardH, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        place(screen, cardH + dp(20))

        content.animate().cancel()
        content.visibility = View.VISIBLE
        content.alpha = 0f
        content.translationX = 0f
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
        content.animate().cancel()
        content.animate().alpha(0f).setStartDelay(0).setDuration(100)
            .withEndAction { content.visibility = View.GONE }.start()
        val (w, h) = collapsedSize()
        morph(w, h, false)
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
                    if (!opening && !expanded) handler.post { if (!expanded) settle() }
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
        val song = data?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val cover = data?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: data?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: data?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        title.text = song ?: ""
        artist.text = data?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        bigArt.setImageBitmap(cover)
        miniArt.setImageBitmap(cover)
        accent = colorOf(cover)
        playIcon.kind = if (playing) "pause" else "play"
        playIcon.invalidate()
        bigWave.invalidate()
        miniWave.invalidate()

        val color = if (low) red else green
        stripPct.text = "$percent%"
        stripPct.setTextColor(color)
        cardPct.text = "$percent%"
        cardPct.setTextColor(color)
        cardTitle.text = batteryTitle()
        cardInfo.text = chargeInfo()
        stripIcon.invalidate()
        cardIcon.invalidate()

        val showBattery = batteryCard && (charging || low)
        batteryPanel.visibility = if (showBattery) View.VISIBLE else View.GONE
        musicPanel.visibility =
            if (!showBattery && song != null) View.VISIBLE else View.GONE
        idlePanel.visibility =
            if (!showBattery && song == null) View.VISIBLE else View.GONE
        idleText.text = "Battery $percent%"
        torchButton.text = if (torchOn) "Torch OFF" else "Torch ON"
        torchButton.visibility = if (flashId != null) View.VISIBLE else View.GONE
        ring.invalidate()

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

    private inner class RingView : View(this@IslandService) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val pad = dp(4).toFloat()
            val box = RectF(pad, pad, width - pad, height - pad)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(4).toFloat()
            paint.color = Color.DKGRAY
            canvas.drawOval(box, paint)
            paint.color = Color.WHITE
            canvas.drawArc(box, -90f, percent * 3.6f, false, paint)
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
            if (dropShape && !expanded && animator?.isRunning != true) {
                val path = Path()
                path.moveTo(cx - w, 0f)
                path.cubicTo(left, 0f, left, h * .15f, left, h * .45f)
                path.cubicTo(left, h * .85f, cx - w * .3f, h, cx, h)
                path.cubicTo(cx + w * .3f, h, right, h * .85f, right, h * .45f)
                path.cubicTo(right, h * .15f, right, 0f, cx + w, 0f)
                path.close()
                canvas.drawPath(path, paint)
                return
            }
            val r = minOf(h / 2, dp(44).toFloat())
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
            camera.unregisterTorchCallback(torch)
            wm.removeView(shape)
        }
        super.onDestroy()
    }
}