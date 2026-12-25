/*
 * Copyright (C) 2026 Lunaris CLO
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.launcher3.folder

import android.content.Context
import com.android.launcher3.LauncherPrefs
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Shared configuration and geometry math for One UI Home Up style popup folders.
 * Formulas match com.samsung.android.app.homestar PopupFolderAnimatedPreviewView.
 */
object PopupFolderConfig {

    enum class Style(val prefValue: String) {
        GRID("default"),
        CIRCULAR("circular"),
        ARC("arc"),
        RAIL("rail");

        companion object {
            @JvmStatic
            fun fromPref(value: String?): Style =
                entries.firstOrNull { it.prefValue == value } ?: GRID
        }
    }

    enum class Size(val prefValue: String, val scaleFactor: Float) {
        SMALL("small", 0.8f),
        MEDIUM("medium", 0.9f),
        LARGE("large", 1.0f);

        companion object {
            @JvmStatic
            fun fromPref(value: String?): Size =
                entries.firstOrNull { it.prefValue == value } ?: LARGE
        }
    }

    data class IconPos(val x: Float, val y: Float, val depth: Float)

    // Matches Home Up PopupFolderSettingFragment.FLING_LEVEL_VALUES
    const val RING_RADIUS_RATIO = 0.36f
    const val TAIL_ALPHA = 0.58f
    const val PRESS_PHASE_END = 0.16f
    const val OPEN_DURATION_MS = 420L
    const val CLOSE_DURATION_MS = 220L
    const val STEP_DURATION_MS = 260L

    @JvmStatic
    fun isEnabled(context: Context): Boolean =
        LauncherPrefs.get(context).get(LauncherPrefs.POPUP_FOLDER_ENABLED)

    @JvmStatic
    fun getStyle(context: Context): Style =
        Style.fromPref(LauncherPrefs.get(context).get(LauncherPrefs.POPUP_FOLDER_STYLE))

    @JvmStatic
    fun getSize(context: Context): Size =
        Size.fromPref(LauncherPrefs.get(context).get(LauncherPrefs.POPUP_FOLDER_SIZE))

    @JvmStatic
    fun getFlickDistance(context: Context): Int =
        LauncherPrefs.get(context).get(LauncherPrefs.POPUP_FOLDER_FLICK_DISTANCE).coerceIn(15, 200)

    @JvmStatic
    fun getFlickSpeed(context: Context): Int =
        LauncherPrefs.get(context).get(LauncherPrefs.POPUP_FOLDER_FLICK_SPEED).coerceIn(15, 200)

    @JvmStatic
    fun isBlurEnabled(context: Context): Boolean =
        LauncherPrefs.get(context).get(LauncherPrefs.POPUP_FOLDER_BLUR)

    @JvmStatic
    fun isHapticsEnabled(context: Context): Boolean =
        LauncherPrefs.get(context).get(LauncherPrefs.POPUP_FOLDER_HAPTICS)

    @JvmStatic
    fun visibleCount(style: Style): Int = when (style) {
        Style.ARC, Style.RAIL -> 5
        Style.CIRCULAR -> 9
        Style.GRID -> 9
    }

    @JvmStatic
    fun iconSideRatio(style: Style): Float = when (style) {
        Style.ARC, Style.RAIL -> 0.17f
        Style.CIRCULAR -> 0.15f
        Style.GRID -> 0.15f
    }

    @JvmStatic
    fun iconScale(style: Style, depth: Float): Float {
        val base = (depth * 0.22f) + 0.78f
        return base * if (style == Style.ARC || style == Style.RAIL) 0.86f else 1.0f
    }

    @JvmStatic
    fun iconPosition(
        style: Style,
        index: Float,
        count: Int,
        width: Float,
        height: Float,
        railCurveDp: Float,
    ): IconPos {
        val minDim = minOf(width, height)
        return when (style) {
            Style.ARC -> {
                val radius = minDim * RING_RADIUS_RATIO
                val half = (count - 1) / 2f
                val denom = maxOf(half, 1f)
                val delta = index - half
                val rad = Math.toRadians((delta / denom).coerceIn(-1f, 1f) * 70.0)
                IconPos(
                    x = (sin(rad) * radius).toFloat(),
                    y = (radius * (1.0 - cos(rad))).toFloat(),
                    depth = (1f - (abs(delta) / denom).coerceIn(0f, 1f) * 0.58f).coerceIn(0.42f, 1f),
                )
            }
            Style.RAIL -> {
                val half = (count - 1) / 2f
                val denom = maxOf(half, 1f)
                val delta = index - half
                val norm = (abs(delta) / denom).coerceIn(0f, 1f)
                IconPos(
                    x = minDim * 0.18f * delta,
                    y = railCurveDp * norm,
                    depth = (1f - 0.58f * norm).coerceIn(0.42f, 1f),
                )
            }
            else -> {
                val radius = minDim * RING_RADIUS_RATIO
                val rad = Math.toRadians(((index * 360f) / count) - 90.0)
                IconPos(
                    x = (cos(rad) * radius).toFloat(),
                    y = (sin(rad) * radius).toFloat(),
                    depth = ((cos(rad) + 1.0) / 2.0).toFloat(),
                )
            }
        }
    }
}
