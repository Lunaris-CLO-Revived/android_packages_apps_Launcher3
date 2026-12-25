/*
 * Copyright (C) 2026 Lunaris CLO
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.launcher3.folder

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.VibrationEffect
import android.util.Log
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import androidx.core.graphics.ColorUtils
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.folder.PopupFolderConfig.Style
import com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_FOLDER_OPEN
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.util.VibratorWrapper
import com.android.launcher3.views.ActivityContext
import com.android.launcher3.views.BaseDragLayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Interactive One UI Home Up style popup folder overlay supporting Circular, Arc and Rail modes
 * with smooth continuous dragging, configurable flick physics, frosted glass band blur,
 * bottom switcher pill (< grid >) and per-slot detent haptics.
 */
@SuppressLint("ViewConstructor")
class PopupFolderOverlayView(
    private val launcher: Launcher,
    private val folderIcon: FolderIcon,
    private val style: Style,
    private val sizeFactor: Float,
    private val flickDistance: Int,
    private val flickSpeed: Int,
    private val blurEnabled: Boolean,
    private val hapticsEnabled: Boolean,
) : AbstractFloatingView(launcher, null) {

    private data class SlotEntry(
        val item: WorkspaceItemInfo,
        val drawable: Drawable,
        val dotCount: Int,
    )

    private data class DrawnSlot(
        val entryIndex: Int,
        val cx: Float,
        val cy: Float,
        val side: Float,
        val alpha: Float,
        val rect: RectF,
    )

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(launcher).scaledTouchSlop
    private val entries: List<SlotEntry>
    private val visibleCount: Int
    private val closedRect = RectF()
    private val boxRect = RectF()
    private val pillRect = RectF()
    private val bandPath = Path()
    private val blurClipPath = Path()
    private val arrowPath = Path()
    private val launchAnchor = View(launcher)
    private val drawnSlots = ArrayList<DrawnSlot>(12)

    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bandStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val pillGlyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dp(2.0f)
    }
    private val pillDotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5722")
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
        textSize = dp(10.5f)
    }
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var blurredBackdropNode: RenderNode? = null
    private var backdropBitmap: Bitmap? = null
    private var openProgressRaw = 0f
    private var scrollOffset = 0f
    private var lastDetentSlot = 0
    private var activeAnimator: ValueAnimator? = null
    private var flingAnimator: ValueAnimator? = null
    private var isClosing = false
    private var geometryReady = false

    // Touch / drag state
    private var velocityTracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var lastTouchX = 0f
    private var lastAngleRad = 0.0
    private var isDragging = false
    private var pressedSlotEntry = -1
    private var pressedPillBtn = PILL_NONE
    private var lastSlotTimeMs = 0L

    private val isDarkTheme: Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private val surfaceTint: Int
    private val pillTint: Int
    private val glyphColor: Int
    private val strokeTint: Int

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusableInTouchMode = true

        val items = folderIcon.folder.info.getContents()
        entries = items.mapNotNull { info ->
            if (info is WorkspaceItemInfo) {
                val drawable = info.newIcon(launcher)
                val dot = launcher.getDotInfoForItem(info)?.notificationCount ?: 0
                SlotEntry(info, drawable, dot)
            } else {
                null
            }
        }
        visibleCount = PopupFolderConfig.visibleCount(style)

        val folderBg = folderIcon.folderBackground.bgColor
        val baseColor = if (Color.alpha(folderBg) > 32) {
            ColorUtils.setAlphaComponent(folderBg, 255)
        } else if (isDarkTheme) {
            Color.parseColor("#2A2D34")
        } else {
            Color.parseColor("#F4F4F6")
        }
        surfaceTint = if (blurEnabled) {
            ColorUtils.setAlphaComponent(baseColor, if (isDarkTheme) 158 else 188)
        } else {
            ColorUtils.setAlphaComponent(baseColor, if (isDarkTheme) 228 else 242)
        }
        pillTint = if (isDarkTheme) {
            Color.argb(215, 44, 47, 54)
        } else {
            Color.argb(232, 245, 245, 248)
        }
        glyphColor = if (isDarkTheme) Color.parseColor("#F2F4F8") else Color.parseColor("#1B1E23")
        strokeTint = if (isDarkTheme) Color.argb(48, 255, 255, 255) else Color.argb(38, 0, 0, 0)

        bandPaint.color = surfaceTint
        bandStrokePaint.color = strokeTint
        pillPaint.color = pillTint
        pillStrokePaint.color = strokeTint
        pillGlyphPaint.color = glyphColor
        pillDotPaint.color = glyphColor
        scrimPaint.color = if (isDarkTheme) Color.argb(90, 0, 0, 0) else Color.argb(42, 0, 0, 0)

        launchAnchor.visibility = View.INVISIBLE
        addView(launchAnchor, LayoutParams(1, 1))
    }

    private fun dp(value: Float): Float = value * density

    private fun openFraction(): Float =
        ((openProgressRaw - PopupFolderConfig.PRESS_PHASE_END) /
            (1f - PopupFolderConfig.PRESS_PHASE_END)).coerceIn(0f, 1f)

    private fun iconSide(): Float =
        PopupFolderConfig.iconSideRatio(style) * minOf(boxRect.width(), boxRect.height())

    private fun computeClosedRect() {
        val dl = launcher.dragLayer
        val loc = Rect()
        val ok = dl.getDescendantRectRelativeToSelf(folderIcon, loc) > 0f
        if (ok && !loc.isEmpty) {
            val side = minOf(loc.width(), loc.height()).toFloat().coerceAtLeast(dp(48f))
            val cx = loc.exactCenterX()
            val cy = loc.top + side * 0.45f
            closedRect.set(cx - side / 2f, cy - side / 2f, cx + side / 2f, cy + side / 2f)
        } else {
            val cx = width / 2f
            val cy = height / 2f
            val side = dp(60f)
            closedRect.set(cx - side / 2f, cy - side / 2f, cx + side / 2f, cy + side / 2f)
        }
    }

    private fun computeGeometry() {
        if (width <= 0 || height <= 0) return
        computeClosedRect()

        val marginH = dp(18f)
        val topSafe = max(dp(72f), paddingTop + dp(48f))
        val bottomSafe = max(dp(48f), paddingBottom + dp(32f))
        val maxSpan = minOf(width - marginH * 2f, height - topSafe - bottomSafe)

        val baseSize = when (style) {
            Style.CIRCULAR -> maxSpan * 0.88f * sizeFactor
            Style.ARC -> maxSpan * 0.96f * sizeFactor
            Style.RAIL -> maxSpan * 0.98f * sizeFactor
            Style.GRID -> maxSpan * 0.90f * sizeFactor
        }.coerceAtLeast(dp(220f))

        val half = baseSize / 2f
        val iconPx = PopupFolderConfig.iconSideRatio(style) * baseSize
        val padHalf = iconPx * 1.05f

        var cx = closedRect.centerX()
        var cy = when (style) {
            Style.CIRCULAR -> closedRect.centerY()
            Style.ARC -> closedRect.centerY() - baseSize * 0.14f
            Style.RAIL -> closedRect.centerY() - baseSize * 0.12f
            Style.GRID -> closedRect.centerY()
        }

        val minX = marginH + half
        val maxX = width - marginH - half
        cx = if (minX <= maxX) cx.coerceIn(minX, maxX) else width / 2f

        val pillH = dp(42f)
        val pillW = dp(118f)
        when (style) {
            Style.CIRCULAR -> {
                val ringR = baseSize * PopupFolderConfig.RING_RADIUS_RATIO
                val totalHalfY = ringR + padHalf
                val minY = topSafe + totalHalfY
                val maxY = height - bottomSafe - totalHalfY
                cy = if (minY <= maxY) cy.coerceIn(minY, maxY) else height / 2f
                boxRect.set(cx - half, cy - half, cx + half, cy + half)
                pillRect.set(cx - pillW / 2f, cy - pillH / 2f, cx + pillW / 2f, cy + pillH / 2f)
            }
            Style.ARC -> {
                val endPos = PopupFolderConfig.iconPosition(style, 0f, visibleCount, baseSize, baseSize, dp(14f))
                val topExtent = padHalf
                val bottomExtent = endPos.y + padHalf + dp(12f) + pillH
                val minY = topSafe + topExtent
                val maxY = height - bottomSafe - bottomExtent
                cy = if (minY <= maxY) cy.coerceIn(minY, maxY) else (minY + maxY) / 2f
                boxRect.set(cx - half, cy - half, cx + half, cy + half)
                val pillTop = cy + endPos.y + padHalf * 0.92f
                pillRect.set(cx - pillW / 2f, pillTop, cx + pillW / 2f, pillTop + pillH)
            }
            Style.RAIL, Style.GRID -> {
                val curveDy = dp(14f)
                val topExtent = padHalf
                val bottomExtent = curveDy + padHalf + dp(12f) + pillH
                val minY = topSafe + topExtent
                val maxY = height - bottomSafe - bottomExtent
                cy = if (minY <= maxY) cy.coerceIn(minY, maxY) else (minY + maxY) / 2f
                boxRect.set(cx - half, cy - half, cx + half, cy + half)
                val pillTop = cy + curveDy + padHalf * 0.96f
                pillRect.set(cx - pillW / 2f, pillTop, cx + pillW / 2f, pillTop + pillH)
            }
        }
        geometryReady = true
    }

    private fun captureBlurredBackdrop() {
        if (!blurEnabled || width <= 0 || height <= 0) return
        try {
            val scale = 0.25f
            val bw = max(1, (width * scale).roundToInt())
            val bh = max(1, (height * scale).roundToInt())
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.scale(scale, scale)
            val savedVis = visibility
            visibility = View.INVISIBLE
            launcher.dragLayer.draw(canvas)
            visibility = savedVis

            backdropBitmap = bmp
            val node = RenderNode("PopupFolderBlurBackdrop")
            node.setPosition(0, 0, width, height)
            val blurPx = dp(20f)
            node.setRenderEffect(RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP))
            val rec = node.beginRecording(width, height)
            rec.drawBitmap(bmp, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), bitmapPaint)
            node.endRecording()
            blurredBackdropNode = node
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to capture popup folder blur backdrop", t)
            blurredBackdropNode = null
        }
    }

    private fun releaseBackdrop() {
        blurredBackdropNode?.discardDisplayList()
        blurredBackdropNode = null
        backdropBitmap?.recycle()
        backdropBitmap = null
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeGeometry()
        if (blurEnabled && blurredBackdropNode == null && w > 0 && h > 0) {
            captureBlurredBackdrop()
        }
    }

    fun show() {
        val dl = launcher.dragLayer
        val lp = BaseDragLayer.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        lp.ignoreInsets = true
        dl.addView(this, lp)
        mIsOpen = true
        folderIcon.setFolderOpen(true)
        folderIcon.setIconVisible(false)
        requestFocus()
        performTickHaptic(isClick = true)

        activeAnimator?.cancel()
        openProgressRaw = 0f
        activeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = PopupFolderConfig.OPEN_DURATION_MS
            interpolator = DecelerateInterpolator(1.35f)
            addUpdateListener { anim ->
                openProgressRaw = anim.animatedValue as Float
                val press = if (openProgressRaw < PopupFolderConfig.PRESS_PHASE_END) {
                    1f - (openProgressRaw / PopupFolderConfig.PRESS_PHASE_END) * 0.08f
                } else {
                    0.92f + openFraction() * 0.08f
                }
                folderIcon.scaleX = press
                folderIcon.scaleY = press
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    folderIcon.scaleX = 1f
                    folderIcon.scaleY = 1f
                }
            })
            start()
        }
    }

    override fun handleClose(animate: Boolean) {
        if (isClosing) return
        isClosing = true
        activeAnimator?.cancel()
        flingAnimator?.cancel()
        folderIcon.scaleX = 1f
        folderIcon.scaleY = 1f

        if (!animate) {
            finishRemove()
            return
        }
        val start = openProgressRaw
        activeAnimator = ValueAnimator.ofFloat(start, PopupFolderConfig.PRESS_PHASE_END).apply {
            duration = PopupFolderConfig.CLOSE_DURATION_MS
            interpolator = CLOSE_INTERPOLATOR
            addUpdateListener { anim ->
                openProgressRaw = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    finishRemove()
                }
            })
            start()
        }
    }

    private fun finishRemove() {
        folderIcon.setFolderOpen(false)
        folderIcon.setIconVisible(true)
        folderIcon.scaleX = 1f
        folderIcon.scaleY = 1f
        releaseBackdrop()
        (parent as? BaseDragLayer<*>)?.removeView(this)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        activeAnimator?.cancel()
        flingAnimator?.cancel()
        velocityTracker?.recycle()
        velocityTracker = null
        releaseBackdrop()
        folderIcon.setFolderOpen(false)
        folderIcon.setIconVisible(true)
        folderIcon.scaleX = 1f
        folderIcon.scaleY = 1f
    }

    override fun isOfType(type: Int): Boolean = (type and TYPE_POPUP_FOLDER) != 0

    override fun onControllerInterceptTouchEvent(ev: MotionEvent): Boolean = mIsOpen

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!mIsOpen || isClosing) return true
        if (velocityTracker == null) {
            velocityTracker = VelocityTracker.obtain()
        }
        velocityTracker?.addMovement(ev)

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                flingAnimator?.cancel()
                downX = ev.x
                downY = ev.y
                lastTouchX = ev.x
                lastAngleRad = atan2(
                    (ev.y - boxRect.centerY()).toDouble(),
                    (ev.x - boxRect.centerX()).toDouble(),
                )
                isDragging = false
                pressedPillBtn = hitTestPill(ev.x, ev.y)
                pressedSlotEntry = if (pressedPillBtn == PILL_NONE) hitTestSlot(ev.x, ev.y) else -1
                if (pressedPillBtn != PILL_NONE || pressedSlotEntry != -1) {
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dxTotal = ev.x - downX
                val dyTotal = ev.y - downY
                if (!isDragging && hypot(dxTotal, dyTotal) > touchSlop) {
                    if (isTouchInBand(downX, downY)) {
                        isDragging = true
                        pressedSlotEntry = -1
                        pressedPillBtn = PILL_NONE
                    }
                }
                if (isDragging) {
                    val deltaSlots = if (style == Style.CIRCULAR) {
                        val angle = atan2(
                            (ev.y - boxRect.centerY()).toDouble(),
                            (ev.x - boxRect.centerX()).toDouble(),
                        )
                        var dAngle = angle - lastAngleRad
                        while (dAngle > PI) dAngle -= 2.0 * PI
                        while (dAngle < -PI) dAngle += 2.0 * PI
                        lastAngleRad = angle
                        (-dAngle / (2.0 * PI) * visibleCount).toFloat()
                    } else {
                        val stepPx = max(dp(44f), boxRect.width() * 0.18f)
                        val dx = ev.x - lastTouchX
                        lastTouchX = ev.x
                        -dx / stepPx
                    }
                    scrollOffset += deltaSlots
                    maybeFireDetentHaptic()
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (isDragging) {
                    velocityTracker?.computeCurrentVelocity(1000)
                    val speedScale = 0.45f + (flickSpeed / 100f) * 0.9f
                    val rawSlotVel = if (style == Style.CIRCULAR) {
                        val vx = velocityTracker?.xVelocity ?: 0f
                        val vy = velocityTracker?.yVelocity ?: 0f
                        val rx = ev.x - boxRect.centerX()
                        val ry = ev.y - boxRect.centerY()
                        val r = max(dp(36f), hypot(rx, ry))
                        val tangentVel = (-ry * vx + rx * vy) / r
                        val arcPerSlot = (2.0 * PI * r / visibleCount).toFloat()
                        (-tangentVel / max(arcPerSlot, dp(24f))) * speedScale
                    } else {
                        val vx = velocityTracker?.xVelocity ?: 0f
                        val stepPx = max(dp(44f), boxRect.width() * 0.18f)
                        (-vx / stepPx) * speedScale
                    }
                    startFlingToNearest(rawSlotVel)
                } else {
                    val pillHit = hitTestPill(ev.x, ev.y)
                    if (pillHit != PILL_NONE && pillHit == pressedPillBtn) {
                        handlePillClick(pillHit)
                    } else {
                        val slotHit = hitTestSlot(ev.x, ev.y)
                        if (slotHit != -1 && slotHit == pressedSlotEntry) {
                            launchEntry(slotHit)
                        } else if (!isTouchInBand(ev.x, ev.y) && !pillRect.contains(ev.x, ev.y)) {
                            close(true)
                        }
                    }
                }
                pressedPillBtn = PILL_NONE
                pressedSlotEntry = -1
                isDragging = false
                velocityTracker?.recycle()
                velocityTracker = null
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pressedPillBtn = PILL_NONE
                pressedSlotEntry = -1
                isDragging = false
                velocityTracker?.recycle()
                velocityTracker = null
                snapToSlot(scrollOffset.roundToInt().toFloat())
                invalidate()
                return true
            }
        }
        return true
    }

    private fun startFlingToNearest(slotVelocity: Float) {
        // Maps Home Up's [15..200] flick distance into glide multiplier & duration
        val distFactor = 0.25f + (flickDistance / 100f) * 0.55f
        val projected = scrollOffset + slotVelocity * distFactor * 0.35f
        val targetSlot = projected.roundToInt().toFloat()
        val distanceSlots = abs(targetSlot - scrollOffset)
        val baseMs = (220f + distanceSlots * (65f + flickDistance * 0.25f)) /
            (0.6f + (flickSpeed / 100f) * 0.6f)
        val durationMs = baseMs.toLong().coerceIn(180L, 950L)

        flingAnimator?.cancel()
        val startOffset = scrollOffset
        flingAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = FLING_INTERPOLATOR
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                scrollOffset = startOffset + (targetSlot - startOffset) * f
                maybeFireDetentHaptic()
                invalidate()
            }
            start()
        }
    }

    private fun snapToSlot(targetSlot: Float) {
        flingAnimator?.cancel()
        val startOffset = scrollOffset
        flingAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = PopupFolderConfig.STEP_DURATION_MS
            interpolator = STEP_INTERPOLATOR
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                scrollOffset = startOffset + (targetSlot - startOffset) * f
                maybeFireDetentHaptic()
                invalidate()
            }
            start()
        }
    }

    private fun maybeFireDetentHaptic() {
        val current = scrollOffset.roundToInt()
        if (current != lastDetentSlot) {
            lastDetentSlot = current
            val now = System.currentTimeMillis()
            if (now - lastSlotTimeMs >= 32L) {
                lastSlotTimeMs = now
                performTickHaptic(isClick = false)
            }
        }
    }

    private fun performTickHaptic(isClick: Boolean) {
        if (!hapticsEnabled) return
        val vib = VibratorWrapper.INSTANCE.get(launcher)
        if (isClick) {
            vib.vibrate(
                VibrationEffect.Composition.PRIMITIVE_CLICK,
                0.7f,
                VibratorWrapper.EFFECT_CLICK,
            )
        } else {
            vib.vibrate(
                VibrationEffect.Composition.PRIMITIVE_TICK,
                0.55f,
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK),
            )
        }
    }

    private fun handlePillClick(button: Int) {
        performTickHaptic(isClick = true)
        when (button) {
            PILL_PREV -> snapToSlot(scrollOffset.roundToInt() - 1f)
            PILL_NEXT -> snapToSlot(scrollOffset.roundToInt() + 1f)
            PILL_GRID -> {
                close(false)
                val folder = folderIcon.folder
                if (!folder.isOpen() && !folder.isDestroyed) {
                    folder.animateOpen()
                    launcher.statsLogManager.logger().withItemInfo(folder.mInfo)
                        .log(LAUNCHER_FOLDER_OPEN)
                }
            }
        }
    }

    private fun launchEntry(entryIndex: Int) {
        val slot = drawnSlots.firstOrNull { it.entryIndex == entryIndex } ?: return
        val entry = entries.getOrNull(entryIndex) ?: return
        val intent = entry.item.intent ?: return
        performTickHaptic(isClick = true)

        launchAnchor.layout(
            slot.rect.left.roundToInt(),
            slot.rect.top.roundToInt(),
            slot.rect.right.roundToInt(),
            slot.rect.bottom.roundToInt(),
        )
        launcher.startActivitySafely(launchAnchor, intent, entry.item)
        close(true)
    }

    private fun hitTestPill(x: Float, y: Float): Int {
        if (!pillRect.contains(x, y)) return PILL_NONE
        val third = pillRect.width() / 3f
        return when {
            x < pillRect.left + third -> PILL_PREV
            x > pillRect.right - third -> PILL_NEXT
            else -> PILL_GRID
        }
    }

    private fun hitTestSlot(x: Float, y: Float): Int {
        for (i in drawnSlots.indices.reversed()) {
            val s = drawnSlots[i]
            val expand = dp(8f)
            if (x >= s.rect.left - expand && x <= s.rect.right + expand &&
                y >= s.rect.top - expand && y <= s.rect.bottom + expand
            ) {
                return s.entryIndex
            }
        }
        return -1
    }

    private fun isTouchInBand(x: Float, y: Float): Boolean {
        val expand = dp(24f)
        if (drawnSlots.any {
                x >= it.rect.left - expand && x <= it.rect.right + expand &&
                    y >= it.rect.top - expand && y <= it.rect.bottom + expand
            }
        ) {
            return true
        }
        return boxRect.contains(x, y)
    }

    private fun wrapIndex(idx: Int): Int {
        val n = entries.size
        if (n == 0) return 0
        return ((idx % n) + n) % n
    }

    override fun onDraw(canvas: Canvas) {
        if (!geometryReady) computeGeometry()
        val alpha = openFraction()
        if (alpha <= 0.001f) return

        // Soft background scrim
        val baseScrimAlpha = if (isDarkTheme) 90 else 42
        scrimPaint.alpha = (baseScrimAlpha * alpha).roundToInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)

        val iconPx = iconSide()
        buildBandPath(alpha, iconPx)

        // Draw frosted curved glass backdrop inside the band
        val layerAlpha = (255 * alpha).roundToInt()
        val saved = canvas.saveLayerAlpha(null, layerAlpha)
        bandPaint.getFillPath(bandPath, blurClipPath)
        val blurNode = blurredBackdropNode
        if (blurEnabled && blurNode != null && canvas.isHardwareAccelerated) {
            val clipSave = canvas.save()
            canvas.clipPath(blurClipPath)
            blurNode.alpha = 1f
            canvas.drawRenderNode(blurNode)
            canvas.restoreToCount(clipSave)
        }
        canvas.drawPath(bandPath, bandPaint)
        bandStrokePaint.strokeWidth = dp(1.2f)
        canvas.drawPath(blurClipPath, bandStrokePaint)

        // Draw orbiting icons + notification count dots
        drawIcons(canvas, alpha, iconPx)
        canvas.restoreToCount(saved)

        // Draw bottom < grid > switcher pill
        drawSwitcherPill(canvas, alpha)
    }

    private fun buildBandPath(alpha: Float, iconPx: Float) {
        val strokeW = iconPx * 1.92f
        bandPaint.strokeWidth = strokeW
        bandPath.rewind()

        val cx = boxRect.centerX()
        val cy = boxRect.centerY()
        val startCx = closedRect.centerX()
        val startCy = closedRect.centerY()
        val p0 = PopupFolderConfig.iconPosition(
            style, 0f, visibleCount, boxRect.width(), boxRect.height(), dp(14f),
        )

        if (style == Style.ARC || style == Style.RAIL) {
            val y0 = max(p0.y, dp(2f))
            val arcR = (p0.x * p0.x + y0 * y0) / (2f * y0)
            val sweepHalfDeg = Math.toDegrees(asin((abs(p0.x) / arcR).coerceIn(0f, 1f)).toDouble()).toFloat()
            val curCx = lerp(startCx, cx, alpha)
            val curCy = lerp(startCy, cy + arcR, alpha)
            val curR = arcR * alpha.coerceAtLeast(0.01f)
            bandPath.addArc(
                curCx - curR, curCy - curR, curCx + curR, curCy + curR,
                -90f - sweepHalfDeg, sweepHalfDeg * 2f,
            )
        } else {
            val ringR = hypot(p0.x, p0.y) * alpha
            bandPath.addCircle(
                lerp(startCx, cx, alpha),
                lerp(startCy, cy, alpha),
                ringR,
                Path.Direction.CW,
            )
        }
    }

    private fun drawIcons(canvas: Canvas, alpha: Float, iconPx: Float) {
        drawnSlots.clear()
        if (entries.isEmpty()) return

        val cx = boxRect.centerX()
        val cy = boxRect.centerY()
        val startCx = closedRect.centerX()
        val startCy = closedRect.centerY()

        // Fractional continuous wrap-around around scrollOffset
        val baseSlot = floor(scrollOffset).toInt()
        val frac = scrollOffset - baseSlot
        val extra = if (style == Style.CIRCULAR) 0 else 1
        val startIdx = -extra
        val endIdx = visibleCount - 1 + extra

        for (i in startIdx..endIdx) {
            val displayIdx = i - frac
            val pos = PopupFolderConfig.iconPosition(
                style, displayIdx, visibleCount, boxRect.width(), boxRect.height(), dp(14f),
            )
            // Compute smooth edge fade for Arc / Rail icons entering/leaving ends
            val edgeAlpha = when {
                style == Style.CIRCULAR -> if (i == visibleCount - 1 && entries.size > visibleCount) {
                    PopupFolderConfig.TAIL_ALPHA + (1f - PopupFolderConfig.TAIL_ALPHA) * (1f - frac)
                } else {
                    1f
                }
                displayIdx < 0f -> (1f + displayIdx).coerceIn(0f, 1f)
                displayIdx > visibleCount - 1f -> (visibleCount - displayIdx).coerceIn(0f, 1f)
                else -> 1f
            }
            if (edgeAlpha <= 0.02f) continue

            val entryIdx = wrapIndex(baseSlot + i)
            val entry = entries[entryIdx]
            val pressScale = if (entryIdx == pressedSlotEntry) 0.90f else 1f
            val side = iconPx * PopupFolderConfig.iconScale(style, pos.depth) * pressScale
            val drawX = lerp(startCx, cx + pos.x, alpha)
            val drawY = lerp(startCy, cy + pos.y, alpha)
            val half = side / 2f
            val rect = RectF(drawX - half, drawY - half, drawX + half, drawY + half)
            drawnSlots.add(DrawnSlot(entryIdx, drawX, drawY, side, edgeAlpha, rect))

            val d = entry.drawable
            d.setBounds(
                rect.left.roundToInt(),
                rect.top.roundToInt(),
                rect.right.roundToInt(),
                rect.bottom.roundToInt(),
            )
            d.alpha = (255 * edgeAlpha).roundToInt()
            d.draw(canvas)

            if (entry.dotCount > 0 && edgeAlpha > 0.2f) {
                drawBadge(canvas, rect, entry.dotCount, edgeAlpha)
            }
        }
    }

    private fun drawBadge(canvas: Canvas, iconRect: RectF, count: Int, alpha: Float) {
        val text = if (count > 999) "999+" else count.toString()
        val padH = dp(5f)
        val tw = badgeTextPaint.measureText(text)
        val h = dp(17f)
        val w = max(h, tw + padH * 2f)
        val right = iconRect.right + dp(4f)
        val top = iconRect.top - dp(4f)
        val badgeRect = RectF(right - w, top, right, top + h)
        badgeBgPaint.alpha = (255 * alpha).roundToInt()
        badgeTextPaint.alpha = (255 * alpha).roundToInt()
        canvas.drawRoundRect(badgeRect, h / 2f, h / 2f, badgeBgPaint)
        val baseline = badgeRect.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
        canvas.drawText(text, badgeRect.centerX(), baseline, badgeTextPaint)
    }

    private fun drawSwitcherPill(canvas: Canvas, alpha: Float) {
        val scale = 0.85f + 0.15f * alpha
        val cx = pillRect.centerX()
        val cy = pillRect.centerY()
        val save = canvas.save()
        canvas.scale(scale, scale, cx, cy)

        val r = pillRect.height() / 2f
        pillPaint.alpha = ((if (isDarkTheme) 215 else 232) * alpha).roundToInt()
        pillStrokePaint.alpha = ((if (isDarkTheme) 48 else 38) * alpha).roundToInt()
        canvas.drawRoundRect(pillRect, r, r, pillPaint)
        canvas.drawRoundRect(pillRect, r, r, pillStrokePaint)

        val third = pillRect.width() / 3f
        val leftCx = pillRect.left + third * 0.5f
        val midCx = pillRect.centerX()
        val rightCx = pillRect.right - third * 0.5f
        val glyphAlpha = (255 * alpha).roundToInt()
        pillGlyphPaint.alpha = glyphAlpha
        pillDotPaint.alpha = glyphAlpha

        // Previous chevron '<'
        val prevScale = if (pressedPillBtn == PILL_PREV) 0.82f else 1f
        drawChevron(canvas, leftCx, cy, dp(4.8f) * prevScale, left = true)

        // Center 3x3 grid icon
        val gridScale = if (pressedPillBtn == PILL_GRID) 0.82f else 1f
        val dotGap = dp(5.0f) * gridScale
        val dotR = dp(1.4f) * gridScale
        for (row in -1..1) {
            for (col in -1..1) {
                canvas.drawCircle(midCx + col * dotGap, cy + row * dotGap, dotR, pillDotPaint)
            }
        }

        // Next chevron '>'
        val nextScale = if (pressedPillBtn == PILL_NEXT) 0.82f else 1f
        drawChevron(canvas, rightCx, cy, dp(4.8f) * nextScale, left = false)

        canvas.restoreToCount(save)
    }

    private fun drawChevron(canvas: Canvas, cx: Float, cy: Float, size: Float, left: Boolean) {
        arrowPath.rewind()
        val dir = if (left) 1f else -1f
        arrowPath.moveTo(cx + dir * size * 0.55f, cy - size)
        arrowPath.lineTo(cx - dir * size * 0.55f, cy)
        arrowPath.lineTo(cx + dir * size * 0.55f, cy + size)
        canvas.drawPath(arrowPath, pillGlyphPaint)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    companion object {
        private const val TAG = "PopupFolderOverlayView"
        private const val PILL_NONE = 0
        private const val PILL_PREV = 1
        private const val PILL_GRID = 2
        private const val PILL_NEXT = 3

        private val FLING_INTERPOLATOR = PathInterpolator(0.18f, 0.90f, 0.30f, 1.0f)
        private val STEP_INTERPOLATOR = PathInterpolator(0.22f, 0.95f, 0.36f, 1.0f)
        private val CLOSE_INTERPOLATOR = PathInterpolator(0.4f, 0.0f, 1.0f, 1.0f)

        @JvmStatic
        fun tryOpen(folderIcon: FolderIcon): Boolean {
            val ctx = folderIcon.context
            if (!PopupFolderConfig.isEnabled(ctx)) return false
            val style = PopupFolderConfig.getStyle(ctx)
            if (style == Style.GRID) return false
            val folder = folderIcon.folder ?: return false
            if (folder.isDestroyed || folder.info.getContents().size <= 1) return false
            val launcher = Launcher.getLauncher(ctx)
            closeOpenViews(launcher, false, TYPE_POPUP_FOLDER or TYPE_FOLDER)

            val overlay = PopupFolderOverlayView(
                launcher = launcher,
                folderIcon = folderIcon,
                style = style,
                sizeFactor = PopupFolderConfig.getSize(ctx).scaleFactor,
                flickDistance = PopupFolderConfig.getFlickDistance(ctx),
                flickSpeed = PopupFolderConfig.getFlickSpeed(ctx),
                blurEnabled = PopupFolderConfig.isBlurEnabled(ctx),
                hapticsEnabled = PopupFolderConfig.isHapticsEnabled(ctx),
            )
            overlay.show()
            launcher.statsLogManager.logger().withItemInfo(folder.mInfo).log(LAUNCHER_FOLDER_OPEN)
            return true
        }

        @JvmStatic
        fun closeIfOpen(activityContext: ActivityContext, animate: Boolean) {
            closeOpenViews(activityContext, animate, TYPE_POPUP_FOLDER)
        }
    }
}
