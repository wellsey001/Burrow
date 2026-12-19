package com.wellsey.burrow

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/**
 * The opening animation: the logo does its party trick, then the name appears.
 *
 * It plays when the app is opened fresh from its icon. Coming back to the app, rotating the phone, or
 * arriving from a notification or another app skips it. A tap skips it too, and so does turning
 * animations off in the phone's settings. The app loads underneath while it plays.
 */
object Opening {
    private fun prefs(context: Context) = context.getSharedPreferences("opening", Context.MODE_PRIVATE)

    /** Whether it plays at all: the "Opening animation" switch in this app's settings. */
    fun isOn(context: Context): Boolean = prefs(context).getBoolean("on", true)

    fun setOn(context: Context, on: Boolean) = prefs(context).edit().putBoolean("on", on).apply()

    /** [colour] is what the animation starts on. It covers the app straight away, so nothing flashes up first. */
    fun play(activity: Activity, savedInstanceState: Bundle?, resource: Int, colour: Int) {
        val intent = activity.intent
        val fromIcon = intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
        if (savedInstanceState != null || !fromIcon || !ValueAnimator.areAnimatorsEnabled() || !isOn(activity)) return
        val root = activity.window.decorView as? ViewGroup ?: return
        val view = OpeningView(activity)
        view.setBackgroundColor(colour)
        view.onFinished = {
            view.animate().alpha(0f).setDuration(220).withEndAction { root.removeView(view) }.start()
        }
        root.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.load(resource)
    }
}

/** Plays one animation. Full screen by default; [crop] shows just the logo and name, for use inside a page. */
@SuppressLint("ViewConstructor")
class OpeningView(context: Context, private val crop: Boolean = false) : View(context) {
    /** Called once, when the animation ends or is tapped away. Full screen only. */
    var onFinished: (() -> Unit)? = null
    private var clip: OpeningClip? = null
    private var seconds = 0f
    private var last = 0L
    private var finished = false

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    fun load(resource: Int) {
        val res = context.applicationContext.resources
        thread(name = "opening") {
            val loaded = runCatching { res.openRawResource(resource).use { OpeningClip(it) } }.getOrNull()
            post {
                if (loaded == null) finish() else {
                    clip = loaded
                    replay()
                }
            }
        }
    }

    fun replay() {
        // With animations turned off, go straight to the finished picture
        seconds = if (ValueAnimator.areAnimatorsEnabled()) 0f else clip?.length ?: 0f
        last = 0L
        invalidate()
    }

    private fun finish() {
        if (finished) return
        finished = true
        onFinished?.invoke()
    }

    override fun onDraw(canvas: Canvas) {
        val c = clip ?: return
        val now = SystemClock.uptimeMillis()
        // If the phone is busy starting the app, slow down rather than skip the good bit
        if (last != 0L) seconds += min(now - last, 40L) / 1000f
        last = now

        canvas.drawColor(c.background)
        val save = canvas.save()
        if (crop) {
            val s = min(width / 108f, height / CROP_HEIGHT)
            canvas.translate(width / 2f - 54f * s, height / 2f - (CROP_TOP + CROP_HEIGHT / 2) * s)
            canvas.scale(s, s)
        } else {
            val s = min(min(width / 108f, height / 192f), 4.6f * resources.displayMetrics.density)
            canvas.translate(width / 2f - 54f * s, height / 2f - 96f * s)
            canvas.scale(s, s)
        }
        c.draw(canvas, seconds)
        canvas.restoreToCount(save)

        when {
            seconds < c.length -> postInvalidateOnAnimation()
            crop || finished -> Unit
            seconds < c.length + HOLD -> postInvalidateOnAnimation()
            else -> post { finish() }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) if (crop) replay() else finish()
        return true
    }

    private companion object {
        const val HOLD = 0.2f
        const val CROP_TOP = 38f
        const val CROP_HEIGHT = 112f
    }
}

/**
 * A recorded animation: shapes, colours, and where each one goes at every 30th of a second.
 * Positions are blended between frames, so it's smooth at whatever rate the screen runs.
 */
class OpeningClip(input: InputStream) {
    private class Op(val shape: Int, val paint: Int, val clip: Int, val alpha: Int, val dash: FloatArray?, val at: FloatArray) {
        /** The same piece in the next frame, if it's still there. */
        var next: Op? = null
    }

    private class Clip(val shape: Int, val at: FloatArray)

    val background: Int
    val length: Float
    private val fps: Float
    private val shapes: Array<Path>
    private val paints: Array<Array<Paint>>
    private val clips: Array<Array<Clip>>
    private val frames: Array<Array<Op>>
    private val matrix = Matrix()
    private val values = FloatArray(9).also { it[8] = 1f }
    private val scratch = Path()

    init {
        val d = DataInputStream(GZIPInputStream(input).buffered())
        require(d.readInt() == 0x4F50454E && d.readByte().toInt() == 1)
        fps = d.readFloat()
        background = d.readInt()
        shapes = Array(d.readShort().toInt()) { readPath(d) }
        val gradients = Array(d.readShort().toInt()) { readGradient(d) }
        paints = Array(d.readShort().toInt()) { readPaints(d, gradients) }
        clips = Array(d.readShort().toInt()) { Array(d.readUnsignedByte()) { Clip(d.readShort().toInt(), readPlace(d)) } }
        frames = Array(d.readShort().toInt()) {
            Array(d.readShort().toInt()) {
                val shape = d.readShort().toInt()
                val paint = d.readShort().toInt()
                val clip = d.readShort().toInt()
                val alpha = d.readUnsignedByte()
                val dash = if (d.readByte().toInt() == 1) FloatArray(3) { d.readFloat() } else null
                Op(shape, paint, clip, alpha, dash, readPlace(d))
            }
        }
        length = (frames.size - 1) / fps
        for (i in 0 until frames.size - 1) {
            // Match pieces by look, in drawing order: the second "t" in this frame is the second "t" in the next
            val waiting = HashMap<Int, ArrayDeque<Op>>()
            frames[i + 1].forEach { waiting.getOrPut(it.shape * 4096 + it.paint) { ArrayDeque() }.addLast(it) }
            frames[i].forEach { it.next = waiting[it.shape * 4096 + it.paint]?.removeFirstOrNull() }
        }
    }

    fun draw(canvas: Canvas, seconds: Float) {
        val at = min(max(seconds, 0f), length) * fps
        val i = at.toInt()
        val k = at - i
        for (op in frames[i]) {
            val to = op.next
            val save = canvas.save()
            if (op.clip >= 0) {
                val now = clips[op.clip]
                val then = to?.clip?.takeIf { it >= 0 }?.let { clips[it] }
                now.forEachIndexed { n, c ->
                    val t = then?.getOrNull(n)?.takeIf { it.shape == c.shape }
                    place(c.at, t?.at, k)
                    scratch.reset()
                    shapes[c.shape].transform(matrix, scratch)
                    canvas.clipPath(scratch)
                }
            }
            place(op.at, to?.at, k)
            canvas.concat(matrix)
            val alpha = if (to == null) op.alpha.toFloat() else op.alpha + (to.alpha - op.alpha) * k
            for (p in paints[op.paint]) {
                val full = p.alpha
                p.alpha = (full * alpha / 255f).toInt()
                if (p.style == Paint.Style.STROKE) p.pathEffect = op.dash?.let { a ->
                    val b = to?.dash ?: a
                    DashPathEffect(floatArrayOf(a[0], a[1]), a[2] + (b[2] - a[2]) * k)
                }
                canvas.drawPath(shapes[op.shape], p)
                p.alpha = full
            }
            canvas.restoreToCount(save)
        }
    }

    private fun place(a: FloatArray, b: FloatArray?, k: Float) {
        for (n in 0 until 6) values[ORDER[n]] = if (b == null) a[n] else a[n] + (b[n] - a[n]) * k
        matrix.setValues(values)
    }

    private fun readPlace(d: DataInputStream) = FloatArray(6) { d.readFloat() }

    private fun readPath(d: DataInputStream) = Path().apply {
        fun f() = d.readFloat()
        repeat(d.readShort().toInt()) {
            when (d.readByte().toInt()) {
                0 -> moveTo(f(), f())
                1 -> lineTo(f(), f())
                2 -> quadTo(f(), f(), f(), f())
                3 -> cubicTo(f(), f(), f(), f(), f(), f())
                else -> close()
            }
        }
    }

    private fun readGradient(d: DataInputStream): Shader {
        val radial = d.readByte().toInt() == 1
        val p = FloatArray(4) { d.readFloat() }
        val n = d.readUnsignedByte()
        val stops = FloatArray(n)
        val colours = IntArray(n)
        for (i in 0 until n) {
            stops[i] = d.readFloat()
            colours[i] = d.readInt()
        }
        return if (radial) RadialGradient(p[0], p[1], p[2], colours, stops, Shader.TileMode.CLAMP)
        else LinearGradient(p[0], p[1], p[2], p[3], colours, stops, Shader.TileMode.CLAMP)
    }

    /** A fill, an outline, or both. */
    private fun readPaints(d: DataInputStream, gradients: Array<Shader>): Array<Paint> {
        val flags = d.readByte().toInt()
        val fill = d.readInt()
        val fillGradient = d.readShort().toInt()
        val stroke = d.readInt()
        val strokeGradient = d.readShort().toInt()
        val width = d.readFloat()
        val cap = d.readByte().toInt()
        val join = d.readByte().toInt()
        val out = ArrayList<Paint>(2)
        if (flags and 1 != 0) out += Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fill
            if (fillGradient >= 0) shader = gradients[fillGradient]
        }
        if (flags and 2 != 0) out += Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = stroke
            strokeWidth = width
            strokeCap = Paint.Cap.values()[cap]
            strokeJoin = Paint.Join.values()[join]
            if (strokeGradient >= 0) shader = gradients[strokeGradient]
        }
        return out.toTypedArray()
    }

    private companion object {
        /** Where each of a, b, c, d, e, f sits in Android's 3 by 3 matrix. */
        val ORDER = intArrayOf(0, 3, 1, 4, 2, 5)
    }
}
