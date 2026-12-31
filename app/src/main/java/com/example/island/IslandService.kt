package com.example.island

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

class IslandShape(context: Context) : FrameLayout(context) {
    var drop = false
    var open = false
    private val path = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    init { setWillNotDraw(false) }

    override fun draw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = min(h / 2, 40 * resources.displayMetrics.density)
        path.reset()
        if (drop && !open) {
            path.moveTo(0f, 0f)
            path.cubicTo(w * .22f, 0f, w * .14f, h, w * .5f, h)
            path.cubicTo(w * .86f, h, w * .78f, 0f, w, 0f)
            path.close()
        } else {
            val t = if (drop) 0f else r
            path.addRoundRect(0f, 0f, w, h,
                floatArrayOf(t, t, t, t, r, r, r, r), Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(path)
        canvas.drawPath(path, paint)
        super.draw(canvas)
        canvas.restore()
    }
}

class Ring(context: Context) : View(context) {
    var percent = 0
    var charging = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val s = width.toFloat()
        val e = s * .08f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = e
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = Color.DKGRAY
        canvas.drawArc(e, e, s - e, s - e, 0f, 360f, false, paint)
        paint.color = if (charging) Color.GREEN else Color.WHITE
        canvas.drawArc(e, e, s - e, s - e, -90f, percent * 3.6f, false, paint)
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = s * .28f
        canvas.drawText("$percent", s / 2, s * .6f, paint)
    }
}

class Bars(context: Context) : View(context) {
    private val paint = Paint().apply { color = Color.GREEN }

    override fun onDraw(canvas: Canvas) {
        val time = SystemClock.uptimeMillis() / 150.0
        val w = width / 5f
        for (i in 0..2) {
            val h = height * (.3f + .7f * abs(sin(time + i * 1.7)).toFloat())
            canvas.drawRect(i * w * 2, (height - h) / 2, i * w * 2 + w, (height + h) / 2, paint)
        }
        postInvalidateDelayed(80)
    }
}