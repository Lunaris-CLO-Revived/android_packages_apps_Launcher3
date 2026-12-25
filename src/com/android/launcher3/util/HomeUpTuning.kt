/*
 * Copyright (C) 2026 Lunaris CLO
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.launcher3.util

import android.content.Context
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import com.android.launcher3.LauncherPrefChangeListener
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
    private const val MAX_HOME_DURATION_MS = 850L

    private val CLASSIC_INTERPOLATOR: Interpolator =
        PathInterpolator(0.42f, 0.0f, 0.58f, 1.0f)
    private val DEFAULT_HOME_INTERPOLATOR: Interpolator =
        PathInterpolator(0.30f, 0.90f, 0.50f, 1.0f)
    private val DEFAULT_WALLPAPER_INTERPOLATOR: Interpolator =
        PathInterpolator(0.05f, 0.30f, 0.0f, 0.99f)

    private val PREF_ITEMS = arrayOf(
        LauncherPrefs.HOME_UP_GESTURE_TUNING,
        LauncherPrefs.HOME_UP_GESTURE_MODE,
        LauncherPrefs.HOME_UP_SIMPLE_PROGRESS,
        LauncherPrefs.HOME_UP_ICON_MOVE_DAMPING,
        LauncherPrefs.HOME_UP_ICON_MOVE_STIFFNESS,
        LauncherPrefs.HOME_UP_ICON_SCALE_DAMPING,
        LauncherPrefs.HOME_UP_ICON_SCALE_STIFFNESS,
        LauncherPrefs.HOME_UP_HOME_SCALE,
        LauncherPrefs.HOME_UP_HOME_DURATION,
        LauncherPrefs.HOME_UP_TRACKING_POSITION,
        LauncherPrefs.HOME_UP_BLUR_LEVEL,
        LauncherPrefs.HOME_UP_LOOP_PAGES,
    )
    private val PREF_KEYS = PREF_ITEMS.map { it.sharedPrefKey }.toSet()

    data class Snapshot(
        val gestureTuningEnabled: Boolean,
        val loopPagesEnabled: Boolean,
        val blurMultiplier: Float,
        val iconMoveDamping: Float,
        val iconMoveStiffness: Float,
        val iconScaleDamping: Float,
        val iconScaleStiffness: Float,
        val iconTrackingPosition: Float,
        val homeMinScale: Float,
        val homeDurationMs: Long,
        val homeTranslationDp: Float,
        val homeInterpolator: Interpolator,
        val wallpaperInterpolator: Interpolator,
    )

    @Volatile private var cachedSnapshot: Snapshot? = null
    @Volatile private var listenerRegistered = false

    // Strong reference: SharedPreferences stores listeners weakly.
    private val prefChangeListener = LauncherPrefChangeListener { key ->
        if (key != null && key in PREF_KEYS) {
            cachedSnapshot = null
        }
    }

    private fun ensureListenerRegistered(context: Context) {
        if (listenerRegistered) return
        synchronized(this) {
            if (!listenerRegistered) {
                LauncherPrefs.get(context.applicationContext)
                    .addListener(prefChangeListener, *PREF_ITEMS)
                listenerRegistered = true
            }
        }
    }

    @JvmStatic
    fun snapshot(context: Context): Snapshot {
        ensureListenerRegistered(context)
        cachedSnapshot?.let { return it }
        synchronized(this) {
            cachedSnapshot?.let { return it }
            return loadSnapshot(context.applicationContext).also { cachedSnapshot = it }
        }
    }

    private fun loadSnapshot(context: Context): Snapshot {
        val prefs = LauncherPrefs.get(context)
        val gestureTuningEnabled = prefs.get(LauncherPrefs.HOME_UP_GESTURE_TUNING)
        val loopPagesEnabled = prefs.get(LauncherPrefs.HOME_UP_LOOP_PAGES)
        val blurMultiplier = when (prefs.get(LauncherPrefs.HOME_UP_BLUR_LEVEL)) {
            BLUR_THIN -> 0.6f
            BLUR_THICK -> 1.5f
            else -> 1.0f
        }
        val type = when (prefs.get(LauncherPrefs.HOME_UP_GESTURE_MODE)) {
            MODE_CLASSIC -> 0
            MODE_ELEGANCE -> 1
            MODE_DYNAMIC -> 2
            MODE_SWEET -> 3
            MODE_SIMPLE -> 4
            else -> 5 // advanced
        }
        val p = if (type == 4) {
            prefs.get(LauncherPrefs.HOME_UP_SIMPLE_PROGRESS).coerceIn(0, 100)
        } else {
            0
        }
        val iconMoveDamping = if (type == 5) {
            (prefs.get(LauncherPrefs.HOME_UP_ICON_MOVE_DAMPING) / 100f).coerceIn(0.45f, 1.0f)
        } else {
            when (type) {
                0 -> 0.80f
                1 -> 1.00f
                2 -> 0.66f
                3 -> 0.96f
                else -> (((0.21f - fineTunedDamping(p)) * p) / 100f) + 0.78f
            }
        }
        val iconMoveStiffness = if (type == 5) {
            prefs.get(LauncherPrefs.HOME_UP_ICON_MOVE_STIFFNESS).toFloat().coerceIn(50f, 800f)
        } else {
            when (type) {
                0 -> 300f
                1 -> 150f
                2 -> 330f
                3 -> 50f
                else -> (((550f - fineTunedStiffness(p)) * p) / 100f) + 50f
            }
        }
        val iconScaleDamping = if (type == 5) {
            (prefs.get(LauncherPrefs.HOME_UP_ICON_SCALE_DAMPING) / 100f).coerceIn(0.45f, 1.0f)
        } else {
            when (type) {
                0 -> 0.75f
                1 -> 1.00f
                2 -> 0.68f
                3 -> 0.98f
                else -> 0.99f - (((0.31f - fineTunedIconScaleDamping(p)) * p) / 100f)
            }
        }
        val iconScaleStiffness = if (type == 5) {
            prefs.get(LauncherPrefs.HOME_UP_ICON_SCALE_STIFFNESS).toFloat().coerceIn(80f, 900f)
        } else {
            when (type) {
                0 -> 350f
                1 -> 150f
                2 -> 650f
                3 -> 100f
                else -> (((600f - fineTunedStiffness(p)) * p) / 100f) + 100f
            }
        }
        val iconTrackingPosition = if (type == 5) {
            (prefs.get(LauncherPrefs.HOME_UP_TRACKING_POSITION) / 100f).coerceIn(0f, 1f)
        } else {
            when (type) {
                0 -> 0.9f
                1 -> 0.0f
                else -> 0.5f
            }
        }
        val homeMinScale = if (type == 5) {
            (prefs.get(LauncherPrefs.HOME_UP_HOME_SCALE) / 100f).coerceIn(0.65f, 0.98f)
        } else {
            when (type) {
                1 -> 0.80f
                2 -> 0.70f
                4 -> ((p * 0.10f) / 100f) + 0.85f
                else -> 0.85f
            }
        }
        val rawDurationMs = if (type == 5) {
            prefs.get(LauncherPrefs.HOME_UP_HOME_DURATION).toLong().coerceIn(150L, 1500L)
        } else {
            when (type) {
                0 -> 350L
                1 -> 800L
                2 -> 220L
                3 -> 1300L
                else -> (700 - (((400 - fineTunedHomeDuration(p)) * p) / 100f).toInt()).toLong()
            }
        }
        val homeDurationMs = rawDurationMs.coerceAtMost(MAX_HOME_DURATION_MS)
        val homeTranslationDp = when (type) {
            0 -> 36f // Classic gentle vertical rise (scaled cleanly for AOSP workspace)
            3 -> 52f // Sweet soft float-in
            else -> 0f
        }
        val homeInterpolator =
            if (type == 0) CLASSIC_INTERPOLATOR else DEFAULT_HOME_INTERPOLATOR
        val wallpaperInterpolator =
            if (type == 0) CLASSIC_INTERPOLATOR else DEFAULT_WALLPAPER_INTERPOLATOR

        return Snapshot(
            gestureTuningEnabled = gestureTuningEnabled,
            loopPagesEnabled = loopPagesEnabled,
            blurMultiplier = blurMultiplier,
            iconMoveDamping = iconMoveDamping,
            iconMoveStiffness = iconMoveStiffness,
            iconScaleDamping = iconScaleDamping,
            iconScaleStiffness = iconScaleStiffness,
            iconTrackingPosition = iconTrackingPosition,
            homeMinScale = homeMinScale,
            homeDurationMs = homeDurationMs,
            homeTranslationDp = homeTranslationDp,
            homeInterpolator = homeInterpolator,
            wallpaperInterpolator = wallpaperInterpolator,
        )
    }

    @JvmStatic
    fun isGestureTuningEnabled(context: Context): Boolean = snapshot(context).gestureTuningEnabled

    @JvmStatic
    fun isLoopPagesEnabled(context: Context): Boolean = snapshot(context).loopPagesEnabled

    @JvmStatic
    fun getBlurMultiplier(context: Context): Float = snapshot(context).blurMultiplier

    private fun fineTunedDamping(progress: Int): Float = if (progress < 50) DAMPING_FACTOR else 0f
    private fun fineTunedIconScaleDamping(progress: Int): Float =
        if (progress < 50) ICON_SCALE_DAMPING_FACTOR else 0f
    private fun fineTunedStiffness(progress: Int): Float =
        if (progress < 50) STIFFNESS_FACTOR else 0f
    private fun fineTunedHomeDuration(progress: Int): Int =
        if (progress < 50) HOME_DURATION_FACTOR else 0

    @JvmStatic
    fun getIconMoveDamping(context: Context): Float = snapshot(context).iconMoveDamping

    @JvmStatic
    fun getIconMoveStiffness(context: Context): Float = snapshot(context).iconMoveStiffness

    @JvmStatic
    fun getIconScaleDamping(context: Context): Float = snapshot(context).iconScaleDamping

    @JvmStatic
    fun getIconScaleStiffness(context: Context): Float = snapshot(context).iconScaleStiffness

    @JvmStatic
    fun getIconTrackingPosition(context: Context): Float = snapshot(context).iconTrackingPosition

    @JvmStatic
    fun getHomeMinScale(context: Context): Float = snapshot(context).homeMinScale

    @JvmStatic
    fun getHomeDurationMs(context: Context): Long = snapshot(context).homeDurationMs

    @JvmStatic
    fun getHomeTranslationDp(context: Context): Float = snapshot(context).homeTranslationDp

    @JvmStatic
    fun getHomeInterpolator(context: Context): Interpolator = snapshot(context).homeInterpolator

    @JvmStatic
    fun getWallpaperInterpolator(context: Context): Interpolator =
        snapshot(context).wallpaperInterpolator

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
        cachedSnapshot = null
    }
}
