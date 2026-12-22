package com.albumwidget.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View

/**
 * The part of a photo the widget shows, as fractions of the photo's width and height.
 * It only changes the widget's picture; the photo itself is never altered.
 */
data class Crop(val left: Float, val top: Float, val width: Float, val height: Float)

/** Remembers the widget crop chosen for each photo. */
class CropStore(context: Context) {
    private val prefs = context.getSharedPreferences("crops", Context.MODE_PRIVATE)

    fun get(photoId: String): Crop? {
        val parts = prefs.getString(photoId, null)?.split(",")?.mapNotNull { it.toFloatOrNull() }
        return if (parts?.size == 4) Crop(parts[0], parts[1], parts[2], parts[3]) else null
    }

    fun set(photoId: String, crop: Crop?) {
        if (crop == null) prefs.edit().remove(photoId).apply()
        else prefs.edit().putString(photoId, "${crop.left},${crop.top},${crop.width},${crop.height}").apply()
    }

    fun clear() = prefs.edit().clear().apply()
}

/**
 * The sums behind the crop screen: where the frame sits, how big the photo is drawn, and
 * how far it may move. Kept free of Android classes so it can be tested on its own.
 */
class CropMath(private val photoW: Int, private val photoH: Int) {
    var left = 0f; private set
    var top = 0f; private set
    var right = 0f; private set
    var bottom = 0f; private set
    var scale = 1f; private set
    var tx = 0f; private set
    var ty = 0f; private set
    private var minScale = 1f

    private val centerX get() = (left + right) / 2
    private val centerY get() = (top + bottom) / 2

    /** Places the frame in a [w] by [h] view and shows [initial], or the whole photo's middle. */
    fun layout(w: Float, h: Float, margin: Float, aspect: Float, initial: Crop?) {
        val shape = if (aspect.isFinite() && aspect > 0f) aspect else 1f
        val frameW = maxOf(minOf(w - 2 * margin, (h - 2 * margin) * shape), 1f)
        val frameH = frameW / shape
        left = (w - frameW) / 2
        top = (h - frameH) / 2
        right = left + frameW
        bottom = top + frameH
        minScale = maxOf(frameW / photoW, frameH / photoH)
        if (initial == null || initial.width <= 0f || initial.height <= 0f) {
            reset()
        } else {
            // Show the saved crop, centred, even if the widget's shape changed since.
            scale = limit(maxOf(frameW / (initial.width * photoW), frameH / (initial.height * photoH)))
            tx = centerX - (initial.left + initial.width / 2) * photoW * scale
            ty = centerY - (initial.top + initial.height / 2) * photoH * scale
            settle()
        }
    }

    /** Zooms back out so the frame holds as much of the photo as it can. */
    fun reset() {
        scale = minScale
        tx = centerX - photoW * scale / 2
        ty = centerY - photoH * scale / 2
        settle()
    }

    fun pan(dx: Float, dy: Float) {
        tx += dx
        ty += dy
        settle()
    }

    /** Zooms by [factor], keeping the point under the fingers where it is. */
    fun zoom(factor: Float, focusX: Float, focusY: Float) {
        if (!factor.isFinite() || factor <= 0f) return
        val next = limit(scale * factor)
        tx = focusX - (focusX - tx) * (next / scale)
        ty = focusY - (focusY - ty) * (next / scale)
        scale = next
        settle()
    }

    /** The area inside the frame right now. */
    fun crop(): Crop {
        val width = between((right - left) / (scale * photoW), 0.001f, 1f)
        val height = between((bottom - top) / (scale * photoH), 0.001f, 1f)
        return Crop(
            left = between((left - tx) / (scale * photoW), 0f, 1f - width),
            top = between((top - ty) / (scale * photoH), 0f, 1f - height),
            width = width,
            height = height,
        )
    }

    private fun limit(value: Float) = between(value, minScale, minScale * 8)

    /** Stops the photo from leaving a gap inside the frame. */
    private fun settle() {
        tx = between(tx, right - photoW * scale, left)
        ty = between(ty, bottom - photoH * scale, top)
    }

    /**
     * Like coerceIn, but never throws: when the photo exactly fills the frame, rounding can
     * put the lower limit a hair above the upper one.
     */
    private fun between(value: Float, low: Float, high: Float): Float {
        if (value.isNaN()) return low
        return maxOf(minOf(value, high), low)
    }
}

/** Shows a photo behind a fixed frame; drag and pinch to choose what lands inside the frame. */
@SuppressLint("ViewConstructor")
class CropView(
    context: Context,
    private val bitmap: Bitmap,
    /** Width divided by height of the frame, matching the widget's shape. */
    private val aspect: Float,
    private val initial: Crop?,
) : View(context) {
    private val math = CropMath(bitmap.width, bitmap.height)
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    private val photoMatrix = Matrix()
    private val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dimPaint = Paint().apply { color = 0xB0000000.toInt() }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2 * resources.displayMetrics.density
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            math.zoom(detector.scaleFactor, detector.focusX, detector.focusY)
            invalidate()
            return true
        }
    })

    /** The area inside the frame right now. */
    fun crop() = math.crop()

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        if (w == 0 || h == 0) return
        math.layout(w.toFloat(), h.toFloat(), 24 * resources.displayMetrics.density, aspect, initial)
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                dragging = true
            }
            // A second finger starts a pinch; don't let the photo jump when one lifts.
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> dragging = false
            MotionEvent.ACTION_MOVE -> if (dragging && !pinch.isInProgress) {
                math.pan(event.x - lastX, event.y - lastY)
                lastX = event.x
                lastY = event.y
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        photoMatrix.setScale(math.scale, math.scale)
        photoMatrix.postTranslate(math.tx, math.ty)
        canvas.drawBitmap(bitmap, photoMatrix, photoPaint)
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, math.top, dimPaint)
        canvas.drawRect(0f, math.bottom, w, h, dimPaint)
        canvas.drawRect(0f, math.top, math.left, math.bottom, dimPaint)
        canvas.drawRect(math.right, math.top, w, math.bottom, dimPaint)
        canvas.drawRect(math.left, math.top, math.right, math.bottom, edgePaint)
    }
}
