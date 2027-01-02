package com.example.island

import android.graphics.*
import android.graphics.drawable.Drawable
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator

// One view draws every island state and handles all touches
class IslandView(private val s: IslandService) : View(s) {

    private class Zone(val box: RectF, val drag: Boolean, val act: (Float, Float) -> Unit)

    private val zones = mutableListOf<Zone>()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val grey = Color.rgb(142, 142, 147)
    private val dark = Color.rgb(44, 44, 46)
    private val green = Color.rgb(48, 209, 88)
    private val red = Color.rgb(255, 69, 58)
    private val orange = Color.rgb(255, 159, 10)
    private val accent get() = s.prefs.getInt("accent", Color.rgb(100, 210, 255))
    private var alphaNow = 1f
    private var again = 0L

    private fun d(v: Float) = v * resources.displayMetrics.density

    // ---------- Drawing helpers ----------

    private fun paint(color: Int, stroke: Float = 0f): Paint {
        p.shader = null
        p.color = color
        p.alpha = (Color.alpha(color) * alphaNow).toInt()
        p.style = if (stroke > 0) Paint.Style.STROKE else Paint.Style.FILL
        p.strokeWidth = d(stroke)
        p.strokeCap = Paint.Cap.ROUND
        p.typeface = Typeface.DEFAULT
        return p
    }

    private fun text(
        c: Canvas, value: String, x: Float, y: Float, size: Float, color: Int,
        bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT, max: Float = 0f
    ) {
        val q = paint(color)
        q.textSize = d(size)
        q.textAlign = align
        if (bold) q.typeface = Typeface.DEFAULT_BOLD
        var shown = value
        if (max > 0 && q.measureText(shown) > max) {
            val count = q.breakText(shown, true, max - q.measureText("…"), null)
            shown = shown.take(count) + "…"
        }
        c.drawText(shown, x, y, q)
    }

    private fun round(c: Canvas, box: RectF, r: Float, color: Int) =
        c.drawRoundRect(box, r, r, paint(color))

    private fun icon(c: Canvas, kind: String, x: Float, y: Float, size: Float, color: Int) {
        val faded = Color.argb((Color.alpha(color) * alphaNow).toInt(), Color.red(color),
            Color.green(color), Color.blue(color))
        drawIcon(c, p, path, kind, x, y, size, faded)
    }

    private fun art(c: Canvas, box: RectF, image: Bitmap?, r: Float) {
        if (image == null) {
            round(c, box, r, dark)
            icon(c, "music", box.centerX(), box.centerY(), box.height() * .55f, grey)
            return
        }
        path.reset()
        path.addRoundRect(box, r, r, Path.Direction.CW)
        c.save()
        c.clipPath(path)
        c.drawBitmap(image, null, box, paint(Color.WHITE))
        c.restore()
    }

    private fun picture(c: Canvas, icon: Drawable?, box: RectF) {
        if (icon == null) {
            c.drawOval(box, paint(accent))
            return
        }
        icon.setBounds(box.left.toInt(), box.top.toInt(), box.right.toInt(), box.bottom.toInt())
        icon.alpha = (255 * alphaNow).toInt()
        icon.draw(c)
    }

    private fun wave(c: Canvas, right: Float, y: Float, tall: Float, color: Int, moving: Boolean = s.playing) {
        for (i in 0..5) {
            var h = d(3f)
            if (moving) {
                h += Math.abs(Math.sin(SystemClock.uptimeMillis() / 130.0 + i * 1.7))
                    .toFloat() * tall
            }
            val x = right - d(22f) + i * d(4f)
            c.drawRoundRect(x, y - h / 2, x + d(2f), y + h / 2, d(2f), d(2f), paint(color))
        }
        if (moving) again = 70
    }

    private fun battery(c: Canvas, box: RectF) {
        val color = if (s.low) red else green
        val r = box.height() * .3f
        round(c, box, r, Color.argb(90, Color.red(color), Color.green(color), Color.blue(color)))
        c.drawRoundRect(box.right + d(1f), box.centerY() - d(3f), box.right + d(3f),
            box.centerY() + d(3f), d(1f), d(1f), paint(color))
        val fill = maxOf(box.width() * s.percent / 100f, d(3f))
        round(c, RectF(box.left, box.top, box.left + fill, box.bottom), r, color)
        if (s.charging && !s.full) {
            val x = box.left + fill * (SystemClock.uptimeMillis() % 1400) / 1400f
            c.drawRect(x, box.top, minOf(x + d(5f), box.left + fill), box.bottom,
                paint(Color.argb(110, 255, 255, 255)))
            again = 60
        }
    }

    private fun ring(c: Canvas, x: Float, y: Float, r: Float, part: Float, color: Int) {
        val box = RectF(x - r, y - r, x + r, y + r)
        c.drawOval(box, paint(dark, 3f))
        c.drawArc(box, -90f, 360f * part, false, paint(color, 3f))
    }

    private fun torchShape(c: Canvas, x: Float, top: Float, size: Float, color: Int) {
        val q = paint(color)
        c.drawRoundRect(x - size * .5f, top, x + size * .5f, top + size * .45f,
            size * .12f, size * .12f, q)
        path.reset()
        path.moveTo(x - size * .5f, top + size * .55f)
        path.lineTo(x + size * .5f, top + size * .55f)
        path.lineTo(x + size * .28f, top + size * .95f)
        path.lineTo(x - size * .28f, top + size * .95f)
        path.close()
        c.drawPath(path, q)
        c.drawRoundRect(x - size * .28f, top + size * .9f, x + size * .28f, top + size * 2f,
            size * .14f, size * .14f, q)
    }

    private fun bell(c: Canvas, x: Float, y: Float, color: Int, crossed: Boolean) {
        val q = paint(color)
        path.reset()
        path.moveTo(x - d(8f), y + d(4f))
        path.quadTo(x - d(5f), y + d(2f), x - d(5f), y - d(2f))
        path.cubicTo(x - d(5f), y - d(10f), x + d(5f), y - d(10f), x + d(5f), y - d(2f))
        path.quadTo(x + d(5f), y + d(2f), x + d(8f), y + d(4f))
        path.close()
        c.drawPath(path, q)
        c.drawCircle(x, y + d(7f), d(2f), q)
        if (crossed) c.drawLine(x - d(8f), y - d(8f), x + d(8f), y + d(8f), paint(color, 2f))
    }

    private fun lock(c: Canvas, x: Float, y: Float) {
        c.drawRoundRect(x - d(5f), y - d(1f), x + d(5f), y + d(7f), d(2f), d(2f),
            paint(Color.WHITE))
        c.drawArc(RectF(x - d(3.5f), y - d(7f), x + d(3.5f), y + d(2f)), 180f, 180f,
            false, paint(Color.WHITE, 2f))
    }

    private fun button(
        c: Canvas, x: Float, y: Float, r: Float, color: Int, kind: String,
        act: () -> Unit
    ) {
        c.drawCircle(x, y, r, paint(color))
        symbol(c, kind, x, y, r * .45f)
        zones.add(Zone(RectF(x - r, y - r, x + r, y + r), false) { _, _ -> act() })
    }

    private fun symbol(c: Canvas, kind: String, x: Float, y: Float, z: Float) {
        val q = paint(Color.WHITE)
        fun tri(from: Float, tip: Float, half: Float) {
            path.reset()
            path.moveTo(from, y - half)
            path.lineTo(tip, y)
            path.lineTo(from, y + half)
            path.close()
            c.drawPath(path, q)
        }
        when (kind) {
            "play" -> tri(x - z * .7f, x + z, z)
            "pause" -> {
                c.drawRoundRect(x - z * .8f, y - z, x - z * .25f, y + z, d(2f), d(2f), q)
                c.drawRoundRect(x + z * .25f, y - z, x + z * .8f, y + z, d(2f), d(2f), q)
            }
            "next" -> { tri(x - z * 1.2f, x, z * .75f); tri(x, x + z * 1.2f, z * .75f) }
            "prev" -> { tri(x, x - z * 1.2f, z * .75f); tri(x + z * 1.2f, x, z * .75f) }
            "x" -> {
                val line = paint(Color.WHITE, 2.5f)
                c.drawLine(x - z * .8f, y - z * .8f, x + z * .8f, y + z * .8f, line)
                c.drawLine(x + z * .8f, y - z * .8f, x - z * .8f, y + z * .8f, line)
            }
            "out" -> {
                for (part in listOf(.45f, .85f, 1.25f)) {
                    c.drawArc(RectF(x - z * part, y - z * part, x + z * part, y + z * part),
                        135f, 270f, false, paint(Color.WHITE, 1.5f))
                }
                c.drawCircle(x, y + z * .9f, z * .25f, paint(Color.WHITE))
            }
        }
    }

    private fun clock(ms: Long): String {
        val t = ms / 1000
        return "%d:%02d".format(t / 60, t % 60)
    }

    private fun batteryTitle() = when {
        s.full -> "Fully Charged"
        s.charging -> "Charging"
        s.low -> "Low Battery"
        else -> "Battery"
    }

    private fun batteryInfo(): String {
        if (s.full) return "You can unplug now"
        if (s.low) return "Connect your charger"
        if (s.charging && Build.VERSION.SDK_INT >= 28) {
            val m = s.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val ms = m.computeChargeTimeRemaining()
            if (ms > 0) return "${ms / 60000} min until full"
        }
        return if (s.charging) "Power connected" else "On battery"
    }

    // ---------- Main drawing ----------

    override fun onDraw(c: Canvas) {
        zones.clear()
        again = 0
        val scene = s.scene
        val w = s.shapeW
        val h = s.shapeH
        val left = (width - w) / 2
        val box = RectF(left, 0f, left + w, h)
        alphaNow = s.prefs.getInt("opacity", 100) / 100f
        drawShape(c, box, scene)
        alphaNow = s.fade
        c.save()
        c.clipRect(box)
        when (scene.stage) {
            Stage.COMPACT -> compact(c, box, scene.kind)
            Stage.BANNER -> banner(c, box, scene.kind)
            Stage.CARD -> card(c, box, scene.kind)
            Stage.UNLOCK -> face(c, box)
            Stage.IDLE -> {}
        }
        c.restore()
        scene.second?.let { bubbleSide(c, box, it) }
        if (again > 0) postInvalidateDelayed(again)
        s.syncShadow()
    }

    private fun drawShape(c: Canvas, box: RectF, scene: Scene) {
        val small = scene.stage == Stage.IDLE || scene.stage == Stage.COMPACT
        outline(path, box, s.drop, small, resources.displayMetrics.density)
        c.drawPath(path, paint(Color.BLACK))
        // Alerts always get the thin coloured edge
        val alert = scene.stage == Stage.BANNER &&
            (scene.kind == "note" || scene.kind == "net")
        if (alert || s.prefs.getBoolean("glow", false)) {
            c.drawPath(path, paint(accent, 1f))
        }
    }

    private fun bubbleSide(c: Canvas, box: RectF, kind: String) {
        val size = box.height()
        val x = box.right + d(8f) + size / 2
        val y = size / 2
        c.drawCircle(x, y, size / 2, paint(Color.BLACK))
        alphaNow = s.fade
        val r = size * .3f
        when (kind) {
            "music" -> art(c, RectF(x - r, y - r, x + r, y + r), s.cover(), r)
            "timer" -> ring(c, x, y, r, timerPart(), orange)
            "torch" -> torchShape(c, x, y - r, r, Color.WHITE)
            "call" -> c.drawCircle(x, y, r * .7f, paint(green))
            "live" -> picture(c, s.liveNote?.icon, RectF(x - r, y - r, x + r, y + r))
            else -> ring(c, x, y, r, s.percent / 100f, if (s.low) red else green)
        }
        zones.add(Zone(RectF(x - size / 2, 0f, x + size / 2, size), false) { _, _ ->
            s.swipeSide()
        })
    }

    private fun timerPart() =
        if (s.timerTotal > 0) s.remaining().toFloat() / s.timerTotal else 0f

    private fun compact(c: Canvas, box: RectF, kind: String) {
        val y = box.centerY()
        val icon = box.height() - d(10f)
        val l = box.left + d(10f)
        val r = box.right - d(12f)
        val square = RectF(l, y - icon / 2, l + icon, y + icon / 2)
        val right = Paint.Align.RIGHT
        when (kind) {
            "music" -> {
                art(c, square, s.cover(), d(7f))
                wave(c, r, y, icon * .6f, accent)
            }
            "timer" -> {
                ring(c, square.centerX(), y, icon * .38f, timerPart(), orange)
                text(c, clock(s.remaining()), r, y + d(5f), 14f, orange, true, right)
                again = 500
            }
            "torch" -> {
                torchShape(c, square.centerX(), y - d(8f), d(8f), Color.WHITE)
                text(c, "On", r, y + d(5f), 14f, Color.rgb(215, 205, 255), true, right)
            }
            "call" -> {
                c.drawCircle(square.centerX(), y, d(5f), paint(green))
                val start = s.call?.since ?: 0L
                val passed = System.currentTimeMillis() - start
                val label = if (passed in 0..21_600_000) clock(passed) else "Call"
                text(c, label, r - d(28f), y + d(5f), 13f, green, align = right)
                wave(c, r, y, icon * .5f, green, true)
            }
            "live" -> {
                picture(c, s.liveNote?.icon, square)
                val part = s.liveNote?.progress ?: -1f
                if (part >= 0) ring(c, r - d(10f), y, icon * .35f, part, accent)
                else text(c, s.liveNote?.title ?: "", r, y + d(4f), 12f, Color.WHITE,
                    align = right, max = box.width() * .3f)
            }
            "battery" -> {
                icon(c, if (s.charging) "bolt" else "alert", l + d(8f), y, d(17f),
                    if (s.low) red else green)
                text(c, "${s.percent}%", r - d(34f), y + d(5f), 13f,
                    if (s.low) red else green, true, right)
                battery(c, RectF(r - d(28f), y - d(6f), r - d(4f), y + d(6f)))
            }
            "lock" -> lock(c, l + d(10f), y)
        }
    }

    private fun banner(c: Canvas, box: RectF, kind: String) {
        val inset = if (box.height() > s.topInset() + d(20f)) s.topInset() else 0
        val y = box.top + inset + (box.height() - inset) / 2
        val l = box.left + d(18f)
        val r = box.right - d(18f)
        val base = y + d(5f)
        val right = Paint.Align.RIGHT
        when (kind) {
            "battery" -> {
                val color = if (s.low) red else green
                text(c, batteryTitle(), l, base, 14f, Color.WHITE, true)
                text(c, "${s.percent}%", r - d(36f), base, 14f, color, true, right)
                battery(c, RectF(r - d(30f), y - d(7f), r - d(3f), y + d(7f)))
            }
            "silent" -> {
                val mode = s.ringer
                val quiet = mode != AudioManager.RINGER_MODE_NORMAL
                val color = if (quiet) red else Color.WHITE
                val swing = Math.sin(SystemClock.uptimeMillis() / 40.0).toFloat()
                c.save()
                if (s.fade < 1f) c.rotate(swing * 18f * (1f - s.fade), l + d(8f), y - d(8f))
                bell(c, l + d(8f), y, color, mode == AudioManager.RINGER_MODE_SILENT)
                c.restore()
                text(c, when (mode) {
                    AudioManager.RINGER_MODE_SILENT -> "Silent"
                    AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
                    else -> "Ring"
                }, r, base, 14f, color, true, right)
            }
            "volume" -> {
                bell(c, l + d(8f), y, Color.WHITE, s.volume <= 0f)
                text(c, "Volume", l + d(24f), base, 14f, Color.WHITE, true)
                val bar = RectF(r - d(90f), y - d(4f), r, y + d(4f))
                round(c, bar, d(4f), dark)
                round(c, RectF(bar.left, bar.top, bar.left + bar.width() * s.volume,
                    bar.bottom), d(4f), Color.WHITE)
            }
            "torch" -> {
                c.drawCircle(l + d(6f), y, d(13f), paint(Color.rgb(90, 85, 110)))
                torchShape(c, l + d(6f), y - d(8f), d(8f), Color.WHITE)
                text(c, "Flashlight", l + d(28f), base, 14f, Color.WHITE, true)
                text(c, "On", r, base, 14f, Color.rgb(215, 205, 255), true, right)
            }
            "device" -> {
                c.drawArc(RectF(l, y - d(9f), l + d(18f), y + d(9f)), 180f, 180f, false,
                    paint(Color.WHITE, 2.5f))
                c.drawRoundRect(l - d(1f), y - d(1f), l + d(4f), y + d(9f), d(2f), d(2f),
                    paint(Color.WHITE))
                c.drawRoundRect(l + d(14f), y - d(1f), l + d(19f), y + d(9f), d(2f), d(2f),
                    paint(Color.WHITE))
                text(c, s.device, l + d(28f), base, 14f, Color.WHITE, true,
                    max = box.width() * .55f)
                text(c, "Connected", r, base, 12f, green, align = right)
            }
            "note" -> {
                val n = s.alert ?: return
                val size = d(42f)
                val x = box.left + d(12f)
                avatar(c, n, RectF(x, y - size / 2, x + size, y + size / 2))
                val from = x + size + d(12f)
                val room = r - from
                // Keep message text off the lock screen
                // Only the topic and app name; tap to read the message
                text(c, if (s.locked) "New notification" else n.title, from, y - d(3f),
                    14.5f, Color.WHITE, true, max = room - d(40f))
                text(c, n.app, from, y + d(15f), 13f, Color.rgb(199, 199, 204), max = room)
                text(c, "now", r, y - d(3f), 11f, grey, align = right)
            }
            "net" -> {
                icon(c, "network", l + d(8f), y, d(20f),
                    if (s.netOnline) green else orange)
                text(c, s.netName, l + d(28f), base, 14f, Color.WHITE, true,
                    max = box.width() * .5f)
                text(c, if (s.netOnline) "Connected" else "Off", r, base, 13f,
                    if (s.netOnline) green else orange, true, right)
            }
        }
    }

    // Round sender picture with the app's own icon in the corner
    private fun avatar(c: Canvas, n: Note, box: RectF) {
        val r = box.width() / 2
        c.drawOval(box, paint(dark))
        path.reset()
        path.addRoundRect(box, r, r, Path.Direction.CW)
        c.save()
        c.clipPath(path)
        picture(c, n.icon, box)
        c.restore()
        val badge = n.badge ?: return
        val size = box.width() * .42f
        val corner = RectF(box.right - size * .8f, box.bottom - size * .8f,
            box.right + size * .2f, box.bottom + size * .2f)
        picture(c, badge, corner)
    }

    // Splits a message into a few lines that fit
    private fun lines(value: String, size: Float, room: Float, most: Int): List<String> {
        val q = paint(Color.WHITE)
        q.textSize = d(size)
        var rest = value.replace('\n', ' ').trim()
        val out = mutableListOf<String>()
        while (rest.isNotEmpty() && out.size < most) {
            var count = q.breakText(rest, true, room, null).coerceAtLeast(1)
            if (count < rest.length) {
                val space = rest.lastIndexOf(' ', count)
                if (space > 0) count = space
            }
            var line = rest.substring(0, count)
            rest = rest.substring(count).trim()
            if (out.size == most - 1 && rest.isNotEmpty()) line = line.dropLast(1) + "…"
            out.add(line)
        }
        return out
    }

    // The opened notification: full message, quick emoji, reply and the app's buttons
    private fun noteCard(c: Canvas, box: RectF, top: Float) {
        val n = s.alert ?: return
        val l = box.left + d(18f)
        val r = box.right - d(18f)
        val from = l + d(54f)
        avatar(c, n, RectF(l, top + d(16f), l + d(42f), top + d(58f)))
        text(c, if (s.locked) "Notification" else n.title, from, top + d(34f), 15f,
            Color.WHITE, true, max = r - from)
        text(c, n.app, from, top + d(53f), 12f, grey, max = r - from)
        // Tapping the top part opens the app
        zones.add(Zone(RectF(box.left, top, box.right, top + d(64f)), false) { _, _ ->
            s.send(n.open)
            s.collapse()
        })
        if (s.locked) {
            text(c, "Unlock to view", l, top + d(90f), 13f, grey)
            return
        }
        lines(n.text, 13.5f, r - l, 3).forEachIndexed { i, line ->
            text(c, line, l, top + d(80f) + d(18f) * i, 13.5f, Color.rgb(229, 229, 234))
        }
        val replies = s.canReply(n)
        if (replies) {
            val emojis = s.emojis()
            val each = (r - l) / emojis.size
            emojis.forEachIndexed { i, emoji ->
                val x = l + each * i + each / 2
                c.drawCircle(x, top + d(142f), d(17f), paint(dark))
                text(c, emoji, x, top + d(149f), 18f, Color.WHITE, align = Paint.Align.CENTER)
                zones.add(Zone(RectF(x - each / 2, top + d(123f), x + each / 2,
                    top + d(161f)), false) { _, _ -> s.quickReply(n, emoji) })
            }
        }
        val names = mutableListOf<Pair<String, () -> Unit>>()
        if (replies) names.add("Reply" to { s.typeReply(n) })
        n.actions.filter { it.remoteInputs.isNullOrEmpty() }.take(if (replies) 2 else 3)
            .forEach { action ->
                names.add((action.title?.toString() ?: "") to {
                    s.send(action.actionIntent)
                    s.collapse()
                })
            }
        if (names.isEmpty()) names.add("Open" to { s.send(n.open); s.collapse() })
        val y = if (replies) top + d(166f) else top + d(146f)
        val each = (r - l) / names.size
        names.forEachIndexed { i, item ->
            val pill = RectF(l + each * i + d(3f), y, l + each * (i + 1) - d(3f), y + d(36f))
            val main = item.first == "Reply"
            round(c, pill, d(18f), if (main) Color.rgb(0, 122, 255) else dark)
            text(c, item.first, pill.centerX(), pill.centerY() + d(5f), 13f, Color.WHITE,
                true, Paint.Align.CENTER, pill.width() - d(10f))
            zones.add(Zone(pill, false) { _, _ -> item.second() })
        }
    }

    // Live network warning with two buttons
    private fun netCard(c: Canvas, box: RectF, top: Float) {
        val l = box.left + d(18f)
        val r = box.right - d(18f)
        icon(c, "network", l + d(14f), top + d(38f), d(30f),
            if (s.netOnline) green else orange)
        text(c, if (s.netOnline) "${s.netName} Connected" else "No Internet Connection",
            l + d(40f), top + d(32f), 15f, Color.WHITE, true, max = r - l - d(40f))
        text(c, if (s.netOnline) "You are back online."
            else "Turn on mobile data or Wi-Fi.", l + d(40f), top + d(52f), 13f, grey,
            max = r - l - d(40f))
        val mid = box.centerX()
        val ok = RectF(l, top + d(70f), mid - d(5f), top + d(110f))
        round(c, ok, d(20f), dark)
        text(c, "OK", ok.centerX(), ok.centerY() + d(5f), 14f, Color.WHITE, true,
            Paint.Align.CENTER)
        zones.add(Zone(ok, false) { _, _ -> s.collapse() })
        val set = RectF(mid + d(5f), top + d(70f), r, top + d(110f))
        round(c, set, d(20f), Color.rgb(12, 40, 74))
        text(c, "Settings", set.centerX(), set.centerY() + d(5f), 14f,
            Color.rgb(74, 160, 255), true, Paint.Align.CENTER)
        zones.add(Zone(set, false) { _, _ -> s.networkSettings() })
    }

    private fun card(c: Canvas, box: RectF, kind: String) {
        val top = box.top + s.topInset()
        val l = box.left + d(20f)
        val r = box.right - d(20f)
        when (kind) {
            "music" -> musicCard(c, box, top)
            "torch" -> torchCard(c, box, top)
            "timer" -> {
                val y = top + d(42f)
                val running = s.timerEnd > 0
                button(c, l + d(20f), y, d(22f), Color.rgb(90, 60, 10),
                    if (running) "pause" else "play") { s.pauseTimer() }
                button(c, l + d(72f), y, d(22f), dark, "x") { s.cancelTimer() }
                text(c, clock(s.remaining()), r, y + d(13f), 36f, orange,
                    align = Paint.Align.RIGHT)
                text(c, "Timer", r - d(100f), y + d(10f), 13f, orange,
                    align = Paint.Align.RIGHT)
                again = 250
            }
            "timerset" -> timerDial(c, box, top)
            "done" -> {
                val y = top + d(42f)
                text(c, "Time's up", l, y + d(8f), 22f, orange, true)
                button(c, r - d(22f), y, d(22f), red, "x") { s.dismissDone() }
            }
            "battery" -> {
                val y = top + d(56f)
                val color = if (s.low) red else green
                text(c, batteryTitle(), l, y - d(4f), 20f, Color.WHITE, true)
                text(c, batteryInfo(), l, y + d(18f), 13f, grey, max = box.width() * .55f)
                text(c, "${s.percent}%", r - d(62f), y + d(9f), 26f, color, true,
                    Paint.Align.RIGHT)
                battery(c, RectF(r - d(54f), y - d(13f), r - d(4f), y + d(13f)))
            }
            "call" -> callCard(c, box, top)
            "net" -> netCard(c, box, top)
            "note" -> noteCard(c, box, top)
            "live" -> {
                val n = s.liveNote ?: return
                picture(c, n.icon, RectF(l, top + d(28f), l + d(44f), top + d(72f)))
                val x = l + d(56f)
                val room = r - x
                text(c, n.app, x, top + d(32f), 11f, grey, max = room)
                text(c, if (s.locked) "Notification" else n.title, x, top + d(52f), 16f,
                    Color.WHITE, true, max = room)
                text(c, if (s.locked) "Unlock to view" else n.text, x, top + d(72f), 13f,
                    grey, max = room)
                if (n.progress >= 0) {
                    val bar = RectF(l, top + d(88f), r, top + d(94f))
                    round(c, bar, d(3f), dark)
                    round(c, RectF(bar.left, bar.top, bar.left + bar.width() * n.progress,
                        bar.bottom), d(3f), accent)
                }
                zones.add(Zone(RectF(box), false) { _, _ -> s.send(n.open); s.collapse() })
            }
        }
    }

    private fun musicCard(c: Canvas, box: RectF, top: Float) {
        val l = box.left + d(20f)
        val r = box.right - d(20f)
        if (s.on("f_glowwave")) glow(c, box)
        art(c, RectF(l, top + d(20f), l + d(56f), top + d(76f)), s.cover(), d(12f))
        val room = r - l - d(104f)
        text(c, s.song() ?: "Not playing", l + d(68f), top + d(44f), 16f, Color.WHITE,
            true, max = room)
        text(c, s.artist(), l + d(68f), top + d(66f), 14f, grey, max = room)
        wave(c, r, top + d(48f), d(20f), accent)

        val length = s.length()
        val at = s.position()
        val y = top + d(104f)
        text(c, clock(at), l, y + d(4f), 11f, grey)
        text(c, if (length > 0) "-" + clock(length - at) else "--:--", r, y + d(4f), 11f,
            grey, align = Paint.Align.RIGHT)
        val bar = RectF(l + d(42f), y - d(3f), r - d(46f), y + d(3f))
        round(c, bar, d(3f), dark)
        if (length > 0) {
            round(c, RectF(bar.left, bar.top, bar.left + bar.width() * at / length,
                bar.bottom), d(3f), Color.LTGRAY)
            zones.add(Zone(RectF(bar.left, y - d(16f), bar.right, y + d(16f)), true) { x, _ ->
                val part = ((x - bar.left) / bar.width()).coerceIn(0f, 1f)
                s.controller?.transportControls?.seekTo((part * length).toLong())
            })
        }
        val cy = top + d(148f)
        val mid = box.centerX()
        val clear = Color.TRANSPARENT
        button(c, mid - d(70f), cy, d(24f), clear, "prev") {
            s.controller?.transportControls?.skipToPrevious(); s.keepCard()
        }
        button(c, mid, cy, d(26f), clear, if (s.playing) "pause" else "play") {
            if (s.playing) s.controller?.transportControls?.pause()
            else s.controller?.transportControls?.play()
            s.keepCard()
        }
        button(c, mid + d(70f), cy, d(24f), clear, "next") {
            s.controller?.transportControls?.skipToNext(); s.keepCard()
        }
        button(c, r - d(12f), cy, d(20f), clear, "out") { s.soundSettings() }
        again = if (s.playing) 70 else 500
    }

    // Soft moving light along the bottom of the player, coloured from the album art
    private fun glow(c: Canvas, box: RectF) {
        val tint = runCatching {
            s.cover()?.let { it.getPixel(it.width / 2, it.height / 2) }
        }.getOrNull() ?: accent
        val time = if (s.playing) SystemClock.uptimeMillis() / 600.0 else 0.0
        c.save()
        path.reset()
        outline(path, box, s.drop, false, resources.displayMetrics.density)
        c.clipPath(path)
        for (layer in 0..1) {
            val base = box.bottom - box.height() * (.4f - layer * .14f)
            path.reset()
            path.moveTo(box.left, box.bottom)
            path.lineTo(box.left, base)
            for (i in 1..12) {
                val x = box.left + box.width() * i / 12
                val y = base + Math.sin(time + i * .8 + layer * 2).toFloat() * d(7f)
                path.lineTo(x, y)
            }
            path.lineTo(box.right, box.bottom)
            path.close()
            c.drawPath(path, paint(Color.argb(60 + layer * 30, Color.red(tint),
                Color.green(tint), Color.blue(tint))))
        }
        c.restore()
    }

    private fun torchCard(c: Canvas, box: RectF, top: Float) {
        val x = box.centerX()
        val level = if (s.torchOn) s.torchLevel else 0f
        val lamp = top + d(160f)
        val arc = RectF(x - d(75f), top + d(52f), x + d(75f), top + d(160f))
        c.drawArc(arc, 225f, 90f, false, paint(dark, 3f))
        c.drawArc(arc, 225f, 90f * level, false, paint(Color.WHITE, 3f))
        c.drawCircle(x + d(70f), top + d(72f), d(4f), paint(grey, 1.5f))

        path.reset()
        path.moveTo(x - d(10f), lamp)
        path.lineTo(x - d(68f), top + d(74f))
        path.lineTo(x + d(68f), top + d(74f))
        path.lineTo(x + d(10f), lamp)
        path.close()
        val beam = paint(Color.WHITE)
        beam.shader = LinearGradient(0f, lamp, 0f, top + d(74f),
            Color.argb((210 * level).toInt(), 220, 210, 255), Color.TRANSPARENT,
            Shader.TileMode.CLAMP)
        c.drawPath(path, beam)

        val shade = 110 + (145 * level).toInt()
        torchShape(c, x, lamp + d(4f), d(32f), Color.rgb(shade, shade, shade))
        text(c, "Slide arc to dim · swipe down for off", x, top + d(250f), 10f, grey,
            align = Paint.Align.CENTER)
        zones.add(Zone(RectF(box.left, top + d(36f), box.right, top + d(96f)), true) { px, _ ->
            s.setTorch(((px - (x - d(60f))) / d(120f)).coerceAtLeast(.05f))
        })
    }

    private fun timerDial(c: Canvas, box: RectF, top: Float) {
        val l = box.left + d(20f)
        val r = box.right - d(20f)
        val y = top + d(44f)
        val mid = box.centerX()
        val gap = d(6f)
        // Two ticks for each minute, fading towards the edges
        val half = ((box.width() / 2 - d(20f)) / gap).toInt()
        val now = s.pickMinutes * 2
        for (i in -half..half) {
            val tick = now + i
            if (tick < 0 || tick > 180) continue
            val x = mid + i * gap
            val near = 1f - Math.abs(i).toFloat() / (half + 1)
            val strength = (80 + 175 * near).toInt()
            val color = if (i <= 0) Color.argb(strength, 255, 159, 10)
                else Color.argb(strength / 2, 255, 159, 10)
            val tall = if (tick % 10 == 0) d(12f) else d(8f)
            c.drawLine(x, y - tall, x, y + tall, paint(color, 2f))
            if (tick % 10 == 0 && tick > 0) {
                val ink = if (Math.abs(i) < 2) orange
                    else Color.argb(strength, 142, 142, 147)
                text(c, "${tick / 2}", x, y - d(18f), 11f, ink, true, Paint.Align.CENTER)
            }
        }
        c.drawLine(mid, y - d(13f), mid, y + d(13f), paint(Color.WHITE, 2.5f))
        icon(c, "up", mid, y + d(22f), d(12f), Color.WHITE)
        zones.add(Zone(RectF(box.left, top, box.right, y + d(30f)), true) { x, first ->
            if (first == 1f) {
                dialX = x
                dialValue = s.pickMinutes
            }
            s.pickMinutes = (dialValue - ((x - dialX) / (gap * 2)).toInt()).coerceIn(1, 90)
        })
        val by = top + d(120f)
        val start = RectF(l, by - d(20f), l + d(130f), by + d(20f))
        round(c, start, d(20f), Color.rgb(90, 60, 10))
        text(c, "Start Timer", start.centerX(), by + d(5f), 14f, orange, true,
            Paint.Align.CENTER)
        zones.add(Zone(start, false) { _, _ -> s.startTimer(s.pickMinutes * 60_000L) })
        text(c, "${s.pickMinutes}:00", r, by + d(12f), 32f, orange, align = Paint.Align.RIGHT)
    }

    private var dialX = 0f
    private var dialValue = 5

    private fun callCard(c: Canvas, box: RectF, top: Float) {
        val n = s.call ?: return
        val l = box.left + d(18f)
        picture(c, n.icon, RectF(l, top + d(20f), l + d(46f), top + d(66f)))
        text(c, n.title, l + d(58f), top + d(40f), 17f, Color.WHITE, true,
            max = box.width() - d(100f))
        text(c, "${n.app} · ${n.text}", l + d(58f), top + d(60f), 12f, green,
            max = box.width() - d(100f))
        val actions = n.actions.take(3)
        if (actions.isEmpty()) {
            zones.add(Zone(RectF(box), false) { _, _ -> s.send(n.open); s.collapse() })
            return
        }
        val each = (box.width() - d(24f)) / actions.size
        actions.forEachIndexed { i, action ->
            val name = action.title?.toString() ?: ""
            val lower = name.lowercase()
            val color = when {
                listOf("answer", "accept").any { it in lower } -> green
                listOf("decline", "hang", "end", "reject").any { it in lower } -> red
                else -> dark
            }
            val x = box.left + d(12f) + each * i
            val pill = RectF(x + d(4f), top + d(84f), x + each - d(4f), top + d(124f))
            round(c, pill, d(20f), color)
            text(c, name, pill.centerX(), pill.centerY() + d(5f), 13f, Color.WHITE, true,
                Paint.Align.CENTER, pill.width() - d(10f))
            zones.add(Zone(pill, false) { _, _ -> s.send(action.actionIntent) })
        }
    }

    private fun face(c: Canvas, box: RectF) {
        val t = (SystemClock.uptimeMillis() - s.unlockStart) / 1700f
        val x = box.centerX()
        val y = box.top + s.topInset() + d(42f)
        val r = d(22f)
        val line = paint(green, 3f)
        if (t < .4f) {
            val z = r * .7f
            c.drawArc(RectF(x - r, y - r, x - r + z, y - r + z), 180f, 90f, false, line)
            c.drawArc(RectF(x + r - z, y - r, x + r, y - r + z), 270f, 90f, false, line)
            c.drawArc(RectF(x + r - z, y + r - z, x + r, y + r), 0f, 90f, false, line)
            c.drawArc(RectF(x - r, y + r - z, x - r + z, y + r), 90f, 90f, false, line)
            c.drawLine(x - r * .35f, y - r * .35f, x - r * .35f, y - r * .15f, line)
            c.drawLine(x + r * .35f, y - r * .35f, x + r * .35f, y - r * .15f, line)
            c.drawLine(x, y - r * .3f, x, y + r * .08f, line)
            c.drawArc(RectF(x - r * .45f, y - r * .2f, x + r * .45f, y + r * .45f),
                35f, 110f, false, line)
        } else {
            c.drawCircle(x, y, r, line)
            if (t < .7f) {
                c.save()
                c.rotate((t - .4f) * 1200f, x, y)
                c.drawOval(RectF(x - r * .25f, y - r, x + r * .25f, y + r), line)
                c.restore()
            } else {
                path.reset()
                path.moveTo(x - r * .45f, y)
                path.lineTo(x - r * .1f, y + r * .35f)
                path.lineTo(x + r * .48f, y - r * .3f)
                c.drawPath(path, line)
            }
        }
        if (t < 1f) again = 16
    }

    // ---------- Touch ----------

    private var downX = 0f
    private var downY = 0f
    private var dragging: Zone? = null
    private var held = false
    private var moved = false
    private val hold = Runnable {
        held = true
        if (s.prefs.getBoolean("haptics", true)) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
        s.longPress()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x
        val y = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                held = false
                moved = false
                dragging = zones.lastOrNull { it.drag && it.box.contains(x, y) }
                if (s.scene.stage == Stage.CARD && s.scene.kind != "done") s.holdCard()
                dragging?.act?.invoke(x, 1f)
                if (dragging == null) postDelayed(hold, 450)
            }
            MotionEvent.ACTION_MOVE -> {
                if (Math.hypot((x - downX).toDouble(), (y - downY).toDouble()) > d(12f)) {
                    moved = true
                    removeCallbacks(hold)
                }
                val drag = dragging
                if (drag != null) {
                    // A downward pull on the flashlight card fades it out
                    if (!(s.scene.kind == "torch" && y - downY > d(40f))) {
                        drag.act(x, 0f)
                        invalidate()
                    }
                }
                if (s.scene.stage == Stage.CARD && s.scene.kind == "torch" &&
                    y - downY > d(24f)) {
                    moved = true
                    dragging = null
                    s.setTorch(1f - (y - downY - d(24f)) / d(130f))
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold)
                val dx = x - downX
                val dy = y - downY
                val torch = s.scene.stage == Stage.CARD && s.scene.kind == "torch"
                when {
                    held -> {}
                    dragging != null -> invalidate()
                    torch && dy > d(24f) -> {}
                    moved && Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > d(30f) ->
                        s.swipeSide(dx)
                    moved && dy > d(20f) -> s.swipeDown()
                    moved && dy < -d(20f) -> s.swipeUp()
                    else -> {
                        val hit = zones.lastOrNull { it.box.contains(downX, downY) }
                        if (hit != null) hit.act(x, 0f) else s.tap()
                        invalidate()
                    }
                }
                dragging = null
                finishTouch()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                dragging = null
                finishTouch()
            }
        }
        return true
    }

    private fun finishTouch() {
        if (s.card != null && s.card != "done") {
            s.keepCard(if (s.card == "torch" && !s.torchOn) 700 else 7000)
        }
    }

    fun bubble() {
        animate().cancel()
        pivotX = width / 2f
        pivotY = 0f
        animate().scaleX(1.08f).scaleY(1.08f).setDuration(100)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                animate().scaleX(1f).scaleY(1f).setDuration(300)
                    .setInterpolator(OvershootInterpolator(3f)).start()
            }.start()
    }
}
