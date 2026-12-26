/*
 * Copyright (C) 2026 The AviumUI Project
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

package com.android.quickstep.views;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.view.animation.PathInterpolator;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import com.android.launcher3.R;
import com.android.launcher3.util.Themes;
import com.android.launcher3.views.BaseDragLayer;

/**
 * Full-screen frosted-glass overlay for the swipe-up freeform window gesture.
 *
 * <p>Modeled directly on HyperOS SmallWindowCrop: a subtle top-right frosted circular orb scales
 * from 32dp to 74dp and leans slightly inward as the finger enters the radial proximity field
 * centered at the top-right corner; upon entering the active radial arc (0.363 * screenH), a
 * critically-damped spring (damping=0.95, response~0.30s) morphs the orb smoothly into a 12dp
 * frosted aura wrapping the live finger-following app card right where the card is, and peels back
 * cleanly to the top-right orb whenever the finger leaves the hotzone.
 */
public final class AviumFreeformGestureOverlayView extends View {

    public enum State {
        HIDDEN,
        APPROACHING,
        ARMED,
        COMMITTED
    }

    // WMShell pinned window top-right geometry constants (WindowResizingAlgorithm / TaskWindowSurfaceInfo)
    private static final float WM_BOUNDARY_GAP_PX = 44f;
    private static final float WM_PINNED_SCALE_DEFAULT = 0.28f;
    private static final float WM_POPUP_DEFAULT_RATIO = 16f / 9f;
    private static final float WM_CRADLE_SCALE_RATIO = 0.96f;
    private static final float WM_HANDOFF_START_SCALE_RATIO = 0.96f;

    // HyperOS radial hotzone coefficients (SmallWindowCrop.getHoldCoef / getActiveCoef)
    public static final float RADIAL_HOLD_COEF_PORT = 0.80f;
    public static final float RADIAL_ACTIVE_COEF_PORT = 0.363f;
    public static final float RADIAL_HOLD_COEF_LAND = 0.90f;
    public static final float RADIAL_ACTIVE_COEF_LAND = 0.55f;

    // HyperOS SmallWindowCrop dimensions (dp)
    private static final float CIRCLE_MIN_DIAMETER_DP = 32f;
    private static final float CIRCLE_MAX_DIAMETER_DP = 74f;
    private static final float ICON_MIN_SIZE_DP = 10f;
    private static final float ICON_MAX_SIZE_DP = 20f;
    private static final float INIT_RIGHT_MARGIN_PORT_DP = 30f;
    private static final float INIT_TOP_MARGIN_PORT_DP = 30f;
    private static final float INIT_RIGHT_MARGIN_LAND_DP = 10f;
    private static final float INIT_TOP_MARGIN_LAND_DP = 10f;
    private static final float HOLD_STROKE_DP = 12f;
    private static final float RELEASE_STROKE_DP = 4f;

    // Spring constants: snappy critically-damped morph so full 4-side wrap settles in ~160ms
    // (avoiding asymmetric right/bottom lag on brisk entries) and disarms cleanly without lingering.
    private static final float HOLD_MORPH_STIFFNESS = 920f;
    private static final float HOLD_MORPH_DAMPING = 0.94f;
    private static final float HOLD_MORPH_DISARM_STIFFNESS = 1200f;
    private static final float HOLD_MORPH_DISARM_DAMPING = 0.94f;
    private static final float ORB_TRACK_STIFFNESS = 620f;
    private static final float ORB_TRACK_DAMPING = 0.94f;

    private static final long FAST_ALPHA_MS = 140L;
    private static final PathInterpolator FAST_ALPHA_INTERPOLATOR =
            new PathInterpolator(0.2f, 0f, 0f, 1f);

    private final float mDensity;
    private final float mCircleMinDiaPx;
    private final float mCircleMaxDiaPx;
    private final float mIconMinSizePx;
    private final float mIconMaxSizePx;
    private final float mHoldStrokePx;
    private final float mReleaseStrokePx;
    private final float mBorderStrokePx;

    @ColorInt private int mGlassFillColor;
    @ColorInt private int mGlassBorderColor;
    @ColorInt private int mGlassOuterRimColor;
    @ColorInt private int mIconColor;

    @Nullable private final Drawable mIconDrawable;

    // Pre-allocated drawing objects
    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mOuterRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mDisplayRect = new RectF();
    private final RectF mBorderRect = new RectF();
    private final RectF mCircleRect = new RectF();
    private final RectF mTargetCircleRect = new RectF();
    private final RectF mHoldRect = new RectF();
    private final RectF mWindowRect = new RectF();

    // Springs for top-right orb position/size and orb<->wrap morph
    private final FloatValueHolder mOrbCxHolder = new FloatValueHolder(0f);
    private final FloatValueHolder mOrbCyHolder = new FloatValueHolder(0f);
    private final FloatValueHolder mOrbDiaHolder = new FloatValueHolder(0f);
    private final FloatValueHolder mHoldMorphHolder = new FloatValueHolder(0f);

    private final SpringAnimation mOrbCxSpring;
    private final SpringAnimation mOrbCySpring;
    private final SpringAnimation mOrbDiaSpring;
    private final SpringAnimation mHoldMorphSpring;

    @Nullable private ValueAnimator mAlphaAnimator;
    @Nullable private Runnable mOnHoldMorphUpdateListener;

    private int mInsetTop = 0;
    private int mInsetRight = 0;

    private State mState = State.HIDDEN;
    private float mMasterAlpha = 0f;
    private float mCircleProgress = 0f;
    private float mOrbCx = 0f;
    private float mOrbCy = 0f;
    private float mOrbDia = 0f;
    private boolean mOrbInitialized = false;
    private float mHoldMorphProgress = 0f;
    private float mWindowCornerRadiusPx;
    private boolean mHasWindowBounds = false;
    private boolean mDetachWhenHidden = false;
    private boolean mReleaseMode = false;
    private boolean mTabletLandscapeApp = false;
    private float mReleaseProgress = 0f;
    private float mReleaseStartMorphProgress = 1f;

    public AviumFreeformGestureOverlayView(@NonNull Context context) {
        super(context);
        mDensity = context.getResources().getDisplayMetrics().density;
        mCircleMinDiaPx = dp(CIRCLE_MIN_DIAMETER_DP);
        mCircleMaxDiaPx = dp(CIRCLE_MAX_DIAMETER_DP);
        mIconMinSizePx = dp(ICON_MIN_SIZE_DP);
        mIconMaxSizePx = dp(ICON_MAX_SIZE_DP);
        mHoldStrokePx = dp(HOLD_STROKE_DP);
        mReleaseStrokePx = dp(RELEASE_STROKE_DP);
        mBorderStrokePx = dp(0.75f);
        mWindowCornerRadiusPx = dp(18f);

        updateMaterialPalette(context);

        Drawable rawIcon = ContextCompat.getDrawable(context, R.drawable.ic_select_windows);
        mIconDrawable = rawIcon != null ? rawIcon.mutate() : null;

        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setWillNotDraw(false);
        setContentDescription(context.getString(R.string.avium_gesture_freeform_hint));

        mFillPaint.setStyle(Paint.Style.FILL);
        mBorderPaint.setStyle(Paint.Style.STROKE);
        mBorderPaint.setStrokeWidth(mBorderStrokePx);
        mOuterRimPaint.setStyle(Paint.Style.STROKE);
        mOuterRimPaint.setStrokeWidth(dp(0.75f));

        mOrbCxSpring = createSpring(mOrbCxHolder, ORB_TRACK_STIFFNESS, ORB_TRACK_DAMPING,
                0.5f, value -> {
                    mOrbCx = value;
                    invalidate();
                });
        mOrbCySpring = createSpring(mOrbCyHolder, ORB_TRACK_STIFFNESS, ORB_TRACK_DAMPING,
                0.5f, value -> {
                    mOrbCy = value;
                    invalidate();
                });
        mOrbDiaSpring = createSpring(mOrbDiaHolder, ORB_TRACK_STIFFNESS, ORB_TRACK_DAMPING,
                0.5f, value -> {
                    mOrbDia = value;
                    invalidate();
                });
        mHoldMorphSpring = createSpring(mHoldMorphHolder, HOLD_MORPH_STIFFNESS, HOLD_MORPH_DAMPING,
                0.002f, value -> {
                    mHoldMorphProgress = clamp(value, 0f, 1f);
                    invalidate();
                    if (mOnHoldMorphUpdateListener != null) {
                        mOnHoldMorphUpdateListener.run();
                    }
                });
    }

    private static SpringAnimation createSpring(
            FloatValueHolder holder,
            float stiffness,
            float dampingRatio,
            float minVisibleChange,
            FloatConsumer onUpdate) {
        SpringAnimation spring = new SpringAnimation(holder)
                .setSpring(new SpringForce(holder.getValue())
                        .setStiffness(stiffness)
                        .setDampingRatio(dampingRatio));
        spring.setMinimumVisibleChange(minVisibleChange);
        spring.addUpdateListener((animation, value, velocity) -> onUpdate.accept(value));
        return spring;
    }

    private interface FloatConsumer {
        void accept(float value);
    }

    /**
     * Computes the HyperOS radial progress from the top-right screen corner {@code (screenW, 0)}.
     * Returns {@code 0} outside the outer hold radius ({@code 0.80 * H} portrait), increases
     * linearly to {@code 1.0} at the active hotzone arc ({@code 0.363 * H} portrait), and continues
     * above {@code 1.0} inside the arc.
     */
    public static float computeRadialCircleProgress(
            float touchX, float touchY, float screenW, float screenH) {
        if (screenW <= 1f || screenH <= 1f) {
            return 0f;
        }
        boolean landscape = screenW > screenH;
        float dist = (float) Math.hypot(screenW - touchX, touchY);
        float holdDist = landscape
                ? Math.max(screenH * RADIAL_HOLD_COEF_LAND, screenW * 0.52f)
                : Math.min(screenH * 0.72f, screenW * 1.15f);
        float activeDist = landscape
                ? Math.max(screenH * RADIAL_ACTIVE_COEF_LAND, screenW * 0.24f)
                : Math.min(screenH * 0.32f, screenW * 0.58f);
        if (holdDist <= activeDist) {
            return 0f;
        }
        return Math.max(0f, (holdDist - dist) / (holdDist - activeDist));
    }

    public void setOnHoldMorphUpdateListener(@Nullable Runnable listener) {
        mOnHoldMorphUpdateListener = listener;
    }

    /** Returns the current [0..1] spring progress between top-right orb (0) and wrapped card (1). */
    public float getHoldMorphProgress() {
        return mHoldMorphProgress;
    }

    private void updateMaterialPalette(@NonNull Context context) {
        boolean lightWallpaper = Themes.getAttrBoolean(context, R.attr.isWorkspaceDarkText);
        if (lightWallpaper) {
            // Exact HyperOS VIEW_COLOR_LIGHT (#26000000) with subtle dual rim
            mGlassFillColor = Color.argb(44, 24, 28, 36);
            mGlassBorderColor = Color.argb(72, 255, 255, 255);
            mGlassOuterRimColor = Color.argb(30, 12, 16, 24);
            mIconColor = Color.argb(232, 255, 255, 255);
        } else {
            // Exact HyperOS VIEW_COLOR (#33FFFFFF) frosted glass + subtle dark outer hairline
            // so the rim stays crisp and symmetrical even over bright white wallpaper regions.
            mGlassFillColor = Color.argb(64, 255, 255, 255);
            mGlassBorderColor = Color.argb(92, 255, 255, 255);
            mGlassOuterRimColor = Color.argb(26, 16, 20, 28);
            mIconColor = Color.argb(242, 255, 255, 255);
        }
    }

    /** Removes all instances of this overlay from the given {@link BaseDragLayer}. */
    public static void removeAllFrom(@Nullable BaseDragLayer<?> dragLayer) {
        if (dragLayer == null) {
            return;
        }
        for (int i = dragLayer.getChildCount() - 1; i >= 0; i--) {
            View child = dragLayer.getChildAt(i);
            if (child instanceof AviumFreeformGestureOverlayView) {
                ((AviumFreeformGestureOverlayView) child).dismiss(/* immediate= */ true);
            }
        }
    }

    /** Attaches this full-screen overlay into the given {@link BaseDragLayer}. */
    public void attachTo(@NonNull BaseDragLayer<?> dragLayer) {
        updateMaterialPalette(dragLayer.getContext());
        if (getParent() == dragLayer) {
            updateInsets(dragLayer.getRootWindowInsets());
            return;
        }
        for (int i = dragLayer.getChildCount() - 1; i >= 0; i--) {
            View child = dragLayer.getChildAt(i);
            if (child instanceof AviumFreeformGestureOverlayView && child != this) {
                ((AviumFreeformGestureOverlayView) child).dismiss(/* immediate= */ true);
            }
        }
        detachFromParent();
        BaseDragLayer.LayoutParams lp = new BaseDragLayer.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.ignoreInsets = true;
        dragLayer.addView(this, lp);
        bringToFront();
        updateInsets(dragLayer.getRootWindowInsets());
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        updateInsets(insets);
        return super.onApplyWindowInsets(insets);
    }

    private void updateInsets(@Nullable WindowInsets insets) {
        int newTop = 0;
        int newRight = 0;
        if (insets != null) {
            Insets safe = insets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout());
            newTop = safe.top;
            newRight = safe.right;
        }
        if (newTop != mInsetTop || newRight != mInsetRight) {
            mInsetTop = newTop;
            mInsetRight = newRight;
            if (mState != State.HIDDEN) {
                invalidate();
            }
        }
    }

    /** Computes the top-right orb rectangle for the given radial progress {@code circlePer}. */
    private void computeTargetCircleRect(float circlePer, @NonNull RectF outRect) {
        int width = getEffectiveWidth();
        int height = getEffectiveHeight();
        if (width <= 0 || height <= 0) {
            outRect.setEmpty();
            return;
        }
        boolean landscape = width > height;
        float t = clamp(circlePer, 0f, 1f);
        float dia = lerp(mCircleMinDiaPx, mCircleMaxDiaPx, t);
        float rightMargin = dp(landscape ? INIT_RIGHT_MARGIN_LAND_DP : INIT_RIGHT_MARGIN_PORT_DP)
                + mInsetRight;
        float topMargin = dp(landscape ? INIT_TOP_MARGIN_LAND_DP : INIT_TOP_MARGIN_PORT_DP)
                + (landscape ? 0f : mInsetTop);

        // HyperOS SmallWindowCrop.getTargetCircle: diagonal lean = 0.08 * min(W, H) * t
        float leanMag = Math.min(width, height) * 0.08f * t;
        float halfW = width * 0.5f;
        float diag = (float) Math.hypot(halfW, height);
        float leanX = diag > 1f ? (leanMag * halfW / diag) : 0f;
        float leanY = diag > 1f ? (leanMag * height / diag) : 0f;

        float right = (width - rightMargin) - leanX;
        float top = topMargin + leanY;
        outRect.set(right - dia, top, right, top + dia);
    }

    /** Returns the top-right orb anchor X in {@link BaseDragLayer} coordinates. */
    public float getOrbAnchorX() {
        computeTargetCircleRect(1f, mTargetCircleRect);
        return mTargetCircleRect.centerX();
    }

    /** Returns the top-right orb anchor Y in {@link BaseDragLayer} coordinates. */
    public float getOrbAnchorY() {
        computeTargetCircleRect(1f, mTargetCircleRect);
        return mTargetCircleRect.centerY();
    }

    /**
     * Computes the top-right cradle rectangle using the exact WMShell pinned aspect ratio (16:9).
     */
    /**
     * Sets whether the active task explicitly requests a fixed landscape orientation so tablet
     * pinned-window preview bounds match {@code WindowResizingAlgorithm.getPopUpViewDefaultBounds}.
     */
    public void setTabletLandscapeApp(boolean tabletLandscapeApp) {
        mTabletLandscapeApp = tabletLandscapeApp;
    }

    public void computeTopRightCradleRect(
            @NonNull RectF referenceRect, @NonNull RectF outCradleRect) {
        computeAlignedTopRightRect(
                referenceRect, WM_CRADLE_SCALE_RATIO, /* usePopupAspect= */ true, outCradleRect);
    }

    /**
     * Computes the exact WMShell pinned-window start rectangle (16:9 at 0.96 * 0.28 scale) matching
     * {@code RecentsTransitionHandler.cleanUpPausingOrClosingTask} sub-pixel for sub-pixel.
     */
    public void computeTopRightLandingRect(
            @NonNull RectF referenceRect, @NonNull RectF outTargetRect) {
        computeAlignedTopRightRect(
                referenceRect, WM_HANDOFF_START_SCALE_RATIO, /* usePopupAspect= */ true,
                outTargetRect);
    }

    private void computeAlignedTopRightRect(
            @NonNull RectF referenceRect,
            float scaleRatio,
            boolean usePopupAspect,
            @NonNull RectF outRect) {
        int width = getEffectiveWidth();
        int height = getEffectiveHeight();
        if (width <= 0 || height <= 0) {
            outRect.set(referenceRect);
            return;
        }
        float refAspect = (referenceRect.width() > 1f && referenceRect.height() > 1f)
                ? (referenceRect.height() / referenceRect.width())
                : (height >= width ? WM_POPUP_DEFAULT_RATIO : (1f / WM_POPUP_DEFAULT_RATIO));

        float density = getResources().getDisplayMetrics().density;
        boolean largeScreen = (Math.min(width, height) / Math.max(1f, density)) >= 600f;
        float wmFullW;
        float wmFullH;
        float gapRight;
        float gapTop;
        if (largeScreen) {
            // Match AviumPopUpView WindowResizingAlgorithm.getPopUpViewDefaultBounds() 1:1:
            // resizable fullscreen apps (ORIENTATION_UNDEFINED) open as 220x391dp portrait
            // pinned windows on tablets; only fixed-landscape apps open as 340x191dp landscape.
            if (mTabletLandscapeApp) {
                wmFullW = 340f * density;
                wmFullH = wmFullW / WM_POPUP_DEFAULT_RATIO;
            } else {
                wmFullW = 220f * density;
                wmFullH = wmFullW * WM_POPUP_DEFAULT_RATIO;
            }
            gapRight = 24f * density;
            gapTop = 56f * density; // 32dp safe top inset + 24dp gap
            float maxPadW = (width - gapRight * 2f) * 0.42f;
            float maxPadH = (height - gapTop - 52f * density) * 0.56f;
            float padFit = Math.min(1f,
                    Math.min(maxPadW / Math.max(1f, wmFullW), maxPadH / Math.max(1f, wmFullH)));
            wmFullW *= padFit;
            wmFullH *= padFit;
        } else {
            boolean useLandscape = !referenceRect.isEmpty()
                    ? referenceRect.width() > referenceRect.height()
                    : width > height;
            float shortEdge = Math.min(width, height);
            if (useLandscape) {
                wmFullH = shortEdge * WM_PINNED_SCALE_DEFAULT;
                wmFullW = wmFullH * WM_POPUP_DEFAULT_RATIO;
            } else {
                wmFullW = shortEdge * WM_PINNED_SCALE_DEFAULT;
                wmFullH = wmFullW * WM_POPUP_DEFAULT_RATIO;
            }
            gapRight = WM_BOUNDARY_GAP_PX;
            gapTop = WM_BOUNDARY_GAP_PX * 2f;
            float availW = Math.max(1f, width - gapRight);
            float availH = Math.max(1f, height - gapTop);
            float wmFit = Math.min(1f,
                    Math.min(availW / Math.max(1f, wmFullW), availH / Math.max(1f, wmFullH)));
            wmFullW *= wmFit;
            wmFullH *= wmFit;
        }

        float finalLeft = (width - gapRight) - wmFullW;
        float finalTop = gapTop;
        float startLeft = finalLeft + wmFullW * (1f - scaleRatio) * 0.5f;
        float startTop = finalTop + wmFullH * (1f - scaleRatio) * 0.5f;
        float scaledW = wmFullW * scaleRatio;
        float scaledH = usePopupAspect ? (wmFullH * scaleRatio) : (scaledW * refAspect);
        outRect.set(startLeft, startTop, startLeft + scaledW, startTop + scaledH);
    }

    private int getEffectiveWidth() {
        int width = getWidth();
        if (width <= 0 && getParent() instanceof View) {
            width = ((View) getParent()).getWidth();
        }
        return width;
    }

    private int getEffectiveHeight() {
        int height = getHeight();
        if (height <= 0 && getParent() instanceof View) {
            height = ((View) getParent()).getHeight();
        }
        return height;
    }

    /** Updates the live app window bounds and corner radius (in {@link BaseDragLayer} coords). */
    public void updateWindowBounds(@NonNull RectF windowRect, float cornerRadiusPx) {
        if (windowRect.isEmpty()) {
            return;
        }
        mWindowRect.set(windowRect);
        mWindowCornerRadiusPx = Math.max(0f, cornerRadiusPx);
        mHasWindowBounds = true;
        if (mState != State.HIDDEN || mMasterAlpha > 0.002f) {
            invalidate();
        }
    }

    /**
     * Updates the overlay state with HyperOS radial circle progress and armed status.
     */
    public boolean updateGesture(float circleProgress, float proximity, boolean armed) {
        if (mState == State.COMMITTED) {
            return false;
        }
        float clampedCircle = clamp(circleProgress, 0f, 1f);
        mCircleProgress = clampedCircle;
        mDetachWhenHidden = false;
        mReleaseMode = false;

        State prevState = mState;
        State nextState = armed ? State.ARMED : State.APPROACHING;
        mState = nextState;

        if (prevState == State.HIDDEN) {
            if (mMasterAlpha <= 0.01f) {
                resetSpringsToHidden();
            }
            animateMasterAlpha(1f, FAST_ALPHA_MS, false);
        }

        computeTargetCircleRect(clampedCircle, mTargetCircleRect);
        if (!mTargetCircleRect.isEmpty()) {
            if (!mOrbInitialized) {
                // Spawn at the exact initial 32dp top-right position
                RectF initRect = new RectF();
                computeTargetCircleRect(0f, initRect);
                snapOrbTo(initRect.centerX(), initRect.centerY(), initRect.width());
            }
            animateSpringTo(mOrbCxSpring, mOrbCx, mTargetCircleRect.centerX(),
                    ORB_TRACK_STIFFNESS, ORB_TRACK_DAMPING);
            animateSpringTo(mOrbCySpring, mOrbCy, mTargetCircleRect.centerY(),
                    ORB_TRACK_STIFFNESS, ORB_TRACK_DAMPING);
            animateSpringTo(mOrbDiaSpring, mOrbDia, mTargetCircleRect.width(),
                    ORB_TRACK_STIFFNESS, ORB_TRACK_DAMPING);
        }

        if (nextState == State.ARMED) {
            boolean justArmed = prevState != State.ARMED;
            if (justArmed) {
                animateMasterAlpha(1f, FAST_ALPHA_MS, false);
            }
            animateSpringTo(mHoldMorphSpring, mHoldMorphProgress, 1f,
                    HOLD_MORPH_STIFFNESS, HOLD_MORPH_DAMPING);
            invalidate();
            return justArmed;
        }

        animateSpringTo(mHoldMorphSpring, mHoldMorphProgress, 0f,
                HOLD_MORPH_DISARM_STIFFNESS, HOLD_MORPH_DISARM_DAMPING);
        invalidate();
        return false;
    }

    private static void animateSpringTo(
            SpringAnimation spring,
            float currentValue,
            float targetValue,
            float stiffness,
            float dampingRatio) {
        if (!spring.isRunning()) {
            spring.setStartValue(currentValue);
            spring.setStartVelocity(0f);
        }
        spring.getSpring()
                .setStiffness(stiffness)
                .setDampingRatio(dampingRatio);
        spring.animateToFinalPosition(targetValue);
    }

    private void snapOrbTo(float cx, float cy, float dia) {
        mOrbCxSpring.cancel();
        mOrbCySpring.cancel();
        mOrbDiaSpring.cancel();
        mOrbCx = cx;
        mOrbCy = cy;
        mOrbDia = dia;
        mOrbCxHolder.setValue(cx);
        mOrbCyHolder.setValue(cy);
        mOrbDiaHolder.setValue(dia);
        mOrbCxSpring.setStartValue(cx);
        mOrbCySpring.setStartValue(cy);
        mOrbDiaSpring.setStartValue(dia);
        mOrbInitialized = true;
    }

    /** Begins the synchronized release dissolve as the app window flies into top-right pinned. */
    public void beginReleaseAnimation() {
        float prevMorph = clamp(mHoldMorphProgress, 0f, 1f);
        mState = State.COMMITTED;
        mDetachWhenHidden = false;
        mReleaseMode = true;
        mReleaseProgress = 0f;
        mReleaseStartMorphProgress = prevMorph > 0.01f ? prevMorph : 1f;

        cancelAllAnimations();
        mHoldMorphProgress = mReleaseStartMorphProgress;
        mMasterAlpha = 1f;
        invalidate();
    }

    /** Updates the frosted frame as the app window settles into its top-right landing bounds. */
    public void updateReleaseAnimation(
            @NonNull RectF currentWindowRect,
            float currentCornerRadiusPx,
            float releaseProgress) {
        if (!mReleaseMode) {
            beginReleaseAnimation();
        }
        mWindowRect.set(currentWindowRect);
        mWindowCornerRadiusPx = Math.max(0f, currentCornerRadiusPx);
        mHasWindowBounds = true;
        mReleaseProgress = clamp(releaseProgress, 0f, 1f);
        invalidate();
    }

    /** Completes release and immediately detaches from parent. */
    public void finishReleaseAnimation() {
        dismiss(/* immediate= */ true);
    }

    /**
     * Dismisses the overlay cleanly.
     */
    public void dismiss(boolean immediate) {
        if (immediate) {
            cancelAllAnimations();
            mState = State.HIDDEN;
            mCircleProgress = 0f;
            resetSpringsToHidden();
            mMasterAlpha = 0f;
            mReleaseMode = false;
            mReleaseProgress = 0f;
            mHasWindowBounds = false;
            mDetachWhenHidden = false;
            detachFromParent();
            return;
        }
        if (mState == State.HIDDEN || mState == State.COMMITTED) {
            return;
        }
        mState = State.HIDDEN;
        mDetachWhenHidden = true;

        computeTargetCircleRect(0f, mTargetCircleRect);
        if (mOrbInitialized && !mTargetCircleRect.isEmpty()) {
            animateSpringTo(mOrbCxSpring, mOrbCx, mTargetCircleRect.centerX(),
                    ORB_TRACK_STIFFNESS, ORB_TRACK_DAMPING);
            animateSpringTo(mOrbCySpring, mOrbCy, mTargetCircleRect.centerY(),
                    ORB_TRACK_STIFFNESS, ORB_TRACK_DAMPING);
            animateSpringTo(mOrbDiaSpring, mOrbDia, mTargetCircleRect.width(),
                    ORB_TRACK_STIFFNESS, ORB_TRACK_DAMPING);
        }
        animateSpringTo(mHoldMorphSpring, mHoldMorphProgress, 0f,
                HOLD_MORPH_DISARM_STIFFNESS, HOLD_MORPH_DISARM_DAMPING);
        // Keep mCircleProgress intact while mMasterAlpha fades smoothly to 0 so the orb
        // dissolves over FAST_ALPHA_MS instead of popping invisible on the first frame.
        animateMasterAlpha(0f, FAST_ALPHA_MS, true);
    }

    @NonNull
    public State getState() {
        return mState;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        final int width = getWidth();
        final int height = getHeight();
        if (width <= 0 || height <= 0 || mMasterAlpha <= 0.002f) {
            return;
        }

        // HyperOS circleAlpha ramps 0 -> 1 over circlePer [0, 0.2], stays 1 in HOLD
        final float orbAlpha = clamp(mCircleProgress / 0.20f, 0f, 1f);
        final float morphT = clamp(mHoldMorphProgress, 0f, 1f);
        final float effectiveAlpha;
        if (mReleaseMode) {
            float fadeOut = smoothstep(0.08f, 0.72f, mReleaseProgress);
            effectiveAlpha = mMasterAlpha * (1f - fadeOut);
        } else {
            effectiveAlpha = mMasterAlpha * Math.max(orbAlpha, morphT);
        }
        if (effectiveAlpha <= 0.002f) {
            return;
        }

        final float currentStroke = mReleaseMode
                ? lerp(lerp(0f, mHoldStrokePx, mReleaseStartMorphProgress),
                        mReleaseStrokePx, smoothstep(0f, 0.85f, mReleaseProgress))
                : mHoldStrokePx;

        float displayRadius;
        if (mReleaseMode && mHasWindowBounds && !mWindowRect.isEmpty()) {
            mDisplayRect.set(
                    mWindowRect.left - currentStroke,
                    mWindowRect.top - currentStroke,
                    mWindowRect.right + currentStroke,
                    mWindowRect.bottom + currentStroke);
            displayRadius = mWindowCornerRadiusPx + currentStroke;
        } else {
            if (!mOrbInitialized) {
                computeTargetCircleRect(mCircleProgress, mTargetCircleRect);
                if (mTargetCircleRect.isEmpty()) {
                    return;
                }
                snapOrbTo(mTargetCircleRect.centerX(), mTargetCircleRect.centerY(),
                        mTargetCircleRect.width());
            }
            float halfDia = Math.max(dp(12f), mOrbDia * 0.5f);
            mCircleRect.set(
                    mOrbCx - halfDia, mOrbCy - halfDia,
                    mOrbCx + halfDia, mOrbCy + halfDia);

            boolean farDisarm = mState != State.ARMED && mHasWindowBounds && !mWindowRect.isEmpty()
                    && Math.hypot(
                            mWindowRect.centerX() - mCircleRect.centerX(),
                            mWindowRect.centerY() - mCircleRect.centerY()) > width * 0.38f;
            if (mHasWindowBounds && !mWindowRect.isEmpty() && morphT > 0.001f && !farDisarm) {
                mHoldRect.set(
                        mWindowRect.left - currentStroke,
                        mWindowRect.top - currentStroke,
                        mWindowRect.right + currentStroke,
                        mWindowRect.bottom + currentStroke);
                // Exact HyperOS SmallWindowCrop.getDisplayRect: direct mix(mCircleRect, mHoldRect, mChangeProgress)
                mDisplayRect.set(
                        lerp(mCircleRect.left, mHoldRect.left, morphT),
                        lerp(mCircleRect.top, mHoldRect.top, morphT),
                        lerp(mCircleRect.right, mHoldRect.right, morphT),
                        lerp(mCircleRect.bottom, mHoldRect.bottom, morphT));
                float circleRadius = mCircleRect.width() * 0.5f;
                float holdRadius = mWindowCornerRadiusPx + currentStroke;
                displayRadius = lerp(circleRadius, holdRadius, morphT);
            } else {
                mDisplayRect.set(mCircleRect);
                displayRadius = mCircleRect.width() * 0.5f;
            }
        }
        displayRadius = Math.min(
                displayRadius, Math.min(mDisplayRect.width(), mDisplayRect.height()) * 0.5f);

        // 1. Clean HyperOS frosted translucent circle / glowing wrap frame
        mFillPaint.setColor(withAlpha(mGlassFillColor, effectiveAlpha));
        canvas.drawRoundRect(mDisplayRect, displayRadius, displayRadius, mFillPaint);

        // 2. Dual-stroke glass rim: ultra-subtle dark outer hairline for bright white wallpapers
        //    + crisp luminous inner rim so all 4 sides read symmetrically on any background.
        mBorderRect.set(mDisplayRect);
        mBorderRect.inset(-mOuterRimPaint.getStrokeWidth() * 0.5f,
                -mOuterRimPaint.getStrokeWidth() * 0.5f);
        mOuterRimPaint.setColor(withAlpha(mGlassOuterRimColor, effectiveAlpha));
        canvas.drawRoundRect(
                mBorderRect,
                displayRadius + mOuterRimPaint.getStrokeWidth() * 0.5f,
                displayRadius + mOuterRimPaint.getStrokeWidth() * 0.5f,
                mOuterRimPaint);

        mBorderRect.set(mDisplayRect);
        mBorderRect.inset(mBorderStrokePx * 0.5f, mBorderStrokePx * 0.5f);
        mBorderPaint.setColor(withAlpha(mGlassBorderColor, effectiveAlpha));
        canvas.drawRoundRect(
                mBorderRect,
                Math.max(0f, displayRadius - mBorderStrokePx * 0.5f),
                Math.max(0f, displayRadius - mBorderStrokePx * 0.5f),
                mBorderPaint);

        // 3. Centered mini-window icon inside the orb; fades out smoothly over morphT [0..0.5]
        //    just like HyperOS mix(mCircleIconAlpha, -1f, mChangeProgress)
        float iconAlpha = clamp(lerp(orbAlpha, -1f, morphT), 0f, 1f) * mMasterAlpha;
        if (!mReleaseMode && iconAlpha > 0.01f && mIconDrawable != null) {
            float diaPer = clamp(
                    (mOrbDia - mCircleMinDiaPx) / Math.max(1f, mCircleMaxDiaPx - mCircleMinDiaPx),
                    0f, 1f);
            float baseIconSize = lerp(mIconMinSizePx, mIconMaxSizePx, diaPer);
            float iconSize = baseIconSize * (1f - morphT);
            float iconCx = mDisplayRect.centerX();
            float iconCy = mDisplayRect.centerY();
            int half = Math.max(1, Math.round(iconSize * 0.5f));
            mIconDrawable.setTint(withAlpha(mIconColor, iconAlpha));
            mIconDrawable.setBounds(
                    Math.round(iconCx) - half,
                    Math.round(iconCy) - half,
                    Math.round(iconCx) + half,
                    Math.round(iconCy) + half);
            mIconDrawable.draw(canvas);
        }
    }

    private void animateMasterAlpha(float targetAlpha, long durationMs, boolean detachOnEnd) {
        if (mAlphaAnimator != null) {
            mAlphaAnimator.cancel();
            mAlphaAnimator = null;
        }
        float startAlpha = mMasterAlpha;
        if (Math.abs(startAlpha - targetAlpha) < 0.005f) {
            mMasterAlpha = targetAlpha;
            invalidate();
            if (detachOnEnd && mDetachWhenHidden) {
                detachFromParent();
            }
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(startAlpha, targetAlpha);
        animator.setDuration(durationMs);
        animator.setInterpolator(FAST_ALPHA_INTERPOLATOR);
        animator.addUpdateListener(a -> {
            mMasterAlpha = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean mCancelled = false;

            @Override
            public void onAnimationCancel(Animator animation) {
                mCancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (mAlphaAnimator == animation) {
                    mAlphaAnimator = null;
                }
                if (!mCancelled && detachOnEnd && mDetachWhenHidden) {
                    mState = State.HIDDEN;
                    mCircleProgress = 0f;
                    resetSpringsToHidden();
                    detachFromParent();
                }
            }
        });
        mAlphaAnimator = animator;
        animator.start();
    }

    private void resetSpringsToHidden() {
        mOrbCxSpring.cancel();
        mOrbCySpring.cancel();
        mOrbDiaSpring.cancel();
        mHoldMorphSpring.cancel();
        mOrbInitialized = false;
        mHoldMorphProgress = 0f;
        mHoldMorphHolder.setValue(0f);
        mHoldMorphSpring.setStartValue(0f);
        mHoldMorphSpring.setStartVelocity(0f);
    }

    private void cancelAllAnimations() {
        mOrbCxSpring.cancel();
        mOrbCySpring.cancel();
        mOrbDiaSpring.cancel();
        mHoldMorphSpring.cancel();
        if (mAlphaAnimator != null) {
            mAlphaAnimator.cancel();
            mAlphaAnimator = null;
        }
    }

    private void detachFromParent() {
        ViewParent parent = getParent();
        if (parent instanceof ViewGroup) {
            ((ViewGroup) parent).removeView(this);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAllAnimations();
        super.onDetachedFromWindow();
    }

    private float dp(float dp) {
        return dp * mDensity;
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float smoothstep(float edge0, float edge1, float x) {
        if (Math.abs(edge1 - edge0) < 1e-6f) {
            return x >= edge1 ? 1f : 0f;
        }
        float t = clamp((x - edge0) / (edge1 - edge0), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    @ColorInt
    private static int withAlpha(@ColorInt int color, float alphaFraction) {
        int baseAlpha = Color.alpha(color);
        int clamped = Math.max(0, Math.min(255, Math.round(baseAlpha * alphaFraction)));
        return (color & 0x00FFFFFF) | (clamped << 24);
    }
}
