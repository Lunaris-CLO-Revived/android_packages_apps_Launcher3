/*
 * Copyright (C) 2026 Lunaris CLO
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.launcher3.util

import android.content.Context
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import com.android.launcher3.LauncherPrefs

/**
 * 1:1 port of One UI 8.5 Good Lock Home Up gesture animation tuning physics
 * (SimpleTuningLogic & TuningData) adapted for AOSP Launcher3.
 */
object HomeUpTuning {

    const val MODE_CLASSIC = "classic"
    const val MODE_ELEGANCE = "elegance"
    const val MODE_DYNAMIC = "dynamic"
    const val MODE_SWEET = "sweet"
    const val MODE_SIMPLE = "simple"
    const val MODE_ADVANCED = "advanced"

    const val BLUR_THIN = "thin"
    const val BLUR_REGULAR = "regular"
    const val BLUR_THICK = "thick"

    private const val STIFFNESS_FACTOR = 450f
    private const val DAMPING_FACTOR = 0.05f
    private const val ICON_SCALE_DAMPING_FACTOR = 0.2f
    private const val HOME_DURATION_FACTOR = 300

    @JvmStatic
    fun isGestureTuningEnabled(context: Context): Boolean =
        LauncherPrefs.HOME_UP_GESTURE_TUNING.get(context)

    @JvmStatic
    fun isLoopPagesEnabled(context: Context): Boolean =
        LauncherPrefs.HOME_UP_LOOP_PAGES.get(context)

    @JvmStatic
    fun getBlurMultiplier(context: Context): Float =
        when (LauncherPrefs.HOME_UP_BLUR_LEVEL.get(context)) {
            BLUR_THIN -> 0.6f
            BLUR_THICK -> 1.5f
            else -> 1.0f
        }

    private fun modeType(context: Context): Int =
        when (LauncherPrefs.HOME_UP_GESTURE_MODE.get(context)) {
            MODE_CLASSIC -> 0
            MODE_ELEGANCE -> 1
            MODE_DYNAMIC -> 2
            MODE_SWEET -> 3
            MODE_SIMPLE -> 4
            else -> 5 // advanced
        }

    private fun simpleProgress(context: Context): Int =
        LauncherPrefs.HOME_UP_SIMPLE_PROGRESS.get(context).coerceIn(0, 100)

    private fun fineTunedDamping(progress: Int): Float = if (progress < 50) DAMPING_FACTOR else 0f
    private fun fineTunedIconScaleDamping(progress: Int): Float =
        if (progress < 50) ICON_SCALE_DAMPING_FACTOR else 0f
    private fun fineTunedStiffness(progress: Int): Float =
        if (progress < 50) STIFFNESS_FACTOR else 0f
    private fun fineTunedHomeDuration(progress: Int): Int =
        if (progress < 50) HOME_DURATION_FACTOR else 0

    @JvmStatic
    fun getIconMoveDamping(context: Context): Float {
        val type = modeType(context)
        if (type == 5) {
            return (LauncherPrefs.HOME_UP_ICON_MOVE_DAMPING.get(context) / 100f).coerceIn(0.45f, 1.0f)
        }
        return when (type) {
            0 -> 0.80f
            1 -> 1.00f
            2 -> 0.66f
            3 -> 0.96f
            else -> {
                val p = simpleProgress(context)
                (((0.21f - fineTunedDamping(p)) * p) / 100f) + 0.78f
            }
        }
    }

    @JvmStatic
    fun getIconMoveStiffness(context: Context): Float {
        val type = modeType(context)
        if (type == 5) {
            return LauncherPrefs.HOME_UP_ICON_MOVE_STIFFNESS.get(context).toFloat().coerceIn(50f, 800f)
        }
        return when (type) {
            0 -> 300f
            1 -> 150f
            2 -> 330f
            3 -> 50f
            else -> {
                val p = simpleProgress(context)
                (((550f - fineTunedStiffness(p)) * p) / 100f) + 50f
            }
        }
    }

    @JvmStatic
    fun getIconScaleDamping(context: Context): Float {
        val type = modeType(context)
        if (type == 5) {
            return (LauncherPrefs.HOME_UP_ICON_SCALE_DAMPING.get(context) / 100f).coerceIn(0.45f, 1.0f)
        }
        return when (type) {
            0 -> 0.75f
            1 -> 1.00f
            2 -> 0.68f
            3 -> 0.98f
            else -> {
                val p = simpleProgress(context)
                0.99f - (((0.31f - fineTunedIconScaleDamping(p)) * p) / 100f)
            }
        }
    }

    @JvmStatic
    fun getIconScaleStiffness(context: Context): Float {
        val type = modeType(context)
        if (type == 5) {
            return LauncherPrefs.HOME_UP_ICON_SCALE_STIFFNESS.get(context).toFloat().coerceIn(80f, 900f)
        }
        return when (type) {
            0 -> 350f
            1 -> 150f
            2 -> 650f
            3 -> 100f
            else -> {
                val p = simpleProgress(context)
                (((600f - fineTunedStiffness(p)) * p) / 100f) + 100f
            }
        }
    }

    @JvmStatic
    fun getIconTrackingPosition(context: Context): Float {
        val type = modeType(context)
        if (type == 5) {
            return (LauncherPrefs.HOME_UP_TRACKING_POSITION.get(context) / 100f).coerceIn(0f, 1f)
        }
        return when (type) {
            0 -> 0.9f
            1 -> 0.0f
            else -> 0.5f
        }
    }

    @JvmStatic
    fun getHomeMinScale(context: Context): Float {
        val type = modeType(context)
        if (type == 5) {
            return (LauncherPrefs.HOME_UP_HOME_SCALE.get(context) / 100f).coerceIn(0.65f, 0.98f)
        }
        return when (type) {
            1 -> 0.80f
            2 -> 0.70f
            4 -> ((simpleProgress(context) * 0.10f) / 100f) + 0.85f
            else -> 0.85f
        }
    }

    @JvmStatic
    fun getHomeDurationMs(context: Context): Long {
        val type = modeType(context)
        if (type == 5) {
            return LauncherPrefs.HOME_UP_HOME_DURATION.get(context).toLong().coerceIn(150L, 1500L)
        }
        return when (type) {
            0 -> 350L
            1 -> 800L
            2 -> 220L
            3 -> 1300L
            else -> {
                val p = simpleProgress(context)
                (700 - (((400 - fineTunedHomeDuration(p)) * p) / 100f).toInt()).toLong()
            }
        }
    }

    @JvmStatic
    fun getHomeTranslationDp(context: Context): Float {
        return when (modeType(context)) {
            0 -> 36f // Classic gentle vertical rise (scaled cleanly for AOSP workspace)
            3 -> 52f // Sweet soft float-in
            else -> 0f
        }
    }

    @JvmStatic
    fun getHomeInterpolator(context: Context): Interpolator {
        return if (modeType(context) == 0) {
            PathInterpolator(0.42f, 0.0f, 0.58f, 1.0f)
        } else {
            PathInterpolator(0.30f, 0.90f, 0.50f, 1.0f)
        }
    }

    @JvmStatic
    fun getWallpaperInterpolator(context: Context): Interpolator {
        return if (modeType(context) == 0) {
            PathInterpolator(0.42f, 0.0f, 0.58f, 1.0f)
        } else {
            PathInterpolator(0.05f, 0.30f, 0.0f, 0.99f)
        }
    }

    @JvmStatic
    fun resetDefaults(context: Context) {
        val prefs = LauncherPrefs.get(context)
        prefs.put(LauncherPrefs.HOME_UP_GESTURE_MODE, MODE_CLASSIC)
        prefs.put(LauncherPrefs.HOME_UP_SIMPLE_PROGRESS, 50)
        prefs.put(LauncherPrefs.HOME_UP_ICON_MOVE_DAMPING, 80)
        prefs.put(LauncherPrefs.HOME_UP_ICON_MOVE_STIFFNESS, 300)
        prefs.put(LauncherPrefs.HOME_UP_ICON_SCALE_DAMPING, 75)
        prefs.put(LauncherPrefs.HOME_UP_ICON_SCALE_STIFFNESS, 350)
        prefs.put(LauncherPrefs.HOME_UP_HOME_SCALE, 85)
        prefs.put(LauncherPrefs.HOME_UP_HOME_DURATION, 350)
        prefs.put(LauncherPrefs.HOME_UP_TRACKING_POSITION, 50)
        prefs.put(LauncherPrefs.HOME_UP_BLUR_LEVEL, BLUR_REGULAR)
    }
}
