package com.example.island

import android.graphics.*

// Every icon is drawn in code on a 24 x 24 grid, so there are no emoji or image files
fun drawIcon(
    c: Canvas, p: Paint, path: Path, kind: String, cx: Float, cy: Float,
    size: Float, ink: Int
) {
    val u = size / 24f
    c.save()
    c.translate(cx - size / 2, cy - size / 2)
    c.scale(u, u)
    p.shader = null
    p.color = ink
        p.strokeWidth = 2.2f
        p.strokeCap = Paint.Cap.ROUND
        fun line(a: Float, b: Float, d: Float, e: Float) {
            p.style = Paint.Style.STROKE
            c.drawLine(a, b, d, e, p)
        }
        fun ring(x: Float, y: Float, r: Float) {
            p.style = Paint.Style.STROKE
            c.drawCircle(x, y, r, p)
        }
        fun dot(x: Float, y: Float, r: Float) {
            p.style = Paint.Style.FILL
            c.drawCircle(x, y, r, p)
        }
        fun box(a: Float, b: Float, d: Float, e: Float, r: Float, fill: Boolean = false) {
            p.style = if (fill) Paint.Style.FILL else Paint.Style.STROKE
            c.drawRoundRect(a, b, d, e, r, r, p)
        }
        fun shape(fill: Boolean, vararg v: Float) {
            path.reset()
            path.moveTo(v[0], v[1])
            var i = 2
            while (i < v.size) {
                path.lineTo(v[i], v[i + 1])
                i += 2
            }
            path.close()
            p.style = if (fill) Paint.Style.FILL else Paint.Style.STROKE
            c.drawPath(path, p)
        }
        when (kind) {
            "home" -> shape(true, 12f, 3f, 22f, 11f, 19f, 11f, 19f, 21f, 14f, 21f,
                14f, 15f, 10f, 15f, 10f, 21f, 5f, 21f, 5f, 11f, 2f, 11f)
            "grid" -> for (x in listOf(3f, 13f)) for (y in listOf(3f, 13f)) {
                box(x, y, x + 8f, y + 8f, 2f, true)
            }
            "sliders" -> listOf(5f to 15f, 12f to 8f, 19f to 14f).forEach {
                line(3f, it.first, 21f, it.first)
                dot(it.second, it.first, 2.8f)
            }
            "globe" -> {
                ring(12f, 12f, 9.5f)
                line(2.5f, 12f, 21.5f, 12f)
                p.style = Paint.Style.STROKE
                c.drawOval(RectF(7.5f, 2.5f, 16.5f, 21.5f), p)
            }
            "search" -> { ring(10.5f, 10.5f, 6.5f); line(15.5f, 15.5f, 21f, 21f) }
            "back" -> { line(15f, 5f, 8f, 12f); line(8f, 12f, 15f, 19f) }
            "chevron" -> { line(9f, 6f, 15f, 12f); line(15f, 12f, 9f, 18f) }
            "camera" -> { box(6f, 2f, 18f, 19f, 3f); dot(12f, 8f, 2.5f); line(8f, 22f, 16f, 22f) }
            "frame" -> {
                box(2f, 4f, 22f, 20f, 3f)
                line(6f, 12f, 6f, 8f); line(6f, 8f, 10f, 8f)
                line(18f, 12f, 18f, 16f); line(18f, 16f, 14f, 16f)
            }
            "touch" -> { ring(11f, 8f, 5f); box(9f, 7f, 13f, 19f, 2f, true); box(9f, 13f, 18f, 22f, 4f, true) }
            "palette" -> {
                dot(12f, 12f, 10f)
                p.color = if (ink == Color.WHITE) Color.BLACK else Color.WHITE
                dot(7.5f, 10f, 1.7f); dot(12f, 7f, 1.7f); dot(16.5f, 10f, 1.7f); dot(15f, 16f, 2.5f)
            }
            "eye" -> {
                p.style = Paint.Style.STROKE
                c.drawOval(RectF(2f, 6f, 22f, 18f), p)
                dot(12f, 12f, 3f)
                line(4f, 3f, 20f, 21f)
            }
            "status" -> for (y in listOf(4f, 10f, 16f)) box(3f, y, 21f, y + 4f, 1f, true)
            "play" -> shape(true, 7f, 4f, 20f, 12f, 7f, 20f)
            "gesture" -> {
                path.reset()
                path.moveTo(3f, 17f)
                path.cubicTo(8f, 2f, 14f, 6f, 11f, 12f)
                path.cubicTo(8f, 20f, 18f, 22f, 21f, 9f)
                p.style = Paint.Style.STROKE
                c.drawPath(path, p)
            }
            "shadow" -> { box(5f, 4f, 19f, 12f, 4f, true); line(6f, 16f, 18f, 16f); line(9f, 20f, 15f, 20f) }
            "music" -> {
                dot(7f, 18f, 3f); dot(17f, 16f, 3f)
                line(9.5f, 18f, 9.5f, 6f); line(19.5f, 16f, 19.5f, 4f); line(9.5f, 6f, 19.5f, 4f)
            }
            "bolt" -> shape(true, 14f, 2f, 5f, 14f, 11f, 14f, 10f, 22f, 19f, 10f, 13f, 10f)
            "torch" -> { box(7f, 3f, 17f, 8f, 1f, true); shape(true, 7f, 9f, 17f, 9f, 14f, 12f, 14f, 21f, 10f, 21f, 10f, 12f) }
            "timer" -> { ring(12f, 13f, 8.5f); line(12f, 13f, 12f, 8f); line(9f, 2f, 15f, 2f) }
            "lock" -> {
                box(5f, 11f, 19f, 21f, 2.5f, true)
                p.style = Paint.Style.STROKE
                c.drawArc(RectF(8f, 3f, 16f, 15f), 180f, 180f, false, p)
            }
            "phone" -> { box(7f, 2f, 17f, 22f, 3f); line(10.5f, 18f, 13.5f, 18f) }
            "bell" -> {
                shape(true, 4f, 17f, 7f, 14f, 7f, 8f, 9f, 5f, 12f, 4f, 15f, 5f,
                    17f, 8f, 17f, 14f, 20f, 17f)
                dot(12f, 20f, 2f)
            }
            "live" -> { ring(12f, 12f, 9f); dot(12f, 12f, 4f) }
            "volume" -> {
                shape(true, 3f, 9f, 7f, 9f, 13f, 4f, 13f, 20f, 7f, 15f, 3f, 15f)
                line(16.5f, 9f, 16.5f, 15f); line(20f, 6f, 20f, 18f)
            }
            "headphones" -> {
                p.style = Paint.Style.STROKE
                c.drawArc(RectF(4f, 4f, 20f, 20f), 180f, 180f, false, p)
                box(3f, 12f, 8f, 20f, 2f, true); box(16f, 12f, 21f, 20f, 2f, true)
            }
            "bellOff" -> {
            shape(true, 4f, 17f, 7f, 14f, 7f, 8f, 9f, 5f, 12f, 4f, 15f, 5f,
                17f, 8f, 17f, 14f, 20f, 17f)
            dot(12f, 20f, 2f)
            line(3f, 3f, 21f, 21f)
        }
        "vibrate" -> {
            box(8f, 4f, 16f, 20f, 2f, true)
            line(4f, 8f, 4f, 16f); line(20f, 8f, 20f, 16f)
        }
        "airplane" -> shape(true, 11f, 2f, 13f, 2f, 14f, 9f, 22f, 13f, 22f, 15f,
            14f, 13f, 13.5f, 18f, 16.5f, 20.5f, 16.5f, 22f, 12f, 21f, 7.5f, 22f,
            7.5f, 20.5f, 10.5f, 18f, 10f, 13f, 2f, 15f, 2f, 13f, 10f, 9f)
        "up" -> shape(true, 12f, 7f, 19f, 17f, 5f, 17f)
        "alert" -> { line(12f, 5f, 12f, 14f); dot(12f, 19f, 1.6f) }
        "close" -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
        "network", "offline" -> {
            dot(12f, 11f, 2f)
            line(12f, 12f, 12f, 21f)
            p.style = Paint.Style.STROKE
            c.drawArc(RectF(6.5f, 5.5f, 17.5f, 16.5f), 135f, 90f, false, p)
            c.drawArc(RectF(6.5f, 5.5f, 17.5f, 16.5f), -45f, 90f, false, p)
            c.drawArc(RectF(2.5f, 1.5f, 21.5f, 20.5f), 135f, 90f, false, p)
            c.drawArc(RectF(2.5f, 1.5f, 21.5f, 20.5f), -45f, 90f, false, p)
        }
        "spark" -> shape(true, 12f, 2f, 14.5f, 9.5f, 22f, 12f, 14.5f, 14.5f, 12f, 22f,
            9.5f, 14.5f, 2f, 12f, 9.5f, 9.5f)
        else -> { dot(12f, 12f, 10f); p.color = Color.WHITE; line(7f, 12f, 11f, 16f); line(11f, 16f, 17f, 9f) }
        }
        c.restore()
}

// Rounded numbers for the status bar, each drawn on an 8 x 12 grid
private val digitShapes = arrayOf(
    "M4 0C1.4 0 0 2 0 6C0 10 1.4 12 4 12C6.6 12 8 10 8 6C8 2 6.6 0 4 0Z",
    "M1.6 2.6L4.9 0L4.9 12",
    "M.5 3.1C.8 1.1 2.2 0 4.1 0C6.2 0 7.6 1.3 7.6 3.2C7.6 4.6 6.9 5.5 5.5 6.9L.4 12L7.8 12",
    "M.8 1.7C1.5 .6 2.6 0 4 0C6 0 7.4 1.2 7.4 2.9C7.4 4.6 6 5.7 3.5 5.7C6.3 5.7 7.9 6.9 7.9 8.8C7.9 10.7 6.2 12 4 12C2.4 12 1.1 11.4 .3 10.2",
    "M6 12L6 0L0 8.6L8 8.6",
    "M7.1 0L1.5 0L.9 5.7C1.7 4.8 2.8 4.4 4.1 4.4C6.4 4.4 8 6 8 8.1C8 10.4 6.3 12 4 12C2.5 12 1.2 11.4 .4 10.3",
    "M6.8 .6C6 .2 5.3 0 4.5 0C1.7 0 .2 2.5 .2 6.4C.2 10 1.7 12 4.2 12C6.4 12 8 10.4 8 8.2C8 6.1 6.4 4.6 4.4 4.6C2.4 4.6 .8 5.8 .3 7.5",
    "M.2 0L7.8 0L2.8 12",
    "M4 0C2 0 .8 1.2 .8 2.8C.8 4.5 2.2 5.6 4 5.6C5.8 5.6 7.2 4.5 7.2 2.8C7.2 1.2 6 0 4 0ZM4 5.6C1.7 5.6 .2 6.9 .2 8.8C.2 10.7 1.8 12 4 12C6.2 12 7.8 10.7 7.8 8.8C7.8 6.9 6.3 5.6 4 5.6Z",
    "M1.2 11.4C2 11.8 2.7 12 3.5 12C6.3 12 7.8 9.5 7.8 5.6C7.8 2 6.3 0 3.8 0C1.6 0 0 1.6 0 3.8C0 5.9 1.6 7.4 3.6 7.4C5.6 7.4 7.2 6.2 7.7 4.5"
)

private val digitPaths: List<Path> by lazy { digitShapes.map { parse(it) } }

private fun parse(data: String): Path {
    val path = Path()
    val tokens = Regex("[MLCZ]|[0-9.]+").findAll(data).map { it.value }.toList()
    var i = 0
    fun n() = tokens[i++].toFloat()
    while (i < tokens.size) {
        when (tokens[i++]) {
            "M" -> path.moveTo(n(), n())
            "L" -> path.lineTo(n(), n())
            "C" -> path.cubicTo(n(), n(), n(), n(), n(), n())
            else -> path.close()
        }
    }
    return path
}

fun digitsWidth(value: String, height: Float): Float {
    var units = 0f
    value.forEach { units += if (it == ':') 5f else if (it.isDigit()) 10.6f else 0f }
    return maxOf(0f, units - 2.6f) * height / 12f
}

fun drawDigits(
    c: Canvas, p: Paint, value: String, x: Float, centerY: Float, height: Float,
    ink: Int, alpha: Int = 255
) {
    val u = height / 12f
    c.save()
    c.translate(x, centerY - height / 2)
    c.scale(u, u)
    p.shader = null
    p.color = ink
    p.alpha = alpha
    p.strokeWidth = 2.4f
    p.strokeCap = Paint.Cap.ROUND
    p.strokeJoin = Paint.Join.ROUND
    for (ch in value) {
        if (ch == ':') {
            p.style = Paint.Style.FILL
            c.drawCircle(1.2f, 3.6f, 1.35f, p)
            c.drawCircle(1.2f, 9.2f, 1.35f, p)
            c.translate(5f, 0f)
        } else if (ch.isDigit()) {
            p.style = Paint.Style.STROKE
            c.drawPath(digitPaths[ch - '0'], p)
            c.translate(10.6f, 0f)
        }
    }
    c.restore()
}
