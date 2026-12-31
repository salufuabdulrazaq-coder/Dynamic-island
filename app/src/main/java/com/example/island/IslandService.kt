package com.example.island

import android.accessibilityservice.AccessibilityService
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*

class IslandService : AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    private lateinit var wm: WindowManager
    private lateinit var prefs: SharedPreferences
    private lateinit var camera: CameraManager
    private lateinit var island: LinearLayout
    private lateinit var label: TextView
    private lateinit var torchButton: Button
    private lateinit var params: WindowManager.LayoutParams
    private val handler = Handler(Looper.getMainLooper())
    private val collapseTask = Runnable { expanded = false; render() }
    private var flashId: String? = null
    private var expanded = false
    private var charging = false
    private var percent = 0
    private var torchOn = false
    private var ready = false

    private val battery = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            val justPlugged = plugged && !charging
            charging = plugged
            percent = level * 100 / scale
            if (justPlugged) {
                expand(3000)
                label.scaleX = 0.5f
                label.scaleY = 0.5f
                label.animate().scaleX(1f).scaleY(1f).setDuration(600).start()
            } else render()
        }
    }

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == flashId) {
                torchOn = enabled
                render()
            }
        }
    }

    override fun onServiceConnected() {
        if (ready) return
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        camera = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        prefs = getSharedPreferences("island", Context.MODE_PRIVATE)
        flashId = runCatching {
            camera.cameraIdList.firstOrNull {
                camera.getCameraCharacteristics(it)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        }.getOrNull()

        label = TextView(this).apply { setTextColor(Color.WHITE) }
        torchButton = Button(this).apply {
            setOnClickListener {
                flashId?.let { id -> runCatching { camera.setTorchMode(id, !torchOn) } }
                expand(5000)
            }
        }
        island = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = dp(40).toFloat()
            }
            addView(label, LinearLayout.LayoutParams(-2, -2))
            addView(torchButton, LinearLayout.LayoutParams(-2, -2))
            setOnClickListener {
                if (expanded) collapseTask.run() else expand(5000)
            }
        }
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
        wm.addView(island, params)
        ready = true
        render()
        prefs.registerOnSharedPreferenceChangeListener(this)
        registerReceiver(battery, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        camera.registerTorchCallback(torch, handler)
    }

    private fun expand(time: Long) {
        expanded = true
        handler.removeCallbacks(collapseTask)
        handler.postDelayed(collapseTask, time)
        render()
    }

    private fun render() {
        if (!ready) return
        params.width = dp(if (expanded) 280 else prefs.getInt("width", 120).coerceAtLeast(60))
        params.height = dp(if (expanded) 130 else prefs.getInt("height", 32).coerceAtLeast(20))
        params.x = dp(prefs.getInt("x", 150) - 150)
        params.y = dp(prefs.getInt("y", 6))
        label.text = when {
            charging -> if (expanded) "⚡ Charging $percent%" else "⚡$percent%"
            expanded -> "Battery $percent%"
            else -> ""
        }
        label.textSize = if (expanded) 16f else 11f
        torchButton.text = if (torchOn) "Torch OFF" else "Torch ON"
        torchButton.visibility = if (expanded && flashId != null) View.VISIBLE else View.GONE
        island.gravity =
            if (expanded) Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
        island.setPadding(dp(10), if (expanded) dp(16) else 0, dp(10), 0)
        wm.updateViewLayout(island, params)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onSharedPreferenceChanged(p: SharedPreferences?, key: String?) = render()
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        if (ready) {
            ready = false
            handler.removeCallbacks(collapseTask)
            prefs.unregisterOnSharedPreferenceChangeListener(this)
            unregisterReceiver(battery)
            camera.unregisterTorchCallback(torch)
            wm.removeView(island)
        }
        super.onDestroy()
    }
}