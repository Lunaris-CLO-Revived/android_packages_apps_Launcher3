/*
 * Copyright (C) 2026 Lunaris CLO
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.launcher3.folder

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.android.launcher3.folder.PopupFolderConfig.Style
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Live animated preview for Popup folder settings, ported from Home Up's
 * PopupFolderAnimatedPreviewView (Grid, Circular, Arc and Rail).
 */
class PopupFolderPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var style: Style = Style.ARC
    private var sizeFactor: Float = 1.0f
    private var blurEnabled: Boolean = true
    private var progress: Float = 1f
    private var animator: ValueAnimator? = null

    private val isDarkTheme =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private val wallpaperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isDarkTheme) Color.parseColor("#1D2330") else Color.parseColor("#DCE6F5")
    }
    private val homeIconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isDarkTheme) Color.argb(110, 255, 255, 255) else Color.argb(95, 28, 36, 52)
    }
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bandPath = Path()

    private val homeColors = intArrayOf(
        0xFFF06292.toInt(), 0xFFFF8A50.toInt(), 0xFF26C6DA.toInt(), 0xFF7C4DFF.toInt(),
        0xFF42A5F5.toInt(), 0xFF4DB6AC.toInt(), 0xFF7E57C2.toInt(), 0xFFFBC02D.toInt(),
    )
    private val folderColors = intArrayOf(
        0xFF4DB6AC.toInt(), 0xFFEA4335.toInt(), 0xFFFBC02D.toInt(), 0xFF34A853.toInt(),
        0xFF24B5E0.toInt(), 0xFFFA7B17.toInt(), 0xFFA142F4.toInt(), 0xFFF439A0.toInt(),
        0xFF00ACC1.toInt(),
    )

    fun refresh(animate: Boolean) {
        val newStyle = PopupFolderConfig.getStyle(context)
        val newSize = PopupFolderConfig.getSize(context).scaleFactor
        val newBlur = PopupFolderConfig.isBlurEnabled(context)
        val changed = newStyle != style || newSize != sizeFactor || newBlur != blurEnabled
        style = newStyle
        sizeFactor = newSize
        blurEnabled = newBlur

        if (animate && changed) {
            animator?.cancel()
            progress = 0f
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = PopupFolderConfig.OPEN_DURATION_MS
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            progress = 1f
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val density = resources.displayMetrics.density
        val r = 20f * density
        val open = ((progress - PopupFolderConfig.PRESS_PHASE_END) /
            (1f - PopupFolderConfig.PRESS_PHASE_END)).coerceIn(0f, 1f)

        // Rounded wallpaper mockup card
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, wallpaperPaint)

        // Subtle background grid icons
        val cols = 4
        val rows = 3
        val padX = width * 0.10f
        val padY = height * 0.13f
        val cellW = (width - padX * 2f) / cols
        val cellH = (height - padY * 2f) / rows
        val miniSide = minOf(cellW, cellH) * 0.56f
        val dimFactor = 1f - 0.30f * open
        var idx = 0
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val cx = padX + cellW * (col + 0.5f)
                val cy = padY + cellH * (row + 0.5f)
                homeIconPaint.color = homeColors[idx % homeColors.size]
                homeIconPaint.alpha = (185 * dimFactor).roundToInt()
                val h = miniSide / 2f
                canvas.drawRoundRect(cx - h, cy - h, cx + h, cy + h, h * 0.56f, h * 0.56f, homeIconPaint)
                labelPaint.alpha = (110 * dimFactor).roundToInt()
                canvas.drawRoundRect(cx - h * 0.65f, cy + h + 3f * density, cx + h * 0.65f, cy + h + 5.5f * density, 2f * density, 2f * density, labelPaint)
                idx++
            }
        }

        val bandColor = if (isDarkTheme) {
            Color.argb(if (blurEnabled) 170 else 230, 48, 54, 66)
        } else {
            Color.argb(if (blurEnabled) 196 else 242, 248, 250, 255)
        }
        val pillColor = if (isDarkTheme) Color.argb(215, 36, 40, 48) else Color.argb(232, 242, 244, 248)
        val dotColor = if (isDarkTheme) Color.WHITE else Color.parseColor("#242934")

        val boxDim = minOf(width.toFloat(), height.toFloat()) * 0.86f * sizeFactor
        val cx = width / 2f
        val cy = if (style == Style.ARC || style == Style.RAIL) height * 0.43f else height * 0.5f
        val rect = RectF(cx - boxDim / 2f, cy - boxDim / 2f, cx + boxDim / 2f, cy + boxDim / 2f)

        if (style == Style.GRID) {
            cardPaint.color = bandColor
            cardPaint.alpha = (Color.alpha(bandColor) * open).roundToInt()
            val cw = rect.width() * 0.82f * open
            val ch = rect.height() * 0.78f * open
            val card = RectF(cx - cw / 2f, cy - ch / 2f, cx + cw / 2f, cy + ch / 2f)
            canvas.drawRoundRect(card, 18f * density, 18f * density, cardPaint)
            val gSide = minOf(cw, ch) * 0.22f
            for (i in 0 until 9) {
                val gx = card.left + card.width() * ((i % 3) + 0.5f) / 3f
                val gy = card.top + card.height() * ((i / 3) + 0.5f) / 3f
                iconPaint.color = folderColors[i % folderColors.size]
                iconPaint.alpha = (255 * open).roundToInt()
                val gh = gSide / 2f
                canvas.drawRoundRect(gx - gh, gy - gh, gx + gh, gy + gh, gh * 0.58f, gh * 0.58f, iconPaint)
            }
            return
        }

        val count = PopupFolderConfig.visibleCount(style)
        val iconPx = PopupFolderConfig.iconSideRatio(style) * boxDim
        val p0 = PopupFolderConfig.iconPosition(style, 0f, count, boxDim, boxDim, 10f * density)

        bandPaint.color = bandColor
        bandPaint.strokeWidth = iconPx * 1.92f
        bandPath.rewind()
        if (style == Style.ARC || style == Style.RAIL) {
            val y0 = max(p0.y, 2f)
            val arcR = (p0.x * p0.x + y0 * y0) / (2f * y0)
            val sweepHalf = Math.toDegrees(asin((abs(p0.x) / arcR).coerceIn(0f, 1f)).toDouble()).toFloat()
            val curR = arcR * open.coerceAtLeast(0.01f)
            val arcCy = cy + arcR
            bandPath.addArc(cx - curR, arcCy - curR, cx + curR, arcCy + curR, -90f - sweepHalf, sweepHalf * 2f)
        } else {
            bandPath.addCircle(cx, cy, hypot(p0.x, p0.y) * open, Path.Direction.CW)
        }
        canvas.drawPath(bandPath, bandPaint)

        for (i in 0 until count) {
            val pos = PopupFolderConfig.iconPosition(style, i.toFloat(), count, boxDim, boxDim, 10f * density)
            val side = iconPx * PopupFolderConfig.iconScale(style, pos.depth)
            val ix = cx + pos.x * open
            val iy = cy + pos.y * open
            val ih = side / 2f
            iconPaint.color = folderColors[i % folderColors.size]
            val a = if (style == Style.CIRCULAR && i == count - 1) PopupFolderConfig.TAIL_ALPHA else 1f
            iconPaint.alpha = (255 * a * open).roundToInt()
            canvas.drawRoundRect(ix - ih, iy - ih, ix + ih, iy + ih, ih * 0.56f, ih * 0.56f, iconPaint)
        }

        // Tiny < ⊞ > switcher pill
        val pillW = 46f * density
        val pillH = 16f * density
        val pillCy = if (style == Style.CIRCULAR) cy else cy + max(p0.y, 10f * density) + iconPx * 1.15f
        pillPaint.color = pillColor
        pillPaint.alpha = (Color.alpha(pillColor) * open).roundToInt()
        val pill = RectF(cx - pillW / 2f, pillCy - pillH / 2f, cx + pillW / 2f, pillCy + pillH / 2f)
        canvas.drawRoundRect(pill, pillH / 2f, pillH / 2f, pillPaint)
        dotPaint.color = dotColor
        dotPaint.alpha = (230 * open).roundToInt()
        for (d in -1..1) {
            canvas.drawCircle(cx + d * 8f * density, pillCy, 1.5f * density, dotPaint)
        }
    }
}
