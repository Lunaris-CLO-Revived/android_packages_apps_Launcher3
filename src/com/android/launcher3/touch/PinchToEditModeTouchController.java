/*
 * Copyright (C) 2026 Lunaris CLO
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.launcher3.touch;

import android.content.Context;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.Launcher;
import com.android.launcher3.LauncherPrefChangeListener;
import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.LauncherState;
import com.android.launcher3.util.TouchController;

/**
 * Detects a two-finger pinch-in gesture on the home screen to enter Home screen
 * editing mode ({@link LauncherState#EDIT_MODE}), and pinch-out while in edit
 * mode to return to {@link LauncherState#NORMAL}.
 */
public class PinchToEditModeTouchController implements TouchController {

    private static final float PINCH_IN_RATIO = 0.88f;
    private static final float PINCH_OUT_RATIO = 1.15f;
    private static final float MIN_SPAN_DELTA_DP = 32f;

    private final Launcher mLauncher;
    private final Context mAppContext;
    private final float mMinSpanDeltaPx;
    private final String mPrefKey;
    private volatile boolean mPinchEnabled;
    private boolean mPrefListenerRegistered;

    private final LauncherPrefChangeListener mPrefListener;

    private boolean mTracking;
    private boolean mTriggered;
    private float mStartSpan;

    public PinchToEditModeTouchController(Launcher launcher) {
        mLauncher = launcher;
        mAppContext = launcher.getApplicationContext();
        mMinSpanDeltaPx = MIN_SPAN_DELTA_DP * launcher.getResources().getDisplayMetrics().density;
        mPrefKey = LauncherPrefs.PINCH_TO_EDIT_HOME.getSharedPrefKey();
        mPinchEnabled = LauncherPrefs.PINCH_TO_EDIT_HOME.get(mAppContext);
        mPrefListener = key -> {
            if (mPrefKey.equals(key)) {
                mPinchEnabled = LauncherPrefs.PINCH_TO_EDIT_HOME.get(mAppContext);
            }
        };

        final View dragLayer = launcher.getDragLayer();
        if (dragLayer != null) {
            dragLayer.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View v) {
                    registerPrefListener();
                }

                @Override
                public void onViewDetachedFromWindow(View v) {
                    unregisterPrefListener();
                }
            });
            if (dragLayer.isAttachedToWindow()) {
                registerPrefListener();
            }
        }
    }

    private void registerPrefListener() {
        if (!mPrefListenerRegistered) {
            LauncherPrefs.get(mAppContext).addListener(
                    mPrefListener, LauncherPrefs.PINCH_TO_EDIT_HOME);
            mPinchEnabled = LauncherPrefs.PINCH_TO_EDIT_HOME.get(mAppContext);
            mPrefListenerRegistered = true;
        }
    }

    private void unregisterPrefListener() {
        if (mPrefListenerRegistered) {
            LauncherPrefs.get(mAppContext).removeListener(
                    mPrefListener, LauncherPrefs.PINCH_TO_EDIT_HOME);
            mPrefListenerRegistered = false;
        }
    }

    @Override
    public boolean onControllerInterceptTouchEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_CANCEL
                || action == MotionEvent.ACTION_UP) {
            reset();
            return false;
        }

        if (ev.getPointerCount() != 2) {
            if (ev.getPointerCount() < 2) {
                reset();
            }
            return mTriggered;
        }

        if (!canHandlePinch()) {
            reset();
            return false;
        }

        final float span = computeSpan(ev);
        if (!mTracking) {
            mTracking = true;
            mStartSpan = span;
            // Claim two-finger gestures immediately so vertical swipe controllers
            // (app drawer / notification shade) cannot steal the pinch.
            return true;
        }

        if (mTriggered || mStartSpan <= 0f) {
            return true;
        }

        if (mLauncher.isInState(LauncherState.NORMAL)) {
            if (span < mStartSpan * PINCH_IN_RATIO && (mStartSpan - span) >= mMinSpanDeltaPx) {
                mTriggered = true;
                mLauncher.getWorkspace().performHapticFeedback(
                        HapticFeedbackConstants.LONG_PRESS,
                        HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING);
                mLauncher.getStateManager().goToState(LauncherState.EDIT_MODE);
                return true;
            }
        } else if (mLauncher.isInState(LauncherState.EDIT_MODE)) {
            if (span > mStartSpan * PINCH_OUT_RATIO && (span - mStartSpan) >= mMinSpanDeltaPx) {
                mTriggered = true;
                mLauncher.getWorkspace().performHapticFeedback(
                        HapticFeedbackConstants.LONG_PRESS,
                        HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING);
                mLauncher.getStateManager().goToState(LauncherState.NORMAL);
                return true;
            }
        }

        return true;
    }

    @Override
    public boolean onControllerTouchEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            final boolean wasTracking = mTracking;
            reset();
            return wasTracking;
        }
        if (ev.getPointerCount() == 2 && canHandlePinch() && mTracking && !mTriggered) {
            final float span = computeSpan(ev);
            if (mStartSpan > 0f) {
                if (mLauncher.isInState(LauncherState.NORMAL)
                        && span < mStartSpan * PINCH_IN_RATIO
                        && (mStartSpan - span) >= mMinSpanDeltaPx) {
                    mTriggered = true;
                    mLauncher.getWorkspace().performHapticFeedback(
                            HapticFeedbackConstants.LONG_PRESS,
                            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING);
                    mLauncher.getStateManager().goToState(LauncherState.EDIT_MODE);
                } else if (mLauncher.isInState(LauncherState.EDIT_MODE)
                        && span > mStartSpan * PINCH_OUT_RATIO
                        && (span - mStartSpan) >= mMinSpanDeltaPx) {
                    mTriggered = true;
                    mLauncher.getWorkspace().performHapticFeedback(
                            HapticFeedbackConstants.LONG_PRESS,
                            HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING);
                    mLauncher.getStateManager().goToState(LauncherState.NORMAL);
                }
            }
        }
        return mTracking || mTriggered;
    }

    private boolean canHandlePinch() {
        if (!mPinchEnabled) {
            return false;
        }
        if (AbstractFloatingView.getTopOpenView(mLauncher) != null) {
            return false;
        }
        if (mLauncher.getDragController().isDragging()) {
            return false;
        }
        if (mLauncher.getWorkspace() != null && mLauncher.getWorkspace().isPageInTransition()) {
            return false;
        }
        return mLauncher.isInState(LauncherState.NORMAL)
                || mLauncher.isInState(LauncherState.EDIT_MODE);
    }

    private static float computeSpan(MotionEvent ev) {
        final float dx = ev.getX(0) - ev.getX(1);
        final float dy = ev.getY(0) - ev.getY(1);
        return (float) Math.hypot(dx, dy);
    }

    private void reset() {
        mTracking = false;
        mTriggered = false;
        mStartSpan = 0f;
    }
}
