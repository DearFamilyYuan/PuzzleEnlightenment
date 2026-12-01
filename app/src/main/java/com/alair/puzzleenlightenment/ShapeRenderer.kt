package com.alair.puzzleenlightenment

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Draws the eight puzzle shapes - both the piece (solid, bevelled, friendly)
 * and its slot (a dark recessed hole in the board).
 *
 * Every shape is stored as a unit path (radius 1) and scaled by the caller's
 * [r], so one set of paths works for any size. Shapes differ clearly in
 * silhouette AND in color, so a child can match them without reading anything.
 *
 * Same role as AnimalRenderer.kt in the Small Animals Bathing project.
 */
class ShapeRenderer(private val density: Float) {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    /** Unit paths (extent ~1) built once at construction. */
    private val unitPaths: Array<Path> = Array(COUNT) { Path() }

    /** Fixed color per shape, so each piece is recognizable twice over. */
    private val shapeColors = intArrayOf(
        0xFFEF5350.toInt(), // 0 circle:  red
        0xFF42A5F5.toInt(), // 1 square:  blue
        0xFF66BB6A.toInt(), // 2 triangle:green
        0xFFFFCA28.toInt(), // 3 star:    yellow
        0xFFEC407A.toInt(), // 4 heart:   pink
        0xFFAB47BC.toInt(), // 5 flower:  purple
        0xFF26C6DA.toInt(), // 6 fish:    cyan
        0xFFFF7043.toInt()  // 7 cat:     orange
    )

    init {
        buildCircle()
        buildSquare()
        buildTriangle()
        buildStar()
        buildHeart()
        buildFlower()
        buildFish()
        buildCat()
    }

    fun color(shape: Int): Int =
        if (shape in shapeColors.indices) shapeColors[shape] else shapeColors[0]

    /**
     * Draw a solid piece centered at (cx, cy) with extent [r].
     * A lighter copy offset up-left acts as a bevel, so every shape reads as
     * a raised, pick-up-able object.
     */
    fun drawPiece(canvas: Canvas, shape: Int, cx: Float, cy: Float, r: Float, color: Int) {
        val path = path(shape)
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(r, r)

        // bevel: light copy shifted up-left, peeking out along the top edge
        fillPaint.color = lighten(color)
        canvas.save()
        canvas.translate(-0.05f, -0.05f)
        canvas.drawPath(path, fillPaint)
        canvas.restore()

        // main body
        fillPaint.color = color
        canvas.drawPath(path, fillPaint)

        // outline
        strokePaint.color = darken(color)
        strokePaint.strokeWidth = 3.5f * density / r
        canvas.drawPath(path, strokePaint)
        canvas.restore()
    }

    /** Draw the recessed hole a piece of [shape] belongs into. */
    fun drawSlot(canvas: Canvas, shape: Int, cx: Float, cy: Float, r: Float) {
        val path = path(shape)
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(r, r)

        // hole floor
        fillPaint.color = 0x47000000
        canvas.drawPath(path, fillPaint)

        // light catching the far (bottom) inner wall
        canvas.save()
        canvas.clipPath(path)
        fillPaint.color = 0x30FFFFFF
        canvas.save()
        canvas.translate(0f, 0.12f)
        canvas.drawPath(path, fillPaint)
        canvas.restore()
        canvas.restore()

        // groove edge
        strokePaint.color = 0x55000000
        strokePaint.strokeWidth = 3f * density / r
        canvas.drawPath(path, strokePaint)
        canvas.restore()
    }

    /**
     * Forgiving hit test: a circle a little larger than the shape itself.
     * Small hands never have to be precise.
     */
    fun hit(x: Float, y: Float, cx: Float, cy: Float, r: Float): Boolean =
        hypot(x - cx, y - cy) <= r * 1.25f

    private fun path(shape: Int): Path =
        if (shape in unitPaths.indices) unitPaths[shape] else unitPaths[0]

    // ---------------------------------------------------------------- shapes

    private fun buildCircle() {
        unitPaths[CIRCLE].addCircle(0f, 0f, 0.94f, Path.Direction.CW)
    }

    private fun buildSquare() {
        unitPaths[SQUARE].addRoundRect(
            RectF(-0.88f, -0.88f, 0.88f, 0.88f), 0.16f, 0.16f, Path.Direction.CW
        )
    }

    private fun buildTriangle() {
        val p = unitPaths[TRIANGLE]
        p.moveTo(0f, -0.95f)
        p.lineTo(0.92f, 0.74f)
        p.lineTo(-0.92f, 0.74f)
        p.close()
    }

    private fun buildStar() {
        val p = unitPaths[STAR]
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) 0.95f else 0.44f
            val ang = -Math.PI / 2 + i * Math.PI / 5
            val x = (rad * cos(ang)).toFloat()
            val y = (rad * sin(ang)).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
    }

    /** Parametric heart, normalized to fit the unit box. */
    private fun buildHeart() {
        val p = unitPaths[HEART]
        var maxX = 0f
        var maxY = 0f
        val pts = ArrayList<FloatArray>(120)
        for (i in 0 until 120) {
            val t = i / 120.0 * Math.PI * 2.0
            val st = kotlin.math.sin(t)
            val x = (16.0 * st * st * st).toFloat()
            // formula is math-y-up with the tip up; flip for screen coords
            val y = (-(13.0 * kotlin.math.cos(t) - 5.0 * kotlin.math.cos(2 * t)
                - 2.0 * kotlin.math.cos(3 * t) - kotlin.math.cos(4 * t))).toFloat()
            pts += floatArrayOf(x, y)
            maxX = maxOf(maxX, kotlin.math.abs(x))
            maxY = maxOf(maxY, kotlin.math.abs(y))
        }
        val s = 0.95f / maxOf(maxX, maxY)
        pts.forEachIndexed { i, pt ->
            val x = pt[0] * s
            val y = pt[1] * s
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
    }

    /** Five soft petals: r(t) = 0.62 + 0.38*|cos(2.5t)|. */
    private fun buildFlower() {
        val p = unitPaths[FLOWER]
        val n = 240
        for (i in 0 until n) {
            val t = i.toDouble() / n * Math.PI * 2.0
            val rad = 0.62 + 0.38 * abs(kotlin.math.cos(2.5 * t))
            val x = (rad * kotlin.math.cos(t)).toFloat()
            val y = (rad * kotlin.math.sin(t)).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
    }

    /** One continuous outline: rounded body, forked tail on the left. */
    private fun buildFish() {
        val p = unitPaths[FISH]
        val s = 1f / 0.98f
        p.moveTo(0.95f * s, 0f)
        p.cubicTo(0.80f * s, -0.45f * s, 0.45f * s, -0.62f * s, 0.05f * s, -0.55f * s)
        p.lineTo(-0.35f * s, -0.45f * s)
        p.lineTo(-0.98f * s, -0.85f * s)
        p.lineTo(-0.58f * s, 0f)
        p.lineTo(-0.98f * s, 0.85f * s)
        p.lineTo(-0.35f * s, 0.45f * s)
        p.cubicTo(0.45f * s, 0.62f * s, 0.80f * s, 0.45f * s, 0.95f * s, 0f)
        p.close()
    }

    /** Round head with two pointy ears - one silhouette, unmistakable. */
    private fun buildCat() {
        val p = unitPaths[CAT]
        p.addCircle(0f, 0.06f, 0.84f, Path.Direction.CW)
        // left ear (overlaps the head; same direction, so winding fills solid)
        p.moveTo(-0.80f, -0.34f)
        p.lineTo(-0.62f, -0.96f)
        p.lineTo(-0.18f, -0.72f)
        p.close()
        // right ear
        p.moveTo(0.80f, -0.34f)
        p.lineTo(0.62f, -0.96f)
        p.lineTo(0.18f, -0.72f)
        p.close()
    }

    // ---------------------------------------------------------------- colors

    private fun lighten(c: Int): Int = blend(c, 0xFFFFFFFF.toInt(), 0.35f)

    private fun darken(c: Int): Int = blend(c, 0xFF3E2723.toInt(), 0.40f)

    private fun blend(a: Int, b: Int, t: Float): Int {
        val ia = 1f - t
        val r = (Color.red(a) * ia + Color.red(b) * t).toInt()
        val g = (Color.green(a) * ia + Color.green(b) * t).toInt()
        val bl = (Color.blue(a) * ia + Color.blue(b) * t).toInt()
        return Color.rgb(r, g, bl)
    }

    companion object {
        const val COUNT = 8
        const val CIRCLE = 0
        const val SQUARE = 1
        const val TRIANGLE = 2
        const val STAR = 3
        const val HEART = 4
        const val FLOWER = 5
        const val FISH = 6
        const val CAT = 7
    }
}
