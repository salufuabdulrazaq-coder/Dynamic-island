package com.example.island

import android.content.Context
import android.content.SharedPreferences
import android.graphics.*
import android.view.MotionEvent
import android.view.View

val GREEN = Color.rgb(48, 209, 88)

// A view that shows one of the drawn icons
class IconView(context: Context, private val kind: String, private val ink: Int) :
    View(context) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onDraw(c: Canvas) {
        drawIcon(c, p, path, kind, width / 2f, height / 2f,
            minOf(width, height).toFloat(), ink)
    }
}

// Wide green switch
class ToggleView(context: Context, private var on: Boolean, private val change: (Boolean) -> Unit) :
    View(context) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setOnClickListener {
            on = !on
            invalidate()
            change(on)
        }
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val w = width.toFloat()
        p.color = if (on) GREEN else Color.rgb(209, 209, 214)
        c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)
        val gap = h * .07f
        val thumb = w * .62f
        val x = if (on) w - thumb - gap else gap
        p.color = Color.WHITE
        c.drawRoundRect(x, gap, x + thumb, h - gap, h / 2, h / 2, p)
    }
}

// Thin green track with a white pill handle
class SliderView(
    context: Context, private val low: Int, private val high: Int, start: Int,
    private val change: (Int) -> Unit
) : View(context) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var value = start.coerceIn(low, high)

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val half = 20f * d
        val y = height / 2f
        val part = (value - low).toFloat() / (high - low)
        val x = half + (width - half * 2) * part
        p.color = Color.rgb(228, 228, 231)
        c.drawRoundRect(0f, y - 3f * d, width.toFloat(), y + 3f * d, 3f * d, 3f * d, p)
        p.color = GREEN
        c.drawRoundRect(0f, y - 3f * d, x, y + 3f * d, 3f * d, 3f * d, p)
        p.color = Color.argb(30, 0, 0, 0)
        c.drawRoundRect(x - half - d, y - 12f * d, x + half + d, y + 15f * d, 14f * d, 14f * d, p)
        p.color = Color.WHITE
        c.drawRoundRect(x - half, y - 13f * d, x + half, y + 13f * d, 13f * d, 13f * d, p)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val half = 20f * resources.displayMetrics.density
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                // Stop the page scrolling while the handle is being dragged
                parent?.requestDisallowInterceptTouchEvent(true)
                val part = ((e.x - half) / (width - half * 2)).coerceIn(0f, 1f)
                val next = low + Math.round(part * (high - low))
                if (next != value) {
                    value = next
                    invalidate()
                    change(next)
                }
            }
        }
        return true
    }
}

// Live preview of the island. kind picks the activity, state picks its size.
class PreviewView(
    context: Context, private val prefs: SharedPreferences,
    var kind: String = "music", private val scene: Boolean = false
) : View(context) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val shadow = SoftShadow()
    var state = 1

    var onState: (String) -> Unit = {}

    fun name() = listOf("Idle", "Compact", "Expanded")[state]

    fun show(next: Int) {
        state = next
        onState(name())
        invalidate()
    }

    private fun text(
        c: Canvas, value: String, x: Float, y: Float, size: Float, color: Int,
        bold: Boolean = false, right: Boolean = false
    ) {
        p.style = Paint.Style.FILL
        p.color = color
        p.textSize = size * resources.displayMetrics.density
        p.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
        p.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        c.drawText(value, x, y, p)
    }

    private fun tile(c: Canvas, x: Float, y: Float, size: Float, fill: Int, icon: String) {
        p.style = Paint.Style.FILL
        p.color = fill
        c.drawRoundRect(x, y, x + size, y + size, size * .28f, size * .28f, p)
        drawIcon(c, p, path, icon, x + size / 2, y + size / 2, size * .66f, Color.WHITE)
    }

    private fun bar(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
        p.style = Paint.Style.FILL
        p.color = color
        c.drawRoundRect(x, y, x + w, y + h, h / 2, h / 2, p)
    }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val notch = prefs.getBoolean("drop", false)
        val baseW = prefs.getInt("width", 120).coerceAtLeast(60) * d
        val baseH = prefs.getInt("height", 34).coerceAtLeast(20) * d
        val alert = kind == "note" || kind == "net"
        val w = minOf(width - 24 * d, when (state) {
            0 -> baseW
            1 -> maxOf(baseW, (if (alert) 300 else 196) * d)
            else -> 300 * d
        })
        val h = if (state == 2) 120 * d else if (state == 1 && kind == "note") 60 * d else baseH
        val top = if (notch) 14 * d else 22 * d
        val left = (width - w) / 2
        val box = RectF(left, top, left + w, top + h)

        // A small home screen behind the island on the activity pages
        if (scene) {
            drawDigits(c, p, "10:00", 22 * d, top + h + 30 * d, 11 * d, Color.WHITE)
            for (i in 0..3) {
                val tall = (4 + i * 2.5f) * d
                bar(c, width - 76 * d + i * 5 * d, top + h + 36 * d - tall, 3 * d, tall,
                    Color.WHITE)
            }
            bar(c, width - 48 * d, top + h + 25 * d, 24 * d, 11 * d, Color.WHITE)
        }

        val small = state != 2
        outline(path, box, notch, small, d)
        if (prefs.getBoolean("shadow", true) &&
            (state != 0 || prefs.getBoolean("shadowIdle", true))) {
            shadow.draw(c, path, box, prefs.getInt("shadowI", 65),
                prefs.getInt("shadowS", 100), d,
                (if (notch) 2 else 0) + (if (small) 1 else 0))
        }
        p.style = Paint.Style.FILL
        p.color = Color.BLACK
        p.alpha = prefs.getInt("opacity", 100) * 255 / 100
        if (notch) c.drawRect(left - 26 * d, top - 1.5f * d, left + w + 26 * d, top, p)
        c.drawPath(path, p)
        val accent = prefs.getInt("accent", Color.rgb(100, 210, 255))
        if (prefs.getBoolean("glow", false) || (alert && state == 1)) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = d
            p.color = accent
            c.drawPath(path, p)
        }
        if (state == 0) return

        val green = Color.rgb(48, 209, 88)
        val orange = Color.rgb(255, 159, 10)
        val grey = Color.rgb(142, 142, 147)
        val (icon, fill) = when (kind) {
            "charge" -> "bolt" to green
            "call" -> "phone" to green
            "timer" -> "timer" to orange
            "torch" -> "torch" to Color.rgb(110, 100, 160)
            "note" -> "bell" to Color.rgb(0, 122, 255)
            "net" -> "network" to orange
            "unlock" -> "lock" to Color.rgb(60, 60, 67)
            "volume" -> "volume" to Color.rgb(60, 60, 67)
            "ring" -> "bell" to Color.rgb(255, 69, 58)
            "device" -> "headphones" to Color.rgb(60, 60, 67)
            "live" -> "live" to Color.rgb(0, 122, 255)
            else -> "music" to Color.rgb(225, 45, 85)
        }
        val title = when (kind) {
            "charge" -> "Charging"
            "call" -> "Caller name"
            "timer" -> "Timer"
            "torch" -> "Flashlight"
            "note" -> "Sarah"
            "net" -> "No Internet Connection"
            "unlock" -> "Unlocked"
            "volume" -> "Volume"
            "ring" -> "Silent"
            "device" -> "My Headphones"
            "live" -> "Download"
            else -> "Song title"
        }
        val about = when (kind) {
            "charge" -> "Power connected"
            "call" -> "1:26"
            "timer" -> "4:59 left"
            "note" -> "Hello from the island!"
            "net" -> "Turn on mobile data or Wi-Fi."
            "music" -> "Artist"
            else -> "On"
        }
        if (state == 2 || (state == 1 && kind == "note")) {
            val size = if (state == 2) 48 * d else 40 * d
            val x = left + 14 * d
            val y = if (state == 2) top + 16 * d else top + (h - size) / 2
            tile(c, x, y, size, fill, icon)
            text(c, title, x + size + 12 * d, y + size / 2 - 3 * d, 14f, Color.WHITE, true)
            text(c, about, x + size + 12 * d, y + size / 2 + 15 * d, 12.5f, grey)
            if (state != 2) return
            val by = top + 92 * d
            if (kind == "call" || kind == "net") {
                val red = Color.rgb(255, 69, 58)
                bar(c, x, by - 12 * d, w / 2 - 20 * d, 30 * d,
                    if (kind == "call") red else Color.rgb(44, 44, 46))
                bar(c, left + w / 2 + 6 * d, by - 12 * d, w / 2 - 20 * d, 30 * d,
                    if (kind == "call") green else Color.rgb(12, 40, 74))
            } else {
                bar(c, x, by, w - 28 * d, 5 * d, Color.rgb(60, 60, 67))
                bar(c, x, by, w * .4f, 5 * d, if (kind == "music") Color.WHITE else fill)
            }
            return
        }
        val size = h - 10 * d
        val mid = top + h / 2
        tile(c, left + 10 * d, mid - size / 2, size, fill, icon)
        val right = left + w - 12 * d
        when (kind) {
            "music", "call" -> listOf(4f, 11f, 18f, 13f, 16f, 6f).forEachIndexed { i, tall ->
                bar(c, right - 22 * d + i * 4 * d, mid - tall * d / 2, 2 * d, tall * d,
                    if (kind == "call") green else accent)
            }
            "charge" -> text(c, "88%", right, mid + 5 * d, 14f, green, true, true)
            "timer" -> text(c, "4:59", right, mid + 5 * d, 14f, orange, true, true)
            "net" -> text(c, "Off", right, mid + 5 * d, 14f, orange, true, true)
            else -> text(c, title, right, mid + 5 * d, 13f, Color.WHITE, true, true)
        }
    }
}
