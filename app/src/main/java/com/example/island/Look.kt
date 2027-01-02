package com.example.island

import android.content.Context
import android.graphics.*
import android.view.View

// The island outline, shared by the island, its shadow and the app preview
fun outline(path: Path, box: RectF, notch: Boolean, small: Boolean, density: Float) {
    path.reset()
    val big = 42f * density
    if (!notch) {
        val r = minOf(box.height() / 2, big)
        path.addRoundRect(box, r, r, Path.Direction.CW)
        return
    }
    val flare = 8f * density
    val r = maxOf(0f, minOf(if (small) box.height() / 2 else big,
        box.height() - flare, box.width() / 2))
    path.moveTo(box.left - flare, box.top)
    path.quadTo(box.left, box.top, box.left, box.top + flare)
    path.lineTo(box.left, box.bottom - r)
    path.quadTo(box.left, box.bottom, box.left + r, box.bottom)
    path.lineTo(box.right - r, box.bottom)
    path.quadTo(box.right, box.bottom, box.right, box.bottom - r)
    path.lineTo(box.right, box.top + flare)
    path.quadTo(box.right, box.top, box.right + flare, box.top)
    path.close()
}

// A real blurred shadow. It is drawn small and stretched, which is soft and fast.
class SoftShadow {
    private var image: Bitmap? = null
    private var key = ""
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stretch = Paint(Paint.FILTER_BITMAP_FLAG)
    private val area = RectF(0f, 0f, 0f, 0f)
    private val shrink = .25f

    // intensity and softness are 0 to 100; form changes when the outline style does
    fun draw(
        c: Canvas, shape: Path, box: RectF, intensity: Int, softness: Int, density: Float,
        form: Int
    ) {
        if (intensity <= 0 || box.width() < 2 || box.height() < 2) return
        val reach = (8f + softness * .28f) * density
        val down = reach * .18f
        val side = reach + 10f * density
        val wide = ((box.width() + side * 2) * shrink).toInt().coerceAtLeast(1)
        val tall = ((box.height() + reach * 2 + down) * shrink).toInt().coerceAtLeast(1)
        val now = "$wide,$tall,${box.width().toInt()},${box.height().toInt()}," +
            "$intensity,$softness,$form"
        if (now != key) {
            key = now
            val fresh = Bitmap.createBitmap(wide, tall, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(fresh)
            canvas.scale(shrink, shrink)
            canvas.translate(side - box.left, reach - box.top + down)
            ink.color = Color.BLACK
            // A wide soft halo, then a tighter darker core
            ink.alpha = (intensity * 2.4f).toInt().coerceIn(0, 255)
            ink.maskFilter = BlurMaskFilter(reach * .55f, BlurMaskFilter.Blur.NORMAL)
            canvas.drawPath(shape, ink)
            ink.alpha = (intensity * 1.3f).toInt().coerceIn(0, 255)
            ink.maskFilter = BlurMaskFilter(reach * .22f, BlurMaskFilter.Blur.NORMAL)
            canvas.drawPath(shape, ink)
            image = fresh
        }
        val ready = image ?: return
        area.left = box.left - side
        area.top = box.top - reach
        area.right = area.left + wide / shrink
        area.bottom = area.top + tall / shrink
        c.drawBitmap(ready, null, area, stretch)
    }
}

// Sits under the island in its own window that never takes touches
class ShadowView(private val s: IslandService) : View(s) {

    private val main = SoftShadow()
    private val small = SoftShadow()
    private val path = Path()
    private var seen = ""

    // Redraw only when something that changes the shadow has changed
    fun follow(x: Int, y: Int) {
        val now = "$x,$y,${s.shapeW},${s.shapeH},${s.scene.stage},${s.scene.second}," +
            "${s.drop},${s.on("shadow")},${s.on("shadowIdle")}," +
            "${s.prefs.getInt("shadowI", 65)},${s.prefs.getInt("shadowS", 100)}"
        if (now == seen) return
        seen = now
        offsetX = x
        offsetY = y
        invalidate()
    }

    private var offsetX = 0
    private var offsetY = 0

    override fun onDraw(c: Canvas) {
        val stage = s.scene.stage
        if (!s.on("shadow") || (stage == Stage.IDLE && !s.on("shadowIdle"))) return
        val density = resources.displayMetrics.density
        val w = s.shapeW
        val h = s.shapeH
        val left = width / 2f + offsetX - w / 2
        val top = offsetY.toFloat()
        val box = RectF(left, top, left + w, top + h)
        val intensity = s.prefs.getInt("shadowI", 65)
        val softness = s.prefs.getInt("shadowS", 100)
        val compact = stage == Stage.IDLE || stage == Stage.COMPACT
        outline(path, box, s.drop, compact, density)
        val form = (if (s.drop) 2 else 0) + (if (compact) 1 else 0)
        main.draw(c, path, box, intensity, softness, density, form)
        if (s.scene.second != null) {
            val x = box.right + 8f * density
            val bubble = RectF(x, top, x + h, top + h)
            outline(path, bubble, false, true, density)
            small.draw(c, path, bubble, intensity, softness, density, 1)
        }
    }
}
