package com.example.island

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telephony.TelephonyManager
import android.text.format.DateFormat
import android.view.View

// A replacement status bar drawn behind the island
class StatusBarView(private val s: IslandService) : View(s) {

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private var shown = 1f
    private var wanted = 1f
    private var fader: ValueAnimator? = null

    // Icons fade away while the island is expanded and come back afterwards
    fun show(visible: Boolean) {
        val target = if (visible) 1f else 0f
        if (target == wanted) return
        wanted = target
        fader?.cancel()
        fader = ValueAnimator.ofFloat(shown, target).apply {
            duration = 260L
            addUpdateListener {
                shown = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun d(v: Float) = v * resources.displayMetrics.density

    private fun paint(color: Int, alpha: Int = 255): Paint {
        p.color = color
        p.alpha = (alpha * shown).toInt()
        p.style = Paint.Style.FILL
        p.typeface = Typeface.DEFAULT_BOLD
        return p
    }

    override fun onDraw(c: Canvas) {
        val dark = s.prefs.getBoolean("sbDark", false)
        val ink = if (dark) Color.BLACK else Color.WHITE
        // Stay solid while the phone's own icons are still there, to avoid doubles
        if (s.prefs.getBoolean("sbSolid", false) ||
            !s.prefs.getBoolean("iconsHidden", false)) {
            c.drawColor(if (dark) Color.WHITE else Color.BLACK)
        }
        postInvalidateDelayed(2000)
        if (shown <= 0f) return

        val y = height / 2f
        val side = d(s.prefs.getInt("sbPad", 22).toFloat())
        var islandRight = width / 2f + s.scene.w / 2f
        if (s.scene.second != null) islandRight += s.scene.h + d(8f)

        val carrier = (s.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager)
        val clock = if (s.locked) {
            carrier.networkOperatorName ?: ""
        } else {
            val format = if (DateFormat.is24HourFormat(s)) "HH:mm" else "h:mm"
            DateFormat.format(format, System.currentTimeMillis()).toString()
        }
        if (s.locked) {
            val text = paint(ink)
            text.textSize = d(14f)
            text.textAlign = Paint.Align.LEFT
            c.drawText(clock, side, y + d(5f), text)
        } else {
            drawDigits(c, p, clock, side, y, d(12f), ink, (255 * shown).toInt())
        }

        var right = width - side
        right = battery(c, right, y, ink) - d(6f)
        if (right - d(20f) < islandRight) return

        val airplane = Settings.Global.getInt(
            s.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        val bars = wifiBars()
        if (bars > 0) right = wifi(c, right, y, ink, bars) - d(6f)
        if (right - d(20f) < islandRight) return

        if (airplane) {
            icon(c, "airplane", right - d(8f), y, d(16f), ink)
            right -= d(20f)
        } else {
            val level = signalLevel(carrier)
            if (level >= 0) right = signal(c, right, y, ink, level) - d(6f)
        }
        if (right - d(16f) < islandRight) return
        if (s.ringer != AudioManager.RINGER_MODE_NORMAL) {
            val kind =
                if (s.ringer == AudioManager.RINGER_MODE_SILENT) "bellOff" else "vibrate"
            icon(c, kind, right - d(7f), y, d(15f), ink)
        }
    }

    private fun icon(c: Canvas, kind: String, x: Float, y: Float, size: Float, ink: Int) {
        val faded = Color.argb((255 * shown).toInt(), Color.red(ink), Color.green(ink),
            Color.blue(ink))
        drawIcon(c, p, path, kind, x, y, size, faded)
    }

    // Solid rounded battery: filled part on a faded body, no outline
    private fun battery(c: Canvas, right: Float, y: Float, ink: Int): Float {
        val saver = (s.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .isPowerSaveMode
        val color = when {
            s.charging -> Color.rgb(48, 209, 88)
            s.low -> Color.rgb(255, 69, 58)
            saver -> Color.rgb(255, 204, 0)
            else -> ink
        }
        val body = RectF(right - d(28f), y - d(7f), right - d(3f), y + d(7f))
        path.reset()
        path.addRoundRect(body, d(4.5f), d(4.5f), Path.Direction.CW)
        c.save()
        c.clipPath(path)
        c.drawRect(body.left, body.top, body.right, body.bottom, paint(ink, 90))
        c.drawRect(body.left, body.top, body.left + body.width() * s.percent / 100f,
            body.bottom, paint(color))
        c.restore()
        c.drawRoundRect(body.right + d(1f), y - d(2.5f), right, y + d(2.5f),
            d(1f), d(1f), paint(ink, 110))
        if (s.prefs.getBoolean("sbPct", true)) {
            val onColor = if (color == Color.WHITE || color == Color.rgb(255, 204, 0) ||
                color == Color.rgb(48, 209, 88)) Color.BLACK else Color.WHITE
            val number = "${s.percent}"
            val tall = d(8f)
            val bolt = if (s.charging) d(8f) else 0f
            val from = body.centerX() - (digitsWidth(number, tall) + bolt) / 2
            drawDigits(c, p, number, from, y, tall, onColor, (255 * shown).toInt())
            if (s.charging) {
                icon(c, "bolt", from + digitsWidth(number, tall) + d(5f), y, d(10f), onColor)
            }
        }
        return body.left
    }

    private fun wifiBars(): Int {
        return runCatching {
            val net = s.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val info = net.getNetworkCapabilities(net.activeNetwork)
            if (info == null || !info.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) 0
            else {
                val dbm = if (Build.VERSION.SDK_INT >= 29) info.signalStrength else -50
                if (dbm > -62 || dbm < -126) 3 else if (dbm > -74) 2 else 1
            }
        }.getOrDefault(0)
    }

    private fun wifi(c: Canvas, right: Float, y: Float, ink: Int, bars: Int): Float {
        val x = right - d(9f)
        val bottom = y + d(6f)
        val q = paint(ink)
        for (i in 0..2) {
            q.alpha = if (i < bars) 255 else 90
            val r = d(4.5f + i * 4f)
            val box = RectF(x - r, bottom - r, x + r, bottom + r)
            if (i == 0) c.drawArc(box, 225f, 90f, true, q)
            else {
                q.style = Paint.Style.STROKE
                q.strokeWidth = d(2.6f)
                q.strokeCap = Paint.Cap.ROUND
                c.drawArc(box, 228f, 84f, false, q)
            }
        }
        return x - d(9f)
    }

    private fun signalLevel(phone: TelephonyManager): Int {
        return runCatching {
            if (Build.VERSION.SDK_INT >= 28 &&
                phone.simState == TelephonyManager.SIM_STATE_READY) {
                phone.signalStrength?.level ?: -1
            } else -1
        }.getOrDefault(-1)
    }

    private fun signal(c: Canvas, right: Float, y: Float, ink: Int, level: Int): Float {
        val left = right - d(18f)
        for (i in 0..3) {
            val x = left + i * d(5f)
            val tall = d(5f + i * 2.6f)
            c.drawRoundRect(x, y + d(6f) - tall, x + d(3.2f), y + d(6f), d(1.2f), d(1.2f),
                paint(ink, if (i < level) 255 else 90))
        }
        return left
    }
}
