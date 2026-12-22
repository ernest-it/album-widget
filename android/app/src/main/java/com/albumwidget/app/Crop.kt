package com.albumwidget.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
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

/** Shows a photo behind a fixed frame; drag and pinch to choose what lands inside the frame. */
@SuppressLint("ViewConstructor")
class CropView(
    context: Context,
    private val bitmap: Bitmap,
    /** Width divided by height of the frame, matching the widget's shape. */
    private val aspect: Float,
    private val initial: Crop?,
) : View(context) {
    private val frame = RectF()
    private var scale = 1f
    private var minScale = 1f
    private var tx = 0f
    private var ty = 0f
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
            val next = maxOf(minOf(scale * detector.scaleFactor, minScale * 8), minScale)
            // Keep the point under the fingers where it is while zooming.
            tx = detector.focusX - (detector.focusX - tx) * (next / scale)
            ty = detector.focusY - (detector.focusY - ty) * (next / scale)
            scale = next
            settle()
            return true
        }
    })

    /** The area inside the frame right now. */
    fun crop() = Crop(
        left = ((frame.left - tx) / (scale * bitmap.width)).coerceIn(0f, 1f),
        top = ((frame.top - ty) / (scale * bitmap.height)).coerceIn(0f, 1f),
        width = (frame.width() / (scale * bitmap.width)).coerceIn(0f, 1f),
        height = (frame.height() / (scale * bitmap.height)).coerceIn(0f, 1f),
    )

    /** Zooms back out so the frame holds as much of the photo as it can. */
    fun reset() {
        scale = minScale
        tx = frame.centerX() - bitmap.width * scale / 2
        ty = frame.centerY() - bitmap.height * scale / 2
        settle()
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        if (w == 0 || h == 0) return
        val margin = 24 * resources.displayMetrics.density
        val frameW = minOf(w - 2 * margin, (h - 2 * margin) * aspect)
        val frameH = frameW / aspect
        frame.set((w - frameW) / 2, (h - frameH) / 2, (w + frameW) / 2, (h + frameH) / 2)
        minScale = maxOf(frameW / bitmap.width, frameH / bitmap.height)
        if (initial == null) {
            reset()
        } else {
            // Show the saved crop, centred, even if the widget's shape changed since.
            scale = maxOf(frameW / (initial.width * bitmap.width), frameH / (initial.height * bitmap.height))
                .let { maxOf(minOf(it, minScale * 8), minScale) }
            tx = frame.centerX() - (initial.left + initial.width / 2) * bitmap.width * scale
            ty = frame.centerY() - (initial.top + initial.height / 2) * bitmap.height * scale
            settle()
        }
    }

    /** Stops the photo from leaving a gap inside the frame. */
    private fun settle() {
        // Not coerceIn: when the photo exactly fills the frame, rounding can put the lower
        // limit a hair above the upper one, and coerceIn throws on that.
        tx = maxOf(minOf(tx, frame.left), frame.right - bitmap.width * scale)
        ty = maxOf(minOf(ty, frame.top), frame.bottom - bitmap.height * scale)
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
                tx += event.x - lastX
                ty += event.y - lastY
                lastX = event.x
                lastY = event.y
                settle()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        photoMatrix.setScale(scale, scale)
        photoMatrix.postTranslate(tx, ty)
        canvas.drawBitmap(bitmap, photoMatrix, photoPaint)
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, frame.top, dimPaint)
        canvas.drawRect(0f, frame.bottom, w, h, dimPaint)
        canvas.drawRect(0f, frame.top, frame.left, frame.bottom, dimPaint)
        canvas.drawRect(frame.right, frame.top, w, frame.bottom, dimPaint)
        canvas.drawRect(frame, edgePaint)
    }
}
