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
    private lateinit var content: LinearLayout
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var playButton: TextView
    private lateinit var torchButton: TextView
    private lateinit var ring: RingView
    private lateinit var params: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())
    private val collapseTask = Runnable { collapse() }
    private var animator: ValueAnimator? = null
    private var controller: MediaController? = null
    private var flashId: String? = null
    private var listening = false
    private var playing = false
    private var expanded = false
    private var charging = false
    private var percent = 0
    private var torchOn = false
    private var ready = false
    private val drop get() = prefs.getBoolean("drop", false)

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val justPlugged = plugged && !charging
            charging = plugged
            percent = level * 100 / scale
            if (justPlugged) expand(3000) else refresh()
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

    private fun build() {
        title = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        subtitle = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            textSize = 12f
            maxLines = 1
        }
        ring = RingView()
        val words = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(subtitle)
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(words, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ring, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun button(icon: String, action: () -> Unit): TextView {
            val view = TextView(this).apply {
                text = icon
                textSize = 18f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.rgb(44, 44, 46))
                }
                setOnClickListener {
                    action()
                    expand(6000)
                }
            }
            row.addView(view, LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                setMargins(dp(8), 0, dp(8), 0)
            })
            return view
        }
        button("⏮") { controller?.transportControls?.skipToPrevious() }
        playButton = button("▶") {
            if (playing) controller?.transportControls?.pause()
            else controller?.transportControls?.play()
        }
        button("⏭") { controller?.transportControls?.skipToNext() }
        torchButton = button("🔦") {
            flashId?.let { runCatching { camera.setTorchMode(it, !torchOn) } }
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(40), dp(22), 0)
            visibility = View.GONE
            addView(header)
            addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        shape = ShapeView()
        shape.addView(content, FrameLayout.LayoutParams(
            dp(300), dp(170), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        shape.setOnClickListener { if (expanded) collapse() else expand(6000) }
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
        if (!drop) return Pair(
            dp(prefs.getInt("width", 120).coerceAtLeast(60)),
            dp(prefs.getInt("height", 32).coerceAtLeast(20))
        )
        val cam = cameraRect()
        val w = (cam?.width() ?: dp(32)) + dp(prefs.getInt("dropW", 20) - 12)
        val h = (cam?.bottom ?: dp(30)) + dp(prefs.getInt("dropH", 20) - 14)
        return Pair(w.coerceAtLeast(dp(16)), h.coerceAtLeast(dp(16)))
    }

    private fun place(w: Int, h: Int) {
        params.width = w
        params.height = h
        params.x = when {
            expanded -> 0
            drop -> {
                val middle = resources.displayMetrics.widthPixels / 2
                (cameraRect()?.centerX()?.minus(middle) ?: 0) +
                    dp(prefs.getInt("dropX", 50) - 50)
            }
            else -> dp(prefs.getInt("x", 150) - 150)
        }
        params.y = if (drop) 0 else dp(prefs.getInt("y", 6))
        wm.updateViewLayout(shape, params)
    }

    private fun settle() {
        val (w, h) = collapsedSize()
        content.visibility = View.GONE
        shape.shapeW = w.toFloat()
        shape.shapeH = h.toFloat()
        place(if (drop) w * 2 else w, h)
        shape.invalidate()
    }

    private fun expand(time: Long) {
        if (!ready) return
        handler.removeCallbacks(collapseTask)
        handler.postDelayed(collapseTask, time)
        if (!listening) connectMusic()
        if (expanded) return refresh()
        expanded = true
        animator?.cancel()
        place(dp(330), dp(190))
        content.animate().cancel()
        content.visibility = View.VISIBLE
        content.alpha = 0f
        content.translationY = -dp(16).toFloat()
        content.animate().alpha(1f).translationY(0f)
            .setStartDelay(100).setDuration(220).start()
        morph(dp(300), dp(170), true)
        refresh()
    }

    private fun collapse() {
        if (!expanded) return
        expanded = false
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
                if (opening) OvershootInterpolator(1.2f) else DecelerateInterpolator()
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
        title.text = song ?: if (charging) "Charging" else "Battery"
        subtitle.text =
            if (song != null) data.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
            else "$percent%"
        playButton.text = if (playing) "⏸" else "▶"
        (torchButton.background as GradientDrawable).setColor(
            if (torchOn) Color.rgb(255, 159, 10) else Color.rgb(44, 44, 46))
        ring.invalidate()
        shape.invalidate()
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
            paint.color = if (charging) Color.GREEN else Color.WHITE
            canvas.drawArc(box, -90f, percent * 3.6f, false, paint)
            paint.style = Paint.Style.FILL
            paint.textSize = dp(11).toFloat()
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("$percent", width / 2f, height / 2f + dp(4), paint)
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
            if (drop && !expanded && animator?.isRunning != true) {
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
            val r = minOf(h / 2, dp(36).toFloat())
            canvas.drawRoundRect(left, if (drop) -r else 0f, right, h, r, r, paint)
            if (expanded || drop) return
            if (charging) {
                paint.color = Color.GREEN
                paint.textSize = dp(11).toFloat()
                canvas.drawText("⚡$percent%", left + dp(10), h / 2 + dp(4), paint)
            }
            if (playing) {
                paint.color = Color.GREEN
                for (i in 0..2) {
                    val wave = Math.sin(SystemClock.uptimeMillis() / 150.0 + i * 2)
                    val bar = dp(4) + Math.abs(wave).toFloat() * dp(10)
                    val x = right - dp(26) + i * dp(6)
                    canvas.drawRoundRect(x, (h - bar) / 2, x + dp(3), (h + bar) / 2,
                        4f, 4f, paint)
                }
                postInvalidateDelayed(80)
            }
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