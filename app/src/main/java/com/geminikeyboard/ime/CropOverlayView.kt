package com.geminikeyboard.ime

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/**
 * Interactive image viewer + draggable 4-corner crop box for selecting
 * the exact text region to send to Gemini OCR.
 */
class CropOverlayView(context: Context) : View(context) {

    private var bitmap: Bitmap? = null
    private val imageRect = RectF()
    private val cropRect = RectF()

    private val dimPaint = Paint().apply { color = Color.parseColor("#88000000") }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4C8DF6")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }

    private enum class DragMode { NONE, MOVE, TL, TR, BL, BR }
    private var dragMode = DragMode.NONE
    private var lastX = 0f
    private var lastY = 0f

    fun setBitmap(bmp: Bitmap) {
        bitmap = bmp
        computeImageRect()
        // Default crop box covers 85% of image
        val padX = imageRect.width() * 0.08f
        val padY = imageRect.height() * 0.08f
        cropRect.set(
            imageRect.left + padX,
            imageRect.top + padY,
            imageRect.right - padX,
            imageRect.bottom - padY
        )
        invalidate()
    }

    fun getCroppedBitmap(): Bitmap? {
        val bmp = bitmap ?: return null
        if (imageRect.width() <= 0f || imageRect.height() <= 0f) return bmp

        val scaleX = bmp.width / imageRect.width()
        val scaleY = bmp.height / imageRect.height()

        val left = ((cropRect.left - imageRect.left) * scaleX).toInt().coerceIn(0, bmp.width - 1)
        val top = ((cropRect.top - imageRect.top) * scaleY).toInt().coerceIn(0, bmp.height - 1)
        val right = ((cropRect.right - imageRect.left) * scaleX).toInt().coerceIn(left + 1, bmp.width)
        val bottom = ((cropRect.bottom - imageRect.top) * scaleY).toInt().coerceIn(top + 1, bmp.height)

        return Bitmap.createBitmap(bmp, left, top, right - left, bottom - top)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (bitmap != null) {
            computeImageRect()
            if (cropRect.isEmpty) {
                cropRect.set(imageRect)
            } else {
                cropRect.intersect(imageRect)
            }
        }
    }

    private fun computeImageRect() {
        val bmp = bitmap ?: return
        if (width <= 0 || height <= 0) return
        val scale = minOf(width.toFloat() / bmp.width, height.toFloat() / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val left = (width - dw) / 2f
        val top = (height - dh) / 2f
        imageRect.set(left, top, left + dw, top + dh)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#111318"))
        val bmp = bitmap ?: return
        if (imageRect.isEmpty) computeImageRect()

        canvas.drawBitmap(bmp, null, imageRect, null)

        // Dim outside crop rectangle
        canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, cropRect.top, dimPaint)
        canvas.drawRect(imageRect.left, cropRect.bottom, imageRect.right, imageRect.bottom, dimPaint)
        canvas.drawRect(imageRect.left, cropRect.top, cropRect.left, cropRect.bottom, dimPaint)
        canvas.drawRect(cropRect.right, cropRect.top, imageRect.right, cropRect.bottom, dimPaint)

        // Crop border & corner handles
        canvas.drawRect(cropRect, borderPaint)
        val r = 18f
        canvas.drawCircle(cropRect.left, cropRect.top, r, handlePaint)
        canvas.drawCircle(cropRect.right, cropRect.top, r, handlePaint)
        canvas.drawCircle(cropRect.left, cropRect.bottom, r, handlePaint)
        canvas.drawCircle(cropRect.right, cropRect.bottom, r, handlePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (bitmap == null) return false
        val x = event.x
        val y = event.y
        val touchRadius = 64f
        val minSize = 70f

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                dragMode = when {
                    hypot(x - cropRect.left, y - cropRect.top) < touchRadius -> DragMode.TL
                    hypot(x - cropRect.right, y - cropRect.top) < touchRadius -> DragMode.TR
                    hypot(x - cropRect.left, y - cropRect.bottom) < touchRadius -> DragMode.BL
                    hypot(x - cropRect.right, y - cropRect.bottom) < touchRadius -> DragMode.BR
                    cropRect.contains(x, y) -> DragMode.MOVE
                    else -> DragMode.NONE
                }
                lastX = x
                lastY = y
                return dragMode != DragMode.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastX
                val dy = y - lastY
                when (dragMode) {
                    DragMode.TL -> {
                        cropRect.left = (cropRect.left + dx).coerceIn(imageRect.left, cropRect.right - minSize)
                        cropRect.top = (cropRect.top + dy).coerceIn(imageRect.top, cropRect.bottom - minSize)
                    }
                    DragMode.TR -> {
                        cropRect.right = (cropRect.right + dx).coerceIn(cropRect.left + minSize, imageRect.right)
                        cropRect.top = (cropRect.top + dy).coerceIn(imageRect.top, cropRect.bottom - minSize)
                    }
                    DragMode.BL -> {
                        cropRect.left = (cropRect.left + dx).coerceIn(imageRect.left, cropRect.right - minSize)
                        cropRect.bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + minSize, imageRect.bottom)
                    }
                    DragMode.BR -> {
                        cropRect.right = (cropRect.right + dx).coerceIn(cropRect.left + minSize, imageRect.right)
                        cropRect.bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + minSize, imageRect.bottom)
                    }
                    DragMode.MOVE -> {
                        val w = cropRect.width()
                        val h = cropRect.height()
                        val nl = (cropRect.left + dx).coerceIn(imageRect.left, imageRect.right - w)
                        val nt = (cropRect.top + dy).coerceIn(imageRect.top, imageRect.bottom - h)
                        cropRect.set(nl, nt, nl + w, nt + h)
                    }
                    DragMode.NONE -> return false
                }
                lastX = x
                lastY = y
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragMode = DragMode.NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
