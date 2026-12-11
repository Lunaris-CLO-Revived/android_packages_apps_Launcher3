/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import androidx.core.graphics.ColorUtils
import com.android.internal.graphics.drawable.AxBlurCustomization
import com.android.internal.graphics.drawable.BackgroundBlurDrawable
import com.android.launcher3.R
import com.android.launcher3.dagger.ActivityContextSingleton
import com.android.launcher3.util.WindowBlurState.WINDOW_BLUR_STATE
import com.android.launcher3.views.ActivityContext
import java.util.WeakHashMap
import javax.inject.Inject
import javax.inject.Named

/**
 * Quickstep implementation of the helper class that creates and updates the blur drawable used for
 * the homescreen popup and customization bottom sheets.
 */
@ActivityContextSingleton
class QuickstepBackgroundBlurHelper
@Inject
constructor(
    private val activityContext: ActivityContext,
    @Named(WINDOW_BLUR_STATE) private val blurState: ListenableRef<Boolean>,
) : BlurBackgroundHelper() {

    private companion object {
        // Capture blurred backdrops at 1/4 resolution: cuts GPU memory and blur cost by 16x
        // while staying visually indistinguishable under 30-45dp Gaussian blur.
        const val SNAPSHOT_SCALE = 0.25f
    }

    private class SharedBackdrop(
        val renderNode: RenderNode,
        private var bitmap: Bitmap?,
        val sourceWidth: Int,
        val sourceHeight: Int,
        val snapWidth: Int,
        val snapHeight: Int,
    ) {
        var refCount: Int = 0
        var released: Boolean = false
            private set

        fun release() {
            if (released) {
                return
            }
            released = true
            renderNode.discardDisplayList()
            bitmap?.let {
                if (!it.isRecycled) {
                    it.recycle()
                }
            }
            bitmap = null
        }
    }

    private val context = activityContext.asContext()

    private val folderBlurRadius = context.resources.getDimension(R.dimen.folder_blur_radius)

    private val popupBlurRadius = context.resources.getDimensionPixelSize(R.dimen.popup_blur_radius)

    private val popupBackdrops = WeakHashMap<View, SharedBackdrop>()

    override fun isBlurEnabled(): Boolean = blurState.value

    private fun captureBackdrop(
        nodeName: String,
        blurRadius: Float,
        excludeView: View? = null,
    ): SharedBackdrop? {
        val dragLayer = activityContext.dragLayer
        val width = dragLayer.width
        val height = dragLayer.height
        if (!dragLayer.isHardwareAccelerated || width <= 0 || height <= 0) {
            return null
        }

        val snapW = (width * SNAPSHOT_SCALE).toInt().coerceAtLeast(1)
        val snapH = (height * SNAPSHOT_SCALE).toInt().coerceAtLeast(1)
        val scaleX = snapW.toFloat() / width
        val scaleY = snapH.toFloat() / height

        val prevVisibility = excludeView?.visibility
        if (excludeView != null && prevVisibility == View.VISIBLE) {
            excludeView.visibility = View.INVISIBLE
        }
        val snapshot = RenderNode("launcherBackgroundSnapshot")
        snapshot.setPosition(0, 0, snapW, snapH)
        snapshot.setForceDarkAllowed(false)
        val bitmap =
            try {
                val recordingCanvas = snapshot.beginRecording(snapW, snapH)
                try {
                    recordingCanvas.scale(scaleX, scaleY)
                    dragLayer.draw(recordingCanvas)
                } finally {
                    snapshot.endRecording()
                }
                HardwareRenderer.createHardwareBitmap(snapshot, snapW, snapH)
            } finally {
                snapshot.discardDisplayList()
                if (excludeView != null && prevVisibility != null) {
                    excludeView.visibility = prevVisibility
                }
            } ?: return null

        val scaledRadius = (blurRadius * SNAPSHOT_SCALE).coerceAtLeast(1f)
        val backdrop = RenderNode(nodeName)
        val recordingCanvas = backdrop.beginRecording(snapW, snapH)
        try {
            recordingCanvas.drawBitmap(bitmap, 0f, 0f, null)
        } finally {
            backdrop.endRecording()
        }
        backdrop.setPosition(0, 0, snapW, snapH)
        backdrop.setRenderEffect(
            RenderEffect.createBlurEffect(scaledRadius, scaledRadius, Shader.TileMode.CLAMP)
        )
        return SharedBackdrop(backdrop, bitmap, width, height, snapW, snapH)
    }

    private fun drawBackdrop(
        canvas: Canvas,
        shared: SharedBackdrop,
        clipPath: Path,
        offsetX: Float,
        offsetY: Float,
    ) {
        if (shared.released) {
            return
        }
        val saveCount = canvas.save()
        canvas.clipPath(clipPath)
        canvas.translate(-offsetX, -offsetY)
        canvas.scale(
            shared.sourceWidth.toFloat() / shared.snapWidth,
            shared.sourceHeight.toFloat() / shared.snapHeight,
        )
        canvas.drawRenderNode(shared.renderNode)
        canvas.restoreToCount(saveCount)
    }

    override fun isPopupBlurEnabled(): Boolean = isBlurEnabled()

    override fun createBottomSheetBlurBackground(background: Drawable, view: View): Drawable? {
        val dragLayer = activityContext.dragLayer
        if (
            !isBlurEnabled() ||
                !dragLayer.isHardwareAccelerated ||
                dragLayer.width == 0 ||
                dragLayer.height == 0 ||
                background !is GradientDrawable
        ) {
            return null
        }
        val viewRoot = dragLayer.viewRootImpl ?: return null
        val surface =
            background.constantState?.newDrawable()?.mutate() as? GradientDrawable ?: return null
        val radii = getBlurCornerRadii(surface, view)
        val blurDrawable =
            viewRoot.createBackgroundBlurDrawable()?.apply {
                setVisible(false, false)
                applyCustomizationToBlurDrawable(this, folderBlurRadius)
                radii.applyTo(this)
            } ?: return null

        // Each sheet owns its snapshot so the icon picker can sit above the app info sheet.
        val resolvedBackdropRadius =
            AxBlurCustomization.getInstance(context).state.resolveRadius(context, folderBlurRadius)
        val shared = captureBackdrop("bottomSheetBlur", resolvedBackdropRadius) ?: return null
        shared.refCount = 1
        surface.setColor(getBlurSurfaceColor())

        val releaseOnce = {
            blurDrawable.setVisible(false, false)
            if (!shared.released) {
                shared.release()
            }
        }
        view.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}

                override fun onViewDetachedFromWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    releaseOnce()
                }
            }
        )

        return object : LayerDrawable(arrayOf(blurDrawable, surface)) {
            private val clipPath = Path()
            private val cornerRadii =
                floatArrayOf(
                    radii.topLeft,
                    radii.topLeft,
                    radii.topRight,
                    radii.topRight,
                    radii.bottomRight,
                    radii.bottomRight,
                    radii.bottomLeft,
                    radii.bottomLeft,
                )

            override fun onBoundsChange(bounds: Rect) {
                super.onBoundsChange(bounds)
                background.bounds = bounds
                clipPath.reset()
                clipPath.addRoundRect(
                    bounds.left.toFloat(),
                    bounds.top.toFloat(),
                    bounds.right.toFloat(),
                    bounds.bottom.toFloat(),
                    cornerRadii,
                    Path.Direction.CW,
                )
            }

            override fun draw(canvas: Canvas) {
                if (!isVisible) {
                    return
                }
                // Software snapshots must not disable a blur region still used on screen.
                if (!canvas.isHardwareAccelerated) {
                    background.draw(canvas)
                    return
                }
                if (!isBlurEnabled()) {
                    if (blurDrawable.isVisible) {
                        blurDrawable.setVisible(false, false)
                    }
                    background.draw(canvas)
                    return
                }
                if (!blurDrawable.isVisible) {
                    blurDrawable.setVisible(true, false)
                }
                if (blurDrawable.bounds != bounds) {
                    blurDrawable.bounds = bounds
                }
                blurDrawable.draw(canvas)
                drawBackdrop(canvas, shared, clipPath, view.left.toFloat(), view.top.toFloat())
                surface.draw(canvas)
            }

            override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
                if (!visible) {
                    releaseOnce()
                }
                return super.setVisible(visible, restart)
            }
        }
    }

    override fun applyPopupBlurBackground(view: View) {
        if (!isPopupBlurEnabled()) {
            return
        }
        val surfaceDrawable = view.background ?: return
        if (
            surfaceDrawable is LayerDrawable &&
                surfaceDrawable.numberOfLayers > 1 &&
                surfaceDrawable.getDrawable(0) is BackgroundBlurDrawable
        ) {
            return
        }

        val dragLayer = activityContext.dragLayer
        if (!dragLayer.isHardwareAccelerated || dragLayer.width == 0 || dragLayer.height == 0) {
            return
        }
        val viewRoot = dragLayer.viewRootImpl ?: return
        val surface = surfaceDrawable.mutate()
        val radii = getBlurCornerRadii(surface, view)
        val blurDrawable =
            viewRoot.createBackgroundBlurDrawable()?.apply {
                applyCustomizationToBlurDrawable(this, popupBlurRadius.toFloat())
                radii.applyTo(this)
                setVisible(true, false)
            } ?: return

        // Find the direct child of dragLayer hosting this popup so we share one snapshot per popup.
        var popupRoot: View? = view
        while (popupRoot != null && popupRoot.parent !== dragLayer) {
            popupRoot = popupRoot.parent as? View
        }

        val cacheKey = popupRoot ?: view
        val existing = popupBackdrops[cacheKey]?.takeIf { !it.released }
        val shared =
            existing
                ?: captureBackdrop("popupBlur", popupBlurRadius.toFloat(), popupRoot)?.also {
                    popupBackdrops[cacheKey] = it
                }
                ?: run {
                    blurDrawable.setVisible(false, false)
                    return
                }
        shared.refCount++

        var detached = false
        val releaseRef = {
            if (!detached) {
                detached = true
                blurDrawable.setVisible(false, false)
                shared.refCount--
                if (shared.refCount <= 0) {
                    if (popupBackdrops[cacheKey] === shared) {
                        popupBackdrops.remove(cacheKey)
                    }
                    shared.release()
                }
            }
        }
        view.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}

                override fun onViewDetachedFromWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    releaseRef()
                }
            }
        )

        view.background =
            object : LayerDrawable(arrayOf(blurDrawable, surface)) {
                private val clipPath = Path()
                private val cornerRadii =
                    floatArrayOf(
                        radii.topLeft,
                        radii.topLeft,
                        radii.topRight,
                        radii.topRight,
                        radii.bottomRight,
                        radii.bottomRight,
                        radii.bottomLeft,
                        radii.bottomLeft,
                    )

                override fun onBoundsChange(bounds: Rect) {
                    super.onBoundsChange(bounds)
                    clipPath.reset()
                    clipPath.addRoundRect(
                        bounds.left.toFloat(),
                        bounds.top.toFloat(),
                        bounds.right.toFloat(),
                        bounds.bottom.toFloat(),
                        cornerRadii,
                        Path.Direction.CW,
                    )
                }

                override fun draw(canvas: Canvas) {
                    if (!isVisible) {
                        return
                    }
                    if (!canvas.isHardwareAccelerated) {
                        surface.draw(canvas)
                        return
                    }
                    if (!blurDrawable.isVisible) {
                        blurDrawable.setVisible(true, false)
                    }
                    if (blurDrawable.bounds != bounds) {
                        blurDrawable.bounds = bounds
                    }
                    blurDrawable.draw(canvas)
                    var ox = 0f
                    var oy = 0f
                    var cur: View? = view
                    while (cur != null && cur !== dragLayer) {
                        ox += cur.left
                        oy += cur.top
                        cur = cur.parent as? View
                    }
                    drawBackdrop(canvas, shared, clipPath, ox, oy)
                    surface.draw(canvas)
                }

                override fun setVisible(visible: Boolean, restart: Boolean): Boolean {
                    if (!visible && blurDrawable.isVisible) {
                        blurDrawable.setVisible(false, false)
                    }
                    return super.setVisible(visible, restart)
                }
            }
        view.invalidate()
    }

    private data class BlurCornerRadii(
        val topLeft: Float,
        val topRight: Float,
        val bottomLeft: Float,
        val bottomRight: Float,
    ) {
        fun applyTo(blurDrawable: BackgroundBlurDrawable) {
            blurDrawable.setCornerRadius(topLeft, topRight, bottomLeft, bottomRight)
        }
    }

    private fun getBlurCornerRadii(drawable: Drawable, view: View): BlurCornerRadii {
        if (drawable is GradientDrawable) {
            drawable.cornerRadii?.let { radii ->
                if (radii.size >= 8) {
                    return BlurCornerRadii(
                        maxOf(radii[0], radii[1]),
                        maxOf(radii[2], radii[3]),
                        maxOf(radii[6], radii[7]),
                        maxOf(radii[4], radii[5]),
                    )
                }
            }
            val radius = drawable.cornerRadius
            if (radius > 0f) {
                return BlurCornerRadii(radius, radius, radius, radius)
            }
        }
        val fallback = Themes.getDialogCornerRadius(view.context)
        return BlurCornerRadii(fallback, fallback, fallback, fallback)
    }

    override fun getPopupBlurSurfaceColor(fallbackColor: Int): Int {
        if (!isPopupBlurEnabled() || fallbackColor == Color.TRANSPARENT) {
            return fallbackColor
        }
        return getBlurSurfaceColor()
    }

    private fun applyCustomizationToBlurDrawable(
        blurDrawable: BackgroundBlurDrawable,
        defaultRadiusPx: Float,
    ) {
        val state = AxBlurCustomization.getInstance(context).state
        blurDrawable.setBlurRadius(state.resolveRadius(context, defaultRadiusPx).toInt())
        val rim = state.rim
        if (rim != null && rim.isLiquidGlass()) {
            val density = context.resources.displayMetrics.density
            blurDrawable.setLiquidGlass(
                rim.resolveLiquidRefractionPx(density),
                rim.resolveLiquidBevelWidthPx(density),
                rim.resolveLiquidChroma(),
                rim.resolveLiquidEdgePower(),
            )
        } else {
            blurDrawable.setLiquidGlass(0f, 0f, 0f, 0f)
        }
    }

    private fun getBlurSurfaceColor(): Int {
        val color =
            try {
                context.getColor(R.color.materialColorSurfaceContainer)
            } catch (_: Exception) {
                context.getColor(R.color.materialColorSurfaceContainer)
            }
        return if (Color.alpha(color) < 255) {
            color
        } else {
            ColorUtils.setAlphaComponent(color, (0.60f * 255).toInt())
        }
    }
}
