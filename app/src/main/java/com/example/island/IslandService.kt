package com.example.island

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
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
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.*
import android.provider.Settings
import android.service.notification.StatusBarNotification
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.view.animation.OvershootInterpolator
import android.widget.Toast

enum class Stage { IDLE, COMPACT, BANNER, CARD, UNLOCK }

data class Scene(val stage: Stage, val kind: String, val w: Int, val h: Int, val second: String?)

class Note(
    val key: String, val app: String, val title: String, val text: String,
    val icon: Drawable?, val open: PendingIntent?,
    val actions: List<Notification.Action>, val progress: Float, val since: Long,
    val badge: Drawable? = null
)

class IslandService : AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    companion object {
        const val DEFAULT_EMOJIS = "👍 ❤️ 😂 😮 😢 🙏"
        var instance: IslandService? = null
    }

    lateinit var prefs: SharedPreferences
    private lateinit var wm: WindowManager
    private lateinit var camera: CameraManager
    private lateinit var audio: AudioManager
    private lateinit var sessions: MediaSessionManager
    private lateinit var view: IslandView
    private lateinit var panel: Panel
    private var lastTap = 0L
    private var repliedKey = ""
    private var repliedAt = 0L
    private lateinit var params: WindowManager.LayoutParams
    val handler = Handler(Looper.getMainLooper())

    var scene = Scene(Stage.IDLE, "", 0, 0, null)
    private var statusBar: StatusBarView? = null
    private var shadow: ShadowView? = null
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

    var netName = ""
    var netOnline = true
    private var netKnown = false
    private var netKind = ""
    private lateinit var network: ConnectivityManager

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
        network = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        view = IslandView(this)
        panel = Panel(this)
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
        netKind = currentNetwork()
        runCatching { network.registerDefaultNetworkCallback(networkCallback, handler) }
        handler.postDelayed({ netKnown = true }, 2000)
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
            panel.close()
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
            runCatching { network.unregisterNetworkCallback(networkCallback) }
            camera.unregisterTorchCallback(torchCallback)
            audio.unregisterAudioDeviceCallback(deviceCallback)
            statusBar?.let { wm.removeView(it) }
            statusBar = null
            shadow?.let { wm.removeView(it) }
            shadow = null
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
            "ai" -> panel.assistant()
            "net" -> {
                netName = "Mobile data"
                netOnline = false
                openCard("net", 5000)
            }
            "note" -> {
                alert = Note("test", "Dynamic Island", "Hello!",
                    "This is a test alert. Tap to open it, swipe sideways to remove it.",
                    null, null, emptyList(), -1f, 0L)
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
                "call", "net" -> 140
                "note" -> if (locked) 112 else 214
                "battery", "live" -> 112
                else -> 84
            }
            return Scene(Stage.CARD, open, w, dp(h) + topInset(), null)
        }
        val news = banner
        if (news != null) {
            // Only long messages need a second row under the camera
            val h = when {
                news == "note" -> if (drop) bh + dp(56) else maxOf(bh, dp(64))
                news == "device" && drop -> bh + dp(36)
                else -> maxOf(bh, dp(40))
            }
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
        syncLayers()
        val next = decide()
        val old = scene
        scene = next
        statusBar?.show(next.stage != Stage.CARD && next.stage != Stage.BANNER)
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

    // Bottom to top: status bar, shadow, island. The first two ignore touches.
    private fun syncLayers() {
        val portrait =
            resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
        val wantBar = prefs.getBoolean("sbOn", false) && portrait
        val wantShadow = on("shadow")
        var changed = false
        val bar = statusBar
        if (!wantBar && bar != null) {
            wm.removeView(bar)
            statusBar = null
        }
        val old = shadow
        val stale = old != null && (!wantShadow || old.tag != screenW ||
            (wantBar && statusBar == null))
        if (old != null && stale) {
            wm.removeViewImmediate(old)
            shadow = null
        }
        if (wantBar && statusBar == null) {
            val id = resources.getIdentifier("status_bar_height", "dimen", "android")
            val height = if (id > 0) resources.getDimensionPixelSize(id) else dp(32)
            val fresh = StatusBarView(this)
            wm.addView(fresh, layer(height))
            statusBar = fresh
            changed = true
        }
        if (wantShadow && shadow == null) {
            val fresh = ShadowView(this)
            fresh.tag = screenW
            wm.addView(fresh, layer(dp(480)))
            shadow = fresh
            changed = true
        }
        // Add the island again so it stays on top
        if (changed) {
            wm.removeViewImmediate(view)
            wm.addView(view, params)
        }
    }

    private fun layer(height: Int): WindowManager.LayoutParams {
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
        return layout
    }

    fun syncShadow() {
        shadow?.follow(params.x, params.y)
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
        view.visibility = if (gone || panel.isOpen) View.GONE else View.VISIBLE
        shadow?.visibility = view.visibility
        val big = scene.stage == Stage.CARD
        val side = if (scene.second != null) (scene.h + dp(8)) * 2 else 0
        val winW = if (big) screenW else w + side + dp(24)
        val winH = h + dp(14)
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
        // A call or a finished timer is more urgent than typing
        if ((kind == "call" || kind == "done") && panel.isOpen) panel.close()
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
                "note" -> openCard("note", 12000)
                "net" -> openCard("net", 5000)
                else -> view.bubble()
            }
            Stage.COMPACT ->
                if (scene.kind == "lock") view.bubble()
                else if (prefs.getBoolean("tapOpens", false)) openApp(scene.kind)
                else openCard(scene.kind)
            Stage.IDLE -> {
                // Two quick taps on the resting island open the assistant
                val now = SystemClock.uptimeMillis()
                if (now - lastTap < 350 && on("f_ai")) {
                    lastTap = 0
                    panel.assistant()
                } else {
                    lastTap = now
                    hidden.clear()
                    view.bubble()
                    update()
                }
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

    fun swipeSide(dx: Float = 1f) {
        if (scene.kind == "note" &&
            (scene.stage == Stage.BANNER || scene.stage == Stage.CARD)) {
            removeAlert(dx)
            return
        }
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

    // ---------- Notification actions ----------

    // Slide the message off, then remove it from the phone's notifications too
    private fun removeAlert(dx: Float) {
        val note = alert ?: return
        val away = view.width.toFloat()
        view.animate().translationX(if (dx < 0) -away else away).alpha(0f)
            .setDuration(180).start()
        handler.postDelayed({
            view.animate().cancel()
            view.translationX = 0f
            view.alpha = 1f
            MusicListener.live?.let { runCatching { it.cancelNotification(note.key) } }
            if (alert === note) {
                alert = null
                if (card == "note") card = null
                if (banner == "note") banner = null
            }
            update()
        }, 190)
    }

    private fun replyAction(note: Note) = note.actions.firstOrNull { action ->
        action.remoteInputs?.any { it.allowFreeFormInput } == true
    }

    fun canReply(note: Note) = replyAction(note) != null

    fun reply(note: Note, words: String): Boolean {
        val action = replyAction(note) ?: return false
        val inputs = action.remoteInputs ?: return false
        val data = Bundle()
        inputs.forEach {
            if (it.allowFreeFormInput) data.putCharSequence(it.resultKey, words)
        }
        val intent = Intent()
        RemoteInput.addResultsToIntent(inputs, intent, data)
        // The app updates its notification after a reply; do not pop it up again
        repliedKey = note.key
        repliedAt = SystemClock.elapsedRealtime()
        return runCatching { action.actionIntent.send(this, 0, intent) }.isSuccess
    }

    fun quickReply(note: Note, emoji: String) {
        val sent = reply(note, emoji)
        Toast.makeText(this, if (sent) "Sent $emoji" else "Could not send it",
            Toast.LENGTH_SHORT).show()
        if (sent) collapse()
    }

    fun typeReply(note: Note) {
        collapse()
        panel.reply(note)
    }

    fun emojis(): List<String> {
        val saved = prefs.getString("emojis", "").orEmpty().trim()
        val text = saved.ifEmpty { DEFAULT_EMOJIS }
        return text.split(Regex("\\s+")).take(6)
    }

    fun setVolume(percent: Int) {
        val top = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC,
            top * percent.coerceIn(0, 100) / 100, 0)
    }

    // Everything in the shade now, for the assistant when you ask about it
    fun currentNotes(): List<Note> {
        val service = MusicListener.live ?: return emptyList()
        return runCatching {
            service.activeNotifications
                .filter {
                    it.packageName != packageName &&
                        it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0
                }
                .sortedByDescending { it.postTime }
                .map { readNote(it) }
                .filter { it.title.isNotEmpty() }
        }.getOrDefault(emptyList())
    }

    fun panelChanged() {
        if (!ready) return
        if (panel.isOpen) {
            card = null
            banner = null
            view.visibility = View.GONE
            shadow?.visibility = View.GONE
        } else {
            view.visibility = View.VISIBLE
            shadow?.visibility = View.VISIBLE
        }
        update()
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
                    panel.close()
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

    // ---------- Network ----------

    private fun currentNetwork(): String {
        val info = network.getNetworkCapabilities(network.activeNetwork) ?: return ""
        return when {
            info.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            info.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            else -> netKind
        }
    }

    // Wait a moment so that switching between Wi-Fi and data is not reported as offline
    private val checkNetwork = Runnable {
        val now = runCatching { currentNetwork() }.getOrDefault(netKind)
        if (now != netKind) {
            netKind = now
            netOnline = now.isNotEmpty()
            netName = if (netOnline) now else "Internet"
            if (netKnown && on("f_net")) {
                if (netOnline) {
                    if (card == "net") card = null
                    showBanner("net")
                } else if (card == null && !unlocking) openCard("net", 5000)
            } else update()
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = recheck()
        override fun onLost(network: Network) = recheck()
        override fun onCapabilitiesChanged(
            network: Network, networkCapabilities: NetworkCapabilities
        ) = recheck()
    }

    private fun recheck() {
        handler.removeCallbacks(checkNetwork)
        handler.postDelayed(checkNetwork, 1500)
    }

    fun networkSettings() {
        startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        collapse()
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

    private fun readNote(sbn: StatusBarNotification): Note {
        val n = sbn.notification
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val app = runCatching {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
        }.getOrDefault("App")
        val appIcon = runCatching {
            packageManager.getApplicationIcon(sbn.packageName)
        }.getOrNull()
        val large = runCatching { n.getLargeIcon()?.loadDrawable(this) }.getOrNull()
        val icon = large ?: appIcon
        val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val progress = if (max > 0)
            extras.getInt(Notification.EXTRA_PROGRESS, 0).toFloat() / max else -1f
        return Note(sbn.key, app, title, text, icon, n.contentIntent,
            n.actions?.toList() ?: emptyList(), progress, n.`when`,
            if (large != null) appIcon else null)
    }

    fun onNote(sbn: StatusBarNotification, fresh: Boolean) {
        handler.post {
            val n = sbn.notification
            if (sbn.packageName == packageName) return@post
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return@post
            val note = readNote(sbn)
            val title = note.title
            val max = n.extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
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
                    !(note.key == repliedKey &&
                        SystemClock.elapsedRealtime() - repliedAt < 5000) &&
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
