package com.example.island

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.content.*
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.Drawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.*
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.*
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.animation.OvershootInterpolator

enum class Stage { IDLE, COMPACT, BANNER, CARD, UNLOCK }

data class Scene(val stage: Stage, val kind: String, val w: Int, val h: Int, val second: String?)

class Note(
    val key: String, val app: String, val title: String, val text: String,
    val icon: Drawable?, val open: PendingIntent?,
    val actions: List<Notification.Action>, val progress: Float, val since: Long
)

class IslandService : AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    companion object {
        var instance: IslandService? = null
    }

    lateinit var prefs: SharedPreferences
    private lateinit var wm: WindowManager
    private lateinit var camera: CameraManager
    private lateinit var audio: AudioManager
    private lateinit var sessions: MediaSessionManager
    private lateinit var view: IslandView
    private lateinit var params: WindowManager.LayoutParams
    val handler = Handler(Looper.getMainLooper())

    var scene = Scene(Stage.IDLE, "", 0, 0, null)
    private var statusBar: StatusBarView? = null
    var shapeW = 0f
    var shapeH = 0f
    var fade = 1f
    private var animator: ValueAnimator? = null
    private var ready = false

    var controller: MediaController? = null
    var playing = false
    private var pausedAt = 0L
    private var listening = false

    var percent = 100
    var charging = false
    var full = false
    val low get() = !charging && percent <= 15

    private var flashId: String? = null
    private var maxTorch = 1
    var torchOn = false
    var torchLevel = 1f

    var call: Note? = null
    var alert: Note? = null
    var liveNote: Note? = null

    var timerEnd = 0L
    var timerLeft = 0L
    var timerTotal = 0L
    var pickMinutes = 5
    private var ringtone: Ringtone? = null

    var volume = 0f
    var ringer = AudioManager.RINGER_MODE_NORMAL
    var device = ""
    var locked = false
    private var unlocking = false
    var unlockStart = 0L

    var card: String? = null
    private var banner: String? = null
    private var focus: String? = null
    private val hidden = mutableSetOf<String>()

    private val closeCard = Runnable { card = null; update() }
    private val closeBanner = Runnable { banner = null; update() }
    private val closeUnlock = Runnable { unlocking = false; update() }
    private val timerFinished = Runnable { finishTimer() }
    private val stopRing = Runnable { dismissDone() }

    fun on(key: String) = prefs.getBoolean(key, true)
    val drop get() = prefs.getBoolean("drop", false)
    fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private val screenW get() = resources.displayMetrics.widthPixels

    // ---------- Start and stop ----------

    override fun onServiceConnected() {
        if (ready) return
        instance = this
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        camera = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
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
        ringer = audio.ringerMode
        view = IslandView(this)
        params = WindowManager.LayoutParams(
            1, 1,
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
        wm.addView(view, params)
        ready = true
        restoreTimer()
        listen(battery, Intent.ACTION_BATTERY_CHANGED)
        listen(system, Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF,
            Intent.ACTION_USER_PRESENT, AudioManager.RINGER_MODE_CHANGED_ACTION,
            "android.media.VOLUME_CHANGED_ACTION")
        camera.registerTorchCallback(torchCallback, handler)
        audio.registerAudioDeviceCallback(deviceCallback, handler)
        prefs.registerOnSharedPreferenceChangeListener(this)
        listenerReady()
        update()
    }

    private fun listen(receiver: BroadcastReceiver, vararg actions: String) {
        val filter = IntentFilter()
        actions.forEach { filter.addAction(it) }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else registerReceiver(receiver, filter)
    }

    override fun onDestroy() {
        if (ready) {
            ready = false
            instance = null
            handler.removeCallbacksAndMessages(null)
            animator?.cancel()
            ringtone?.stop()
            controller?.unregisterCallback(mediaCallback)
            sessions.removeOnActiveSessionsChangedListener(sessionsListener)
            prefs.unregisterOnSharedPreferenceChangeListener(this)
            unregisterReceiver(battery)
            unregisterReceiver(system)
            camera.unregisterTorchCallback(torchCallback)
            audio.unregisterAudioDeviceCallback(deviceCallback)
            statusBar?.let { wm.removeView(it) }
            statusBar = null
            wm.removeView(view)
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (ready) update()
    }

    override fun onSharedPreferenceChanged(p: SharedPreferences?, key: String?) {
        if (!ready) return
        if (!listening) connectMusic()
        if (key == "cmd") preview(prefs.getString("cmd", "")!!.substringBefore(':'))
        else update()
    }

    // Test buttons in the app
    private fun preview(name: String) {
        when (name) {
            "charge" -> showBanner("battery")
            "silent" -> showBanner("silent")
            "volume" -> { volume = .6f; showBanner("volume") }
            "device" -> { device = "My Headphones"; showBanner("device") }
            "unlock" -> showUnlock()
            "timer" -> startTimer(60_000L)
            "timerset" -> openCard("timerset", 15000)
            "torch" -> toggleTorch()
            "note" -> {
                alert = Note("test", "Dynamic Island", "Hello!",
                    "This is a test alert.", null, null, emptyList(), -1f, 0L)
                showBanner("note")
            }
        }
    }

    // ---------- What to show ----------

    private fun activities(): List<String> {
        val list = mutableListOf<String>()
        if (call != null && on("f_call")) list.add("call")
        if (timerEnd > 0 || timerLeft > 0) list.add("timer")
        if (torchOn && on("f_torch")) list.add("torch")
        val recent = playing || SystemClock.elapsedRealtime() - pausedAt < 60_000
        if (song() != null && recent && on("f_music")) list.add("music")
        if (liveNote != null && on("f_live")) list.add("live")
        list.removeAll(hidden)
        val first = focus
        if (first != null && list.remove(first)) list.add(0, first)
        return list
    }

    fun camRect(): Rect? {
        val cutout = when {
            Build.VERSION.SDK_INT >= 30 -> wm.maximumWindowMetrics.windowInsets.displayCutout
            Build.VERSION.SDK_INT >= 29 -> wm.defaultDisplay.cutout
            else -> null
        }
        return cutout?.boundingRects?.firstOrNull { it.top == 0 && !it.isEmpty }
    }

    private fun baseSize(): Pair<Int, Int> {
        val w = dp(prefs.getInt("width", 120).coerceAtLeast(60))
        val h = dp(prefs.getInt("height", 34).coerceAtLeast(20))
        if (!drop) return Pair(w, h)
        // Same size as the island, but always large enough to cover the camera
        val cam = camRect()
        val wide = maxOf(w, (cam?.width() ?: 0) + dp(24)) +
            dp(prefs.getInt("dropW", 20) - 20)
        val tall = maxOf(h, (cam?.bottom ?: 0) + dp(4)) + dp(prefs.getInt("dropH", 20) - 20)
        return Pair(wide, tall)
    }

    // Space kept clear for the camera in notch mode
    fun topInset() = if (drop) baseSize().second else 0

    private fun decide(): Scene {
        val (bw, bh) = baseSize()
        val wide = minOf(screenW - dp(20), dp(360))
        if (unlocking) return Scene(Stage.UNLOCK, "unlock",
            if (drop) bw else dp(84), dp(84) + topInset(), null)
        val open = card
        if (open != null) {
            val w = if (open == "torch") dp(220) else wide
            val h = when (open) {
                "music" -> 184
                "torch" -> 270
                "timerset" -> 164
                "call" -> 140
                "battery", "note", "live" -> 112
                else -> 84
            }
            return Scene(Stage.CARD, open, w, dp(h) + topInset(), null)
        }
        val news = banner
        if (news != null) {
            // Only long messages need a second row under the camera
            val tall = drop && (news == "note" || news == "device")
            val h = if (tall) bh + dp(36) else maxOf(bh, dp(40))
            return Scene(Stage.BANNER, news, wide, h, null)
        }
        val list = activities()
        val first = list.firstOrNull() ?: if (locked) "lock" else null
        if (first != null) {
            val extra = maxOf(bw, dp(
                if (first == "music" || first == "timer" || first == "call") 196 else 164))
            val second = list.getOrNull(1)
            return Scene(Stage.COMPACT, first, minOf(extra, screenW - dp(20)), bh, second)
        }
        return Scene(Stage.IDLE, "", bw, bh, null)
    }

    fun update() {
        if (!ready) return
        handler.removeCallbacks(applyUpdate)
        handler.post(applyUpdate)
    }

    private val applyUpdate: Runnable = Runnable {
        syncStatusBar()
        val next = decide()
        val old = scene
        scene = next
        statusBar?.invalidate()
        if (shapeW == 0f) {
            shapeW = next.w.toFloat()
            shapeH = next.h.toFloat()
        }
        val moving = next.w != old.w || next.h != old.h
        val changed = next.stage != old.stage || next.kind != old.kind
        if (moving || changed) morph(next, changed)
        else {
            if (animator?.isRunning != true) place(next.w, next.h)
            view.invalidate()
        }
    }

    // The replacement status bar sits underneath the island and ignores touches
    private fun syncStatusBar() {
        val wanted = prefs.getBoolean("sbOn", false) &&
            resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        val current = statusBar
        if (!wanted) {
            if (current != null) {
                wm.removeView(current)
                statusBar = null
            }
            return
        }
        if (current != null) return
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        val height = if (id > 0) resources.getDimensionPixelSize(id) else dp(32)
        val bar = StatusBarView(this)
        val layout = WindowManager.LayoutParams(
            screenW, height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        layout.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        layout.windowAnimations = 0
        if (Build.VERSION.SDK_INT >= 28) {
            layout.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        wm.addView(bar, layout)
        statusBar = bar
        // Add the island again so it stays on top
        wm.removeViewImmediate(view)
        wm.addView(view, params)
    }

    private fun morph(target: Scene, changed: Boolean) {
        animator?.cancel()
        val fromW = shapeW
        val fromH = shapeH
        place(maxOf(fromW.toInt(), target.w), maxOf(fromH.toInt(), target.h))
        if (!changed) fade = 1f
        val speed = prefs.getInt("speed", 420).coerceAtLeast(150)
        val spring = OvershootInterpolator(prefs.getInt("bounce", 10) / 10f)
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = speed.toLong()
            addUpdateListener {
                val t = it.animatedFraction
                val f = spring.getInterpolation(t)
                shapeW = fromW + (target.w - fromW) * f
                shapeH = fromH + (target.h - fromH) * f
                if (changed) fade = ((t - .3f) / .7f).coerceIn(0f, 1f)
                view.invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    fade = 1f
                    if (!cancelled) handler.post {
                        if (animator?.isRunning != true) place(scene.w, scene.h)
                    }
                }
            })
            start()
        }
    }

    private fun place(w: Int, h: Int) {
        val gone = prefs.getBoolean("hideLand", false) &&
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        view.visibility = if (gone) View.GONE else View.VISIBLE
        val big = scene.stage == Stage.CARD
        val side = if (scene.second != null) (scene.h + dp(8)) * 2 else 0
        val room = if (on("shadow")) dp(prefs.getInt("shadowSize", 14)) else 0
        val winW = if (big) screenW else w + side + dp(24) + room * 2
        val winH = h + dp(14) + room
        val cam = camRect()
        val x = if (drop) {
            if (big) 0 else (cam?.centerX()?.minus(screenW / 2) ?: 0) +
                dp(prefs.getInt("dropX", 50) - 50)
        } else {
            if (big || scene.stage == Stage.BANNER) 0 else dp(prefs.getInt("x", 150) - 150)
        }
        val y = if (drop) 0 else dp(prefs.getInt("y", 6))
        if (params.width == winW && params.height == winH &&
            params.x == x && params.y == y) return
        params.width = winW
        params.height = winH
        params.x = x
        params.y = y
        // A fresh window avoids Android's sideways resize animation
        wm.removeViewImmediate(view)
        wm.addView(view, params)
    }

    private fun showBanner(kind: String) {
        if (unlocking || card != null) {
            update()
            return
        }
        banner = kind
        handler.removeCallbacks(closeBanner)
        handler.postDelayed(closeBanner,
            when (kind) {
                "volume" -> 1500L
                "battery" -> 5000L
                else -> prefs.getInt("seconds", 4) * 1000L
            })
        update()
    }

    fun openCard(kind: String, time: Long = 7000) {
        card = kind
        banner = null
        handler.removeCallbacks(closeBanner)
        keepCard(time)
        update()
    }

    fun keepCard(time: Long = 7000) {
        handler.removeCallbacks(closeCard)
        if (time > 0) handler.postDelayed(closeCard, time)
    }

    fun holdCard() = handler.removeCallbacks(closeCard)

    fun collapse() {
        handler.removeCallbacks(closeCard)
        card = null
        update()
    }

    private fun showUnlock() {
        if (!on("f_unlock")) {
            update()
            return
        }
        unlocking = true
        card = null
        banner = null
        unlockStart = SystemClock.uptimeMillis()
        handler.removeCallbacks(closeUnlock)
        handler.postDelayed(closeUnlock, 1900)
        update()
    }

    // ---------- Gestures ----------

    fun tap() {
        when (scene.stage) {
            Stage.CARD -> collapse()
            Stage.UNLOCK -> {}
            Stage.BANNER -> when (scene.kind) {
                "battery" -> openCard("battery")
                "note" -> openCard("note")
                else -> view.bubble()
            }
            Stage.COMPACT ->
                if (scene.kind == "lock") view.bubble()
                else if (prefs.getBoolean("tapOpens", false)) openApp(scene.kind)
                else openCard(scene.kind)
            Stage.IDLE -> {
                hidden.clear()
                view.bubble()
                update()
            }
        }
    }

    fun longPress() {
        when (scene.stage) {
            Stage.IDLE -> toggleTorch()
            Stage.COMPACT -> if (scene.kind != "lock") openCard(scene.kind)
            Stage.BANNER -> tap()
            else -> {}
        }
    }

    fun swipeSide() {
        if (scene.stage == Stage.BANNER) {
            banner = null
        } else if (scene.stage == Stage.COMPACT) {
            val second = activities().getOrNull(1)
            if (second != null) focus = second else hidden.add(scene.kind)
        }
        update()
    }

    fun swipeDown() {
        val small = scene.stage == Stage.IDLE || scene.stage == Stage.COMPACT
        if (!small || scene.kind == "lock") return
        if (scene.kind == "timer") openCard("timer")
        else if (on("f_timer")) openCard("timerset", 15000)
    }

    fun swipeUp() {
        if (scene.stage == Stage.CARD) collapse()
        else if (scene.stage == Stage.BANNER) {
            banner = null
            update()
        }
    }

    fun send(intent: PendingIntent?) {
        if (intent == null) return
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                intent.send(this, 0, null, null, null, null, options.toBundle())
            } else intent.send()
        }
    }

    private fun openApp(kind: String) {
        when (kind) {
            "music" -> controller?.packageName
                ?.let { packageManager.getLaunchIntentForPackage(it) }
                ?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "call" -> send(call?.open)
            "live" -> send(liveNote?.open)
            else -> openCard(kind)
        }
    }

    fun soundSettings() {
        startActivity(Intent(Settings.ACTION_SOUND_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        collapse()
    }

    // ---------- Battery, screen, sound ----------

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val wasCharging = charging
            val wasLow = low
            val wasFull = full
            charging = plugged
            percent = level * 100 / scale
            full = plugged &&
                (status == BatteryManager.BATTERY_STATUS_FULL || percent >= 100)
            val news = (charging && !wasCharging) || (low && !wasLow) || (full && !wasFull)
            if (news && on("f_charge")) showBanner("battery")
            else {
                if (wasCharging && !charging && banner == "battery") banner = null
                update()
            }
        }
    }

    private val system = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            when (intent.action) {
                Intent.ACTION_SCREEN_ON -> { locked = keyguard.isKeyguardLocked; update() }
                Intent.ACTION_SCREEN_OFF -> {
                    handler.removeCallbacks(closeUnlock)
                    unlocking = false
                    locked = false
                    card = null
                    banner = null
                    update()
                }
                Intent.ACTION_USER_PRESENT -> { locked = false; showUnlock() }
                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    if (audio.ringerMode != ringer) {
                        ringer = audio.ringerMode
                        if (on("f_ring")) showBanner("silent")
                    }
                }
                else -> {
                    val stream = intent.getIntExtra(
                        "android.media.EXTRA_VOLUME_STREAM_TYPE", -1)
                    val now = intent.getIntExtra(
                        "android.media.EXTRA_VOLUME_STREAM_VALUE", -1)
                    val before = intent.getIntExtra(
                        "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", -1)
                    if (stream == AudioManager.STREAM_MUSIC && now != before && on("f_volume")) {
                        volume = now.toFloat() / audio.getStreamMaxVolume(stream)
                        showBanner("volume")
                    }
                }
            }
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        private var started = false
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) {
            val found = added.firstOrNull {
                it.isSink && (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET)
            }
            // The first call only lists what is already connected
            if (started && found != null && on("f_device")) {
                device = found.productName.toString()
                showBanner("device")
            }
            started = true
        }
    }

    // ---------- Flashlight ----------

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId != flashId || torchOn == enabled) return
            torchOn = enabled
            if (enabled) hidden.remove("torch")
            else if (banner == "torch") banner = null
            update()
        }
    }

    fun toggleTorch() {
        val id = flashId ?: return
        if (!on("f_torch")) {
            view.bubble()
            return
        }
        val turnOn = !torchOn
        if (runCatching { camera.setTorchMode(id, turnOn) }.isFailure) return
        torchOn = turnOn
        torchLevel = 1f
        hidden.remove("torch")
        view.bubble()
        if (turnOn) showBanner("torch") else { banner = null; update() }
    }

    fun setTorch(level: Float) {
        val id = flashId ?: return
        torchLevel = level.coerceIn(0f, 1f)
        torchOn = torchLevel > 0f
        runCatching {
            if (!torchOn) camera.setTorchMode(id, false)
            else if (Build.VERSION.SDK_INT >= 33 && maxTorch > 1) {
                val strength = Math.ceil((torchLevel * maxTorch).toDouble()).toInt()
                camera.turnOnTorchWithStrengthLevel(id, strength.coerceIn(1, maxTorch))
            } else camera.setTorchMode(id, true)
        }
    }

    // ---------- Music ----------

    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = readMusic()
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            hidden.remove("music")
            readMusic()
        }
        override fun onSessionDestroyed() = pick(null)
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }

    fun listenerReady() {
        handler.post {
            connectMusic()
            MusicListener.live?.let { service ->
                runCatching { service.activeNotifications.forEach { onNote(it, false) } }
            }
        }
    }

    private fun connectMusic() {
        try {
            val name = ComponentName(this, MusicListener::class.java)
            sessions.removeOnActiveSessionsChangedListener(sessionsListener)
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
        readMusic()
    }

    private fun readMusic() {
        val now = controller?.playbackState?.state == PlaybackState.STATE_PLAYING
        if (playing && !now) {
            pausedAt = SystemClock.elapsedRealtime()
            handler.postDelayed({ update() }, 61_000)
        }
        if (now && !playing) hidden.remove("music")
        playing = now
        update()
    }

    fun song() = controller?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
    fun artist() = controller?.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
    fun cover(): Bitmap? {
        val data = controller?.metadata ?: return null
        return data.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: data.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: data.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
    }

    fun length() = controller?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

    fun position(): Long {
        val state = controller?.playbackState ?: return 0L
        var at = state.position
        if (playing) {
            val passed = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
            at += (passed * state.playbackSpeed).toLong()
        }
        val end = length()
        return at.coerceIn(0L, if (end > 0) end else Long.MAX_VALUE)
    }

    // ---------- Timer ----------

    fun startTimer(ms: Long) {
        timerTotal = ms
        timerLeft = 0
        timerEnd = System.currentTimeMillis() + ms
        card = null
        hidden.remove("timer")
        focus = "timer"
        saveTimer()
        handler.removeCallbacks(timerFinished)
        handler.postDelayed(timerFinished, ms)
        update()
    }

    fun pauseTimer() {
        if (timerEnd > 0) {
            timerLeft = remaining()
            timerEnd = 0
            handler.removeCallbacks(timerFinished)
        } else if (timerLeft > 0) {
            timerEnd = System.currentTimeMillis() + timerLeft
            handler.postDelayed(timerFinished, timerLeft)
            timerLeft = 0
        }
        saveTimer()
        keepCard()
        update()
    }

    fun cancelTimer() {
        timerEnd = 0
        timerLeft = 0
        handler.removeCallbacks(timerFinished)
        saveTimer()
        collapse()
    }

    fun remaining() =
        if (timerEnd > 0) (timerEnd - System.currentTimeMillis()).coerceAtLeast(0) else timerLeft

    private fun saveTimer() {
        prefs.edit().putLong("timerEnd", timerEnd).putLong("timerLeft", timerLeft)
            .putLong("timerTotal", timerTotal).apply()
    }

    private fun restoreTimer() {
        timerEnd = prefs.getLong("timerEnd", 0)
        timerLeft = prefs.getLong("timerLeft", 0)
        timerTotal = prefs.getLong("timerTotal", 0)
        if (timerEnd > 0) handler.postDelayed(timerFinished, remaining())
    }

    private fun finishTimer() {
        timerEnd = 0
        timerLeft = 0
        saveTimer()
        ringtone = RingtoneManager.getRingtone(this,
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM))
        ringtone?.play()
        openCard("done", 0)
        handler.postDelayed(stopRing, 30_000)
    }

    fun dismissDone() {
        handler.removeCallbacks(stopRing)
        ringtone?.stop()
        if (card == "done") collapse()
    }

    // ---------- Calls, alerts, live progress ----------

    fun onNote(sbn: StatusBarNotification, fresh: Boolean) {
        handler.post {
            val n = sbn.notification
            if (sbn.packageName == packageName) return@post
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return@post
            val extras = n.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
            val app = runCatching {
                packageManager.getApplicationLabel(
                    packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
            }.getOrDefault("App")
            val icon = runCatching {
                (n.getLargeIcon() ?: n.smallIcon)?.loadDrawable(this)
            }.getOrNull()
            val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
            val progress = if (max > 0)
                extras.getInt(Notification.EXTRA_PROGRESS, 0).toFloat() / max else -1f
            val note = Note(sbn.key, app, title, text, icon, n.contentIntent,
                n.actions?.toList() ?: emptyList(), progress, n.`when`)
            val ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0
            when {
                n.category == Notification.CATEGORY_CALL -> {
                    val isNew = call?.key != note.key
                    call = note
                    hidden.remove("call")
                    if (isNew && on("f_call")) openCard("call", 30000) else update()
                }
                n.category == Notification.CATEGORY_TRANSPORT -> {}
                ongoing && (max > 0 || n.category == Notification.CATEGORY_NAVIGATION) -> {
                    liveNote = note
                    update()
                }
                !ongoing && fresh && on("f_notif") && title.isNotEmpty() &&
                    (n.flags and Notification.FLAG_ONLY_ALERT_ONCE == 0 ||
                        alert?.key != note.key) -> {
                    alert = note
                    showBanner("note")
                }
                else -> {}
            }
        }
    }

    fun onNoteRemoved(key: String) {
        handler.post {
            if (call?.key == key) {
                call = null
                if (card == "call") card = null
            }
            if (liveNote?.key == key) {
                liveNote = null
                if (card == "live") card = null
            }
            update()
        }
    }
}
