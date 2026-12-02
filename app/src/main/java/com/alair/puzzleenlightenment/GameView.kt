package com.alair.puzzleenlightenment

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.media.AudioAttributes
import android.media.SoundPool
import android.util.Log
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * "Shape Puzzle" (拼图启蒙): 2-4 chunky shapes sit at the bottom of the
 * screen, matching holes wait on the board above. Drag a shape over its own
 * hole and it locks in with a "click", a chime and a little burst of
 * confetti; drop it anywhere else and it simply floats back - never an
 * error sound, never a penalty.
 *
 * When every hole is filled the round erupts in applause and confetti,
 * then a new board (2, 3 or 4 pieces) arrives.
 *
 * Design goals for kids under 5 (same rules as the sibling projects):
 *  - nothing can "go wrong": no lives, no losing, no fail state
 *  - huge, forgiving snap radius; shapes differ in silhouette AND color
 *  - every snap gives sound + haptics + a visual pop
 *  - a 10-minute session timer ends play on its own; MainActivity loops a
 *    gentle voice reminder afterwards (screen-time management for parents)
 */
class GameView(context: Context) : View(context), Choreographer.FrameCallback {

    private class Piece(
        val shape: Int,
        val color: Int,
        var x: Float,
        var y: Float,
        var jitterY: Float,
        var homeX: Float = 0f,
        var homeY: Float = 0f,
        var rot: Float = 0f,
        val homeRot: Float = 0f,
        var snapped: Boolean = false,
        var snapT: Float = 1f,
        var snapFromX: Float = 0f,
        var snapFromY: Float = 0f,
        var popT: Float = 0f,
        var held: Boolean = false
    )

    private class Slot(val shape: Int, var cx: Float = 0f, var cy: Float = 0f)

    /**
     * slotCellPerm[i] = grid cell that slot [i] occupies on the board.
     * Shuffled every round so board order never matches tray order.
     */
    private var slotCellPerm: List<Int> = emptyList()

    private class Bubble(
        var x: Float, var y: Float, val r: Float, val vy: Float,
        val wobPhase: Float, val wobAmp: Float, val wobSpeed: Float
    )

    private class Particle(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        val size: Float, val color: Int, var life: Float, val maxLife: Float
    )

    private class Ring(
        var x: Float, var y: Float, val r0: Float,
        var life: Float, val maxLife: Float, val color: Int
    )

    private class FloatText(
        var x: Float, var y: Float, var life: Float, val maxLife: Float,
        val text: String, val color: Int
    )

    private enum class Phase { READY, DONE }

    private val density = resources.displayMetrics.density

    private val shapes = ShapeRenderer(density)

    private val pieces = mutableListOf<Piece>()
    private val slots = mutableListOf<Slot>()
    private val bubbles = mutableListOf<Bubble>()
    private val particles = mutableListOf<Particle>()
    private val rings = mutableListOf<Ring>()
    private val floatTexts = mutableListOf<FloatText>()

    /** pointerId -> index into [pieces] */
    private val dragOf = HashMap<Int, Int>()

    // bright, kid-friendly confetti colors
    private val palette = intArrayOf(
        0xFFEF5350.toInt(),
        0xFFFF7043.toInt(),
        0xFFFFEE58.toInt(),
        0xFF66BB6A.toInt(),
        0xFF26C6DA.toInt(),
        0xFF42A5F5.toInt(),
        0xFFAB47BC.toInt(),
        0xFFEC407A.toInt()
    )

    // ---------------------------------------------------------------- round state
    private var roundIndex = 0
    private var phase = Phase.READY
    private var doneTimer = 0f
    private var stars = 0
    /** Has the child moved a piece in this round? Gates the hint text. */
    private var dragged = false

    // ---------------------------------------------------------------- idle voice nudge
    /** Seconds since a piece was last picked up or dragged. */
    private var promptIdleSec = 0f
    /** Seconds until the next nudge is allowed. */
    private var promptCooldown = 0f

    // ---------------------------------------------------------------- layout
    private val board = RectF()
    private var slotR = 0f
    private var pieceR = 0f
    private var layoutW = 0
    private var layoutH = 0
    /** Hint line geometry, computed from the board/tray gap in relayout(). */
    private var hintY = 0f
    private var hintSize = 44f

    // ---------------------------------------------------------------- clock / session
    private var timeSec = 0f
    private var spawnTimer = 0f
    private var running = false
    private var paused = false
    private var lastFrame = 0L

    /** Play budget per launch; only ticks while actually playing. */
    private var remainingSec = TOTAL_PLAY_SEC
    private var timeUp = false

    /** Invoked exactly once when the 10 minutes run out (main thread). */
    var onTimeUp: (() -> Unit)? = null

    /** True once the play budget is exhausted (screen frozen on the notice). */
    val isTimeUp: Boolean
        get() = timeUp

    // ---------------------------------------------------------------- paints
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF6D4C41.toInt()
        textAlign = Paint.Align.CENTER
        textSize = 44f * density
        isFakeBoldText = true
        setShadowLayer(4f * density, 0f, 2f * density, 0x33000000)
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        setShadowLayer(4f * density, 0f, 2f * density, 0x66000000)
    }
    private val timerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF5D4037.toInt()
        textAlign = Paint.Align.RIGHT
        isFakeBoldText = true
        textSize = 40f * density
        setShadowLayer(4f * density, 0f, 2f * density, 0x33FFFFFF)
    }
    private var bgPaint = Paint()

    // ---------------------------------------------------------------- sounds
    private val soundPool: SoundPool = SoundPool.Builder()
        .setMaxStreams(6)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()
    private var snapSoundId = 0
    private var dingSoundId = 0
    private var cheerSoundId = 0
    /**
     * Idle hint voice ("drag each shape into the matching hole"). One
     * resource id; the locale resource rule picks res/raw (English) or
     * res/raw-zh (Chinese) at load time.
     */
    private var promptSoundId = 0
    private var promptStream = 0
    private var soundLoaded = false

    init {
        // Long-press must be swallowed: no context menus on a kid's mashing.
        isLongClickable = true
        setOnLongClickListener { true }
        isClickable = true

        snapSoundId = soundPool.load(context, R.raw.snap, 1)
        dingSoundId = soundPool.load(context, R.raw.ding, 1)
        cheerSoundId = soundPool.load(context, R.raw.cheer, 1)
        promptSoundId = soundPool.load(context, R.raw.prompt, 1)
        soundPool.setOnLoadCompleteListener { _, _, status ->
            if (status == 0) soundLoaded = true
        }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        lastFrame = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDetachedFromWindow() {
        running = false
        stopPrompt()
        Choreographer.getInstance().removeFrameCallback(this)
        super.onDetachedFromWindow()
    }

    fun onPauseGame() {
        paused = true
        stopPrompt()
        lastFrame = 0L
    }

    fun onResumeGame() {
        paused = false
        lastFrame = 0L
    }

    // ---------------------------------------------------------------- game loop

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        if (lastFrame != 0L) {
            val dt = ((frameTimeNanos - lastFrame) / 1_000_000_000f)
                .coerceIn(0f, 0.05f)
            if (!paused) update(dt)
        }
        lastFrame = frameTimeNanos
        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun update(dt: Float) {
        // countdown first: stops exactly at 0, then flips into the time-up state
        remainingSec -= dt
        if (remainingSec <= 0f) {
            remainingSec = 0f
            if (!timeUp) {
                timeUp = true
                dragOf.clear()
                for (p in pieces) p.held = false
                stopPrompt()
                post { onTimeUp?.invoke() }
            }
            return
        }

        timeSec += dt
        ensureLayout()
        if (layoutW == 0) return

        // first round (or after a resize wiped everything): deal a new board
        if (pieces.isEmpty()) startRound()

        // celebration over -> next board
        if (phase == Phase.DONE) {
            doneTimer -= dt
            if (doneTimer <= 0f) {
                roundIndex++
                startRound()
            }
        }

        // pieces ease home / into their holes
        for (i in pieces.indices) {
            val p = pieces[i]
            if (p.snapped) {
                // snap tween with a tiny overshoot: reads as a "click"
                if (p.snapT < 1f) {
                    p.snapT = (p.snapT + dt / SNAP_SEC).coerceAtMost(1f)
                    val e = easeOutBack(p.snapT)
                    p.x = p.snapFromX + (slots[i].cx - p.snapFromX) * e
                    p.y = p.snapFromY + (slots[i].cy - p.snapFromY) * e
                    if (p.snapT >= 1f) {
                        p.x = slots[i].cx
                        p.y = slots[i].cy
                    }
                }
                if (p.popT > 0f) p.popT = (p.popT - dt / POP_SEC).coerceAtLeast(0f)
                p.rot += (0f - p.rot) * minOf(1f, dt * 14f)
            } else if (!p.held) {
                // float back to the tray (no penalty, no bounce-back sound)
                val k = minOf(1f, dt * 9f)
                p.x += (p.homeX - p.x) * k
                p.y += (p.homeY - p.y) * k
                // idle wobble: "pick me up!" - gentle sway, stronger every 3 s
                val nudge = if ((timeSec % 3f) < 0.6f) 2.6f else 1f
                p.rot = p.homeRot + sin(timeSec * 3.2f + i) * 4.5f * nudge
            }
        }

        // idle voice nudge: 5 s without touching a piece and the hint is
        // spoken aloud, then again every 5 s - the moment a piece is picked
        // up or dragged the voice is cut off and the timer restarts
        if (phase == Phase.READY && !timeUp) {
            if (dragOf.isNotEmpty()) {
                promptIdleSec = 0f
                stopPrompt()
            } else {
                promptIdleSec += dt
                if (promptCooldown > 0f) promptCooldown -= dt
                if (promptIdleSec >= PROMPT_IDLE_SEC && promptCooldown <= 0f) {
                    playPrompt()
                    promptCooldown = PROMPT_INTERVAL_SEC
                }
            }
        }

        // ambient floating dots
        spawnTimer -= dt
        if (spawnTimer <= 0f) {
            spawnBubble()
            spawnTimer = 1.8f + Random.nextFloat() * 2.2f
        }

        val bit = bubbles.iterator()
        while (bit.hasNext()) {
            val b = bit.next()
            b.y -= b.vy * dt
            if (b.y + b.r < 0f) bit.remove()
        }

        val pit = particles.iterator()
        while (pit.hasNext()) {
            val p = pit.next()
            p.vy += height * 1.3f * dt
            p.x += p.vx * dt
            p.y += p.vy * dt
            p.life -= dt
            if (p.life <= 0f) pit.remove()
        }

        val rit = rings.iterator()
        while (rit.hasNext()) {
            val r = rit.next()
            r.life -= dt
            if (r.life <= 0f) rit.remove()
        }

        val fit = floatTexts.iterator()
        while (fit.hasNext()) {
            val t = fit.next()
            t.y -= 70f * density * dt
            t.life -= dt
            if (t.life <= 0f) fit.remove()
        }
    }

    /** Compute the board / tray layout; re-deal positions on size change. */
    private fun ensureLayout() {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        if (w == layoutW && h == layoutH) return
        layoutW = w
        layoutH = h
        relayout()
    }

    /**
     * Place the current slots on the board and the pieces in the tray.
     *
     * Both areas use the same grid: one row for up to three pieces, two
     * rows (3+2 / 3x2 / 4+3 / 4x2) for four to eight. The board grid is
     * indexed by [slotCellPerm], so the shapes sit in a different order
     * than the tray - position never gives the answer away.
     */
    private fun relayout() {
        val w = layoutW.toFloat()
        val h = layoutH.toFloat()
        if (w <= 0f || h <= 0f || slots.isEmpty()) return
        val n = slots.size
        val rows = if (n <= 3) 1 else 2
        val cols = if (rows == 1) n else (n + 1) / 2   // ceil(n / 2)

        // two-row boards need a taller panel than the single row
        board.set(w * 0.05f, h * 0.135f, w * 0.95f, if (rows > 1) h * 0.52f else h * 0.50f)

        val spacingX = board.width() / (cols + 0.6f)
        val spacingY = board.height() / (rows + 0.6f)
        slotR = if (rows > 1) {
            minOf(spacingX, spacingY) * 0.46f
        } else {
            minOf(spacingX * 0.44f, board.height() * 0.44f)
        }
        pieceR = slotR

        // board holes: cell k of the shuffled permutation, row-major grid
        for (i in slots.indices) {
            val k = slotCellPerm.getOrElse(i) { i }
            val cx = board.centerX() + cellOffsetX(k, cols, n, spacingX)
            val cy = board.centerY() + cellOffsetY(k, cols, rows, spacingY)
            slots[i].cx = cx
            slots[i].cy = cy
        }

        // tray: pieces keep their own index order, same grid shape
        val trayTop: Float
        if (rows > 1) {
            val traySpacingX = w / (cols + 0.5f)
            val rowY = floatArrayOf(h * 0.655f, h * 0.865f)
            for (i in pieces.indices) {
                val p = pieces[i]
                p.homeX = w / 2f + cellOffsetX(i, cols, n, traySpacingX)
                p.homeY = rowY[i / cols] + p.jitterY
                if (!p.held && !p.snapped) {
                    p.x = p.homeX
                    p.y = p.homeY
                }
            }
            trayTop = rowY[0] - pieceR
        } else {
            val traySpacing = w / (n + 0.5f)
            val rowY = h * 0.745f
            for (i in pieces.indices) {
                val p = pieces[i]
                p.homeX = w / 2f + (i - (n - 1) / 2f) * traySpacing
                p.homeY = rowY + p.jitterY
                if (!p.held && !p.snapped) {
                    p.x = p.homeX
                    p.y = p.homeY
                }
            }
            trayTop = rowY - pieceR
        }

        // hint line lives in the gap between the board and the tray, sized
        // to that gap so it can never collide with either
        val gapTop = board.bottom + 18f * density
        val gap = (trayTop - gapTop).coerceAtLeast(40f * density)
        hintSize = (gap * 0.7f).coerceIn(18f * density, 44f * density)
        hintY = gapTop + gap * 0.5f + hintSize * 0.35f
    }

    /** Horizontal offset of grid cell [k] from the grid center (row-major). */
    private fun cellOffsetX(k: Int, cols: Int, n: Int, spacing: Float): Float {
        val row = k / cols
        val rowCount = if (row == 0) minOf(cols, n) else n - cols
        val col = k - row * cols
        return (col - (rowCount - 1) / 2f) * spacing
    }

    /** Vertical offset of grid cell [k] from the grid center (row-major). */
    private fun cellOffsetY(k: Int, cols: Int, rows: Int, spacing: Float): Float {
        if (rows <= 1) return 0f
        val row = k / cols
        return (row - (rows - 1) / 2f) * spacing
    }

    // ---------------------------------------------------------------- round flow

    private fun startRound() {
        // difficulty ramps 2 -> 8 pieces, then falls back to 2 and climbs
        // again: a slow sawtooth instead of a fixed random range
        val n = 2 + (roundIndex % 7)
        pieces.clear()
        slots.clear()
        dragOf.clear()
        phase = Phase.READY
        dragged = false

        // distinct shapes per round, so every hole is obviously unique
        val order = (0 until ShapeRenderer.COUNT).shuffled().take(n)
        for (shape in order) {
            slots += Slot(shape)
            val w = layoutW.toFloat()
            pieces += Piece(
                shape = shape,
                color = shapes.color(shape),
                x = w / 2f,
                y = layoutH * 0.745f,
                jitterY = (Random.nextFloat() - 0.5f) * layoutH * 0.05f,
                homeRot = (Random.nextFloat() - 0.5f) * 26f
            )
        }
        // shuffle board cells against the tray order: the hole for the
        // first tray piece is rarely the first cell, so matching needs
        // shape recognition, not position
        slotCellPerm = (0 until n).shuffled()
        Log.i(TAG, "round n=$n perm=$slotCellPerm")
        relayout()
        spawnTimer = 0.3f
        // fresh board: restart the idle-nudge countdown from zero
        promptIdleSec = 0f
        promptCooldown = 0f
        stopPrompt()
    }

    /** The piece locks in: click + chime + haptics + confetti at the hole. */
    private fun snapPiece(index: Int) {
        val p = pieces[index]
        if (p.snapped) return
        p.snapped = true
        p.held = false
        p.snapT = 0f
        p.snapFromX = p.x
        p.snapFromY = p.y
        p.popT = 1f
        p.rot = 0f

        val sx = slots[index].cx
        val sy = slots[index].cy

        // a finger still holding a piece that just locked must let go
        dragOf.entries.removeAll { it.value == index }
        stopPrompt()

        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        playSound(snapSoundId, 1f, 1f)
        playSound(dingSoundId, 0.8f, 1f)

        rings += Ring(sx, sy, pieceR * 0.9f, 0.5f, 0.5f, 0xFFFFD54F.toInt())
        repeat(18) {
            val ang = Random.nextFloat() * (Math.PI * 2).toFloat()
            val spd = (0.6f + Random.nextFloat()) * pieceR * 4f
            particles += Particle(
                x = sx, y = sy,
                vx = cos(ang) * spd,
                vy = sin(ang) * spd - pieceR * 2f,
                size = (3f + Random.nextFloat() * 5f) * density,
                color = if (it % 3 == 0) Color.WHITE else palette[it % palette.size],
                life = 0.6f + Random.nextFloat() * 0.5f,
                maxLife = 1.1f
            )
        }

        if (pieces.all { it.snapped }) startCelebrate()
    }

    /** Board complete: applause, confetti rain, praise - then a new board. */
    private fun startCelebrate() {
        phase = Phase.DONE
        doneTimer = CELEBRATE_SEC
        stars++
        dragOf.clear()
        stopPrompt()
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)

        val cx = board.centerX()
        val cy = board.centerY()
        rings += Ring(cx, cy, pieceR * 1.4f, 1.0f, 1.0f, 0xFFFFD54F.toInt())
        repeat(80) {
            val ang = Random.nextFloat() * (Math.PI * 2).toFloat()
            val spd = (0.7f + Random.nextFloat() * 1.6f) * pieceR * 6f
            particles += Particle(
                x = cx + (Random.nextFloat() - 0.5f) * pieceR * 2f,
                y = cy + (Random.nextFloat() - 0.5f) * pieceR * 2f,
                vx = cos(ang) * spd,
                vy = sin(ang) * spd - pieceR * 4f,
                size = (4f + Random.nextFloat() * 7f) * density,
                color = if (it % 4 == 0) Color.WHITE else palette[it % palette.size],
                life = 1.2f + Random.nextFloat() * 0.8f,
                maxLife = 2.0f
            )
        }
        floatTexts += FloatText(
            cx, board.top - 30f * density, 2.2f, 2.2f,
            context.getString(R.string.hint_great), 0xFF2E7D32.toInt()
        )
        playSound(cheerSoundId, 0.9f, 1f)
        playSound(dingSoundId, 1f, 1.1f)
    }

    // ---------------------------------------------------------------- touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = event.actionIndex
                val id = event.getPointerId(i)
                if (timeUp || dragOf.containsKey(id)) return true
                val x = event.getX(i)
                val y = event.getY(i)
                // topmost piece under the finger wins (iterate newest first)
                for (pi in pieces.indices.reversed()) {
                    val p = pieces[pi]
                    if (p.snapped || p.held) continue
                    if (shapes.hit(x, y, p.x, p.y, pieceR)) {
                        p.held = true
                        p.rot = 0f
                        dragOf[id] = pi
                        // touching a piece cancels the voice hint at once
                        promptIdleSec = 0f
                        stopPrompt()
                        break
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    val pi = dragOf[id] ?: continue
                    val p = pieces[pi]
                    if (p.snapped) continue
                    p.x = event.getX(i)
                    p.y = event.getY(i)
                    dragged = true
                    if (promptStream != 0 || promptIdleSec > 0f) {
                        promptIdleSec = 0f
                        stopPrompt()
                    }
                    trySnap(pi)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = event.getPointerId(event.actionIndex)
                val pi = dragOf.remove(id) ?: return true
                val p = pieces[pi]
                if (!p.snapped) {
                    p.held = false
                    trySnap(pi)   // dropped right on the hole = still counts
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                dragOf.clear()
                for (p in pieces) p.held = false
            }
        }
        return true
    }

    /**
     * Snap test: only the piece's OWN hole counts, and the radius is far
     * larger than the visual gap - being roughly over it is enough.
     */
    private fun trySnap(index: Int) {
        val p = pieces[index]
        if (p.snapped) return
        val s = slots[index]
        if (hypot(p.x - s.cx, p.y - s.cy) <= slotR * SNAP_TOL) snapPiece(index)
    }

    // ---------------------------------------------------------------- sound helpers

    private fun playSound(id: Int, vol: Float = 1f, pitch: Float = 1f) {
        if (soundLoaded && id != 0) soundPool.play(id, vol, vol, 1, 0, pitch)
    }

    /** Speak the idle hint once (looping is handled by the 5 s cooldown). */
    private fun playPrompt() {
        if (soundLoaded && promptSoundId != 0) {
            // SoundPool never reports end-of-playback, so a stale stream id
            // must not gate a new play - the 5 s cooldown does that.
            promptStream = soundPool.play(promptSoundId, 1f, 1f, 2, 0, 1f)
            // promptSoundId is a SoundPool handle, not a resource id - log
            // the resolved resource name from R.raw.prompt instead.
            Log.i(TAG, "idle prompt: " + context.resources.getResourceName(R.raw.prompt))
        }
    }

    /** Cut the hint off the moment a piece is touched. */
    private fun stopPrompt() {
        if (promptStream != 0) {
            soundPool.stop(promptStream)
            promptStream = 0
        }
    }

    // ---------------------------------------------------------------- bubbles

    private fun spawnBubble() {
        val w = layoutW.toFloat()
        val h = layoutH.toFloat()
        if (w <= 0f || h <= 0f) return
        if (bubbles.size >= MAX_BUBBLES) return
        val base = minOf(w, h)
        bubbles += Bubble(
            x = w * (0.08f + Random.nextFloat() * 0.84f),
            y = h + base * 0.05f,
            r = base * (0.018f + Random.nextFloat() * 0.022f),
            vy = h * (0.045f + Random.nextFloat() * 0.04f),
            wobPhase = Random.nextFloat() * Math.PI.toFloat() * 2f,
            wobAmp = w * (0.03f + Random.nextFloat() * 0.03f),
            wobSpeed = 0.8f + Random.nextFloat() * 1.0f
        )
    }

    // ---------------------------------------------------------------- rendering

    override fun onDraw(canvas: Canvas) {
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return
        ensureLayout()
        if (pieces.isEmpty()) startRound()

        drawBackground(canvas, w, h)

        for (b in bubbles) drawBubble(canvas, b)

        drawBoard(canvas)

        // slots first, then the pieces above them
        for (s in slots) shapes.drawSlot(canvas, s.shape, s.cx, s.cy, slotR)
        for (p in pieces) drawPiece(canvas, p)

        drawRings(canvas)
        drawParticles(canvas)
        drawFloatTexts(canvas)
        drawHud(canvas, w)

        if (phase == Phase.READY && !dragged && !timeUp) {
            hintPaint.alpha = (170 + 70 * sin(timeSec * 3f)).toInt()
            drawFitted(
                canvas, context.getString(R.string.hint_drag),
                w / 2f, hintY, hintPaint, w * 0.92f, hintSize
            )
            hintPaint.alpha = 255
        }

        if (paused) {
            canvas.drawColor(0x55000000)
        }
        if (timeUp) {
            canvas.drawColor(0x99000000)
            drawFitted(
                canvas, context.getString(R.string.time_up),
                w / 2f, h / 2f, hintPaint, w * 0.92f, 72f * density
            )
        }
    }

    /**
     * Draw [text] centered at (cx, y), shrinking the paint's text size until
     * it fits [maxWidth] - long strings (especially English) must never be
     * cut off at the screen edges.
     */
    private fun drawFitted(
        canvas: Canvas, text: String, cx: Float, y: Float,
        paint: Paint, maxWidth: Float, startSize: Float = 44f * density
    ) {
        paint.textSize = startSize
        var size = startSize
        while (size > 12f * density && paint.measureText(text) > maxWidth) {
            size *= 0.92f
            paint.textSize = size
        }
        canvas.drawText(text, cx, y, paint)
        paint.textSize = startSize
    }

    private fun drawBackground(canvas: Canvas, w: Int, h: Int) {
        val shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            resources.getColor(R.color.play_top),
            resources.getColor(R.color.play_bottom),
            Shader.TileMode.CLAMP
        )
        bgPaint.shader = shader
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
        bgPaint.shader = null
    }

    /** The board: a soft rounded panel the holes are cut into. */
    private fun drawBoard(canvas: Canvas) {
        val pad = 18f * density
        fillPaint.color = 0x33FFFFFF
        canvas.drawRoundRect(
            RectF(board.left - pad, board.top - pad, board.right + pad, board.bottom + pad),
            34f * density, 34f * density, fillPaint
        )
        strokePaint.strokeWidth = 3f * density
        strokePaint.color = 0x33FFFFFF
        canvas.drawRoundRect(
            RectF(board.left - pad, board.top - pad, board.right + pad, board.bottom + pad),
            34f * density, 34f * density, strokePaint
        )
    }

    /** One piece: drop shadow, bevelled shape, pop scale while it locks in. */
    private fun drawPiece(canvas: Canvas, p: Piece) {
        val scale = when {
            p.held -> 1.12f
            else -> 1f + 0.22f * p.popT
        }
        canvas.save()
        canvas.translate(p.x, p.y)

        // shadow: strongest while lifted, gone when seated in the hole
        val shadowA = if (p.held) 70 else (46 * (1f - p.snapT)).toInt()
        if (!p.snapped || p.snapT < 1f || p.held) {
            fillPaint.color = Color.argb(shadowA.coerceIn(0, 255), 60, 30, 10)
            canvas.save()
            canvas.translate(0f, pieceR * 0.92f)
            canvas.scale(scale, scale)
            canvas.drawOval(
                RectF(-pieceR * 0.78f, -pieceR * 0.20f, pieceR * 0.78f, pieceR * 0.20f),
                fillPaint
            )
            canvas.restore()
        }

        canvas.rotate(p.rot)
        canvas.scale(scale, scale)
        shapes.drawPiece(canvas, p.shape, 0f, 0f, pieceR, p.color)
        canvas.restore()
    }

    private fun drawBubble(canvas: Canvas, b: Bubble) {
        val x = b.x + sin(timeSec * b.wobSpeed + b.wobPhase) * b.wobAmp
        fillPaint.color = 0x44FFFFFF
        canvas.drawCircle(x, b.y, b.r, fillPaint)
        strokePaint.strokeWidth = 2f * density
        strokePaint.color = 0x66FFFFFF
        canvas.drawCircle(x, b.y, b.r, strokePaint)
    }

    private fun drawRings(canvas: Canvas) {
        for (ring in rings) {
            val progress = 1f - ring.life / ring.maxLife
            strokePaint.strokeWidth = (5f - 4f * progress) * density
            strokePaint.color = ring.color
            strokePaint.alpha = ((ring.life / ring.maxLife) * 210).toInt()
            canvas.drawCircle(ring.x, ring.y, ring.r0 * (1f + progress * 1.6f), strokePaint)
        }
        strokePaint.alpha = 255
    }

    private fun drawParticles(canvas: Canvas) {
        for (p in particles) {
            val a = (p.life / p.maxLife).coerceIn(0f, 1f)
            fillPaint.color = p.color
            fillPaint.alpha = (a * 255).toInt()
            canvas.drawCircle(p.x, p.y, p.size * (0.5f + a * 0.5f), fillPaint)
        }
        fillPaint.alpha = 255
    }

    private fun drawFloatTexts(canvas: Canvas) {
        for (t in floatTexts) {
            numberPaint.color = t.color
            numberPaint.alpha = ((t.life / t.maxLife).coerceIn(0f, 1f) * 255).toInt()
            drawFitted(canvas, t.text, t.x, t.y, numberPaint, width * 0.92f, 76f * density)
        }
        numberPaint.alpha = 255
        numberPaint.color = Color.WHITE
    }

    /** Progress dots (top-left), star count, countdown (top-right). */
    private fun drawHud(canvas: Canvas, w: Int) {
        val pad = 24f * density
        val dotR = 11f * density
        // up to 8 dots; tighten the gap so they never reach the timer
        val gap = (if (slots.size > 6) 26f else 34f) * density
        val cy = pad + dotR
        for (i in slots.indices) {
            val cx = pad + dotR + i * gap
            val done = pieces.getOrNull(i)?.snapped == true
            fillPaint.color = if (done) 0xFFFFD54F.toInt() else 0x59FFFFFF
            canvas.drawCircle(cx, cy, dotR, fillPaint)
            if (done) {
                strokePaint.strokeWidth = 3f * density
                strokePaint.color = 0xFFFFFFFF.toInt()
                canvas.drawCircle(cx, cy, dotR, strokePaint)
            }
        }

        // star count under the dots
        val starY = cy + dotR + 30f * density
        drawStar(canvas, pad + 12f * density, starY, 13f * density, 0xFFFFD54F.toInt())
        numberPaint.textSize = 32f * density
        numberPaint.textAlign = Paint.Align.LEFT
        numberPaint.color = 0xFF5D4037.toInt()
        numberPaint.setShadowLayer(4f * density, 0f, 2f * density, 0x33FFFFFF)
        canvas.drawText("\u00D7$stars", pad + 32f * density, starY + 11f * density, numberPaint)
        numberPaint.textAlign = Paint.Align.CENTER
        numberPaint.color = Color.WHITE
        numberPaint.setShadowLayer(4f * density, 0f, 2f * density, 0x66000000)

        drawTimer(canvas, w)
    }

    private fun drawStar(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        val path = Path()
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) r else r * 0.45f
            val ang = -Math.PI / 2 + i * Math.PI / 5
            val x = cx + (rad * cos(ang)).toFloat()
            val y = cy + (rad * sin(ang)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        fillPaint.color = color
        canvas.drawPath(path, fillPaint)
    }

    /** Countdown in the top-right corner; turns red and blinks near the end. */
    private fun drawTimer(canvas: Canvas, w: Int) {
        val total = remainingSec.coerceAtLeast(0f).toInt()
        val text = String.format(Locale.US, "%d:%02d", total / 60, total % 60)
        timerPaint.color = when {
            remainingSec <= 60f ->
                if ((remainingSec * 2).toInt() % 2 == 0) 0xFFD32F2F.toInt() else 0x33D32F2F
            remainingSec <= 300f -> 0xFFF57F17.toInt()
            else -> 0xFF5D4037.toInt()
        }
        val pad = 24f * density
        canvas.drawText(text, w - pad, pad + timerPaint.textSize, timerPaint)
    }

    private fun easeOutBack(t: Float): Float {
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val p = t - 1f
        return 1f + c3 * p * p * p + c1 * p * p
    }

    private companion object {
        const val TAG = "ShapePuzzle"

        /** Play budget per launch: 10 minutes (same rule as the siblings). */
        const val TOTAL_PLAY_SEC = 10f * 60f

        /** Snap radius as a multiple of the slot radius: very forgiving. */
        const val SNAP_TOL = 1.45f

        /** Seconds the lock-in tween runs (short: reads as a "click"). */
        const val SNAP_SEC = 0.18f

        /** Seconds the pop-scale after a snap lasts. */
        const val POP_SEC = 0.30f

        /** Seconds the celebration lasts before the next board arrives. */
        const val CELEBRATE_SEC = 2.6f

        /** Idle nudge: speak the hint this long after the last drag. */
        const val PROMPT_IDLE_SEC = 5f

        /** Idle nudge: seconds between two hint voice plays. */
        const val PROMPT_INTERVAL_SEC = 5f

        /** Never let more than this many ambient dots on screen. */
        const val MAX_BUBBLES = 7
    }
}
