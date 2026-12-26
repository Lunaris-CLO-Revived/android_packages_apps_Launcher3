/*
 * Copyright (C) 2018 The Android Open Source Project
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
package com.android.quickstep;

import com.android.launcher3.LauncherPrefs;
import static android.app.WindowConfiguration.ACTIVITY_TYPE_HOME;
import static android.app.WindowConfiguration.WINDOWING_MODE_FREEFORM;
import static android.view.Surface.ROTATION_0;
import static android.view.Surface.ROTATION_270;
import static android.view.Surface.ROTATION_90;
import static android.widget.Toast.LENGTH_SHORT;

import static com.android.app.animation.Interpolators.ACCELERATE_DECELERATE;
import static com.android.app.animation.Interpolators.DECELERATE;
import static com.android.app.animation.Interpolators.EMPHASIZED;
import static com.android.app.animation.Interpolators.LINEAR;
import static com.android.app.animation.Interpolators.OVERSHOOT_1_2;
import static com.android.launcher3.BaseActivity.EVENT_DESTROYED;
import static com.android.launcher3.BaseActivity.EVENT_STARTED;
import static com.android.launcher3.BaseActivity.INVISIBLE_BY_STATE_HANDLER;
import static com.android.launcher3.BaseActivity.STATE_HANDLER_INVISIBILITY_FLAGS;
import static com.android.launcher3.Flags.enableSwipeUpMagneticDetach;
import static com.android.launcher3.Flags.msdlFeedback;
import static com.android.launcher3.PagedView.INVALID_PAGE;
import static com.android.launcher3.logging.StatsLogManager.LAUNCHER_STATE_BACKGROUND;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.IGNORE;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_HOME_GESTURE;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_OVERVIEW_GESTURE;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_QUICKSWITCH_ENTER_DESKTOP_MODE;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_QUICKSWITCH_EXIT_DESKTOP_MODE;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_QUICKSWITCH_LEFT;
import static com.android.launcher3.logging.StatsLogManager.LauncherEvent.LAUNCHER_QUICKSWITCH_RIGHT;
import static com.android.launcher3.testing.shared.TestProtocol.NORMAL_STATE_ORDINAL;
import static com.android.launcher3.testing.shared.TestProtocol.OVERVIEW_STATE_ORDINAL;
import static com.android.launcher3.util.Executors.MAIN_EXECUTOR;
import static com.android.launcher3.util.Executors.UI_HELPER_EXECUTOR;
import static com.android.launcher3.util.SystemUiController.UI_STATE_FULLSCREEN_TASK;
import static com.android.launcher3.util.VibratorWrapper.OVERVIEW_HAPTIC;
import static com.android.launcher3.util.window.RefreshRateTracker.getSingleFrameMs;
import static com.android.quickstep.BaseContainerInterface.AnimationFactory;
import static com.android.quickstep.GestureState.GestureEndTarget.HOME;
import static com.android.quickstep.GestureState.GestureEndTarget.LAST_TASK;
import static com.android.quickstep.GestureState.GestureEndTarget.NEW_TASK;
import static com.android.quickstep.GestureState.GestureEndTarget.RECENTS;
import static com.android.quickstep.GestureState.GestureEndTarget.REJECT_HOME;
import static com.android.quickstep.GestureState.STATE_END_TARGET_ANIMATION_FINISHED;
import static com.android.quickstep.GestureState.STATE_END_TARGET_SET;
import static com.android.quickstep.GestureState.STATE_RECENTS_ANIMATION_CANCELED;
import static com.android.quickstep.GestureState.STATE_RECENTS_ANIMATION_STARTED;
import static com.android.quickstep.GestureState.STATE_RECENTS_SCROLLING_FINISHED;
import static com.android.quickstep.GestureState.displaySupportsHomeGesture;
import static com.android.quickstep.MultiStateCallback.DEBUG_STATES;
import static com.android.quickstep.TaskViewUtils.extractTargetsAndStates;
import static com.android.quickstep.util.ActiveGestureErrorDetector.GestureEvent.EXPECTING_TASK_APPEARED;
import static com.android.quickstep.views.RecentsView.UPDATE_SYSUI_FLAGS_THRESHOLD;
import static com.android.systemui.shared.system.ActivityManagerWrapper.CLOSE_SYSTEM_WINDOWS_REASON_RECENTS;
import static com.android.window.flags.Flags.betterDeskDeactivationInRecentsTransition;
import static com.android.wm.shell.shared.ShellSharedConstants.KEY_EXTRA_SHELL_CAN_HAND_OFF_ANIMATION;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.app.ActivityTaskManager;
import android.app.TaskInfo;
import android.app.WindowConfiguration;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Resources;
import android.graphics.Matrix;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.IBinder;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.provider.Settings;
import android.util.Log;
import android.util.Pair;
import android.util.TimeUtils;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.RemoteAnimationTarget;
import android.view.SurfaceControl;
import android.view.View;
import android.view.View.OnApplyWindowInsetsListener;
import android.view.ViewGroup;
import android.view.ViewTreeObserver.OnDrawListener;
import android.view.ViewTreeObserver.OnScrollChangedListener;
import android.view.WindowInsets;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.Toast;
import android.window.DesktopModeFlags;
import android.window.PictureInPictureSurfaceTransaction;
import android.window.TransitionInfo;
import android.window.WindowAnimationState;

import androidx.annotation.CallSuper;
import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.UiThread;
import androidx.annotation.VisibleForTesting;
import androidx.dynamicanimation.animation.FloatValueHolder;
import androidx.dynamicanimation.animation.SpringAnimation;
import androidx.dynamicanimation.animation.SpringForce;

import com.android.internal.jank.Cuj;
import com.android.launcher3.AbstractFloatingView;
import com.android.launcher3.CellLayout;
import com.android.launcher3.DeviceProfile;
import com.android.launcher3.Flags;
import com.android.launcher3.Hotseat;
import com.android.launcher3.LauncherState;
import com.android.launcher3.LifecycleTracker;
import com.android.launcher3.QuickstepTransitionManager;
import com.android.launcher3.R;
import com.android.launcher3.Utilities;
import com.android.launcher3.Workspace;
import com.android.launcher3.anim.AnimationSuccessListener;
import com.android.launcher3.anim.AnimatorPlaybackController;
import com.android.launcher3.compat.AccessibilityManagerCompat;
import com.android.launcher3.dagger.LauncherComponentProvider;
import com.android.launcher3.display.DisplayController;
import com.android.launcher3.dragndrop.DragView;
import com.android.launcher3.logging.StatsLogManager;
import com.android.launcher3.logging.StatsLogManager.StatsLogger;
import com.android.launcher3.statehandlers.DepthController;
import com.android.launcher3.statehandlers.DesktopVisibilityController;
import com.android.launcher3.statemanager.BaseState;
import com.android.launcher3.statemanager.StateManager;
import com.android.launcher3.statemanager.StatefulContainer;
import com.android.launcher3.taskbar.TaskbarInteractor;
import com.android.launcher3.taskbar.TaskbarThresholdUtils;
import com.android.launcher3.taskbar.customization.TaskbarFeatureEvaluator;
import com.android.launcher3.uioverrides.QuickstepLauncher;
import com.android.launcher3.util.MSDLPlayerWrapper;
import com.android.launcher3.util.NavigationMode;
import com.android.launcher3.util.SafeCloseable;
import com.android.launcher3.util.ThreadedAnimator;
import com.android.launcher3.util.TraceHelper;
import com.android.launcher3.util.VibratorWrapper;
import com.android.launcher3.views.BaseDragLayer;
import com.android.mechanics.MotionValue;
import com.android.mechanics.spec.InputDirection;
import com.android.mechanics.spec.MotionSpec;
import com.android.mechanics.view.DistanceGestureContext;
import com.android.mechanics.view.ViewMotionValue;
import com.android.launcher3.util.SplitConfigurationOptions.SplitPositionOption;
import com.android.quickstep.GestureState.GestureEndTarget;
import com.android.quickstep.RemoteTargetGluer.RemoteTargetHandle;
import com.android.quickstep.util.ActiveGestureErrorDetector;
import com.android.quickstep.util.ActiveGestureLog;
import com.android.quickstep.util.ActiveGestureProtoLogProxy;
import com.android.quickstep.util.AnimatorControllerWithResistance;
import com.android.quickstep.util.ContextInitListener;
import com.android.quickstep.util.InputConsumerProxy;
import com.android.quickstep.util.InputProxyHandlerFactory;
import com.android.quickstep.util.MotionPauseDetector;
import com.android.quickstep.util.NavBarPosition;
import com.android.quickstep.util.RecentsOrientedState;
import com.android.quickstep.util.RectFSpringAnim;
import com.android.quickstep.util.StaggeredWorkspaceAnim;
import com.android.quickstep.util.SurfaceTransaction;
import com.android.quickstep.util.SurfaceTransactionApplier;
import com.android.quickstep.util.SwipePipToHomeAnimator;
import com.android.quickstep.util.TaskViewSimulator;
import com.android.quickstep.util.TransformParams;
import com.android.quickstep.views.AviumFreeformGestureOverlayView;
import com.android.quickstep.views.DesktopTaskView;
import com.android.quickstep.views.RecentsView;
import com.android.quickstep.views.RecentsViewContainer;
import com.android.quickstep.views.TaskContainer;
import com.android.quickstep.views.TaskView;
import com.android.quickstep.views.TaskViewType;
import com.android.quickstep.window.RecentsWindowManager;
import com.android.systemui.contextualeducation.GestureType;
import com.android.systemui.shared.recents.model.ThumbnailData;
import com.android.systemui.shared.system.ActivityManagerWrapper;
import com.android.systemui.shared.system.InputConsumerController;
import com.android.systemui.shared.system.InteractionJankMonitorWrapper;
import com.android.systemui.shared.system.SysUiStatsLog;
import com.android.systemui.shared.system.TaskStackChangeListener;
import com.android.systemui.shared.system.TaskStackChangeListeners;
import com.android.wm.shell.shared.GroupedTaskInfo;
import com.android.wm.shell.shared.TransactionPool;
import com.android.wm.shell.shared.desktopmode.DesktopModeStatus;
import com.android.wm.shell.shared.pip.PipFlags;
import com.android.wm.shell.shared.startingsurface.SplashScreenExitAnimationUtils;

import com.google.android.msdl.data.model.MSDLToken;

import kotlin.Unit;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Consumer;

/**
 * Handles the navigation gestures when Launcher is the default home activity.
 */
public abstract class AbsSwipeUpHandler<
        RECENTS_CONTAINER extends Context & RecentsViewContainer & StatefulContainer<STATE>,
        RECENTS_VIEW extends RecentsView<RECENTS_CONTAINER, STATE>, STATE extends BaseState<STATE>>
        extends SwipeUpAnimationLogic implements OnApplyWindowInsetsListener,
        RecentsAnimationCallbacks.RecentsAnimationListener {
    private static final String TAG = "AbsSwipeUpHandler";

    private static final ArrayList<String> STATE_NAMES = new ArrayList<>();

    // Fraction of the scroll and transform animation in which the current task fades out
    private static final float KQS_TASK_FADE_ANIMATION_FRACTION = 0.4f;
    private static final String LMO_FREEFORM_INTENT = "com.libremobileos.freeform.START_FREEFORM";
    private static final String LMO_FREEFORM_PACKAGE = "com.libremobileos.freeform";
    private static final String AVIUM_POPUP_INTENT = "org.avium.intent.START_MINI_WINDOW";
    private static final String SETTING_FREEFORM_BACKEND = "freeform_backend";
    private static final int FREEFORM_BACKEND_AVIUM = 1;
    private static final String OVERVIEW_GESTURE_ACTION_SPLIT_SCREEN = "split_screen";

    protected final RecentsAnimationDeviceState mDeviceState;
    protected final BaseContainerInterface<STATE, RECENTS_CONTAINER> mContainerInterface;
    protected final InputConsumerProxy mInputConsumerProxy;
    protected final ContextInitListener mContextInitListener;
    // Callbacks to be made once the recents animation starts
    private final ArrayList<Runnable> mRecentsAnimationStartCallbacks = new ArrayList<>();
    private final OnScrollChangedListener mOnRecentsScrollListener = this::onRecentsViewScroll;

    // Null if the recents animation hasn't started yet or has been canceled or finished.
    protected @Nullable RecentsAnimationController mRecentsAnimationController;
    protected @Nullable RecentsAnimationTargets mRecentsAnimationTargets;
    protected @Nullable RECENTS_CONTAINER mContainer;
    protected @Nullable RECENTS_VIEW mRecentsView;
    protected Runnable mGestureEndCallback;
    protected Runnable mGestureAnimationEndCallback;
    // Keep the existing Runnable callback API stable and expose the completion reason separately.
    private GestureAnimationEndResult mGestureAnimationEndResult = GestureAnimationEndResult.NORMAL;
    protected MultiStateCallback mStateCallback;
    protected boolean mAnimationCanceled;
    private boolean mRecentsViewScrollLinked = false;
    // The previous task view type before the user quick switches between tasks
    private TaskViewType mPreviousTaskViewType;
    //Ext add — HyperOS SmallWindowCrop / GestureHomeCalculator aligned parameters
    private static final float AVIUM_SMALL_WINDOW_INIT_PER = 0.40f;
    private static final float AVIUM_HOVER_START_PER = 0.40f;
    private static final float AVIUM_HOVER_FULL_PER = 0.58f;
    private static final float AVIUM_ORB_FADE_MIN_PER = 0.28f;
    private static final float CUSTOM_GESTURE_DISARM_THRESHOLD = 2.45f;
    private static final float CUSTOM_GESTURE_TRIGGER_THRESHOLD = 2.75f;
    private static final float AVIUM_RADIAL_ARM_THRESHOLD = 1.00f;
    private static final float AVIUM_HOLD_MAX_ENTER_SPEED_DP_PER_MS = 2.2f;
    private static final float AVIUM_HOLD_DEEP_ENTER_SPEED_DP_PER_MS = 3.6f;
    private static final float AVIUM_HOLD_DEEP_RADIAL_THRESHOLD = 1.15f;
    private static final long AVIUM_HOLD_SPEED_RECHECK_DELAY_MS = 65L;
    private static final long AVIUM_ARM_LIFT_GRACE_MS = 80L;
    private static final float AVIUM_HOVER_VISIBLE_CORNER_DP = 14f;
    private static final float AVIUM_POPUP_DEFAULT_RATIO = 16f / 9f;
    private static final float AVIUM_CARD_POS_STIFFNESS = 1800f;
    private static final float AVIUM_CARD_POS_DAMPING = 0.98f;
    private static final float AVIUM_CARD_SIZE_STIFFNESS = 1600f;
    private static final float AVIUM_CARD_SIZE_DAMPING = 0.97f;
    private static final float AVIUM_BLUR_SPRING_STIFFNESS = 420f;
    private static final float AVIUM_BLUR_SPRING_DAMPING = 0.95f;
    private static final float AVIUM_SIBLING_HIDE_STIFFNESS = 620f;
    private static final float AVIUM_SIBLING_SHOW_STIFFNESS = 140f;
    private static final float AVIUM_SIBLING_FADE_DAMPING = 1.0f;
    private static final long AVIUM_TASK_DIM_DURATION_MS = 180L;
    private static final long AVIUM_RELEASE_DOCKED_DURATION_MS = 240L;
    private static final long AVIUM_RELEASE_FLICK_MAX_DURATION_MS = 320L;
    private static final long AVIUM_LAUNCH_FINISH_FALLBACK_MS = 260L;
    private static final float AVIUM_DOCK_MAX_BLUR_DP = 14f;
    private static final float AVIUM_DOCK_WALLPAPER_DEPTH = 1.0f;
    private static final float AVIUM_PINNED_BUFFER_CORNER_RADIUS_DP = 50f;
    private static final float AVIUM_HAPTIC_APPROACH_SCALE = 0.45f;
    private static final float AVIUM_HAPTIC_ARM_SCALE = 0.90f;
    private static final float AVIUM_HAPTIC_DISARM_SCALE = 0.35f;
    private static final float AVIUM_HAPTIC_COMMIT_SCALE = 0.85f;
    private static final PathInterpolator AVIUM_PULL_INTERPOLATOR =
            new PathInterpolator(0.22f, 0f, 0.08f, 1f);
    private static final PathInterpolator AVIUM_RECENTS_CROSSFADE_INTERPOLATOR =
            new PathInterpolator(0.25f, 0.1f, 0.25f, 1f);
    @Nullable private static WeakReference<AbsSwipeUpHandler<?, ?, ?>> sAviumActiveBackdropExitOwner;
    private static final VibrationEffect AVIUM_HAPTIC_TICK_FALLBACK =
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK);
    private static final VibrationEffect AVIUM_HAPTIC_ARM_FALLBACK =
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK);
    private static final VibrationEffect AVIUM_HAPTIC_COMMIT_FALLBACK =
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK);
    @Nullable private Boolean mAviumGestureEnabledCache = null;
    private boolean mAviumSmallWindowInitialized = false;
    private boolean mAviumGestureArmed = false;
    private long mAviumLastArmedTimeMs = 0L;
    private boolean mAviumGestureEnded = false;
    private boolean mAviumOtherTaskViewsDimmed = false;
    private boolean mAviumFreeformCommitPending = false;
    private boolean mAviumFreeformPullAnimating = false;
    @Nullable private ValueAnimator mAviumFreeformPullAnim = null;
    private boolean mAviumFreeformLaunched = false;
    private boolean mAviumFreeformFinishToHome = false;
    private boolean mAviumDockEffectsActive = false;
    private boolean mAviumSavedWorkspaceSnapshot = false;
    private float mAviumSavedDepth = 0.7f;
    private float mAviumSavedWorkspaceScale = 1f;
    private float mAviumSavedWorkspaceTransY = 0f;
    private float mAviumSavedWorkspaceAlpha = 1f;
    private float mAviumSavedShortcutsAlpha = 0f;
    private float mAviumSavedHotseatScale = 1f;
    private float mAviumSavedHotseatTransY = 0f;
    private float mAviumSavedHotseatAlpha = 0f;
    private int mAviumSavedHotseatVis = View.INVISIBLE;
    private float mAviumSavedPageIndicatorAlpha = 0f;
    private float mAviumSavedScrimAlpha = 1f;
    private float mAviumSavedActionsAlpha = 1f;
    private float mAviumSavedClearAllAlpha = 1f;
    private float mAviumLastAppliedBlurPx = -1f;
    private float mAviumReleaseStartDepth = -1f;
    @Nullable private RenderEffect mAviumCachedBlurEffect = null;
    @Nullable private ValueAnimator mAviumBackdropExitAnim = null;
    private boolean mAviumBackdropExitToHome = false;
    private boolean mAviumBackdropExitReachedExpectedState = false;
    @Nullable private StateManager.StateListener<LauncherState> mAviumBackdropExitStateListener;
    @Nullable private QuickstepLauncher mAviumBackdropExitListenerLauncher;
    private float mAviumBackdropExitRevealT = 0f;
    private float mAviumBackdropExitBlurT = 0f;
    private float mAviumBackdropExitSiblingFadeT = 0f;
    private float mAviumBackdropExitBlurPx = 0f;
    private float mAviumBackdropExitDepth = 0f;
    @Nullable private TransformParams mAviumScratchProgressTarget;
    private final TransformParams mAviumScratchTransformParams = new TransformParams() {
        @Override
        public TransformParams setProgress(float progress) {
            super.setProgress(progress);
            if (mAviumScratchProgressTarget != null) {
                mAviumScratchProgressTarget.setProgress(progress);
            }
            return this;
        }

        @Override
        public SurfaceTransaction createSurfaceParams(BuilderProxy proxy) {
            return null;
        }

        @Override
        public void applySurfaceParams(SurfaceTransaction builder) {
            // Sync TaskViewSimulator internal state without allocating or scheduling a transaction.
        }
    };
    private boolean mAviumHasTouchPos = false;
    private boolean mAviumAppliedInScrollTransform = false;
    private float mAviumTouchX = 0f;
    private float mAviumTouchY = 0f;
    private float mAviumDownX = 0f;
    private float mAviumTouchSpeedPxPerMs = 0f;
    private long mAviumLastTouchTimeMs = 0L;
    private long mAviumLastSpeedTimeMs = 0L;
    private float mAviumLastSpeedX = 0f;
    private float mAviumLastSpeedY = 0f;
    private boolean mAviumHasBaseRecentsTransform = false;
    private boolean mAviumRecentsTransformApplied = false;
    private float mAviumBaseRecentsScale = 1f;
    private float mAviumBaseRecentsTransX = 0f;
    private float mAviumBaseRecentsTransY = 0f;
    private boolean mAviumHoldSpeedRecheckScheduled = false;
    private final Runnable mAviumHoldSpeedRecheckRunnable = this::onAviumHoldSpeedRecheck;
    private boolean mAviumSyncReturnActive = false;
    private float mAviumSyncReturnStartShift = 0f;
    private float mAviumSyncReturnEndShift = 1f;
    private float mAviumSyncReturnStartRadius = 0f;
    private float mAviumSyncReturnStartBlur = 0f;
    private float mAviumSyncReturnStartDockReveal = 0f;
    private float mAviumSyncReturnStartSiblingFade = 0f;
    private long mAviumSyncReturnStartTimeMs = 0L;
    private long mAviumSyncReturnDurationMs = 260L;
    private float mAviumSyncReturnCurDockRevealT = 0f;
    private float mAviumSyncReturnCurBlurT = 0f;
    private float mAviumSyncReturnCurRecentsFadeT = 0f;
    @Nullable private ValueAnimator mAviumSyncReturnAnim = null;
    private final RectF mAviumSyncReturnStartRect = new RectF();
    private final RectF mAviumHomeStartWindowRect = new RectF();
    private boolean mAviumCardActive = false;
    private boolean mAviumCardReturningToBase = false;
    private float mAviumCardCx = 0f;
    private float mAviumCardCy = 0f;
    private float mAviumCardW = 0f;
    private float mAviumCardH = 0f;
    private float mAviumCardAspect = 2f;
    private float mAviumCardCropRadius = 0f;
    private float mAviumBlurValue = 0f;
    private float mAviumSiblingFadeValue = 0f;
    private final FloatValueHolder mAviumCardCxHolder = new FloatValueHolder(0f);
    private final FloatValueHolder mAviumCardCyHolder = new FloatValueHolder(0f);
    private final FloatValueHolder mAviumCardWHolder = new FloatValueHolder(0f);
    private final FloatValueHolder mAviumCardHHolder = new FloatValueHolder(0f);
    private final FloatValueHolder mAviumCardRadiusHolder = new FloatValueHolder(0f);
    private final FloatValueHolder mAviumBlurHolder = new FloatValueHolder(0f);
    private final FloatValueHolder mAviumSiblingFadeHolder = new FloatValueHolder(0f);
    @Nullable private SpringAnimation mAviumCardCxSpring = null;
    @Nullable private SpringAnimation mAviumCardCySpring = null;
    @Nullable private SpringAnimation mAviumCardWSpring = null;
    @Nullable private SpringAnimation mAviumCardHSpring = null;
    @Nullable private SpringAnimation mAviumCardRadiusSpring = null;
    @Nullable private SpringAnimation mAviumBlurSpring = null;
    @Nullable private SpringAnimation mAviumSiblingFadeSpring = null;
    private final RectF mAviumCardRectHome = new RectF();
    private final RectF mAviumBaseRectHome = new RectF();
    private final RectF mAviumCardCropRectF = new RectF();
    private final Rect mAviumCardCropRect = new Rect();
    private final RectF mAviumCardWindowRect = new RectF();
    private final Matrix mAviumCardHomeToWindowMatrix = new Matrix();
    private final Matrix mAviumCardDrawMatrix = new Matrix();
    private final Matrix mAviumHomeToWindowMatrix = new Matrix();
    private final Matrix mAviumWindowToHomeMatrix = new Matrix();
    private final RectF mAviumTempWindowRect = new RectF();
    private final float[] mAviumTempCornerRadius = new float[1];
    @Nullable private AviumFreeformGestureOverlayView mAviumFreeformOverlay = null;

    private static int FLAG_COUNT = 0;
    private static int getNextStateFlag(String name) {
        if (DEBUG_STATES) {
            STATE_NAMES.add(name);
        }
        int index = 1 << FLAG_COUNT;
        FLAG_COUNT++;
        return index;
    }

    // Launcher UI related states
    protected static final int STATE_LAUNCHER_PRESENT =
            getNextStateFlag("STATE_LAUNCHER_PRESENT");
    protected static final int STATE_LAUNCHER_STARTED =
            getNextStateFlag("STATE_LAUNCHER_STARTED");
    protected static final int STATE_LAUNCHER_DRAWN =
            getNextStateFlag("STATE_LAUNCHER_DRAWN");

    // Internal initialization states
    private static final int STATE_APP_CONTROLLER_RECEIVED =
            getNextStateFlag("STATE_APP_CONTROLLER_RECEIVED");

    // Interaction finish states
    private static final int STATE_SCALED_CONTROLLER_HOME =
            getNextStateFlag("STATE_SCALED_CONTROLLER_HOME");
    private static final int STATE_SCALED_CONTROLLER_RECENTS =
            getNextStateFlag("STATE_SCALED_CONTROLLER_RECENTS");
    private static final int STATE_PARALLEL_ANIM_FINISHED =
            getNextStateFlag("STATE_PARALLEL_ANIM_FINISHED");

    protected static final int STATE_HANDLER_INVALIDATED =
            getNextStateFlag("STATE_HANDLER_INVALIDATED");
    private static final int STATE_GESTURE_STARTED =
            getNextStateFlag("STATE_GESTURE_STARTED");
    protected static final int STATE_GESTURE_CANCELLED =
            getNextStateFlag("STATE_GESTURE_CANCELLED");
    private static final int STATE_GESTURE_COMPLETED =
            getNextStateFlag("STATE_GESTURE_COMPLETED");

    private static final int STATE_CAPTURE_SCREENSHOT =
            getNextStateFlag("STATE_CAPTURE_SCREENSHOT");
    protected static final int STATE_SCREENSHOT_CAPTURED =
            getNextStateFlag("STATE_SCREENSHOT_CAPTURED");
    private static final int STATE_SCREENSHOT_VIEW_SHOWN =
            getNextStateFlag("STATE_SCREENSHOT_VIEW_SHOWN");

    private static final int STATE_RESUME_LAST_TASK =
            getNextStateFlag("STATE_RESUME_LAST_TASK");
    private static final int STATE_START_NEW_TASK =
            getNextStateFlag("STATE_START_NEW_TASK");
    private static final int STATE_CURRENT_TASK_FINISHED =
            getNextStateFlag("STATE_CURRENT_TASK_FINISHED");
    private static final int STATE_FINISH_WITH_NO_END =
            getNextStateFlag("STATE_FINISH_WITH_NO_END");
    private static final int STATE_REJECT_HOME =
            getNextStateFlag("STATE_REJECT_HOME");

    private static final int LAUNCHER_UI_STATES =
            STATE_LAUNCHER_PRESENT | STATE_LAUNCHER_DRAWN | STATE_LAUNCHER_STARTED;

    public static final long MAX_SWIPE_DURATION = 350;

    public static final float MIN_PROGRESS_FOR_OVERVIEW = 0.7f;
    private static final float SWIPE_DURATION_MULTIPLIER =
            Math.min(1 / MIN_PROGRESS_FOR_OVERVIEW, 1 / (1 - MIN_PROGRESS_FOR_OVERVIEW));
    private static final String SCREENSHOT_CAPTURED_EVT = "ScreenshotCaptured";

    public static final long RECENTS_ATTACH_DURATION = 300;

    private static final float MAX_QUICK_SWITCH_RECENTS_SCALE_PROGRESS = 0.07f;

    // Controls task thumbnail splash's reveal animation after landing on a task from quickswitch.
    // These values match WindowManager/Shell starting_window_app_reveal_* config values.
    private static final int SPLASH_FADE_OUT_DURATION = 133;
    private static final int SPLASH_APP_REVEAL_DELAY = 83;
    private static final int SPLASH_APP_REVEAL_DURATION = 266;
    private static final int SPLASH_ANIMATION_DURATION = 349;

    /**
     * Used as the page index for logging when we return to the last task at the end of the gesture.
     */
    private static final int LOG_NO_OP_PAGE_INDEX = -1;

    private static final int REJECT_HOME_ANIM_DURATION_MS = 200;
    private static final float REJECT_HOME_ANIM_MINIMUM_SHIFT = 0.1f;

    private static final MotionSpec IDENTITY_MOTION_SPEC = MotionSpec.Companion.getIdentity();

    // Flags to defer tracking lifecycle on destroy.
    @Retention(RetentionPolicy.SOURCE)
    @IntDef({HANDLER_VALID, LAUNCH_WITHOUT_ANIMATION_CALLBACK_PENDING})
    private @interface DeferLifecycleOnDestroyFlag {}

    @VisibleForTesting
    protected static final int HANDLER_VALID = 1 << 0;
    @VisibleForTesting
    protected static final int LAUNCH_WITHOUT_ANIMATION_CALLBACK_PENDING = 1 << 1;

    @VisibleForTesting
    protected int mDeferLifecycleOnDestroyFlags = HANDLER_VALID;

    protected TaskAnimationManager mTaskAnimationManager;
    // Either RectFSpringAnim (if animating home) or ObjectAnimator (from mCurrentShift) otherwise
    private RunningWindowAnim[] mRunningWindowAnim;
    // Possible second animation running at the same time as mRunningWindowAnim
    private ThreadedAnimator mParallelRunningAnim;
    private boolean mIsMotionPaused;
    private boolean mHasMotionEverBeenPaused;

    private boolean mContinuingLastGesture;

    // Cache of recently-updated task snapshots, mapping task id to ThumbnailData
    private HashMap<Integer, ThumbnailData> mTaskSnapshotCache = new HashMap<>();

    // Used to control launcher components throughout the swipe gesture.
    private AnimatorControllerWithResistance mLauncherTransitionController;
    private boolean mHasEndedLauncherTransition;

    private AnimationFactory mAnimationFactory = (t, b) -> { };

    private boolean mWasLauncherAlreadyVisible;

    private boolean mGestureStarted;
    private boolean mLogDirectionUpOrLeft = true;
    private boolean mIsLikelyToStartNewTask;

    private final int mSplashMainWindowShiftLength;

    private final Runnable mOnDeferredActivityLaunch = this::onDeferredActivityLaunch;
    private final Runnable mLauncherOnStartCallback = this::onLauncherStart;

    @Nullable private SwipePipToHomeAnimator mSwipePipToHomeAnimator;
    protected boolean mIsSwipingPipToHome;

    private final Runnable mLauncherOnDestroyCallback;

    // Interpolate RecentsView scale from start of quick switch scroll until this scroll threshold
    private final float mQuickSwitchScaleScrollThreshold;

    private final int mTaskbarAppWindowThreshold;
    private final int mTaskbarHomeOverviewThreshold;
    private final int mTaskbarCatchUpThreshold;
    private final boolean mTaskbarAlreadyOpen;
    private final boolean mIsTaskbarAllAppsOpen;
    private final boolean mIsTransientTaskbar;

    // May be set to false when mIsTransientTaskbar is true.
    private boolean mCanSlowSwipeGoHome = true;
    // Indicates whether the divider is shown, only used when split screen is activated.
    private boolean mIsDividerShown = true;
    private boolean mStartMovingTasks;
    // Whether the animation to home should be handed off to another handler once the gesture is
    // committed.
    protected boolean mHandOffAnimationToHome = false;

    @Nullable
    private SurfaceReleaseCheck mSwipePipToHomeReleaseCheck = null;

    private final MSDLPlayerWrapper mMSDLPlayerWrapper;

    private final RotationTouchHelper mRotationTouchHelper;

    private final DistanceGestureContext mDistanceGestureContext;
    private final ViewMotionValue mMagneticEffectDisplacement;
    private final MotionSpec mMagneticEffectSpec;

    private float mMagneticEffectShiftValue;

    public AbsSwipeUpHandler(Context context,
            TaskAnimationManager taskAnimationManager,
            RecentsAnimationDeviceState deviceState,
            RotationTouchHelper rotationTouchHelper,
            GestureState gestureState,
            boolean continuingLastGesture,
            InputConsumerController inputConsumer,
            MSDLPlayerWrapper msdlPlayerWrapper,
            int displayId) {
        super(context, gestureState, rotationTouchHelper);
        mContainerInterface = gestureState.getContainerInterface();
        mContextInitListener =
                mContainerInterface.createActivityInitListener(this::onActivityInit);
        mLauncherOnDestroyCallback = () -> {
            ActiveGestureProtoLogProxy.logLauncherDestroyed();
            // Set STATE_HANDLER_INVALIDATED before clearing STATE_LAUNCHER_PRESENT so that
            // invalidateHandlerWithLauncher can run
            mStateCallback.setStateOnUiThread(STATE_HANDLER_INVALIDATED);
            mStateCallback.clearState(STATE_LAUNCHER_PRESENT);
            mRecentsView = null;
            mContainer = null;
            mRecentsAnimationStartCallbacks.clear();
            mTaskAnimationManager.onLauncherDestroyed();
        };
        mInputConsumerProxy =
                new InputConsumerProxy(context, /* rotationSupplier = */ () -> {
                    if (mRecentsView == null) {
                        return ROTATION_0;
                    }
                    return mRecentsView.getPagedViewOrientedState().getRecentsActivityRotation();
                }, inputConsumer, /* onTouchDownCallback = */ () -> {
                    endRunningWindowAnim(mGestureState.getEndTarget() == HOME);
                    endLauncherTransitionController();
                }, new InputProxyHandlerFactory(mContainerInterface, mGestureState));
        mTaskAnimationManager = taskAnimationManager;
        mDeviceState = deviceState;
        mContinuingLastGesture = continuingLastGesture;
        mRotationTouchHelper = rotationTouchHelper;

        Resources res = context.getResources();
        mQuickSwitchScaleScrollThreshold = res
                .getDimension(R.dimen.quick_switch_scaling_scroll_threshold);

        mSplashMainWindowShiftLength = -res
                .getDimensionPixelSize(R.dimen.starting_surface_exit_animation_window_shift_length);

        mMSDLPlayerWrapper = msdlPlayerWrapper;

        initTransitionEndpoints(mRemoteTargetHandles[0].getTaskViewSimulator()
                .getOrientationState().getLauncherDeviceProfile(gestureState.getDisplayId()));
        initStateCallbacks();

        mIsTransientTaskbar = mDp.getDeviceProperties().getTaskbarConfiguration().isTaskbarPresent()
                && TaskbarFeatureEvaluator.INSTANCE.get(context).get(displayId).isTransient();
        mTaskbarAlreadyOpen = mGestureState.isTaskbarAlreadyOpen();
        mIsTaskbarAllAppsOpen = mGestureState.isTaskbarAllAppsOpen();
        mTaskbarAppWindowThreshold =
                TaskbarThresholdUtils.getAppWindowThreshold(res, mDp);
        boolean swipeWillNotShowTaskbar = mTaskbarAlreadyOpen || mGestureState.isTrackpadGesture();
        mTaskbarHomeOverviewThreshold = swipeWillNotShowTaskbar
                ? 0
                : TaskbarThresholdUtils.getHomeOverviewThreshold(res, mDp);
        mTaskbarCatchUpThreshold = TaskbarThresholdUtils.getCatchUpThreshold(res, mDp);

        if (enableSwipeUpMagneticDetach()) {
            mDistanceGestureContext = DistanceGestureContext.create(
                    mContext, /* initialDragOffset= */ 0f, InputDirection.Max);
            mMagneticEffectDisplacement = new ViewMotionValue(
                    /* initialInput= */ 0f,
                    mDistanceGestureContext,
                    GestureMotionSpecUtils.generateMotionSpec(context.getResources()),
                    /* label= */ null,
                    /* stableThreshold= */ MotionValue.StableThresholdEffect);
            mMagneticEffectSpec = mMagneticEffectDisplacement.getSpec();
        } else {
            mDistanceGestureContext = null;
            mMagneticEffectDisplacement = null;
            mMagneticEffectSpec = null;
        }
    }

    @Nullable
    private static ActiveGestureErrorDetector.GestureEvent getTrackedEventForState(int stateFlag) {
        if (stateFlag == STATE_GESTURE_STARTED) {
            return ActiveGestureErrorDetector.GestureEvent.STATE_GESTURE_STARTED;
        } else if (stateFlag == STATE_GESTURE_COMPLETED) {
            return ActiveGestureErrorDetector.GestureEvent.STATE_GESTURE_COMPLETED;
        } else if (stateFlag == STATE_GESTURE_CANCELLED) {
            return ActiveGestureErrorDetector.GestureEvent.STATE_GESTURE_CANCELLED;
        } else if (stateFlag == STATE_SCREENSHOT_CAPTURED) {
            return ActiveGestureErrorDetector.GestureEvent.STATE_SCREENSHOT_CAPTURED;
        } else if (stateFlag == STATE_CAPTURE_SCREENSHOT) {
            return ActiveGestureErrorDetector.GestureEvent.STATE_CAPTURE_SCREENSHOT;
        } else if (stateFlag == STATE_HANDLER_INVALIDATED) {
            return ActiveGestureErrorDetector.GestureEvent.STATE_HANDLER_INVALIDATED;
        } else if (stateFlag == STATE_LAUNCHER_DRAWN) {
            return ActiveGestureErrorDetector.GestureEvent.STATE_LAUNCHER_DRAWN;
        }
        return null;
    }

    private void initStateCallbacks() {
        mStateCallback = new MultiStateCallback(
                STATE_NAMES.toArray(new String[0]), AbsSwipeUpHandler::getTrackedEventForState);

        mStateCallback.runOnceAtState(STATE_LAUNCHER_PRESENT | STATE_GESTURE_STARTED,
                this::onLauncherPresentAndGestureStarted);

        mStateCallback.runOnceAtState(STATE_LAUNCHER_DRAWN | STATE_GESTURE_STARTED,
                this::initializeLauncherAnimationController);

        mStateCallback.runOnceAtState(STATE_LAUNCHER_PRESENT | STATE_LAUNCHER_STARTED
                        | STATE_GESTURE_CANCELLED,
                this::resetStateForAnimationCancel);

        mStateCallback.runOnceAtState(STATE_RESUME_LAST_TASK | STATE_APP_CONTROLLER_RECEIVED,
                this::resumeLastTask);
        mStateCallback.runOnceAtState(STATE_REJECT_HOME | STATE_APP_CONTROLLER_RECEIVED,
                this::finishRejectHome);
        mStateCallback.runOnceAtState(STATE_START_NEW_TASK | STATE_SCREENSHOT_CAPTURED,
                this::startNewTask);

        mStateCallback.runOnceAtState(STATE_LAUNCHER_PRESENT | STATE_APP_CONTROLLER_RECEIVED
                        | STATE_LAUNCHER_DRAWN | STATE_CAPTURE_SCREENSHOT,
                this::switchToScreenshot);

        mStateCallback.runOnceAtState(STATE_SCREENSHOT_CAPTURED | STATE_GESTURE_COMPLETED
                        | STATE_SCALED_CONTROLLER_RECENTS,
                this::finishCurrentTransitionToRecents);

        mStateCallback.runOnceAtState(STATE_SCREENSHOT_CAPTURED | STATE_GESTURE_COMPLETED
                        | STATE_SCALED_CONTROLLER_HOME,
                this::finishCurrentTransitionToHome);
        mStateCallback.runOnceAtState(STATE_SCALED_CONTROLLER_HOME | STATE_CURRENT_TASK_FINISHED
                        | STATE_PARALLEL_ANIM_FINISHED,
                this::reset);

        mStateCallback.runOnceAtState(STATE_LAUNCHER_PRESENT | STATE_APP_CONTROLLER_RECEIVED
                        | STATE_LAUNCHER_DRAWN | STATE_SCALED_CONTROLLER_RECENTS
                        | STATE_CURRENT_TASK_FINISHED | STATE_GESTURE_COMPLETED
                        | STATE_GESTURE_STARTED,
                this::setupLauncherUiAfterSwipeUpToRecentsAnimation);

        mGestureState.runOnceAtState(STATE_END_TARGET_ANIMATION_FINISHED,
                this::continueComputingRecentsScrollIfNecessary);
        mGestureState.runOnceAtState(STATE_END_TARGET_ANIMATION_FINISHED
                        | STATE_RECENTS_SCROLLING_FINISHED,
                this::onSettledOnEndTarget);
        mGestureState.runOnceAtState(STATE_END_TARGET_SET | STATE_RECENTS_ANIMATION_STARTED,
                this::onCalculateEndTarget);

        mStateCallback.runOnceAtState(STATE_HANDLER_INVALIDATED, this::invalidateHandler);
        mStateCallback.runOnceAtState(STATE_LAUNCHER_PRESENT | STATE_HANDLER_INVALIDATED,
                this::invalidateHandlerWithLauncher);
        mStateCallback.runOnceAtState(STATE_HANDLER_INVALIDATED | STATE_RESUME_LAST_TASK,
                this::resetStateForAnimationCancel);
        mStateCallback.runOnceAtState(STATE_HANDLER_INVALIDATED | STATE_REJECT_HOME,
                this::resetStateForAnimationCancel);
        mStateCallback.runOnceAtState(STATE_HANDLER_INVALIDATED | STATE_FINISH_WITH_NO_END,
                this::resetStateForAnimationCancel);

        mStateCallback.runOnceAtState(STATE_GESTURE_STARTED | STATE_GESTURE_COMPLETED,
                this::finishMagneticEffect);
        mStateCallback.runOnceAtState(STATE_GESTURE_STARTED | STATE_GESTURE_CANCELLED,
                this::finishMagneticEffect);
    }

    protected boolean onActivityInit(Boolean isHomeStarted) {
        if (mStateCallback.hasStates(STATE_HANDLER_INVALIDATED)) {
            return false;
        }

        RECENTS_CONTAINER createdContainer = mContainerInterface.getCreatedContainer();
        if (createdContainer != null) {
            initTransitionEndpoints(createdContainer.getDeviceProfile());
        }
        final RECENTS_CONTAINER container = mContainerInterface.getCreatedContainer();
        if (mContainer == container) {
            return true;
        }

        if (mContainer != null) {
            if (mStateCallback.hasStates(STATE_GESTURE_COMPLETED)) {
                // If the activity has restarted between setting the page scroll settling callback
                // and actually receiving the callback, just mark the gesture completed
                mGestureState.setState(STATE_RECENTS_SCROLLING_FINISHED);
                return true;
            }
            resetLauncherListeners();

            // The launcher may have been recreated as a result of device rotation.
            int oldState = mStateCallback.getState() & ~LAUNCHER_UI_STATES;
            initStateCallbacks();
            mStateCallback.setState(oldState);
        }
        mWasLauncherAlreadyVisible = isHomeStarted;
        mContainer = container;
        // Override the visibility of the activity until the gesture actually starts and we swipe
        // up, or until we transition home and the home animation is composed
        if (isHomeStarted) {
            mContainer.clearForceInvisibleFlag(STATE_HANDLER_INVISIBILITY_FLAGS);
        } else {
            mContainer.addForceInvisibleFlag(STATE_HANDLER_INVISIBILITY_FLAGS);
        }

        mRecentsView = container.getOverviewPanel();
        mRecentsView.setOnPageTransitionEndCallback(null);

        mStateCallback.setState(STATE_LAUNCHER_PRESENT);
        if (isHomeStarted) {
            onLauncherStart();
        } else {
            container.addEventCallback(EVENT_STARTED, mLauncherOnStartCallback);
        }

        // Set up a entire animation lifecycle callback to notify the current recents view when
        // the animation is canceled
        mGestureState.runOnceAtState(STATE_RECENTS_ANIMATION_CANCELED, () -> {
            if (mRecentsView == null) return;

            HashMap<Integer, ThumbnailData> snapshots =
                    mGestureState.consumeRecentsAnimationCanceledSnapshot();
            if (snapshots != null) {
                mRecentsView.switchToScreenshot(snapshots, () -> {
                    if (mRecentsAnimationController != null) {
                        mRecentsAnimationController.finish(
                                /* toHome= */ true,
                                /* onFinishComplete= */ () -> {},
                                new ActiveGestureLog.CompoundString(
                                        "AbsSwipeUpHandler.onActivityInit: switch to screenshot on "
                                                + "recents animation canceled"));
                    }
                    mRecentsView.onRecentsAnimationComplete();
                });
            }
        });

        setupRecentsViewUi();
        mRecentsView.runOnPageScrollsInitialized(this::linkRecentsViewScroll);
        mContainer.addEventCallback(EVENT_DESTROYED, mLauncherOnDestroyCallback);
        return true;
    }

    /**
     * Return true if the window should be translated horizontally if the recents view scrolls
     */
    protected boolean moveWindowWithRecentsScroll() {
        return mGestureState.getEndTarget() != HOME;
    }

    private void onLauncherStart() {
        final RECENTS_CONTAINER container = mContainerInterface.getCreatedContainer();
        if (container == null || mContainer != container || mRecentsView == null) {
            return;
        }
        if (mStateCallback.hasStates(STATE_HANDLER_INVALIDATED)) {
            return;
        }
        // RecentsView never updates the display rotation until swipe-up, force update
        // RecentsOrientedState before passing to TaskViewSimulator.
        mRecentsView.updateRecentsRotation();
        runActionOnRemoteHandles(remoteTargetHandle -> remoteTargetHandle.getTaskViewSimulator()
                .setOrientationState(mRecentsView.getPagedViewOrientedState()));

        boolean shouldPrepareRecents = true;
        GestureState.GestureEndTarget endTarget = mGestureState.getEndTarget();
        if (endTarget != null) {
            shouldPrepareRecents = switch (mGestureState.getEndTarget()) {
                case HOME, REJECT_HOME -> false;
                case ALL_APPS, RECENTS, NEW_TASK, LAST_TASK -> true;
            };
        }
        if (shouldPrepareRecents) {
            Runnable initAnimFactory = () -> {
                mAnimationFactory = mContainerInterface.prepareRecentsUI(
                        mWasLauncherAlreadyVisible, this::onAnimatorPlaybackControllerCreated);
                maybeUpdateRecentsAttachedState(false /* animate */);
                if (mGestureState.getEndTarget() != null) {
                    // Update the end target in case the gesture ended before we init.
                    mAnimationFactory.setEndTarget(mGestureState.getEndTarget());
                }
            };
            if (mWasLauncherAlreadyVisible) {
                // Launcher is visible, but might be about to stop. Thus, if we prepare recents
                // now, it might get overridden by moveToRestState() in onStop(). To avoid this,
                // wait until the next gesture (and possibly launcher) starts.
                mStateCallback.runOnceAtState(STATE_GESTURE_STARTED, initAnimFactory);
            } else {
                initAnimFactory.run();
            }
        }
        AbstractFloatingView.closeAllOpenViewsExcept(container, mWasLauncherAlreadyVisible,
                AbstractFloatingView.TYPE_LISTENER);

        if (mWasLauncherAlreadyVisible) {
            mStateCallback.setState(STATE_LAUNCHER_DRAWN);
        } else {
            SafeCloseable traceToken = TraceHelper.INSTANCE.beginAsyncSection("WTS-init");
            View dragLayer = container.getDragLayer();
            dragLayer.getViewTreeObserver().addOnDrawListener(new OnDrawListener() {
                boolean mHandled = false;

                @Override
                public void onDraw() {
                    if (mHandled) {
                        return;
                    }
                    mHandled = true;

                    traceToken.close();
                    dragLayer.post(() ->
                            dragLayer.getViewTreeObserver().removeOnDrawListener(this));
                    if (container != mContainer) {
                        return;
                    }

                    mStateCallback.setState(STATE_LAUNCHER_DRAWN);
                }
            });
        }

        container.getRootView().setOnApplyWindowInsetsListener(this);
        mStateCallback.setState(STATE_LAUNCHER_STARTED);
    }

    private void onLauncherPresentAndGestureStarted() {
        resetOverviewGestureState();
        // Re-setup the recents UI when gesture starts, as the state could have been changed during
        // that time by a previous window transition.
        setupRecentsViewUi();

        // For the duration of the gesture, in cases where an activity is launched while the
        // activity is not yet resumed, finish the animation to ensure we get resumed
        mGestureState.getContainerInterface().setOnDeferredActivityLaunchCallback(
                mOnDeferredActivityLaunch);

        mGestureState.runOnceAtState(STATE_END_TARGET_SET,
                () -> mRotationTouchHelper.onEndTargetCalculated(mGestureState.getEndTarget(),
                        mContainerInterface));

        notifyGestureStarted();
    }

    private void onDeferredActivityLaunch() {
        if (mGestureState.getEndTarget() == HOME) {
            endRunningWindowAnim(false);
            maybeFinishSwipePipToHome();
            mTaskAnimationManager.finishRunningRecentsAnimation(
                    true,
                    true,
                    null,
                    new ActiveGestureLog.CompoundString(
                            "AbsSwipeUpHandler.onDeferredActivityLaunch: "
                                    + "finishing home transition"));
            return;
        }
        mContainerInterface.switchRunningTaskViewToScreenshot(
                null, () -> mTaskAnimationManager.finishRunningRecentsAnimation(
                        /* toHome= */ true,
                        /* reason= */ new ActiveGestureLog.CompoundString(
                                "AbsSwipeUpHandler.onDeferredActivityLaunch: "
                                        + "switching running task view to screenshot")));
    }

    private void setupRecentsViewUi() {
        if (mContinuingLastGesture) {
            updateSysUiFlags(getCurrentShiftValue());
            return;
        }
        notifyGestureAnimationStartToRecents();
    }

    protected void notifyGestureAnimationStartToRecents() {
        int[] splitTaskIds = mIsSwipeForSplit
                ? TopTaskTracker.INSTANCE.get(mContext).getRunningSplitTaskIds()
                : null;
        GroupedTaskInfo groupedTaskInfo =
                mGestureState.getRunningTask().getPlaceholderGroupedTaskInfo(splitTaskIds);

        // Safeguard against any null tasks being sent to recents view, happens when quickswitching
        // very quickly w/ split tasks because TopTaskTracker provides stale information compared to
        // actual running tasks in the recents animation.
        // TODO(b/236226779), Proper fix (ag/22237143)
        if (groupedTaskInfo == null) {
            return;
        }
        if (mRecentsView == null) {
            return;
        }
        mRecentsView.onGestureAnimationStart(groupedTaskInfo);
        TaskView currentPageTaskView = mRecentsView.getCurrentPageTaskView();
        if (currentPageTaskView != null) {
            mPreviousTaskViewType = currentPageTaskView.getType();
        }
    }

    private void initializeLauncherAnimationController() {
        buildAnimationController();

        // This method is only called when STATE_GESTURE_STARTED is set, so we can enable the
        // high-res thumbnail loader here once we are sure that we will end up in an overview state
        RecentsModel.INSTANCE.get(mContext).getThumbnailCache()
                .getHighResLoadingState().setVisible(true);
    }

    public MotionPauseDetector.OnMotionPauseListener getMotionPauseListener() {
        return new MotionPauseDetector.OnMotionPauseListener() {
            @Override
            public void onMotionPauseDetected() {
                mHasMotionEverBeenPaused = true;
                maybeUpdateRecentsAttachedState(true/* animate */, true/* moveRunningTask */);
                Optional.ofNullable(mContainerInterface.getTaskbarInteractor())
                        .ifPresent(TaskbarInteractor::startTranslationSpring);
                performHapticFeedback();
            }

            @Override
            public void onMotionPauseChanged(boolean isPaused) {
                mIsMotionPaused = isPaused;
                if (enableSwipeUpMagneticDetach()) {
                    mMagneticEffectDisplacement.setSpec(
                            isPaused ? IDENTITY_MOTION_SPEC : mMagneticEffectSpec);
                }
            }
        };
    }

    private void maybeUpdateRecentsAttachedState() {
        maybeUpdateRecentsAttachedState(/* animate= */ true);
    }

    protected void maybeUpdateRecentsAttachedState(boolean animate) {
        maybeUpdateRecentsAttachedState(animate, /* moveRunningTask= */ false);
    }

    protected void maybeUpdateRecentsAttachedState(boolean animate, boolean moveRunningTask) {
        maybeUpdateRecentsAttachedState(
                animate,
                moveRunningTask,
                mRecentsView != null && mRecentsView.shouldUpdateRunningTaskAlpha());
    }

    /**
     * Determines whether to show or hide RecentsView. The window is always
     * synchronized with its corresponding TaskView in RecentsView, so if
     * RecentsView is shown, it will appear to be attached to the window.
     * For 3 button mode navigation, update alpha of the running task to show desktop task
     * background.
     *
     * @param animate                whether to animate when attaching RecentsView
     * @param moveRunningTask        whether to move running task to front when attaching
     * @param updateRunningTaskAlpha Whether to update the running task's attached alpha
     */
    private void maybeUpdateRecentsAttachedState(
            boolean animate, boolean moveRunningTask, boolean updateRunningTaskAlpha) {
        if (mRecentsView == null) {
            return;
        }

        boolean isGestureMode =
                mDeviceState.isFullyGesturalNavMode() || mGestureState.isTrackpadGesture();
        if (!isGestureMode && !updateRunningTaskAlpha) {
            return;
        }

        // looking at single target is fine here since either app of a split pair would
        // have their "isInRecents" field set? (that's what this is used for below)
        RemoteAnimationTarget runningTaskTarget = mRecentsAnimationTargets != null
                ? mRecentsAnimationTargets
                .findTask(mGestureState.getTopRunningTaskId())
                : null;
        final boolean recentsAttachedToAppWindow;
        if (mGestureState.getEndTarget() != null) {
            recentsAttachedToAppWindow = mGestureState.getEndTarget().recentsAttachedToAppWindow;
        } else if (mContinuingLastGesture
                && mRecentsView.getRunningTaskIndex() != mRecentsView.getNextPage()) {
            recentsAttachedToAppWindow = true;
        } else if (runningTaskTarget != null && isNotInRecents(runningTaskTarget)) {
            // The window is going away so make sure recents is always visible in this case.
            recentsAttachedToAppWindow = true;
        } else {
            recentsAttachedToAppWindow = mHasMotionEverBeenPaused || mIsLikelyToStartNewTask;
        }

        if (!isGestureMode) {
            mAnimationFactory.setRecentsAttachedToAppWindow(
                    /* attached= */ recentsAttachedToAppWindow,
                    /* animate= */ false,
                    /*updateRunningTaskAlpha= */ true);
            return;
        }

        if (moveRunningTask && !mAnimationFactory.hasRecentsEverAttachedToAppWindow()
                && recentsAttachedToAppWindow) {
            // Only move running task if RecentsView has never been attached before, to avoid
            // TaskView jumping to new position as we move the tasks.
            mRecentsView.moveRunningTaskToExpectedPosition();
        }

        mAnimationFactory.setRecentsAttachedToAppWindow(
                recentsAttachedToAppWindow, animate, updateRunningTaskAlpha);

        // Reapply window transform throughout the attach animation, as the animation affects how
        // much the window is bound by overscroll (vs moving freely).
        if (animate) {
            ValueAnimator reapplyWindowTransformAnim = ValueAnimator.ofFloat(0, 1);
            reapplyWindowTransformAnim.addUpdateListener(anim -> {
                if (mRunningWindowAnim == null || mRunningWindowAnim.length == 0) {
                    applyScrollAndTransform();
                }
            });
            reapplyWindowTransformAnim.setDuration(RECENTS_ATTACH_DURATION).start();
            mStateCallback.runOnceAtState(STATE_HANDLER_INVALIDATED,
                    reapplyWindowTransformAnim::cancel);
        } else {
            applyScrollAndTransform();
        }
    }

    /**
     * Returns threshold that needs to be met in order for motion pause to be allowed.
     */
    public float getThresholdToAllowMotionPause() {
        return mIsTransientTaskbar
                ? mTaskbarHomeOverviewThreshold
                : 0;
    }

    public void setIsLikelyToStartNewTask(boolean isLikelyToStartNewTask) {
        setIsLikelyToStartNewTask(isLikelyToStartNewTask, true /* animate */);
    }

    private void setIsLikelyToStartNewTask(boolean isLikelyToStartNewTask, boolean animate) {
        if (mIsLikelyToStartNewTask != isLikelyToStartNewTask) {
            mIsLikelyToStartNewTask = isLikelyToStartNewTask;
            maybeUpdateRecentsAttachedState(animate);
        }
    }

    private void buildAnimationController() {
        if (!canCreateNewOrUpdateExistingLauncherTransitionController()) {
            return;
        }
        initTransitionEndpoints(mContainer.getDeviceProfile());
        mAnimationFactory.createContainerInterface(
                mTransitionDragLength,
                mGestureState.getRunningTask() != null
                        && mGestureState.getRunningTask().isHomeTask());
    }

    /**
     * We don't want to change mLauncherTransitionController if mGestureState.getEndTarget() == HOME
     * (it has its own animation) or if we explicitly ended the controller already.
     * @return Whether we can create the launcher controller or update its progress.
     */
    private boolean canCreateNewOrUpdateExistingLauncherTransitionController() {
        return mGestureState.getEndTarget() != HOME
                && !mHasEndedLauncherTransition && mContainer != null;
    }

    @Override
    public WindowInsets onApplyWindowInsets(View view, WindowInsets windowInsets) {
        WindowInsets result = view.onApplyWindowInsets(windowInsets);
        // Don't rebuild animation when we are animating the IME, because it will cause a loop
        // where the insets change -> animation changes (updating ime) -> insets change -> ...
        if (windowInsets.isVisible(WindowInsets.Type.ime())) {
            return result;
        }
        if (mGestureState.getEndTarget() == null) {
            buildAnimationController();
        }
        // Reapply the current shift to ensure it takes new insets into account, e.g. when long
        // pressing to stash taskbar without moving the finger.
        onCurrentShiftUpdated();
        return result;
    }

    private void onAnimatorPlaybackControllerCreated(AnimatorControllerWithResistance anim) {
        boolean isFirstCreation = mLauncherTransitionController == null;
        mLauncherTransitionController = anim;
        if (isFirstCreation) {
            mStateCallback.runOnceAtState(STATE_GESTURE_STARTED, () -> {
                // Wait until the gesture is started (touch slop was passed) to start in sync with
                // mWindowTransitionController. This ensures we don't hide the taskbar background
                // when long pressing to stash it, for instance.
                mLauncherTransitionController.getNormalController().dispatchOnStart();
                updateLauncherTransitionProgress();
            });
        }
    }

    public Intent getHomeIntent() {
        return mGestureState.getHomeIntent();
    }

    public Intent getLaunchIntent() {
        // todo differentiate intent based on if we are on home or in app for overview in window
        boolean useHomeIntentForWindow =
                mContainerInterface.getCreatedContainer() instanceof RecentsWindowManager;
        return useHomeIntentForWindow ? getHomeIntent() : mGestureState.getOverviewIntent();
    }

    private void finishMagneticEffect() {
        if (!enableSwipeUpMagneticDetach()) return;
        mCurrentShift.updateValue(mMagneticEffectShiftValue);
    }

    private boolean isGestureOngoing() {
        return mStateCallback.hasStates(STATE_GESTURE_STARTED)
                && !mStateCallback.hasStates(STATE_GESTURE_COMPLETED)
                && !mStateCallback.hasStates(STATE_GESTURE_CANCELLED);
    }

    @Override
    protected float getCurrentShiftValue() {
        boolean shouldUseMagneticEffectShift = enableSwipeUpMagneticDetach()
                && isGestureOngoing()
                && (!mIsMotionPaused || !mMagneticEffectDisplacement.isStable());

        return shouldUseMagneticEffectShift
                ? mMagneticEffectShiftValue : super.getCurrentShiftValue();
    }

    @Override
    public void updateAviumTouchPosition(
            float touchX, float touchY, float horizontalDisplacementPx) {
        if (isAviumFreeformGestureBlocked()) {
            return;
        }
        long nowMs = SystemClock.uptimeMillis();
        if (mAviumHasTouchPos) {
            long dt = nowMs - mAviumLastSpeedTimeMs;
            if (dt >= 8L) {
                float dist = (float) Math.hypot(
                        touchX - mAviumLastSpeedX, touchY - mAviumLastSpeedY);
                float instSpeed = Math.min(dist / dt, 16f);
                if (dt > 120L) {
                    mAviumTouchSpeedPxPerMs = instSpeed;
                } else {
                    float alpha = Math.min(1f, dt / 60f);
                    mAviumTouchSpeedPxPerMs += (instSpeed - mAviumTouchSpeedPxPerMs) * alpha;
                }
                mAviumLastSpeedTimeMs = nowMs;
                mAviumLastSpeedX = touchX;
                mAviumLastSpeedY = touchY;
            }
        } else {
            mAviumTouchSpeedPxPerMs = 0f;
            mAviumLastSpeedTimeMs = nowMs;
            mAviumLastSpeedX = touchX;
            mAviumLastSpeedY = touchY;
        }
        mAviumTouchX = touchX;
        mAviumTouchY = touchY;
        mAviumDownX = touchX - horizontalDisplacementPx;
        mAviumLastTouchTimeMs = nowMs;
        mAviumHasTouchPos = true;

        if (!mAviumGestureEnded
                && !mAviumFreeformPullAnimating
                && !isAviumFreeformGestureBlocked()) {
            if (!mAviumSmallWindowInitialized
                    && mRecentsAnimationTargets != null
                    && computeAviumSwipePer() > AVIUM_SMALL_WINDOW_INIT_PER) {
                mAviumSmallWindowInitialized = true;
            }
        }
    }

    /**
     * Called when the value of {@link #mCurrentShift} changes
     */
    @Override
    public void updateDisplacement(float displacement) {
        if (mHasSplitScreenGestureStarted) {
            return;
        }
        mAviumAppliedInScrollTransform = false;
        super.updateDisplacement(displacement);
        if (!mAviumGestureEnded
                && !mAviumFreeformPullAnimating
                && !mAviumFreeformCommitPending
                && !mAviumFreeformLaunched
                && !isAviumFreeformGestureBlocked()
                && (mAviumCardActive || mAviumSmallWindowInitialized)) {
            updateAviumFreeformGestureHint();
            if (!mAviumAppliedInScrollTransform && mRecentsAnimationTargets != null) {
                updateAviumUnifiedCardTarget();
            }
        }
    }

    @UiThread
    @Override
    public void onCurrentShiftUpdated() {
        if (enableSwipeUpMagneticDetach() && isGestureOngoing()) {
            mDistanceGestureContext.setDragOffset(mCurrentDisplacement);
            mMagneticEffectDisplacement.setInput(mCurrentDisplacement);

            mMagneticEffectShiftValue =
                    getShiftFromDisplacement(mMagneticEffectDisplacement.getOutput());
        }
        updateSysUiFlags(getCurrentShiftValue());
        applyScrollAndTransform();

        updateLauncherTransitionProgress();
        updateAviumFreeformGestureHint();
    }

    private boolean isAviumGestureEnabled() {
        if (mAviumGestureEnabledCache == null) {
            final boolean backendAvium = mContext != null && Settings.System.getInt(
                    mContext.getContentResolver(),
                    SETTING_FREEFORM_BACKEND, 0) == FREEFORM_BACKEND_AVIUM;
            mAviumGestureEnabledCache = backendAvium
                    && android.os.SystemProperties.getBoolean(
                            "persist.avium.launchergesture", true);
        }
        return mAviumGestureEnabledCache;
    }

    private boolean isAviumSideNav() {
        if (mDeviceState == null) {
            return false;
        }
        NavBarPosition navBarPosition = mDeviceState.getNavBarPosition();
        return navBarPosition != null
                && (navBarPosition.isLeftEdge() || navBarPosition.isRightEdge());
    }

    private boolean isAviumRotationMismatched() {
        if (mRemoteTargetHandles == null || mRemoteTargetHandles.length == 0) {
            return false;
        }
        RecentsOrientedState orientationState =
                mRemoteTargetHandles[0].getTaskViewSimulator().getOrientationState();
        return orientationState.getDisplayRotation()
                != orientationState.getRecentsActivityRotation();
    }

    private boolean isAviumFreeformGestureBlocked() {
        return !isAviumGestureEnabled()
                || mWasLauncherAlreadyVisible
                || mIsSwipeForSplit
                || (mRemoteTargetHandles != null && mRemoteTargetHandles.length > 1)
                || isAviumRotationMismatched()
                || isAviumSideNav();
    }

    private boolean isAviumTablet() {
        return mDp != null && mDp.getDeviceProperties().isLargeScreen();
    }

    private boolean isAviumTaskbarPresent() {
        return mDp != null
                && mDp.getDeviceProperties().getTaskbarConfiguration().isTaskbarPresent();
    }

    private boolean isAviumTabletLandscapeApp() {
        TaskInfo taskInfo = null;
        if (mRecentsAnimationTargets != null && mGestureState != null) {
            RemoteAnimationTarget runningTarget =
                    mRecentsAnimationTargets.findTask(mGestureState.getTopRunningTaskId());
            if (runningTarget != null) {
                taskInfo = runningTarget.taskInfo;
            }
        }
        if (taskInfo == null && mGestureState != null && mGestureState.getRunningTask() != null) {
            taskInfo = mGestureState.getRunningTask().getLegacyBaseTask();
        }
        if (taskInfo == null || taskInfo.topActivityInfo == null) {
            return false;
        }
        int screenOrientation = taskInfo.topActivityInfo.screenOrientation;
        return screenOrientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                || screenOrientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                || screenOrientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                || screenOrientation == ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE;
    }

    private float getAviumScreenWidth() {
        return mDp != null ? Math.max(1f, mDp.getDeviceProperties().getWidthPx()) : 1080f;
    }

    private float getAviumScreenHeight() {
        return mDp != null ? Math.max(1f, mDp.getDeviceProperties().getHeightPx()) : 2400f;
    }

    private float computeAviumSwipePer() {
        float screenH = getAviumScreenHeight();
        if (mAviumHasTouchPos && mDp != null) {
            return Utilities.boundToRange((screenH - mAviumTouchY) / screenH, 0f, 1f);
        }
        return Utilities.boundToRange(mCurrentDisplacement / screenH, 0f, 1f);
    }

    private static float aviumAfterFrictionValue(float value, float range) {
        if (range <= 1e-6f) {
            return 0f;
        }
        float sign = value >= 0f ? 1f : -1f;
        float u = Math.min(1f, Math.abs(value) / range);
        return sign * ((u * u * u) / 3f - (u * u) + u) * range;
    }

    private static float aviumLaterFriction(float value, float limit, float range) {
        if (value < limit) {
            return value;
        }
        return limit + aviumAfterFrictionValue(value - limit, range);
    }

    private void onAviumHoldSpeedRecheck() {
        mAviumHoldSpeedRecheckScheduled = false;
        if (isAviumFreeformGestureBlocked()
                || mAviumGestureEnded
                || mAviumFreeformPullAnimating
                || !mAviumHasTouchPos) {
            return;
        }
        long elapsedMs = SystemClock.uptimeMillis() - mAviumLastTouchTimeMs;
        if (elapsedMs >= 45L) {
            mAviumTouchSpeedPxPerMs = 0f;
            updateAviumFreeformGestureHint();
            if (mRecentsAnimationTargets != null && mAviumCardActive) {
                updateAviumUnifiedCardTarget();
            }
        }
    }

    private void cancelAviumHoldSpeedRecheck() {
        if (mAviumHoldSpeedRecheckScheduled) {
            MAIN_EXECUTOR.getHandler().removeCallbacks(mAviumHoldSpeedRecheckRunnable);
            mAviumHoldSpeedRecheckScheduled = false;
        }
    }

    private void scheduleAviumHoldSpeedRecheck() {
        if (!mAviumHoldSpeedRecheckScheduled) {
            mAviumHoldSpeedRecheckScheduled = true;
            MAIN_EXECUTOR.getHandler().postDelayed(
                    mAviumHoldSpeedRecheckRunnable, AVIUM_HOLD_SPEED_RECHECK_DELAY_MS);
        }
    }

    private float computeAviumRadialCircleProgress() {
        if (!mAviumHasTouchPos || mDp == null) {
            return aviumSmoothstep(
                    CUSTOM_GESTURE_DISARM_THRESHOLD,
                    CUSTOM_GESTURE_TRIGGER_THRESHOLD,
                    getCurrentShiftValue());
        }
        return AviumFreeformGestureOverlayView.computeRadialCircleProgress(
                mAviumTouchX, mAviumTouchY, getAviumScreenWidth(), getAviumScreenHeight());
    }

    private boolean isAviumInTopRightZone(boolean currentlyArmed, float shift) {
        if (!mAviumHasTouchPos || mDp == null) {
            return currentlyArmed
                    ? shift >= CUSTOM_GESTURE_DISARM_THRESHOLD
                    : shift >= CUSTOM_GESTURE_TRIGGER_THRESHOLD;
        }
        float upPer = computeAviumSwipePer();
        if (!mAviumSmallWindowInitialized && upPer > AVIUM_SMALL_WINDOW_INIT_PER) {
            mAviumSmallWindowInitialized = true;
        }
        if (!mAviumSmallWindowInitialized) {
            cancelAviumHoldSpeedRecheck();
            return false;
        }
        float radialPer = computeAviumRadialCircleProgress();
        if (currentlyArmed) {
            cancelAviumHoldSpeedRecheck();
            return (radialPer >= 0.88f || upPer >= 0.62f) && upPer >= AVIUM_ORB_FADE_MIN_PER;
        }
        float armRadialThresh = isAviumTablet() ? 0.90f : AVIUM_RADIAL_ARM_THRESHOLD;
        float minTouchXFrac = isAviumTablet() ? 0.55f : 0.45f;
        if (upPer < AVIUM_SMALL_WINDOW_INIT_PER
                || radialPer < armRadialThresh
                || mAviumTouchX < getAviumScreenWidth() * minTouchXFrac) {
            cancelAviumHoldSpeedRecheck();
            return false;
        }
        float density = mContext != null
                ? mContext.getResources().getDisplayMetrics().density : 1f;
        float speedCoef = radialPer >= AVIUM_HOLD_DEEP_RADIAL_THRESHOLD
                ? AVIUM_HOLD_DEEP_ENTER_SPEED_DP_PER_MS
                : AVIUM_HOLD_MAX_ENTER_SPEED_DP_PER_MS;
        float maxEnterSpeed = speedCoef * density;
        long staleMs = SystemClock.uptimeMillis() - mAviumLastTouchTimeMs;
        float effectiveSpeed = staleMs >= 50L ? 0f : mAviumTouchSpeedPxPerMs;
        if (effectiveSpeed < maxEnterSpeed) {
            cancelAviumHoldSpeedRecheck();
            return true;
        }
        scheduleAviumHoldSpeedRecheck();
        return false;
    }

    private float computeAviumOrbAppearProgress() {
        if (isAviumFreeformGestureBlocked()
                || mAviumFreeformPullAnimating
                || mAviumGestureEnded) {
            return 0f;
        }
        float upPer = computeAviumSwipePer();
        if (!mAviumSmallWindowInitialized) {
            if (mRecentsAnimationTargets == null || upPer <= AVIUM_SMALL_WINDOW_INIT_PER) {
                return 0f;
            }
            mAviumSmallWindowInitialized = true;
        }
        float heightFade = aviumSmoothstep(
                AVIUM_SMALL_WINDOW_INIT_PER, 0.50f, upPer);
        if (heightFade <= 0.002f) {
            return 0f;
        }
        return computeAviumRadialCircleProgress() * heightFade;
    }

    private float computeAviumHoverProgress() {
        if (isAviumFreeformGestureBlocked()
                || mAviumFreeformPullAnimating) {
            return 0f;
        }
        if (mAviumGestureEnded && !mAviumFreeformCommitPending) {
            return 0f;
        }
        float upPer = computeAviumSwipePer();
        if (!mAviumSmallWindowInitialized) {
            if (mRecentsAnimationTargets == null || upPer <= AVIUM_SMALL_WINDOW_INIT_PER) {
                return 0f;
            }
            mAviumSmallWindowInitialized = true;
        }
        if (mAviumHasTouchPos && mDp != null) {
            return aviumSmoothstep(AVIUM_HOVER_START_PER, AVIUM_HOVER_FULL_PER, upPer);
        }
        return aviumSmoothstep(
                CUSTOM_GESTURE_DISARM_THRESHOLD, CUSTOM_GESTURE_TRIGGER_THRESHOLD,
                getCurrentShiftValue());
    }

    private float computeAviumOrbProximity(@NonNull AviumFreeformGestureOverlayView overlay) {
        float screenW = getAviumScreenWidth();
        float anchorX = overlay.getOrbAnchorX();
        float anchorY = overlay.getOrbAnchorY();
        float px;
        float py;
        if (mAviumCardActive && !mAviumCardRectHome.isEmpty()) {
            px = mAviumCardRectHome.centerX();
            py = mAviumCardRectHome.centerY();
        } else if (mAviumHasTouchPos) {
            px = mAviumTouchX;
            py = mAviumTouchY;
        } else {
            return aviumSmoothstep(
                    CUSTOM_GESTURE_DISARM_THRESHOLD, CUSTOM_GESTURE_TRIGGER_THRESHOLD,
                    getCurrentShiftValue());
        }
        float dist = (float) Math.hypot(px - anchorX, py - anchorY);
        float innerR = screenW * 0.14f;
        float outerR = screenW * 0.72f;
        return 1f - Math.max(0f, Math.min(1f, (dist - innerR) / Math.max(1f, outerR - innerR)));
    }

    private boolean resolveAviumFullUncroppedBounds(@NonNull RectF outFullCrop) {
        if (mRecentsAnimationTargets != null && mGestureState != null) {
            RemoteAnimationTarget running = mRecentsAnimationTargets.findTask(
                    mGestureState.getTopRunningTaskId());
            if (running == null && mRecentsAnimationTargets.apps != null
                    && mRecentsAnimationTargets.apps.length > 0) {
                running = mRecentsAnimationTargets.apps[0];
            }
            if (running != null) {
                Rect bounds = running.localBounds != null && !running.localBounds.isEmpty()
                        ? running.localBounds
                        : (running.startBounds != null && !running.startBounds.isEmpty()
                                ? running.startBounds : running.screenSpaceBounds);
                if (bounds != null && bounds.width() > 1 && bounds.height() > 1) {
                    outFullCrop.set(0f, 0f, bounds.width(), bounds.height());
                    return true;
                }
            }
        }
        if (mRemoteTargetHandles != null && mRemoteTargetHandles.length > 0) {
            RectF crop = mRemoteTargetHandles[0].getTaskViewSimulator().getCurrentCropRect();
            if (!crop.isEmpty()) {
                outFullCrop.set(crop);
                return true;
            }
        }
        return false;
    }

    private void ensureAviumCardSprings() {
        if (mAviumCardCxSpring != null) {
            return;
        }
        mAviumCardCxSpring = new SpringAnimation(mAviumCardCxHolder)
                .setSpring(new SpringForce(0f)
                        .setStiffness(AVIUM_CARD_POS_STIFFNESS)
                        .setDampingRatio(AVIUM_CARD_POS_DAMPING));
        mAviumCardCxSpring.setMinimumVisibleChange(0.5f);
        mAviumCardCxSpring.addUpdateListener((a, value, v) -> {
            mAviumCardCx = value;
            onAviumUnifiedCardSpringTick();
        });

        mAviumCardCySpring = new SpringAnimation(mAviumCardCyHolder)
                .setSpring(new SpringForce(0f)
                        .setStiffness(AVIUM_CARD_POS_STIFFNESS)
                        .setDampingRatio(AVIUM_CARD_POS_DAMPING));
        mAviumCardCySpring.setMinimumVisibleChange(0.5f);
        mAviumCardCySpring.addUpdateListener((a, value, v) -> {
            mAviumCardCy = value;
            onAviumUnifiedCardSpringTick();
        });

        mAviumCardWSpring = new SpringAnimation(mAviumCardWHolder)
                .setSpring(new SpringForce(0f)
                        .setStiffness(AVIUM_CARD_SIZE_STIFFNESS)
                        .setDampingRatio(AVIUM_CARD_SIZE_DAMPING));
        mAviumCardWSpring.setMinimumVisibleChange(0.5f);
        mAviumCardWSpring.addUpdateListener((a, value, v) -> {
            mAviumCardW = value;
            onAviumUnifiedCardSpringTick();
        });

        mAviumCardHSpring = new SpringAnimation(mAviumCardHHolder)
                .setSpring(new SpringForce(0f)
                        .setStiffness(AVIUM_CARD_SIZE_STIFFNESS)
                        .setDampingRatio(AVIUM_CARD_SIZE_DAMPING));
        mAviumCardHSpring.setMinimumVisibleChange(0.5f);
        mAviumCardHSpring.addUpdateListener((a, value, v) -> {
            mAviumCardH = value;
            onAviumUnifiedCardSpringTick();
        });

        mAviumCardRadiusSpring = new SpringAnimation(mAviumCardRadiusHolder)
                .setSpring(new SpringForce(0f)
                        .setStiffness(AVIUM_CARD_SIZE_STIFFNESS)
                        .setDampingRatio(AVIUM_CARD_SIZE_DAMPING));
        mAviumCardRadiusSpring.setMinimumVisibleChange(0.5f);
        mAviumCardRadiusSpring.addUpdateListener((a, value, v) -> {
            mAviumCardCropRadius = value;
            onAviumUnifiedCardSpringTick();
        });

        mAviumBlurSpring = new SpringAnimation(mAviumBlurHolder)
                .setSpring(new SpringForce(0f)
                        .setStiffness(AVIUM_BLUR_SPRING_STIFFNESS)
                        .setDampingRatio(AVIUM_BLUR_SPRING_DAMPING));
        mAviumBlurSpring.setMinimumVisibleChange(0.002f);
        mAviumBlurSpring.addUpdateListener((a, value, v) -> {
            mAviumBlurValue = Math.max(0f, Math.min(1f, value));
            if (!mAviumFreeformPullAnimating && mAviumCardActive) {
                float blurT = mAviumBlurValue;
                float holdMorphT = mAviumFreeformOverlay != null
                        ? mAviumFreeformOverlay.getHoldMorphProgress() : 0f;
                float dockRevealT = computeAviumDockRevealProgress(blurT, holdMorphT);
                applyAviumDockVisuals(
                        dockRevealT, blurT, mAviumSiblingFadeValue, /* releaseMode= */ false);
                checkAviumCardReturnComplete();
            }
        });

        mAviumSiblingFadeSpring = new SpringAnimation(mAviumSiblingFadeHolder)
                .setSpring(new SpringForce(0f)
                        .setStiffness(AVIUM_SIBLING_HIDE_STIFFNESS)
                        .setDampingRatio(AVIUM_SIBLING_FADE_DAMPING));
        mAviumSiblingFadeSpring.setMinimumVisibleChange(0.002f);
        mAviumSiblingFadeSpring.addUpdateListener((a, value, v) -> {
            mAviumSiblingFadeValue = Math.max(0f, Math.min(1f, value));
            if (!mAviumFreeformPullAnimating && mAviumCardActive) {
                float blurT = mAviumBlurValue;
                float holdMorphT = mAviumFreeformOverlay != null
                        ? mAviumFreeformOverlay.getHoldMorphProgress() : 0f;
                float dockRevealT = computeAviumDockRevealProgress(blurT, holdMorphT);
                applyAviumDockVisuals(
                        dockRevealT, blurT, mAviumSiblingFadeValue, /* releaseMode= */ false);
                checkAviumCardReturnComplete();
            }
        });
    }

    private static void animateAviumSpring(
            @NonNull SpringAnimation spring, float currentValue, float targetValue) {
        if (!spring.isRunning()) {
            spring.setStartValue(currentValue);
            spring.setStartVelocity(0f);
        }
        spring.animateToFinalPosition(targetValue);
    }

    private void onAviumUnifiedCardSpringTick() {
        if (!mAviumCardActive || mAviumFreeformPullAnimating || mRecentsAnimationTargets == null) {
            return;
        }
        applyAviumUnifiedCardSurface();
        checkAviumCardReturnComplete();
    }

    private void checkAviumCardReturnComplete() {
        if (!mAviumCardActive || !mAviumCardReturningToBase || mAviumFreeformPullAnimating) {
            return;
        }
        boolean nearBase = Math.abs(mAviumCardCx - mAviumBaseRectHome.centerX()) < 2f
                && Math.abs(mAviumCardCy - mAviumBaseRectHome.centerY()) < 2f
                && Math.abs(mAviumCardW - mAviumBaseRectHome.width()) < 2f
                && Math.abs(mAviumCardH - mAviumBaseRectHome.height()) < 2f
                && mAviumBlurValue <= 0.015f
                && mAviumSiblingFadeValue <= 0.015f;
        if (nearBase) {
            clearAviumUnifiedCard();
            mAviumSmallWindowInitialized = false;
            if (mRecentsView != null) {
                mRecentsView.setTranslationX(0f);
                mRecentsView.setTranslationY(0f);
                mAviumRecentsTransformApplied = false;
                updateAviumOtherTaskViewsStyle(0f);
            }
            restoreAviumDockVisuals(/* keepHomeVisible= */ false);
            forceReapplyLauncherTransitionProgress();
            if (mRecentsAnimationTargets != null && mRemoteTargetHandles != null
                    && mRemoteTargetHandles.length > 0) {
                mRemoteTargetHandles[0].getTaskViewSimulator()
                        .apply(mRemoteTargetHandles[0].getTransformParams());
            }
        }
    }

    private void updateAviumUnifiedCardTarget() {
        if (isAviumFreeformGestureBlocked()
                || mAviumFreeformPullAnimating
                || mRecentsAnimationTargets == null
                || mRemoteTargetHandles == null
                || mRemoteTargetHandles.length == 0
                || mDp == null) {
            return;
        }

        TaskViewSimulator tvs = mRemoteTargetHandles[0].getTaskViewSimulator();
        RectF tvsCrop = tvs.getCurrentCropRect();
        if (tvsCrop.isEmpty()) {
            return;
        }
        mAviumCardHomeToWindowMatrix.reset();
        tvs.applyWindowToHomeRotation(mAviumCardHomeToWindowMatrix);

        mAviumBaseRectHome.set(tvsCrop);
        tvs.getCurrentMatrix().mapRect(mAviumBaseRectHome);
        if (mAviumCardHomeToWindowMatrix.invert(mAviumWindowToHomeMatrix)) {
            mAviumWindowToHomeMatrix.mapRect(mAviumBaseRectHome);
        }
        if (mAviumBaseRectHome.isEmpty()) {
            return;
        }

        if (!resolveAviumFullUncroppedBounds(mAviumCardCropRectF)) {
            mAviumCardCropRectF.set(tvsCrop);
        }
        mAviumCardCropRectF.roundOut(mAviumCardCropRect);
        mAviumCardAspect = mAviumCardCropRectF.height() / Math.max(1f, mAviumCardCropRectF.width());

        float hoverT = computeAviumHoverProgress();
        float holdMorphT = mAviumFreeformOverlay != null
                ? mAviumFreeformOverlay.getHoldMorphProgress()
                : (mAviumGestureArmed ? 1f : 0f);
        boolean wantActive = hoverT > 0.002f || mAviumGestureArmed || holdMorphT > 0.002f;
        if (!wantActive && !mAviumCardActive) {
            return;
        }

        ensureAviumCardSprings();
        float baseCx = mAviumBaseRectHome.centerX();
        float baseCy = mAviumBaseRectHome.centerY();
        float baseW = mAviumBaseRectHome.width();
        float baseH = mAviumBaseRectHome.height();
        float baseRadius = tvs.getCurrentCornerRadius();

        if (!mAviumCardActive) {
            mAviumCardActive = true;
            mAviumCardReturningToBase = false;
            mAviumCardCx = baseCx;
            mAviumCardCy = baseCy;
            mAviumCardW = baseW;
            mAviumCardH = baseH;
            mAviumCardCropRadius = baseRadius;
            mAviumBlurValue = 0f;
            mAviumSiblingFadeValue = 0f;
            mAviumCardCxHolder.setValue(baseCx);
            mAviumCardCyHolder.setValue(baseCy);
            mAviumCardWHolder.setValue(baseW);
            mAviumCardHHolder.setValue(baseH);
            mAviumCardRadiusHolder.setValue(baseRadius);
            mAviumBlurHolder.setValue(0f);
            mAviumSiblingFadeHolder.setValue(0f);
            mAviumCardCxSpring.setStartValue(baseCx);
            mAviumCardCySpring.setStartValue(baseCy);
            mAviumCardWSpring.setStartValue(baseW);
            mAviumCardHSpring.setStartValue(baseH);
            mAviumCardRadiusSpring.setStartValue(baseRadius);
            mAviumBlurSpring.setStartValue(0f);
            mAviumSiblingFadeSpring.setStartValue(0f);
        }

        float targetCx;
        float targetCy;
        float targetW;
        float targetH;
        float targetRadius;
        float targetBlur;

        if (!wantActive) {
            mAviumCardReturningToBase = true;
            targetCx = baseCx;
            targetCy = baseCy;
            targetW = baseW;
            targetH = baseH;
            targetRadius = baseRadius;
            targetBlur = 0f;
        } else {
            mAviumCardReturningToBase = false;
            float screenW = getAviumScreenWidth();
            float screenH = getAviumScreenHeight();
            float density = mContext != null
                    ? mContext.getResources().getDisplayMetrics().density : 1f;
            boolean tablet = isAviumTablet();
            float popupAspect;
            float fullPinnedW;
            if (tablet) {
                boolean isLandApp = isAviumTabletLandscapeApp();
                popupAspect = isLandApp
                        ? (1f / AVIUM_POPUP_DEFAULT_RATIO) : AVIUM_POPUP_DEFAULT_RATIO;
                float wmFullW = (isLandApp ? 340f : 220f) * density;
                float wmFullH = isLandApp
                        ? (wmFullW / AVIUM_POPUP_DEFAULT_RATIO)
                        : (wmFullW * AVIUM_POPUP_DEFAULT_RATIO);
                float gapRight = 24f * density;
                float gapTop = 56f * density;
                float maxPadW = (screenW - gapRight * 2f) * 0.42f;
                float maxPadH = (screenH - gapTop - 52f * density) * 0.56f;
                float padFit = Math.min(1f, Math.min(
                        maxPadW / Math.max(1f, wmFullW), maxPadH / Math.max(1f, wmFullH)));
                fullPinnedW = wmFullW * padFit;
            } else {
                boolean landscape = mAviumCardCropRectF.width() > mAviumCardCropRectF.height();
                popupAspect = landscape
                        ? (1f / AVIUM_POPUP_DEFAULT_RATIO) : AVIUM_POPUP_DEFAULT_RATIO;
                float shortEdge = Math.min(screenW, screenH);
                fullPinnedW = landscape
                        ? (shortEdge * 0.28f * AVIUM_POPUP_DEFAULT_RATIO)
                        : (shortEdge * 0.28f);
            }

            float maxCropRadius = Math.min(
                    mAviumCardCropRectF.width(), mAviumCardCropRectF.height()) * 0.45f;
            float upPer = computeAviumSwipePer();
            float blendT = Math.max(hoverT, holdMorphT);

            float hyperWidthScale = 1f - 0.6f * aviumLaterFriction(upPer / 0.5f, 1f, 1f);
            float maxHoverW = tablet ? Math.min(screenW * 0.44f, 440f * density) : screenW;
            float hoverW = Math.max(
                    fullPinnedW * 0.96f, Math.min(maxHoverW, screenW * hyperWidthScale));
            float hyperW = Utilities.mapRange(holdMorphT, hoverW, fullPinnedW * 0.96f);
            float cardW = Utilities.mapRange(blendT, baseW, hyperW);

            float cardAspect = Utilities.mapRange(holdMorphT, mAviumCardAspect, popupAspect);
            float cardH = cardW * cardAspect;

            float rawFingerX = mAviumHasTouchPos ? mAviumTouchX : baseCx;
            float downXFrac = Utilities.boundToRange(mAviumDownX / screenW, 0.15f, 0.85f);
            float hyperCx = rawFingerX + cardW * (0.5f - downXFrac);
            float hyperBottom = screenH * (1f - 0.85f * aviumLaterFriction(upPer, 1f, 2f));
            float hyperCy = hyperBottom - cardH * 0.5f;

            float edgePad = Utilities.mapRange(holdMorphT, 14f, tablet ? 24f : 18f) * density;
            float topInsetPx = mDp.getInsets() != null ? mDp.getInsets().top : 0f;
            float minCx = cardW * 0.5f + edgePad;
            float maxCx = Math.max(minCx, screenW - cardW * 0.5f - edgePad);
            float topClearance = Utilities.mapRange(holdMorphT, 16f, 20f) * density;
            float minCy = Math.max(topInsetPx + topClearance, 52f * density) + cardH * 0.5f;
            float maxCy = Math.max(minCy, screenH - cardH * 0.5f - 16f * density);
            float clampedHyperCx = Utilities.boundToRange(hyperCx, minCx, maxCx);
            float clampedHyperCy = Utilities.boundToRange(hyperCy, minCy, maxCy);

            targetCx = Utilities.mapRange(blendT, baseCx, clampedHyperCx);
            targetCy = Utilities.mapRange(blendT, baseCy, clampedHyperCy);
            targetW = cardW;
            targetH = cardH;
            float cardScale = Math.max(0.15f, targetW / Math.max(1f, mAviumCardCropRectF.width()));
            float plushHoverRadius = Math.min(maxCropRadius,
                    (AVIUM_HOVER_VISIBLE_CORNER_DP * density) / cardScale);
            targetRadius = Utilities.mapRange(blendT, baseRadius, plushHoverRadius);
            targetBlur = Math.max(hoverT * 0.82f, holdMorphT);
        }

        animateAviumSpring(mAviumCardCxSpring, mAviumCardCx, targetCx);
        animateAviumSpring(mAviumCardCySpring, mAviumCardCy, targetCy);
        animateAviumSpring(mAviumCardWSpring, mAviumCardW, targetW);
        animateAviumSpring(mAviumCardHSpring, mAviumCardH, targetH);
        animateAviumSpring(mAviumCardRadiusSpring, mAviumCardCropRadius, targetRadius);
        animateAviumSpring(mAviumBlurSpring, mAviumBlurValue, targetBlur);
        float targetSiblingFade = !wantActive
                ? 0f
                : (mAviumGestureArmed
                        ? 1f
                        : Math.max(aviumSmoothstep(0f, 0.65f, hoverT), holdMorphT));
        mAviumSiblingFadeSpring.getSpring()
                .setStiffness(targetSiblingFade > 0.5f
                        ? AVIUM_SIBLING_HIDE_STIFFNESS
                        : AVIUM_SIBLING_SHOW_STIFFNESS)
                .setDampingRatio(AVIUM_SIBLING_FADE_DAMPING);
        animateAviumSpring(mAviumSiblingFadeSpring, mAviumSiblingFadeValue, targetSiblingFade);
        applyAviumUnifiedCardSurface();
    }

    private void applyAviumUnifiedCardSurface() {
        if (!mAviumCardActive
                || mAviumFreeformPullAnimating
                || mRecentsAnimationTargets == null
                || mRemoteTargetHandles == null
                || mRemoteTargetHandles.length == 0
                || mAviumCardCropRectF.isEmpty()) {
            return;
        }
        float density = mContext != null
                ? mContext.getResources().getDisplayMetrics().density : 1f;
        float w = Math.max(24f * density, mAviumCardW);
        float h = Math.max(24f * density, mAviumCardH);
        mAviumCardRectHome.set(
                mAviumCardCx - w * 0.5f, mAviumCardCy - h * 0.5f,
                mAviumCardCx + w * 0.5f, mAviumCardCy + h * 0.5f);

        mAviumCardHomeToWindowMatrix.mapRect(mAviumCardWindowRect, mAviumCardRectHome);
        computeAviumUniformCropAndMatrix(
                mAviumCardCropRectF, mAviumCardWindowRect, mAviumCardCropRect,
                mAviumCardDrawMatrix);

        TransformParams params = mRemoteTargetHandles[0].getTransformParams();
        params.setTargetAlpha(1f).setCornerRadius(mAviumCardCropRadius);
        params.applySurfaceParams(params.createSurfaceParams(
                (builder, app, p) -> builder
                        .setMatrix(mAviumCardDrawMatrix)
                        .setWindowCrop(mAviumCardCropRect)
                        .setCornerRadius(p.getCornerRadius())));

        if (mAviumFreeformOverlay != null) {
            float visibleRadius = mAviumCardDrawMatrix.mapRadius(mAviumCardCropRadius);
            mAviumFreeformOverlay.updateWindowBounds(mAviumCardRectHome, visibleRadius);
        }
        syncAviumRecentsTransformToCard();
    }

    private void captureAviumBaseRecentsTransform() {
        if (mRecentsView == null || mAviumRecentsTransformApplied) {
            return;
        }
        mAviumBaseRecentsScale = mRecentsView.getScaleX();
        mAviumBaseRecentsTransX = 0f;
        mAviumBaseRecentsTransY = 0f;
        mAviumHasBaseRecentsTransform = true;
    }

    private void forceReapplyLauncherTransitionProgress() {
        if (mLauncherTransitionController == null
                || !canCreateNewOrUpdateExistingLauncherTransitionController()
                || mAviumFreeformPullAnimating
                || mAviumFreeformCommitPending
                || mAviumFreeformLaunched) {
            return;
        }
        float progress = Math.max(getCurrentShiftValue(), getScaleProgressDueToScroll());
        float nudge = progress > 0.01f ? progress - 0.002f : progress + 0.002f;
        mLauncherTransitionController.setProgress(nudge, mDragLengthFactor);
        mLauncherTransitionController.setProgress(progress, mDragLengthFactor);
        captureAviumBaseRecentsTransform();
    }

    private void syncAviumRecentsTransformToCard() {
        if (mRecentsView == null
                || mAviumFreeformPullAnimating
                || mAviumFreeformCommitPending
                || mAviumFreeformLaunched
                || mAviumCardRectHome.isEmpty()) {
            return;
        }
        if (!mAviumHasBaseRecentsTransform) {
            captureAviumBaseRecentsTransform();
        }
        float rvPivotX = mRecentsView.getLeft() + mRecentsView.getPivotX();
        float rvPivotY = mRecentsView.getTop() + mRecentsView.getPivotY();
        TaskView runningTv = mRecentsView.getRunningTaskView();
        Rect taskSize = mRecentsView.getLastComputedTaskSize();
        if (runningTv != null && taskSize != null && !taskSize.isEmpty()) {
            float thumbTopMargin = 0f;
            float localCx = mRecentsView.getLeft() + runningTv.getLeft()
                    + runningTv.getTranslationX() + runningTv.getWidth() * 0.5f
                    - mRecentsView.getScrollX();
            float localCy = mRecentsView.getTop() + runningTv.getTop()
                    + runningTv.getTranslationY() + thumbTopMargin
                    + taskSize.height() * 0.5f - mRecentsView.getScrollY();
            float newScale = Utilities.boundToRange(
                    mAviumCardRectHome.width() / Math.max(1f, taskSize.width()),
                    0.22f, 1.5f);
            float newTransX = mAviumCardRectHome.centerX() - rvPivotX
                    - (localCx - rvPivotX) * newScale;
            float newTransY = mAviumCardRectHome.centerY() - rvPivotY
                    - (localCy - rvPivotY) * newScale;
            mRecentsView.setScaleX(newScale);
            mRecentsView.setScaleY(newScale);
            mRecentsView.setTranslationX(newTransX);
            mRecentsView.setTranslationY(newTransY);
            mAviumRecentsTransformApplied = true;
            return;
        }
        if (mAviumBaseRectHome.isEmpty()) {
            return;
        }
        float relScale = Utilities.boundToRange(
                mAviumCardRectHome.width() / Math.max(1f, mAviumBaseRectHome.width()),
                0.22f, 1.5f);
        float rvScale = Math.max(0.05f, mAviumBaseRecentsScale);
        float newScale = rvScale * relScale;
        float newTransX = mAviumCardRectHome.centerX() - rvPivotX
                - (mAviumBaseRectHome.centerX() - rvPivotX - mAviumBaseRecentsTransX) * relScale;
        float newTransY = mAviumCardRectHome.centerY() - rvPivotY
                - (mAviumBaseRectHome.centerY() - rvPivotY - mAviumBaseRecentsTransY) * relScale;
        mRecentsView.setScaleX(newScale);
        mRecentsView.setScaleY(newScale);
        mRecentsView.setTranslationX(newTransX);
        mRecentsView.setTranslationY(newTransY);
        mAviumRecentsTransformApplied = true;
    }

    private void clearAviumUnifiedCard() {
        if (mAviumCardCxSpring != null) {
            mAviumCardCxSpring.cancel();
        }
        if (mAviumCardCySpring != null) {
            mAviumCardCySpring.cancel();
        }
        if (mAviumCardWSpring != null) {
            mAviumCardWSpring.cancel();
        }
        if (mAviumCardHSpring != null) {
            mAviumCardHSpring.cancel();
        }
        if (mAviumCardRadiusSpring != null) {
            mAviumCardRadiusSpring.cancel();
        }
        if (mAviumBlurSpring != null) {
            mAviumBlurSpring.cancel();
        }
        if (mAviumSiblingFadeSpring != null) {
            mAviumSiblingFadeSpring.cancel();
        }
        if (mAviumSyncReturnAnim != null) {
            ValueAnimator anim = mAviumSyncReturnAnim;
            mAviumSyncReturnAnim = null;
            anim.cancel();
        }
        mAviumCardActive = false;
        mAviumCardReturningToBase = false;
        mAviumSyncReturnActive = false;
        mAviumBlurValue = 0f;
        mAviumBlurHolder.setValue(0f);
        mAviumSiblingFadeValue = 0f;
        mAviumSiblingFadeHolder.setValue(0f);
    }

    private static void computeAviumUniformCropAndMatrix(
            @NonNull RectF fullBufferBounds,
            @NonNull RectF targetWindowRect,
            @NonNull Rect outCrop,
            @NonNull Matrix outMatrix) {
        float bufW = Math.max(1f, fullBufferBounds.width());
        float bufH = Math.max(1f, fullBufferBounds.height());
        float winW = Math.max(1f, targetWindowRect.width());
        float winH = Math.max(1f, targetWindowRect.height());
        float scaleX = winW / bufW;
        float scaleY = winH / bufH;
        float scale = Math.max(scaleX, scaleY);
        int cropW = Math.max(1, Math.min(Math.round(bufW), Math.round(winW / scale)));
        int cropH = Math.max(1, Math.min(Math.round(bufH), Math.round(winH / scale)));
        outCrop.set(0, 0, cropW, cropH);
        outMatrix.setScale(scale, scale);
        outMatrix.postTranslate(targetWindowRect.left, targetWindowRect.top);
    }

    private void applyAviumSynchronizedReturnToRecents() {
        if (!mAviumSyncReturnActive
                || mRecentsAnimationTargets == null
                || mRemoteTargetHandles == null
                || mRemoteTargetHandles.length == 0
                || mAviumCardCropRectF.isEmpty()) {
            return;
        }
        TaskViewSimulator tvs = mRemoteTargetHandles[0].getTaskViewSimulator();
        RectF tvsCrop = tvs.getCurrentCropRect();
        if (tvsCrop.isEmpty()) {
            return;
        }
        mAviumCardHomeToWindowMatrix.reset();
        tvs.applyWindowToHomeRotation(mAviumCardHomeToWindowMatrix);

        mAviumBaseRectHome.set(tvsCrop);
        tvs.getCurrentMatrix().mapRect(mAviumBaseRectHome);
        if (mAviumCardHomeToWindowMatrix.invert(mAviumWindowToHomeMatrix)) {
            mAviumWindowToHomeMatrix.mapRect(mAviumBaseRectHome);
        }
        if (mAviumBaseRectHome.isEmpty()) {
            return;
        }

        boolean returningToFullscreen = mAviumSyncReturnEndShift <= 0.01f;
        float rawT;
        float t;
        if (returningToFullscreen) {
            float span = mAviumSyncReturnStartShift - mAviumSyncReturnEndShift;
            rawT = Math.abs(span) > 0.01f
                    ? Utilities.boundToRange(
                            (mAviumSyncReturnStartShift - getCurrentShiftValue()) / span, 0f, 1f)
                    : 1f;
            t = aviumSmoothstep(0f, 1f, rawT);
        } else {
            if (mAviumSyncReturnAnim != null) {
                rawT = mAviumSyncReturnAnim.getAnimatedFraction();
            } else {
                long elapsed = Math.max(0L,
                        SystemClock.uptimeMillis() - mAviumSyncReturnStartTimeMs);
                rawT = Utilities.boundToRange(
                        elapsed / (float) Math.max(1L, mAviumSyncReturnDurationMs), 0f, 1f);
            }
            t = AVIUM_RECENTS_CROSSFADE_INTERPOLATOR.getInterpolation(rawT);
        }

        float cx = Utilities.mapRange(t, mAviumSyncReturnStartRect.centerX(), mAviumBaseRectHome.centerX());
        float cy = Utilities.mapRange(t, mAviumSyncReturnStartRect.centerY(), mAviumBaseRectHome.centerY());
        float w = Utilities.mapRange(t, mAviumSyncReturnStartRect.width(), mAviumBaseRectHome.width());
        float h = Utilities.mapRange(t, mAviumSyncReturnStartRect.height(), mAviumBaseRectHome.height());
        mAviumCardRectHome.set(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f);

        float cropRadius = Utilities.mapRange(t, mAviumSyncReturnStartRadius, tvs.getCurrentCornerRadius());
        mAviumCardHomeToWindowMatrix.mapRect(mAviumCardWindowRect, mAviumCardRectHome);
        computeAviumUniformCropAndMatrix(
                mAviumCardCropRectF, mAviumCardWindowRect, mAviumCardCropRect,
                mAviumCardDrawMatrix);

        TransformParams params = mRemoteTargetHandles[0].getTransformParams();
        params.setTargetAlpha(1f).setCornerRadius(cropRadius);
        params.applySurfaceParams(params.createSurfaceParams(
                (builder, app, p) -> builder
                        .setMatrix(mAviumCardDrawMatrix)
                        .setWindowCrop(mAviumCardCropRect)
                        .setCornerRadius(p.getCornerRadius())));

        float blurT = mAviumSyncReturnStartBlur * (1f - t);
        float dockRevealT = mAviumSyncReturnStartDockReveal * (1f - t);
        float recentsFadeT = returningToFullscreen
                ? 1f
                : mAviumSyncReturnStartSiblingFade * (1f - t);
        mAviumSyncReturnCurDockRevealT = dockRevealT;
        mAviumSyncReturnCurBlurT = blurT;
        mAviumSyncReturnCurRecentsFadeT = recentsFadeT;
        applyAviumDockVisuals(dockRevealT, blurT, recentsFadeT, /* releaseMode= */ false);
        syncAviumRecentsTransformToCard();

        if (rawT >= 0.995f) {
            clearAviumUnifiedCard();
            restoreAviumDockVisuals(/* keepHomeVisible= */ false);
            forceReapplyLauncherTransitionProgress();
        }
    }

    private void updateAviumFreeformGestureHint() {
        if (mAviumGestureEnded
                || mGestureState.getEndTarget() != null
                || mAviumFreeformCommitPending
                || mAviumFreeformPullAnimating) {
            return;
        }
        if (isAviumFreeformGestureBlocked() || mContainer == null) {
            dismissAviumFreeformOverlay(/* immediate= */ false);
            return;
        }

        final float shift = getCurrentShiftValue();
        final float orbAppear = computeAviumOrbAppearProgress();
        final boolean armed = isAviumInTopRightZone(mAviumGestureArmed, shift);
        if (orbAppear <= 0.002f && !armed) {
            dismissAviumFreeformOverlay(/* immediate= */ false);
            return;
        }
        mAviumGestureArmed = armed;
        if (armed) {
            mAviumLastArmedTimeMs = SystemClock.uptimeMillis();
        }

        AviumFreeformGestureOverlayView overlay = ensureAviumFreeformOverlay();
        if (overlay == null) {
            return;
        }
        if (!mAviumCardActive) {
            updateAviumOverlayWindowBounds();
        }

        final float proximity = computeAviumOrbProximity(overlay);

        AviumFreeformGestureOverlayView.State prevState = overlay.getState();
        overlay.updateGesture(orbAppear, proximity, armed);
        AviumFreeformGestureOverlayView.State nextState = overlay.getState();
        if (prevState != nextState) {
            if (nextState == AviumFreeformGestureOverlayView.State.ARMED) {
                playAviumFreeformHaptic(
                        VibrationEffect.Composition.PRIMITIVE_CLICK,
                        AVIUM_HAPTIC_ARM_SCALE,
                        AVIUM_HAPTIC_ARM_FALLBACK);
                updateAviumUnifiedCardTarget();
            } else if (prevState == AviumFreeformGestureOverlayView.State.HIDDEN
                    && nextState == AviumFreeformGestureOverlayView.State.APPROACHING) {
                playAviumFreeformHaptic(
                        VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                        AVIUM_HAPTIC_APPROACH_SCALE,
                        AVIUM_HAPTIC_TICK_FALLBACK);
            } else if (prevState == AviumFreeformGestureOverlayView.State.ARMED
                    && nextState == AviumFreeformGestureOverlayView.State.APPROACHING) {
                playAviumFreeformHaptic(
                        VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                        AVIUM_HAPTIC_DISARM_SCALE,
                        AVIUM_HAPTIC_TICK_FALLBACK);
                updateAviumUnifiedCardTarget();
            }
        }
    }

    private static volatile float sCachedAviumCornerRadiusPx = -1f;
    private static volatile int sCachedAviumCornerRadiusDensityDpi = -1;

    private float getAviumPinnedBufferCornerRadiusPx() {
        final int densityDpi = mContext != null
                ? mContext.getResources().getConfiguration().densityDpi : -1;
        if (densityDpi != -1 && sCachedAviumCornerRadiusDensityDpi == densityDpi
                && sCachedAviumCornerRadiusPx >= 0f) {
            return sCachedAviumCornerRadiusPx;
        }
        float radiusPx = -1f;
        if (mContext != null) {
            try {
                Resources popUpRes = mContext.getPackageManager()
                        .getResourcesForApplication("org.avium.popupview.res");
                int apexResId = popUpRes.getIdentifier(
                        "pinned_window_corner_radius", "dimen", "org.avium.popupview.res");
                if (apexResId != 0) {
                    radiusPx = popUpRes.getDimensionPixelSize(apexResId);
                }
            } catch (Exception ignored) {
                // Fall back to framework resource or dp constant below.
            }
        }
        if (radiusPx < 0f) {
            int resId = Resources.getSystem().getIdentifier(
                    "pinned_window_corner_radius", "dimen", "android");
            if (resId != 0) {
                radiusPx = Resources.getSystem().getDimensionPixelSize(resId);
            }
        }
        if (radiusPx < 0f) {
            float density = mContext != null
                    ? mContext.getResources().getDisplayMetrics().density : 1f;
            radiusPx = AVIUM_PINNED_BUFFER_CORNER_RADIUS_DP * density;
        }
        if (densityDpi != -1) {
            sCachedAviumCornerRadiusPx = radiusPx;
            sCachedAviumCornerRadiusDensityDpi = densityDpi;
        }
        return radiusPx;
    }

    private static float aviumSmoothstep(float edge0, float edge1, float x) {
        if (Math.abs(edge1 - edge0) < 1e-6f) {
            return x >= edge1 ? 1f : 0f;
        }
        float t = Math.max(0f, Math.min(1f, (x - edge0) / (edge1 - edge0)));
        return t * t * (3f - 2f * t);
    }

    private static float computeAviumDockRevealProgress(float blurT, float holdMorphT) {
        return Math.max(
                aviumSmoothstep(0f, 0.85f, blurT),
                Math.max(0f, Math.min(1f, holdMorphT)));
    }

    private void cancelAnyPreviousAviumBackdropExit() {
        if (sAviumActiveBackdropExitOwner != null) {
            AbsSwipeUpHandler<?, ?, ?> prev = sAviumActiveBackdropExitOwner.get();
            sAviumActiveBackdropExitOwner = null;
            if (prev != null && prev != this) {
                prev.finishOrCancelAviumBackdropExitImmediate();
            }
        }
    }

    private boolean isAviumBackdropExitStateValid(
            @Nullable QuickstepLauncher launcher, boolean toHome) {
        if (launcher == null || launcher.isDestroyed()) {
            return false;
        }
        StateManager<LauncherState, ?> stateManager = launcher.getStateManager();
        if (stateManager == null) {
            return false;
        }
        LauncherState expectedState = toHome ? LauncherState.NORMAL : LauncherState.OVERVIEW;
        LauncherState currentState = stateManager.getState();
        LauncherState targetState = stateManager.getTargetState();
        if (currentState == expectedState) {
            mAviumBackdropExitReachedExpectedState = true;
        }
        if (mHasEndedLauncherTransition || mAviumBackdropExitReachedExpectedState) {
            return currentState == expectedState
                    && (targetState == null || targetState == expectedState);
        }
        if (toHome) {
            boolean currentAllowed = currentState == LauncherState.NORMAL
                    || currentState == LauncherState.BACKGROUND_APP
                    || currentState == LauncherState.OVERVIEW;
            boolean targetAllowed = targetState == null
                    || targetState == LauncherState.NORMAL
                    || targetState == LauncherState.BACKGROUND_APP
                    || targetState == LauncherState.OVERVIEW;
            return currentAllowed && targetAllowed;
        }
        boolean currentAllowed = currentState == LauncherState.OVERVIEW
                || currentState == LauncherState.BACKGROUND_APP;
        boolean targetAllowed = targetState == null
                || targetState == LauncherState.OVERVIEW
                || targetState == LauncherState.BACKGROUND_APP;
        return currentAllowed && targetAllowed;
    }

    private void unregisterAviumBackdropExitStateListener() {
        if (mAviumBackdropExitStateListener != null
                && mAviumBackdropExitListenerLauncher != null) {
            StateManager<LauncherState, ?> stateManager =
                    mAviumBackdropExitListenerLauncher.getStateManager();
            if (stateManager != null) {
                stateManager.removeStateListener(mAviumBackdropExitStateListener);
            }
        }
        mAviumBackdropExitStateListener = null;
        mAviumBackdropExitListenerLauncher = null;
    }

    private void clearAviumWorkspaceBlurOnly(@Nullable QuickstepLauncher launcher) {
        if (launcher != null && !launcher.isDestroyed()) {
            DepthController<?, ?> depthController = launcher.getDepthController();
            if (depthController != null) {
                depthController.setWorkspaceBlurOverride(false);
            }
            List<View> blurTargets = launcher.getDepthBlurTargets();
            if (blurTargets != null) {
                for (View target : blurTargets) {
                    if (target != null) {
                        target.setRenderEffect(null);
                    }
                }
            }
        }
        mAviumDockEffectsActive = false;
        mAviumSavedWorkspaceSnapshot = false;
        mAviumRecentsTransformApplied = false;
        mAviumHasBaseRecentsTransform = false;
        mAviumLastAppliedBlurPx = -1f;
        mAviumReleaseStartDepth = -1f;
        mAviumCachedBlurEffect = null;
    }

    private void abortAviumBackdropExitDueToStateChange(@Nullable QuickstepLauncher launcher) {
        cancelAviumBackdropExitAnim();
        clearAviumWorkspaceBlurOnly(launcher);
    }

    private void finishOrCancelAviumBackdropExitImmediate() {
        boolean keepHome = mAviumBackdropExitToHome;
        QuickstepLauncher launcher = (mContainer instanceof QuickstepLauncher)
                ? (QuickstepLauncher) mContainer : null;
        if (!isAviumBackdropExitStateValid(launcher, keepHome)) {
            abortAviumBackdropExitDueToStateChange(launcher);
            return;
        }
        cancelAviumBackdropExitAnim();
        restoreAviumDockVisuals(/* keepHomeVisible= */ keepHome);
    }

    private void cancelAviumBackdropExitAnim() {
        unregisterAviumBackdropExitStateListener();
        if (mAviumBackdropExitAnim != null) {
            ValueAnimator anim = mAviumBackdropExitAnim;
            mAviumBackdropExitAnim = null;
            anim.cancel();
        }
        mAviumBackdropExitReachedExpectedState = false;
        if (sAviumActiveBackdropExitOwner != null && sAviumActiveBackdropExitOwner.get() == this) {
            sAviumActiveBackdropExitOwner = null;
        }
    }

    private void applyAviumEarlyBlurredBackdrop() {
        if (!(mContainer instanceof QuickstepLauncher)
                || isAviumFreeformGestureBlocked()
                || mAviumFreeformPullAnimating
                || mAviumFreeformCommitPending
                || mAviumFreeformLaunched) {
            return;
        }
        cancelAnyPreviousAviumBackdropExit();
        cancelAviumBackdropExitAnim();
        QuickstepLauncher launcher = (QuickstepLauncher) mContainer;
        Workspace<?> workspace = launcher.getWorkspace();
        Hotseat hotseat = launcher.getHotseat();
        DepthController<?, ?> depthController = launcher.getDepthController();

        if (!mAviumSavedWorkspaceSnapshot) {
            mAviumSavedWorkspaceSnapshot = true;
            if (depthController != null) {
                mAviumSavedDepth = depthController.stateDepth.getValue();
            }
            if (workspace != null) {
                mAviumSavedWorkspaceScale = workspace.getScaleX();
                mAviumSavedWorkspaceTransY = workspace.getTranslationY();
                mAviumSavedWorkspaceAlpha = workspace.getAlpha();
                mAviumSavedShortcutsAlpha = 0f;
                int savedPage = workspace.getCurrentPage();
                if (savedPage >= 0 && savedPage < workspace.getChildCount()) {
                    View savedChild = workspace.getChildAt(savedPage);
                    if (savedChild instanceof CellLayout) {
                        View savedShortcuts = ((CellLayout) savedChild).getShortcutsAndWidgets();
                        if (savedShortcuts != null) {
                            mAviumSavedShortcutsAlpha = savedShortcuts.getAlpha();
                        }
                    }
                }
                View pageIndicator = workspace.getPageIndicator();
                if (pageIndicator != null) {
                    mAviumSavedPageIndicatorAlpha = pageIndicator.getAlpha();
                }
            }
            if (hotseat != null) {
                mAviumSavedHotseatScale = hotseat.getScaleX();
                mAviumSavedHotseatTransY = hotseat.getTranslationY();
                mAviumSavedHotseatAlpha = hotseat.getAlpha();
                mAviumSavedHotseatVis = hotseat.getVisibility();
            }
        }
        mAviumDockEffectsActive = true;

        View scrimView = launcher.getScrimView();
        if (scrimView != null) {
            scrimView.setAlpha(0f);
        }
        if (workspace != null) {
            workspace.setScaleX(1f);
            workspace.setScaleY(1f);
            workspace.setTranslationY(0f);
            workspace.setAlpha(1f);
            int currentPage = workspace.getCurrentPage();
            int childCount = workspace.getChildCount();
            for (int i = 0; i < childCount; i++) {
                View child = workspace.getChildAt(i);
                if (child instanceof CellLayout) {
                    View shortcuts = ((CellLayout) child).getShortcutsAndWidgets();
                    if (shortcuts != null && i == currentPage) {
                        shortcuts.setAlpha(1f);
                    }
                }
            }
            View pageIndicator = workspace.getPageIndicator();
            if (pageIndicator != null) {
                pageIndicator.setAlpha(1f);
            }
        }
        if (hotseat != null && !isAviumTaskbarPresent()) {
            hotseat.setVisibility(View.VISIBLE);
            hotseat.setScaleX(1f);
            hotseat.setScaleY(1f);
            hotseat.setTranslationY(0f);
            hotseat.setAlpha(1f);
        }
        float density = mContext != null
                ? mContext.getResources().getDisplayMetrics().density : 1f;
        applyAviumWorkspaceBlur(launcher, AVIUM_DOCK_MAX_BLUR_DP * density);
    }

    private void startAviumBackdropExitAnim(boolean toHome) {
        startAviumBackdropExitAnim(toHome, 1f, 1f, mAviumSiblingFadeValue);
    }

    private void startAviumBackdropExitAnim(
            boolean toHome, float startRevealT, float startBlurT, float startSiblingFadeT) {
        cancelAnyPreviousAviumBackdropExit();
        cancelAviumBackdropExitAnim();
        if (!mAviumDockEffectsActive || !(mContainer instanceof QuickstepLauncher)) {
            restoreAviumDockVisuals(/* keepHomeVisible= */ toHome);
            return;
        }
        final QuickstepLauncher launcher = (QuickstepLauncher) mContainer;
        mAviumBackdropExitReachedExpectedState = false;
        if (!isAviumBackdropExitStateValid(launcher, toHome)) {
            clearAviumWorkspaceBlurOnly(launcher);
            return;
        }
        final DepthController<?, ?> depthController = launcher.getDepthController();
        final float startDepth = depthController != null
                ? depthController.stateDepth.getValue() : mAviumSavedDepth;
        final float density = mContext != null
                ? mContext.getResources().getDisplayMetrics().density : 1f;
        final float startBlurPx = mAviumLastAppliedBlurPx >= 0f
                ? mAviumLastAppliedBlurPx : (AVIUM_DOCK_MAX_BLUR_DP * density);
        final float clampedStartReveal = Math.max(0f, Math.min(1f, startRevealT));
        final float clampedStartBlur = Math.max(0f, Math.min(1f, startBlurT));
        final float clampedStartSiblingFade = Math.max(0f, Math.min(1f, startSiblingFadeT));

        mAviumBackdropExitToHome = toHome;
        mAviumBackdropExitRevealT = clampedStartReveal;
        mAviumBackdropExitBlurT = clampedStartBlur;
        mAviumBackdropExitSiblingFadeT = clampedStartSiblingFade;
        mAviumBackdropExitDepth = startDepth;
        mAviumBackdropExitBlurPx = startBlurPx;

        final LauncherState expectedState = toHome ? LauncherState.NORMAL : LauncherState.OVERVIEW;
        StateManager<LauncherState, ?> stateManager = launcher.getStateManager();
        if (stateManager != null) {
            mAviumBackdropExitListenerLauncher = launcher;
            mAviumBackdropExitStateListener = new StateManager.StateListener<LauncherState>() {
                @Override
                public void onStateTransitionStart(LauncherState toState) {
                    if (toState == expectedState) {
                        mAviumBackdropExitReachedExpectedState = true;
                        return;
                    }
                    if (!isAviumBackdropExitStateValid(launcher, toHome)) {
                        abortAviumBackdropExitDueToStateChange(launcher);
                    }
                }

                @Override
                public void onStateTransitionComplete(LauncherState finalState) {
                    if (finalState == expectedState) {
                        mAviumBackdropExitReachedExpectedState = true;
                        return;
                    }
                    if (!isAviumBackdropExitStateValid(launcher, toHome)) {
                        abortAviumBackdropExitDueToStateChange(launcher);
                    }
                }
            };
            stateManager.addStateListener(mAviumBackdropExitStateListener);
        }

        ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        long exitDuration = toHome
                ? 190L
                : Math.max(120L, Math.round(280L * Math.max(0.25f, clampedStartReveal)));
        anim.setDuration(exitDuration);
        anim.setInterpolator(toHome
                ? AVIUM_PULL_INTERPOLATOR
                : AVIUM_RECENTS_CROSSFADE_INTERPOLATOR);
        anim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            if (toHome) {
                mAviumBackdropExitDepth = Utilities.mapRange(t, startDepth, 0f);
                mAviumBackdropExitBlurPx = Utilities.mapRange(t, startBlurPx, 0f);
            } else {
                mAviumBackdropExitRevealT = clampedStartReveal * (1f - t);
                mAviumBackdropExitBlurT = clampedStartBlur * (1f - t);
                mAviumBackdropExitSiblingFadeT = clampedStartSiblingFade * (1f - t);
            }
            reapplyAviumBackdropExitFrame();
        });
        anim.addListener(new AnimatorListenerAdapter() {
            private boolean mAnimCanceled = false;

            @Override
            public void onAnimationCancel(Animator animation) {
                mAnimCanceled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (mAviumBackdropExitAnim == animation) {
                    mAviumBackdropExitAnim = null;
                }
                unregisterAviumBackdropExitStateListener();
                if (sAviumActiveBackdropExitOwner != null
                        && sAviumActiveBackdropExitOwner.get() == AbsSwipeUpHandler.this) {
                    sAviumActiveBackdropExitOwner = null;
                }
                if (!mAnimCanceled) {
                    if (isAviumBackdropExitStateValid(launcher, toHome)) {
                        restoreAviumDockVisuals(/* keepHomeVisible= */ toHome);
                    } else {
                        clearAviumWorkspaceBlurOnly(launcher);
                    }
                }
                mAviumBackdropExitReachedExpectedState = false;
            }
        });
        mAviumBackdropExitAnim = anim;
        sAviumActiveBackdropExitOwner = new WeakReference<>(this);
        reapplyAviumBackdropExitFrame();
        if (mAviumBackdropExitAnim == anim) {
            anim.start();
        }
    }

    private void reapplyAviumBackdropExitFrame() {
        if (!mAviumDockEffectsActive || !(mContainer instanceof QuickstepLauncher)) {
            return;
        }
        QuickstepLauncher launcher = (QuickstepLauncher) mContainer;
        if (!isAviumBackdropExitStateValid(launcher, mAviumBackdropExitToHome)) {
            abortAviumBackdropExitDueToStateChange(launcher);
            return;
        }
        if (mAviumBackdropExitToHome) {
            DepthController<?, ?> depthController = launcher.getDepthController();
            if (depthController != null) {
                depthController.stateDepth.setValue(mAviumBackdropExitDepth);
            }
            Workspace<?> workspace = launcher.getWorkspace();
            if (workspace != null) {
                workspace.setScaleX(1f);
                workspace.setScaleY(1f);
                workspace.setTranslationY(0f);
                workspace.setAlpha(1f);
                int currentPage = workspace.getCurrentPage();
                int childCount = workspace.getChildCount();
                for (int i = 0; i < childCount; i++) {
                    View child = workspace.getChildAt(i);
                    if (child instanceof CellLayout) {
                        View shortcuts = ((CellLayout) child).getShortcutsAndWidgets();
                        if (shortcuts != null && i == currentPage) {
                            shortcuts.setAlpha(1f);
                        }
                    }
                }
                View pageIndicator = workspace.getPageIndicator();
                if (pageIndicator != null) {
                    pageIndicator.setAlpha(1f);
                }
            }
            Hotseat hotseat = launcher.getHotseat();
            if (hotseat != null && !isAviumTaskbarPresent()) {
                hotseat.setVisibility(View.VISIBLE);
                hotseat.setScaleX(1f);
                hotseat.setScaleY(1f);
                hotseat.setTranslationY(0f);
                hotseat.setAlpha(1f);
            }
            applyAviumWorkspaceBlur(launcher, mAviumBackdropExitBlurPx);
        } else {
            applyAviumDockVisuals(
                    mAviumBackdropExitRevealT,
                    mAviumBackdropExitBlurT,
                    mAviumBackdropExitSiblingFadeT,
                    /* releaseMode= */ false);
        }
    }

    private void applyAviumDockVisuals(
            float dockRevealT, float blurStrengthT, float recentsFadeT, boolean releaseMode) {
        if (!(mContainer instanceof QuickstepLauncher)) {
            updateAviumOtherTaskViewsAlpha(Math.max(0f, 1f - recentsFadeT));
            return;
        }
        if (!mAviumSavedWorkspaceSnapshot) {
            cancelAnyPreviousAviumBackdropExit();
        }
        QuickstepLauncher launcher = (QuickstepLauncher) mContainer;
        Workspace<?> workspace = launcher.getWorkspace();
        Hotseat hotseat = launcher.getHotseat();
        DepthController<?, ?> depthController = launcher.getDepthController();

        if (!mAviumSavedWorkspaceSnapshot) {
            mAviumSavedWorkspaceSnapshot = true;
            if (depthController != null) {
                mAviumSavedDepth = depthController.stateDepth.getValue();
            }
            if (workspace != null) {
                mAviumSavedWorkspaceScale = workspace.getScaleX();
                mAviumSavedWorkspaceTransY = workspace.getTranslationY();
                mAviumSavedWorkspaceAlpha = workspace.getAlpha();
                mAviumSavedShortcutsAlpha = 0f;
                int savedPage = workspace.getCurrentPage();
                if (savedPage >= 0 && savedPage < workspace.getChildCount()) {
                    View savedChild = workspace.getChildAt(savedPage);
                    if (savedChild instanceof CellLayout) {
                        View savedShortcuts = ((CellLayout) savedChild).getShortcutsAndWidgets();
                        if (savedShortcuts != null) {
                            mAviumSavedShortcutsAlpha = savedShortcuts.getAlpha();
                        }
                    }
                }
                View pageIndicator = workspace.getPageIndicator();
                if (pageIndicator != null) {
                    mAviumSavedPageIndicatorAlpha = pageIndicator.getAlpha();
                }
            }
            if (hotseat != null) {
                mAviumSavedHotseatScale = hotseat.getScaleX();
                mAviumSavedHotseatTransY = hotseat.getTranslationY();
                mAviumSavedHotseatAlpha = hotseat.getAlpha();
                mAviumSavedHotseatVis = hotseat.getVisibility();
            }
            View snapScrimView = launcher.getScrimView();
            mAviumSavedScrimAlpha = snapScrimView != null ? snapScrimView.getAlpha() : 1f;
            View snapActionsView = launcher.getActionsView();
            mAviumSavedActionsAlpha = snapActionsView != null ? snapActionsView.getAlpha() : 1f;
            View snapClearAll = mRecentsView != null ? mRecentsView.getClearAllButton() : null;
            mAviumSavedClearAllAlpha = snapClearAll != null ? snapClearAll.getAlpha() : 1f;
        }
        mAviumDockEffectsActive = true;

        float chromeAlpha = Math.max(0f, 1f - recentsFadeT);
        float revealFade = Math.max(0f, 1f - dockRevealT);
        float scrimAlpha = releaseMode
                ? chromeAlpha
                : Math.min(chromeAlpha, mAviumSavedScrimAlpha * revealFade);
        float fadeCurve = (!releaseMode && mAviumGestureEnded && recentsFadeT <= 0.01f)
                ? aviumSmoothstep(0f, 0.72f, revealFade)
                : revealFade;
        float actionsAlpha = releaseMode
                ? chromeAlpha
                : Math.min(chromeAlpha, mAviumSavedActionsAlpha * fadeCurve);
        float clearAllAlpha = releaseMode
                ? chromeAlpha
                : Math.min(chromeAlpha, mAviumSavedClearAllAlpha * fadeCurve);
        if (mRecentsView != null) {
            if (mAviumCardActive || mAviumFreeformPullAnimating || mAviumSyncReturnActive) {
                mRecentsView.setRunningTaskHidden(true);
            }
            mRecentsView.setAlpha(releaseMode ? chromeAlpha : 1f);
            View clearAll = mRecentsView.getClearAllButton();
            if (clearAll != null) {
                clearAll.setAlpha(clearAllAlpha);
            }
        }
        updateAviumOtherTaskViewsStyle(recentsFadeT);
        View actionsView = launcher.getActionsView();
        if (actionsView != null) {
            actionsView.setAlpha(actionsAlpha);
        }
        View scrimView = launcher.getScrimView();
        if (scrimView != null) {
            scrimView.setAlpha(scrimAlpha);
        }

        if (workspace != null) {
            float wsScale = Utilities.mapRange(dockRevealT, mAviumSavedWorkspaceScale, 1f);
            float wsTransY = Utilities.mapRange(dockRevealT, mAviumSavedWorkspaceTransY, 0f);
            float wsAlpha = Utilities.mapRange(dockRevealT, mAviumSavedWorkspaceAlpha, 1f);
            workspace.setScaleX(wsScale);
            workspace.setScaleY(wsScale);
            workspace.setTranslationY(wsTransY);
            workspace.setAlpha(wsAlpha);
            int currentPage = workspace.getCurrentPage();
            int childCount = workspace.getChildCount();
            for (int i = 0; i < childCount; i++) {
                View child = workspace.getChildAt(i);
                if (child instanceof CellLayout) {
                    View shortcuts = ((CellLayout) child).getShortcutsAndWidgets();
                    if (shortcuts != null && i == currentPage) {
                        shortcuts.setAlpha(Utilities.mapRange(
                                dockRevealT, mAviumSavedShortcutsAlpha, 1f));
                    }
                }
            }
            View pageIndicator = workspace.getPageIndicator();
            if (pageIndicator != null) {
                pageIndicator.setAlpha(
                        Utilities.mapRange(dockRevealT, mAviumSavedPageIndicatorAlpha, 1f));
            }
        }
        if (hotseat != null && !isAviumTaskbarPresent()) {
            float hsScale = Utilities.mapRange(dockRevealT, mAviumSavedHotseatScale, 1f);
            float hsTransY = Utilities.mapRange(dockRevealT, mAviumSavedHotseatTransY, 0f);
            float hsAlpha = Utilities.mapRange(dockRevealT, mAviumSavedHotseatAlpha, 1f);
            hotseat.setVisibility(hsAlpha > 0.01f ? View.VISIBLE : mAviumSavedHotseatVis);
            hotseat.setScaleX(hsScale);
            hotseat.setScaleY(hsScale);
            hotseat.setTranslationY(hsTransY);
            hotseat.setAlpha(hsAlpha);
        }

        if (depthController != null) {
            // Prevent LauncherDepthController from wiping out or replacing our CLAMP RenderEffect
            // with null/DECAL on the same or subsequent frame.
            depthController.setWorkspaceBlurOverride(true);
            float targetDepth;
            if (releaseMode) {
                float startDepth = mAviumReleaseStartDepth >= 0f
                        ? mAviumReleaseStartDepth : AVIUM_DOCK_WALLPAPER_DEPTH;
                float clampedBlur = Math.max(0f, Math.min(1f, blurStrengthT));
                float denom = Math.max(0.001f, mAviumBlurValue > 0.001f ? mAviumBlurValue : 1f);
                float frac = Math.max(0f, Math.min(1f, clampedBlur / denom));
                targetDepth = startDepth * frac;
            } else {
                targetDepth = Utilities.mapRange(
                        Math.max(0f, Math.min(1f, blurStrengthT)),
                        mAviumSavedDepth,
                        AVIUM_DOCK_WALLPAPER_DEPTH);
            }
            depthController.stateDepth.setValue(targetDepth);
        }

        float density = mContext != null
                ? mContext.getResources().getDisplayMetrics().density : 1f;
        float effectiveBlurFactor = Math.max(0f, Math.min(1f, blurStrengthT));
        float targetBlurPx = AVIUM_DOCK_MAX_BLUR_DP * density * effectiveBlurFactor;
        applyAviumWorkspaceBlur(launcher, targetBlurPx);
    }

    private void applyAviumWorkspaceBlur(@NonNull QuickstepLauncher launcher, float blurPx) {
        DepthController<?, ?> depthController = launcher.getDepthController();
        if (depthController != null && blurPx > 0.5f) {
            depthController.setWorkspaceBlurOverride(true);
        }
        List<View> blurTargets = launcher.getDepthBlurTargets();
        if (blurTargets == null || blurTargets.isEmpty()) {
            return;
        }
        if (blurPx <= 0.5f) {
            mAviumCachedBlurEffect = null;
            if (mAviumLastAppliedBlurPx != 0f) {
                for (View target : blurTargets) {
                    if (target != null) {
                        target.setRenderEffect(null);
                    }
                }
                mAviumLastAppliedBlurPx = 0f;
            }
            return;
        }
        float quantized = Math.round(blurPx * 2.0f) * 0.5f;
        if (quantized < 1.0f) {
            quantized = 1.0f;
        }
        if (mAviumCachedBlurEffect != null
                && mAviumLastAppliedBlurPx > 0.5f
                && Math.abs(quantized - mAviumLastAppliedBlurPx) < 0.5f) {
            return;
        }
        mAviumCachedBlurEffect = RenderEffect.createBlurEffect(
                quantized, quantized, Shader.TileMode.CLAMP);
        mAviumLastAppliedBlurPx = quantized;
        for (View target : blurTargets) {
            if (target != null) {
                target.setRenderEffect(mAviumCachedBlurEffect);
            }
        }
    }

    private void finishAviumReleaseBlur() {
        if (!(mContainer instanceof QuickstepLauncher)) {
            return;
        }
        QuickstepLauncher launcher = (QuickstepLauncher) mContainer;
        DepthController<?, ?> depthController = launcher.getDepthController();
        if (depthController != null) {
            depthController.setWorkspaceBlurOverride(false);
            depthController.stateDepth.setValue(0f);
        }
        mAviumReleaseStartDepth = -1f;
        mAviumBlurValue = 0f;
        applyAviumWorkspaceBlur(launcher, 0f);
    }

    private void restoreAviumDockVisuals(boolean keepHomeVisible) {
        cancelAviumBackdropExitAnim();
        if (!mAviumDockEffectsActive
                && !mAviumSavedWorkspaceSnapshot
                && !mAviumRecentsTransformApplied
                && mAviumLastAppliedBlurPx < 0f) {
            return;
        }
        mAviumDockEffectsActive = false;
        final boolean isGoingHome = keepHomeVisible
                || (mGestureState != null && mGestureState.getEndTarget() == HOME);
        if (mRecentsView != null) {
            mRecentsView.setTranslationX(0f);
            mRecentsView.setTranslationY(0f);
            if (mAviumRecentsTransformApplied) {
                if (!isGoingHome && !mAviumFreeformLaunched && mAviumHasBaseRecentsTransform) {
                    mRecentsView.setScaleX(mAviumBaseRecentsScale);
                    mRecentsView.setScaleY(mAviumBaseRecentsScale);
                } else if (isGoingHome || mAviumFreeformLaunched) {
                    mRecentsView.setScaleX(1f);
                    mRecentsView.setScaleY(1f);
                }
                mAviumRecentsTransformApplied = false;
            }
            mRecentsView.setAlpha(
                    (mAviumFreeformLaunched && mContainer instanceof QuickstepLauncher)
                            ? 0f : 1f);
            View clearAll = mRecentsView.getClearAllButton();
            if (clearAll != null) {
                clearAll.setAlpha((isGoingHome || !mAviumSavedWorkspaceSnapshot)
                        ? 1f : mAviumSavedClearAllAlpha);
            }
            updateAviumOtherTaskViewsStyle(0f);
        }
        mAviumHasBaseRecentsTransform = false;
        if (mContainer instanceof QuickstepLauncher) {
            QuickstepLauncher launcher = (QuickstepLauncher) mContainer;
            if (launcher.isDestroyed()) {
                mAviumSavedWorkspaceSnapshot = false;
                mAviumLastAppliedBlurPx = -1f;
                mAviumCachedBlurEffect = null;
                return;
            }
            List<View> blurTargets = launcher.getDepthBlurTargets();
            if (blurTargets != null) {
                for (View target : blurTargets) {
                    if (target != null) {
                        target.setRenderEffect(null);
                    }
                }
            }
            View actionsView = launcher.getActionsView();
            if (actionsView != null) {
                actionsView.setAlpha((isGoingHome || !mAviumSavedWorkspaceSnapshot)
                        ? 1f : mAviumSavedActionsAlpha);
            }
            View scrimView = launcher.getScrimView();
            if (scrimView != null) {
                scrimView.setAlpha((isGoingHome || !mAviumSavedWorkspaceSnapshot)
                        ? 1f : mAviumSavedScrimAlpha);
            }
            Workspace<?> workspace = launcher.getWorkspace();
            Hotseat hotseat = launcher.getHotseat();
            DepthController<?, ?> depthController = launcher.getDepthController();
            if (mAviumSavedWorkspaceSnapshot) {
                if (workspace != null) {
                    workspace.setScaleX(isGoingHome ? 1f : mAviumSavedWorkspaceScale);
                    workspace.setScaleY(isGoingHome ? 1f : mAviumSavedWorkspaceScale);
                    workspace.setTranslationY(isGoingHome ? 0f : mAviumSavedWorkspaceTransY);
                    workspace.setAlpha(isGoingHome ? 1f : mAviumSavedWorkspaceAlpha);
                    int currentPage = workspace.getCurrentPage();
                    int childCount = workspace.getChildCount();
                    for (int i = 0; i < childCount; i++) {
                        View child = workspace.getChildAt(i);
                        if (child instanceof CellLayout) {
                            View shortcuts = ((CellLayout) child).getShortcutsAndWidgets();
                            if (shortcuts != null && i == currentPage) {
                                shortcuts.setAlpha(isGoingHome ? 1f : mAviumSavedShortcutsAlpha);
                            }
                        }
                    }
                    View pageIndicator = workspace.getPageIndicator();
                    if (pageIndicator != null) {
                        pageIndicator.setAlpha(
                                isGoingHome ? 1f : mAviumSavedPageIndicatorAlpha);
                    }
                }
                if (hotseat != null && !isAviumTaskbarPresent()) {
                    hotseat.setVisibility(isGoingHome ? View.VISIBLE : mAviumSavedHotseatVis);
                    hotseat.setScaleX(isGoingHome ? 1f : mAviumSavedHotseatScale);
                    hotseat.setScaleY(isGoingHome ? 1f : mAviumSavedHotseatScale);
                    hotseat.setTranslationY(isGoingHome ? 0f : mAviumSavedHotseatTransY);
                    hotseat.setAlpha(isGoingHome ? 1f : mAviumSavedHotseatAlpha);
                }
                if (depthController != null) {
                    depthController.setWorkspaceBlurOverride(false);
                    depthController.stateDepth.setValue(isGoingHome ? 0f : mAviumSavedDepth);
                }
            } else {
                if (depthController != null) {
                    depthController.setWorkspaceBlurOverride(false);
                }
            }
        }
        mAviumSavedWorkspaceSnapshot = false;
        mAviumLastAppliedBlurPx = -1f;
        mAviumReleaseStartDepth = -1f;
        mAviumCachedBlurEffect = null;
    }

    private void updateAviumOtherTaskViewsStyle(float fadeOutT) {
        if (mRecentsView == null) {
            return;
        }
        float clampedFade = Math.max(0f, Math.min(1f, fadeOutT));
        float easedAlphaFade = aviumSmoothstep(0f, 1f, clampedFade);
        float targetAlpha = 1f - easedAlphaFade;
        mAviumOtherTaskViewsDimmed = clampedFade > 0.01f;
        float density = mContext != null
                ? mContext.getResources().getDisplayMetrics().density : 1f;
        float recentsScale = Math.max(0.25f, mRecentsView.getScaleX());
        float pushOffsetPx = (140f * density / recentsScale) * clampedFade;
        float cardScale = Utilities.mapRange(clampedFade, 1f, 0.92f);
        TaskView runningTaskView = mRecentsView.getRunningTaskView();
        int runningIdx = mRecentsView.getRunningTaskIndex();
        int count = mRecentsView.getTaskViewCount();
        for (int i = 0; i < count; i++) {
            TaskView tv = mRecentsView.getTaskViewAt(i);
            if (tv == null || tv == runningTaskView) {
                continue;
            }
            tv.animate().cancel();
            tv.setAlpha(targetAlpha);
            tv.setScaleX(cardScale);
            tv.setScaleY(cardScale);
            float dir = (runningIdx >= 0 && i > runningIdx) ? 1f : -1f;
            tv.setTranslationX(dir * pushOffsetPx);
        }
    }

    private void updateAviumOtherTaskViewsAlpha(float targetAlpha) {
        updateAviumOtherTaskViewsStyle(1f - Math.max(0f, Math.min(1f, targetAlpha)));
    }

    private boolean computeAviumRunningWindowBounds(
            @NonNull RectF outWindowRect, @NonNull float[] outCornerRadius) {
        if (mRecentsAnimationTargets == null
                || mRemoteTargetHandles == null
                || mRemoteTargetHandles.length == 0
                || mDp == null) {
            return false;
        }
        TaskViewSimulator tvs = mRemoteTargetHandles[0].getTaskViewSimulator();
        RectF cropRect = tvs.getCurrentCropRect();
        if (cropRect.isEmpty()) {
            return false;
        }
        outWindowRect.set(cropRect);
        Matrix currentMatrix = tvs.getCurrentMatrix();
        currentMatrix.mapRect(outWindowRect);

        mAviumHomeToWindowMatrix.reset();
        tvs.applyWindowToHomeRotation(mAviumHomeToWindowMatrix);
        if (mAviumHomeToWindowMatrix.invert(mAviumWindowToHomeMatrix)) {
            mAviumWindowToHomeMatrix.mapRect(outWindowRect);
        }
        outCornerRadius[0] = currentMatrix.mapRadius(tvs.getCurrentCornerRadius());
        return !outWindowRect.isEmpty();
    }

    private void updateAviumOverlayWindowBounds() {
        if (mAviumFreeformOverlay == null) {
            return;
        }
        if (computeAviumRunningWindowBounds(mAviumTempWindowRect, mAviumTempCornerRadius)) {
            mAviumFreeformOverlay.updateWindowBounds(
                    mAviumTempWindowRect, mAviumTempCornerRadius[0]);
        }
    }

    private void playAviumFreeformHaptic(
            int primitiveId, float primitiveScale, VibrationEffect fallbackEffect) {
        if (mContext == null) {
            return;
        }
        VibratorWrapper.INSTANCE.get(mContext)
                .vibrate(primitiveId, primitiveScale, fallbackEffect);
    }

    @Nullable
    private AviumFreeformGestureOverlayView ensureAviumFreeformOverlay() {
        if (mContainer == null) {
            return null;
        }
        View dragLayerView = mContainer.getDragLayer();
        if (!(dragLayerView instanceof BaseDragLayer<?>)) {
            return null;
        }
        BaseDragLayer<?> dragLayer = (BaseDragLayer<?>) dragLayerView;
        if (mAviumFreeformOverlay == null) {
            mAviumFreeformOverlay = new AviumFreeformGestureOverlayView(dragLayer.getContext());
            mAviumFreeformOverlay.setOnHoldMorphUpdateListener(() -> {
                if (!mAviumFreeformPullAnimating && !mAviumGestureEnded && mAviumCardActive) {
                    updateAviumUnifiedCardTarget();
                    float blurT = mAviumBlurValue;
                    float holdMorphT = mAviumFreeformOverlay != null
                            ? mAviumFreeformOverlay.getHoldMorphProgress() : 0f;
                    float dockRevealT = computeAviumDockRevealProgress(blurT, holdMorphT);
                    applyAviumDockVisuals(
                            dockRevealT, blurT, mAviumSiblingFadeValue, /* releaseMode= */ false);
                }
            });
        }
        mAviumFreeformOverlay.setTabletLandscapeApp(isAviumTabletLandscapeApp());
        mAviumFreeformOverlay.attachTo(dragLayer);
        return mAviumFreeformOverlay;
    }

    private void dismissAviumFreeformOverlay(boolean immediate) {
        cancelAviumHoldSpeedRecheck();
        mAviumGestureArmed = false;
        if (immediate) {
            mAviumHomeStartWindowRect.setEmpty();
            mAviumSmallWindowInitialized = false;
            mAviumFreeformCommitPending = false;
            mAviumFreeformPullAnimating = false;
            mAviumFreeformFinishToHome = false;
            clearAviumUnifiedCard();
            restoreAviumDockVisuals(/* keepHomeVisible= */ mAviumFreeformLaunched);
        } else if (mAviumCardActive) {
            updateAviumUnifiedCardTarget();
        }
        if (immediate || !mAviumCardActive) {
            setAviumOtherTaskViewsDimmed(false, immediate);
        }
        if (mAviumFreeformOverlay != null) {
            mAviumFreeformOverlay.dismiss(immediate);
            if (immediate) {
                mAviumFreeformOverlay = null;
            }
        }
        if (immediate && mContainer != null) {
            View dragLayerView = mContainer.getDragLayer();
            if (dragLayerView instanceof BaseDragLayer<?>) {
                AviumFreeformGestureOverlayView.removeAllFrom((BaseDragLayer<?>) dragLayerView);
            }
        }
    }

    private void dismissAviumOverlayPreserveBackdropExit() {
        if (mAviumSyncReturnActive
                && !mAnimationCanceled
                && (mAviumSyncReturnCurDockRevealT > 0.02f
                        || mAviumSyncReturnCurRecentsFadeT > 0.02f)
                && mGestureState != null
                && mGestureState.getEndTarget() == RECENTS) {
            float remReveal = mAviumSyncReturnCurDockRevealT;
            float remBlur = mAviumSyncReturnCurBlurT;
            float remSiblingFade = mAviumSyncReturnCurRecentsFadeT;
            clearAviumUnifiedCard();
            startAviumBackdropExitAnim(/* toHome= */ false, remReveal, remBlur, remSiblingFade);
        }
        if (!mAviumFreeformLaunched
                && mAviumBackdropExitAnim != null
                && mAviumBackdropExitAnim.isRunning()
                && !mAnimationCanceled) {
            cancelAviumHoldSpeedRecheck();
            mAviumGestureArmed = false;
            mAviumHomeStartWindowRect.setEmpty();
            mAviumSmallWindowInitialized = false;
            mAviumFreeformCommitPending = false;
            mAviumFreeformPullAnimating = false;
            mAviumFreeformFinishToHome = false;
            clearAviumUnifiedCard();
            if (mAviumFreeformOverlay != null) {
                mAviumFreeformOverlay.dismiss(/* immediate= */ true);
                mAviumFreeformOverlay = null;
            }
            if (mContainer != null) {
                View dragLayerView = mContainer.getDragLayer();
                if (dragLayerView instanceof BaseDragLayer<?>) {
                    AviumFreeformGestureOverlayView.removeAllFrom(
                            (BaseDragLayer<?>) dragLayerView);
                }
            }
            return;
        }
        dismissAviumFreeformOverlay(/* immediate= */ true);
    }

    private void setAviumOtherTaskViewsDimmed(boolean dimmed, boolean immediate) {
        if (mAviumOtherTaskViewsDimmed == dimmed && !immediate) {
            return;
        }
        mAviumOtherTaskViewsDimmed = dimmed;
        if (mRecentsView == null) {
            return;
        }
        TaskView runningTaskView = mRecentsView.getRunningTaskView();
        int count = mRecentsView.getTaskViewCount();
        float targetAlpha = dimmed ? 0f : 1f;
        for (int i = 0; i < count; i++) {
            TaskView tv = mRecentsView.getTaskViewAt(i);
            if (tv == null || tv == runningTaskView) {
                continue;
            }
            tv.animate().cancel();
            if (immediate) {
                tv.setAlpha(targetAlpha);
                if (!dimmed) {
                    tv.setTranslationX(0f);
                    tv.setScaleX(1f);
                    tv.setScaleY(1f);
                }
            } else {
                tv.animate()
                        .alpha(targetAlpha)
                        .translationX(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(AVIUM_TASK_DIM_DURATION_MS)
                        .setInterpolator(EMPHASIZED)
                        .start();
            }
        }
    }

    private void updateLauncherTransitionProgress() {
        if (mLauncherTransitionController == null
                || !canCreateNewOrUpdateExistingLauncherTransitionController()
                || mAviumFreeformPullAnimating
                || mAviumFreeformCommitPending
                || mAviumFreeformLaunched) {
            return;
        }
        mLauncherTransitionController.setProgress(
                // Immediately finish the grid transition
                isKeyboardTaskFocusPending()
                        ? 1f : Math.max(getCurrentShiftValue(), getScaleProgressDueToScroll()),
                mDragLengthFactor);
        captureAviumBaseRecentsTransform();
        if (mContainer instanceof QuickstepLauncher) {
            if (!mAviumGestureEnded) {
                if (mAviumCardActive) {
                    float blurT = mAviumBlurValue;
                    float holdMorphT = mAviumFreeformOverlay != null
                            ? mAviumFreeformOverlay.getHoldMorphProgress() : 0f;
                    float dockRevealT = computeAviumDockRevealProgress(blurT, holdMorphT);
                    applyAviumDockVisuals(
                            dockRevealT, blurT, mAviumSiblingFadeValue, /* releaseMode= */ false);
                }
            } else if (mAviumDockEffectsActive
                    && !mAviumFreeformPullAnimating
                    && !mAviumFreeformCommitPending
                    && !mAviumFreeformLaunched) {
                if (mAviumSyncReturnActive) {
                    applyAviumDockVisuals(
                            mAviumSyncReturnCurDockRevealT,
                            mAviumSyncReturnCurBlurT,
                            mAviumSyncReturnCurRecentsFadeT,
                            /* releaseMode= */ false);
                } else if (mAviumBackdropExitAnim != null) {
                    reapplyAviumBackdropExitFrame();
                } else if (mGestureState != null && mGestureState.getEndTarget() == LAST_TASK) {
                    applyAviumEarlyBlurredBackdrop();
                }
            }
        }
        if (mAviumCardActive || mAviumSyncReturnActive) {
            syncAviumRecentsTransformToCard();
        }
    }

    /**
     * @param windowProgress 0 == app, 1 == overview
     */
    private void updateSysUiFlags(float windowProgress) {
        if (mRecentsAnimationController != null && mRecentsView != null) {
            TaskView runningTask = mRecentsView.getRunningTaskView();
            TaskView centermostTask = mRecentsView.getTaskViewNearestToCenterOfScreen();
            int centermostTaskFlags = centermostTask == null ? 0
                    : centermostTask.getSysUiStatusNavFlags();
            boolean swipeUpThresholdPassed = windowProgress > 1 - UPDATE_SYSUI_FLAGS_THRESHOLD;
            boolean quickswitchThresholdPassed = centermostTask != runningTask;

            // We will handle the sysui flags based on the centermost task view.
            mRecentsAnimationController.setUseLauncherSystemBarFlags(swipeUpThresholdPassed
                    ||  (quickswitchThresholdPassed && centermostTaskFlags != 0));
            // Provide a hint to WM the direction that we will be settling in case the animation
            // needs to be canceled
            mRecentsAnimationController.setWillFinishToHome(
                    swipeUpThresholdPassed && getHomeTarget() == HOME);

            if (mContainer == null) return;
            if (swipeUpThresholdPassed) {
                mContainer.getSystemUiController().updateUiState(UI_STATE_FULLSCREEN_TASK, 0);
            } else {
                mContainer.getSystemUiController().updateUiState(
                        UI_STATE_FULLSCREEN_TASK, centermostTaskFlags);
            }
        }
        updateOverviewGestureProgress(windowProgress);
    }

    @Override
    public void onRecentsAnimationStart(RecentsAnimationController controller,
            RecentsAnimationTargets targets, @Nullable TransitionInfo transitionInfo) {
        super.onRecentsAnimationStart(controller, targets, transitionInfo);
        boolean forDesktop;
            GroupedTaskInfo groupedTaskInfo;
            if (mGestureState.getRunningTask() != null
                    && (groupedTaskInfo =
                    mGestureState.getRunningTask().getPlaceholderGroupedTaskInfo(
                            /* splitTaskIds = */ null)) != null) {
                forDesktop = groupedTaskInfo.isBaseType(GroupedTaskInfo.TYPE_DESK);
            } else {
                forDesktop = false;
            }

        if (forDesktop) {
            mRemoteTargetHandles = mTargetGluer.assignTargetsForDesktop(targets, transitionInfo);
        } else {
            int untrimmedAppCount = mRemoteTargetHandles.length;
            mRemoteTargetHandles = mTargetGluer.assignTargetsForSplitScreen(targets);
            if (mRemoteTargetHandles.length < untrimmedAppCount && mIsSwipeForSplit) {
                updateIsGestureForSplit(mRemoteTargetHandles.length);
                setupRecentsViewUi();
            }
        }
        mRecentsAnimationController = controller;
        mRecentsAnimationTargets = targets;
        mSwipePipToHomeReleaseCheck = new SurfaceReleaseCheck();
        mSwipePipToHomeReleaseCheck.setCanRelease(true);
        mRecentsAnimationTargets.addReleaseCheck(mSwipePipToHomeReleaseCheck);
        mHandOffAnimationToHome =
                targets.extras.getBoolean(KEY_EXTRA_SHELL_CAN_HAND_OFF_ANIMATION, false);

        // Only initialize the device profile, if it has not been initialized before, as in some
        // configurations targets.homeContentInsets may not be correct.
        if (mContainer == null) {
            // orientation state is independent of which remote target handle we use since both
            // should be pointing to the same one. Just choose index 0 for now since that works for
            // both split and non-split
            RecentsOrientedState orientationState = mRemoteTargetHandles[0].getTaskViewSimulator()
                    .getOrientationState();
            DeviceProfile dp = orientationState.getLauncherDeviceProfile(
                    mGestureState.getDisplayId()).copy();
            dp.updateInsets(targets.homeContentInsets);
            initTransitionEndpoints(dp);
        }

        // Notify when the animation starts
        if (!mRecentsAnimationStartCallbacks.isEmpty()) {
            for (Runnable action : new ArrayList<>(mRecentsAnimationStartCallbacks)) {
                action.run();
            }
            mRecentsAnimationStartCallbacks.clear();
        }

        // Only add the callback to enable the input consumer after we actually have the controller
        mStateCallback.runOnceAtState(STATE_APP_CONTROLLER_RECEIVED | STATE_GESTURE_STARTED,
                this::startInterceptingTouchesForGesture);
        mStateCallback.setStateOnUiThread(STATE_APP_CONTROLLER_RECEIVED);
    }

    @Override
    public void onRecentsAnimationCanceled(HashMap<Integer, ThumbnailData> thumbnailDatas) {
        mAnimationCanceled = true;
        mAviumGestureEnded = true;
        if (mAviumFreeformPullAnim != null) {
            ValueAnimator pullAnim = mAviumFreeformPullAnim;
            mAviumFreeformPullAnim = null;
            pullAnim.cancel();
        }
        ActiveGestureProtoLogProxy.logAbsSwipeUpHandlerOnRecentsAnimationCanceled();
        if (mAviumFreeformLaunched
                && mContainer instanceof QuickstepLauncher
                && mRecentsView != null) {
            mRecentsView.setAlpha(0f);
        }
        cleanUpOnFailedRecentsAnimation("AbsSwipeUpHandler.onRecentsAnimationCanceled");
        if (mAviumFreeformLaunched && mContainer instanceof QuickstepLauncher) {
            endLauncherTransitionController();
            dismissAviumFreeformOverlay(/* immediate= */ true);
            ((QuickstepLauncher) mContainer).getStateManager()
                    .goToState(LauncherState.NORMAL, /* animated= */ false);
            finishAviumReleaseBlur();
            if (mRecentsView != null) {
                mRecentsView.setAlpha(1f);
            }
        } else {
            dismissAviumFreeformOverlay(/* immediate= */ true);
        }
    }

    @Override
    public void onRecentsAnimationStartTimedOut() {
        ActiveGestureProtoLogProxy.logAbsSwipeUpHandlerOnRecentsAnimationStartTimedOut();
        cleanUpOnFailedRecentsAnimation("AbsSwipeUpHandler.onRecentsAnimationStartTimedOut");
    }

    private void cleanUpOnFailedRecentsAnimation(@NonNull String reason) {
        mContextInitListener.unregister(reason);
        mStateCallback.setStateOnUiThread(STATE_GESTURE_CANCELLED | STATE_HANDLER_INVALIDATED);
        // Defer clearing the controller and the targets until after we've updated the state
        mRecentsAnimationController = null;
        mRecentsAnimationTargets = null;
        if (mRecentsView != null) {
            mRecentsView.setRecentsAnimationTargets(null, null);
        }
        if (!mGestureState.useSyntheticRecentsTransition()) {
            maybeHandleUnfinishedTaskLaunch(reason);
        }
    }

    @UiThread
    public void onGestureStarted(boolean isLikelyToStartNewTask) {
        mContainerInterface.closeOverlay();
        TaskUtils.closeSystemWindowsAsync(CLOSE_SYSTEM_WINDOWS_REASON_RECENTS);

        if (mRecentsView != null) {
            final View rv = mRecentsView;
            mRecentsView.getViewTreeObserver().addOnDrawListener(new OnDrawListener() {
                boolean mHandled = false;

                @Override
                public void onDraw() {
                    if (mHandled) {
                        return;
                    }
                    mHandled = true;

                    InteractionJankMonitorWrapper.begin(rv, Cuj.CUJ_LAUNCHER_QUICK_SWITCH);
                    InteractionJankMonitorWrapper.begin(rv, Cuj.CUJ_LAUNCHER_APP_CLOSE_TO_HOME);
                    // This gesture can need additional time in tests
                    InteractionJankMonitorWrapper.begin(
                            rv, Cuj.CUJ_LAUNCHER_APP_SWIPE_TO_RECENTS, /* timeoutMs= */ 3000);

                    rv.post(() -> rv.getViewTreeObserver().removeOnDrawListener(this));
                }
            });
        }
        notifyGestureStarted();
        setIsLikelyToStartNewTask(isLikelyToStartNewTask, false /* animate */);

        if (mIsTransientTaskbar && !mTaskbarAlreadyOpen && !isLikelyToStartNewTask) {
            setClampScrollOffset(true);
        }
        mStateCallback.setStateOnUiThread(STATE_GESTURE_STARTED);
        mGestureStarted = true;
    }

    /**
     * Sets whether or not we should clamp the scroll offset.
     * This is used to avoid x-axis movement when swiping up transient taskbar.
     * @param clampScrollOffset When true, we clamp the scroll to 0 before the clamp threshold is
     *                          met.
     */
    private void setClampScrollOffset(boolean clampScrollOffset) {
        if (!mIsTransientTaskbar) {
            return;
        }
        if (mRecentsView == null) {
            mStateCallback.runOnceAtState(STATE_LAUNCHER_PRESENT,
                    () -> mRecentsView.setClampScrollOffset(clampScrollOffset));
            return;
        }
        mRecentsView.setClampScrollOffset(clampScrollOffset);
    }


    /**
     * Notifies the launcher that the swipe gesture has started. This can be called multiple times.
     */
    @UiThread
    private void notifyGestureStarted() {
        final RECENTS_CONTAINER curActivity = mContainer;
        if (curActivity != null) {
            // Once the gesture starts, we can no longer transition home through the button, so
            // reset the force override of the activity visibility
            mContainer.clearForceInvisibleFlag(STATE_HANDLER_INVISIBILITY_FLAGS);
        }
    }

    /**
     * Called as a result on ACTION_CANCEL to return the UI to the start state.
     */
    @UiThread
    public void onGestureCancelled() {
        updateDisplacement(0);
        mStateCallback.setStateOnUiThread(STATE_GESTURE_COMPLETED);
        handleNormalGestureEnd(
                /* endVelocityPxPerMs= */ 0,
                /* isFling= */ false,
                /* velocityPxPerMs= */ new PointF(),
                /* isCancel= */ true,
                /* horizontalTouchSlopPassed= */ false);
    }

    /**
     * @param endVelocityPxPerMs The velocity in the direction of the nav bar to the middle of the
     *                           screen.
     * @param velocityPxPerMs The x and y components of the velocity when the gesture ends.
     */
    @UiThread
    public void onGestureEnded(
            float endVelocityPxPerMs, PointF velocityPxPerMs, boolean horizontalTouchSlopPassed) {
        float flingThreshold = mContext.getResources()
                .getDimension(R.dimen.quickstep_fling_threshold_speed);
        boolean isFling = mGestureStarted && !mIsMotionPaused
                && Math.abs(endVelocityPxPerMs) > flingThreshold;
        mStateCallback.setStateOnUiThread(STATE_GESTURE_COMPLETED);
        boolean isVelocityVertical = Math.abs(velocityPxPerMs.y) > Math.abs(velocityPxPerMs.x);
        if (isVelocityVertical) {
            mLogDirectionUpOrLeft = velocityPxPerMs.y < 0;
        } else {
            mLogDirectionUpOrLeft = velocityPxPerMs.x < 0;
        }
        Runnable handleNormalGestureEndCallback = () -> handleNormalGestureEnd(
                endVelocityPxPerMs,
                isFling,
                velocityPxPerMs,
                /* isCancel= */ false,
                horizontalTouchSlopPassed);
        if (mRecentsView != null) {
            mRecentsView.runOnPageScrollsInitialized(handleNormalGestureEndCallback);
        } else {
            handleNormalGestureEndCallback.run();
        }
    }

    private void endRunningWindowAnim(boolean cancel) {
        if (mParallelRunningAnim != null) {
            mParallelRunningAnim.end();
        }
        if (mRunningWindowAnim != null) {
            if (cancel) {
                for (RunningWindowAnim r : mRunningWindowAnim) {
                    if (r != null) {
                        r.cancel();
                    }
                }
            } else {
                for (RunningWindowAnim r : mRunningWindowAnim) {
                    if (r != null) {
                        r.end();
                    }
                }
            }
        }
    }

    /**
     * Called if the end target has been set and the recents animation is started.
     */
    @VisibleForTesting
    protected void onCalculateEndTarget() {
        GestureEndTarget overviewGestureEndTarget = maybeStartOverviewGestureAction();
        if (overviewGestureEndTarget != null) {
            mGestureState.setEndTarget(overviewGestureEndTarget);
            mAnimationFactory.setEndTarget(overviewGestureEndTarget);
        }

        final GestureEndTarget endTarget = mGestureState.getEndTarget();

        switch (endTarget) {
            case HOME:
                // Early detach the nav bar if endTarget is determined as HOME
                if (mRecentsAnimationController != null) {
                    mRecentsAnimationController.detachNavigationBarFromApp(true);
                }
                hideDimLayer(/*immediate*/ true);
                break;
            case RECENTS:
                hideDimLayer(/*immediate*/ false);
                break;
            case NEW_TASK:
                hideDimLayer(/*immediate*/ true);
                break;
        }
    }

    @VisibleForTesting
    protected void onSettledOnEndTarget() {
        // Fast-finish the attaching animation if it's still running.
        maybeUpdateRecentsAttachedState(false);
        final GestureEndTarget endTarget = mGestureState.getEndTarget();

        // TODO(b/378443899): Add a CUJ for REJECT_HOME
        if (endTarget != NEW_TASK) {
            InteractionJankMonitorWrapper.cancel(Cuj.CUJ_LAUNCHER_QUICK_SWITCH);
        } else {
            InteractionJankMonitorWrapper.end(Cuj.CUJ_LAUNCHER_QUICK_SWITCH);
        }
        if (endTarget != HOME) {
            InteractionJankMonitorWrapper.cancel(Cuj.CUJ_LAUNCHER_APP_CLOSE_TO_HOME);
        } else {
            AccessibilityManagerCompat.sendStateEventToTest(mContext, NORMAL_STATE_ORDINAL);
            InteractionJankMonitorWrapper.end(Cuj.CUJ_LAUNCHER_APP_CLOSE_TO_HOME);
        }
        if (endTarget != RECENTS) {
            InteractionJankMonitorWrapper.cancel(Cuj.CUJ_LAUNCHER_APP_SWIPE_TO_RECENTS);
        } else {
            AccessibilityManagerCompat.sendStateEventToTest(mContext, OVERVIEW_STATE_ORDINAL);
            InteractionJankMonitorWrapper.end(Cuj.CUJ_LAUNCHER_APP_SWIPE_TO_RECENTS);
        }

        switch (endTarget) {
            case HOME:
                mStateCallback.setState(STATE_SCALED_CONTROLLER_HOME | STATE_CAPTURE_SCREENSHOT);
                // Notify the SysUI to use fade-in animation when entering PiP
                SystemUiProxy.INSTANCE.get(mContext).setPipAnimationTypeToAlpha();
                break;
            case RECENTS:
                mStateCallback.setState(STATE_SCALED_CONTROLLER_RECENTS | STATE_CAPTURE_SCREENSHOT
                        | STATE_SCREENSHOT_VIEW_SHOWN);
                break;
            case NEW_TASK:
                mStateCallback.setState(STATE_START_NEW_TASK | STATE_CAPTURE_SCREENSHOT);
                break;
            case LAST_TASK:
                // Wait until the given View (if supplied) draws before resuming the last task.
                if (!mContainerInterface.onSettledOnEndTarget(
                        () -> mStateCallback.setState(STATE_RESUME_LAST_TASK), MAIN_EXECUTOR)) {
                    mStateCallback.setState(STATE_RESUME_LAST_TASK);
                }
                // Restore the divider as it resumes the last top-tasks.
                setDividerShown(true /*showDivider*/);
                break;
            case REJECT_HOME:
                mStateCallback.setState(STATE_REJECT_HOME);
                break;
        }
        if (mContainerInterface.getTaskbarInteractor() != null) {
            // Resets this value as the gesture is now complete.
            mContainerInterface.getTaskbarInteractor().setUserIsNotGoingHome(false);
        }
        ActiveGestureProtoLogProxy.logOnSettledOnEndTarget(endTarget.name());
    }

    private float dpiFromPx(float pixels) {
        return Utilities.dpiFromPx(pixels, mContext.getResources().getDisplayMetrics().densityDpi);
    }

    private GestureEndTarget calculateEndTarget(
            PointF velocityPxPerMs,
            float endVelocityPxPerMs,
            boolean isFlingY,
            boolean isCancel,
            boolean horizontalTouchSlopPassed) {
        ActiveGestureProtoLogProxy.logOnCalculateEndTarget(
                dpiFromPx(velocityPxPerMs.x),
                dpiFromPx(velocityPxPerMs.y),
                Math.toDegrees(Math.atan2(-velocityPxPerMs.y, velocityPxPerMs.x)));
        ActiveGestureLog.CompoundString reasonString =
                ActiveGestureLog.CompoundString.newEmptyString();

        if (mHasSplitScreenGestureStarted) {
            ActiveGestureProtoLogProxy.logCalculateEndTargetResultAndReason(
                    RECENTS.toString(),
                    new ActiveGestureLog.CompoundString(
                            "mHasSplitScreenGestureStarted = true"));
            return RECENTS;
        }

        if (mGestureState.isHandlingAtomicEvent()) {
            GestureEndTarget endTarget = mGestureState.getAtomicEndTarget();
            ActiveGestureProtoLogProxy.logCalculateEndTargetResultAndReason(
                    endTarget.toString(),
                    new ActiveGestureLog.CompoundString(
                            "mGestureState.isHandlingAtomicEvent = true"));
            return endTarget;
        }

        GestureEndTarget endTarget;
        ActiveGestureLog.CompoundString potentialReason =
                ActiveGestureLog.CompoundString.newEmptyString();
        if (isCancel) {
            potentialReason.append("isCancel = true");
            endTarget = LAST_TASK;
        } else if (isFlingY) {
            potentialReason.append("isFlingY = true -> used calculateEndTargetForFlingY -> ");
            endTarget = calculateEndTargetForFlingY(
                    velocityPxPerMs, endVelocityPxPerMs, potentialReason);
        } else {
            potentialReason.append("isFlingY = false -> used calculateEndTargetForNonFling -> ");
            endTarget = calculateEndTargetForNonFling(
                    velocityPxPerMs, horizontalTouchSlopPassed, potentialReason);
        }

        if (mDeviceState.isOverviewDisabled() && endTarget == RECENTS) {
            reasonString.append("mDeviceState.isOverviewDisabled = true and "
                            + "endTarget = RECENTS [")
                    .append(potentialReason)
                    .append("]");
            ActiveGestureProtoLogProxy.logCalculateEndTargetResultAndReason(
                    "LAST_TASK", reasonString);
            return LAST_TASK;
        }

        TaskView nextPageTaskView = mRecentsView != null
                ? mRecentsView.getNextPageTaskView() : null;
        TaskView currentPageTaskView = mRecentsView != null
                ? mRecentsView.getCurrentPageTaskView() : null;

        if (DesktopModeStatus.canEnterDesktopMode(mContext)
                && !DesktopModeFlags.ENABLE_DESKTOP_WINDOWING_WALLPAPER_ACTIVITY.isTrue()) {
            if ((nextPageTaskView instanceof DesktopTaskView
                    || currentPageTaskView instanceof DesktopTaskView)
                    && endTarget == NEW_TASK) {
                reasonString.append("LAST_TASK", "Desktop mode checks passed and ")
                        .append((nextPageTaskView instanceof DesktopTaskView)
                                ? "nextPageTaskView instanceof DesktopTaskView"
                                : "currentPageTaskView instanceof DesktopTaskView")
                        .append(" and endTarget == NEW_TASK [")
                        .append(potentialReason)
                        .append("]");
                ActiveGestureProtoLogProxy.logCalculateEndTargetResultAndReason(
                        "LAST_TASK", reasonString);
                return LAST_TASK;
            }
        }
        ActiveGestureProtoLogProxy.logCalculateEndTargetResultAndReason(
                endTarget.toString(), potentialReason);
        return endTarget;
    }

    @VisibleForTesting
    protected GestureEndTarget getHomeTarget() {
        // Trackpad gesture will override Home end target with Recents per UX guidelines.
        if (Flags.enableNewTouchpadGestures() && mGestureState.isTrackpadGesture()) {
            return RECENTS;
        }
        if (displaySupportsHomeGesture(mGestureState.getDisplayId())) {
            return HOME;
        }
        // If the user is swiping up to go home but the gesture is on a secondary display, we
        // should reject the gesture and roll back any in-progress animations.
        return REJECT_HOME;
    }

    private GestureEndTarget calculateEndTargetForFlingY(
            PointF velocity, float endVelocity, ActiveGestureLog.CompoundString reasonString) {
        // If swiping at a diagonal, base end target on the faster velocity direction.
        ActiveGestureLog.CompoundString isScrollingToNewTaskReason =
                ActiveGestureLog.CompoundString.newEmptyString();
        final boolean isScrollingToNewTask = isScrollingToNewTask(isScrollingToNewTaskReason);
        final boolean willGoToNewTask =
                isScrollingToNewTask && Math.abs(velocity.x) > Math.abs(endVelocity);
        final boolean isSwipeUp = endVelocity < 0;

        reasonString.append("willGoToNewTask = %b, "
                        + "isSwipeUp = %b "
                        + "[isScrollingToNewTask = %b [",
                        willGoToNewTask,
                        isSwipeUp,
                        isScrollingToNewTask)
                .append(isScrollingToNewTaskReason)
                .append("], "
                                + "Math.abs(velocity.x) = %fdp/ms, "
                                + "Math.abs(endVelocity) = %fdp/ms]",
                        Math.abs(velocity.x),
                        Math.abs(endVelocity));

        if (!isSwipeUp) {
            Integer destinationPage = mRecentsView == null
                    ? null : mRecentsView.getDestinationPage();
            Integer runningTaskIndex = mRecentsView == null
                    ? null : mRecentsView.getRunningTaskIndex();
            final boolean isCenteredOnNewTask = destinationPage != null
                    && runningTaskIndex != null
                    && !destinationPage.equals(runningTaskIndex);
            GestureEndTarget endTarget =
                    willGoToNewTask || isCenteredOnNewTask ? NEW_TASK : LAST_TASK;

            reasonString.append("; isCenteredOnNewTask = %s "
                    + "[mRecentsView.getDestinationPage = %s, "
                    + "mRecentsView.getRunningTaskIndex = %s]",
                    isCenteredOnNewTask,
                    destinationPage,
                    runningTaskIndex);

            return endTarget;
        }

        return willGoToNewTask ? NEW_TASK : getHomeTarget();
    }

    private GestureEndTarget calculateEndTargetForNonFling(
            PointF velocity,
            boolean horizontalTouchSlopPassed,
            ActiveGestureLog.CompoundString reasonString) {
        ActiveGestureLog.CompoundString isScrollingToNewTaskReason =
                ActiveGestureLog.CompoundString.newEmptyString();
        final boolean isScrollingToNewTask = isScrollingToNewTask(isScrollingToNewTaskReason);

        final float thresholdSpeed =
                mContext.getResources().getDimension(R.dimen.quickstep_fling_threshold_speed);
        // Fully gestural mode.
        final boolean isFlingX = Math.abs(velocity.x) > thresholdSpeed && horizontalTouchSlopPassed;

        reasonString.append("isScrollingToNewTask = %b [", isScrollingToNewTask)
                .append(isScrollingToNewTaskReason)
                .append("], isFlingX = %b "
                                + "[Math.abs(velocity.x) = %fdp/ms, "
                                + "thresholdSpeed = %fdp/ms, "
                                + "horizontalTouchSlopPassed = %b], "
                                + "mIsMotionPaused = %b",
                        isFlingX,
                        Math.abs(velocity.x),
                        thresholdSpeed,
                        horizontalTouchSlopPassed,
                        mIsMotionPaused);
        if (isScrollingToNewTask && isFlingX) {
            // Flinging towards new task takes precedence over mIsMotionPaused (which only
            // checks y-velocity).
            return NEW_TASK;
        } else if (mIsMotionPaused) {
            return RECENTS;
        } else if (isScrollingToNewTask) {
            return NEW_TASK;
        }
        reasonString.append(", velocity.y = %fdp/ms, mCanSlowSwipeGoHome = %b",
                velocity.y, mCanSlowSwipeGoHome);
        return velocity.y < 0 && mCanSlowSwipeGoHome ? getHomeTarget()  : LAST_TASK;
    }

    private boolean isScrollingToNewTask(ActiveGestureLog.CompoundString reasonString) {
        if (mRecentsView == null) {
            reasonString.append("mRecentsView is null");
            return false;
        }
        if (!hasTargets()) {
            // If there are no running tasks, then we can assume that this is a continuation of
            // the last gesture, but after the recents animation has finished.
            reasonString.append("no running animation targets");
            return true;
        }
        int runningTaskIndex = mRecentsView.getRunningTaskIndex();
        int nextPageIndex = mRecentsView.getNextPage();

        reasonString.append(
                "runningTaskIndex = %d, nextPageIndex = %d", runningTaskIndex, nextPageIndex);

        return runningTaskIndex >= 0 && nextPageIndex != runningTaskIndex;
    }

    /**
     * Sets whether a slow swipe can go to the HOME end target when the user lets go. A slow swipe
     * for this purpose must meet two criteria:
     *   1) y-velocity is less than quickstep_fling_threshold_speed
     *   AND
     *   2) motion pause has not been detected (possibly because
     *   {@link MotionPauseDetector#setDisallowPause} has been called with disallowPause == true)
     */
    public void setCanSlowSwipeGoHome(boolean canSlowSwipeGoHome) {
        mCanSlowSwipeGoHome = canSlowSwipeGoHome;
    }

    @UiThread
    private void handleNormalGestureEnd(
            float endVelocityPxPerMs,
            boolean isFling,
            PointF velocityPxPerMs,
            boolean isCancel,
            boolean horizontalTouchSlopPassed) {
        mAviumGestureEnded = true;
        cancelAviumHoldSpeedRecheck();
        long duration = MAX_SWIPE_DURATION;
        float currentShift = getCurrentShiftValue();
        final GestureEndTarget calculatedEndTarget = calculateEndTarget(
                velocityPxPerMs, endVelocityPxPerMs, isFling, isCancel, horizontalTouchSlopPassed);
        final GestureEndTarget endTarget;
        boolean isAviumGestureAllowed = !isAviumFreeformGestureBlocked();
        float releaseRadialPer = computeAviumRadialCircleProgress();
        boolean recentlyArmedLiftGrace = mAviumLastArmedTimeMs > 0L
                && (SystemClock.uptimeMillis() - mAviumLastArmedTimeMs)
                <= AVIUM_ARM_LIFT_GRACE_MS
                && releaseRadialPer >= 0.92f;
        boolean triggerAviumFreeform = !isCancel
                && isAviumGestureAllowed
                && (mAviumGestureArmed || recentlyArmedLiftGrace);

        if (triggerAviumFreeform) {
            mAviumGestureArmed = false;
            mAviumFreeformCommitPending = true;
            mAviumFreeformLaunched = false;
            playAviumFreeformHaptic(
                    VibrationEffect.Composition.PRIMITIVE_THUD,
                    AVIUM_HAPTIC_COMMIT_SCALE,
                    AVIUM_HAPTIC_COMMIT_FALLBACK);
            endTarget = GestureState.GestureEndTarget.REJECT_HOME;
        } else {
            boolean smoothHoverExit = !isCancel
                    && mAviumCardActive
                    && (calculatedEndTarget == RECENTS || calculatedEndTarget == LAST_TASK);
            if (smoothHoverExit) {
                mAviumGestureArmed = false;
                if (mAviumFreeformOverlay != null) {
                    mAviumFreeformOverlay.dismiss(/* immediate= */ false);
                }
                if (calculatedEndTarget == RECENTS && mRecentsView != null) {
                    int runningIdx = mRecentsView.getRunningTaskIndex();
                    if (runningIdx >= 0 && mRecentsView.getNextPage() != runningIdx) {
                        mRecentsView.snapToPage(runningIdx);
                    }
                }
                float savedRadius = mAviumCardCropRadius;
                float savedBlur = mAviumBlurValue;
                float savedSiblingFade = mAviumSiblingFadeValue;
                float savedHoldMorph = mAviumFreeformOverlay != null
                        ? mAviumFreeformOverlay.getHoldMorphProgress() : 0f;
                mAviumSyncReturnStartRect.set(mAviumCardRectHome);
                clearAviumUnifiedCard();
                mAviumSyncReturnActive = !mAviumSyncReturnStartRect.isEmpty();
                mAviumSyncReturnStartShift = getCurrentShiftValue();
                mAviumSyncReturnEndShift = calculatedEndTarget.isLauncher ? 1f : 0f;
                mAviumSyncReturnStartRadius = savedRadius;
                mAviumSyncReturnStartBlur = savedBlur;
                mAviumSyncReturnStartDockReveal = computeAviumDockRevealProgress(
                        savedBlur, savedHoldMorph);
                mAviumSyncReturnStartSiblingFade = savedSiblingFade;
                mAviumSyncReturnStartTimeMs = SystemClock.uptimeMillis();
                mAviumSyncReturnDurationMs = 260L;
                mAviumSyncReturnCurDockRevealT = mAviumSyncReturnStartDockReveal;
                mAviumSyncReturnCurBlurT = mAviumSyncReturnStartBlur;
                mAviumSyncReturnCurRecentsFadeT = calculatedEndTarget == LAST_TASK
                        ? 1f : savedSiblingFade;
                if (mAviumSyncReturnActive && calculatedEndTarget == RECENTS) {
                    ValueAnimator syncAnim = ValueAnimator.ofFloat(0f, 1f);
                    syncAnim.setDuration(mAviumSyncReturnDurationMs);
                    syncAnim.setInterpolator(LINEAR);
                    syncAnim.addUpdateListener(a -> {
                        if (mAviumSyncReturnActive) {
                            applyAviumSynchronizedReturnToRecents();
                        }
                    });
                    mAviumSyncReturnAnim = syncAnim;
                    syncAnim.start();
                }
            } else if (!isCancel && calculatedEndTarget == HOME) {
                mAviumGestureArmed = false;
                if (mAviumCardActive && !mAviumCardWindowRect.isEmpty()) {
                    mAviumHomeStartWindowRect.set(mAviumCardWindowRect);
                }
                clearAviumUnifiedCard();
                if (mRecentsView != null) {
                    mRecentsView.setTranslationX(0f);
                    mRecentsView.setTranslationY(0f);
                    if (mAviumRecentsTransformApplied) {
                        mRecentsView.setScaleX(1f);
                        mRecentsView.setScaleY(1f);
                        mAviumRecentsTransformApplied = false;
                    }
                    mRecentsView.setAlpha(1f);
                }
                setAviumOtherTaskViewsDimmed(false, /* immediate= */ true);
                if (mAviumFreeformOverlay != null) {
                    mAviumFreeformOverlay.dismiss(/* immediate= */ false);
                }
                startAviumBackdropExitAnim(/* toHome= */ true);
            } else if (!isCancel && calculatedEndTarget == RECENTS && mAviumDockEffectsActive) {
                mAviumGestureArmed = false;
                float savedBlur = mAviumBlurValue;
                float savedSiblingFade = mAviumSiblingFadeValue;
                float savedHoldMorph = mAviumFreeformOverlay != null
                        ? mAviumFreeformOverlay.getHoldMorphProgress() : 0f;
                float savedDockReveal = computeAviumDockRevealProgress(savedBlur, savedHoldMorph);
                clearAviumUnifiedCard();
                if (mAviumFreeformOverlay != null) {
                    mAviumFreeformOverlay.dismiss(/* immediate= */ false);
                }
                startAviumBackdropExitAnim(
                        /* toHome= */ false, savedDockReveal, savedBlur, savedSiblingFade);
            } else if (!isCancel && calculatedEndTarget == LAST_TASK && mAviumDockEffectsActive) {
                mAviumGestureArmed = false;
                clearAviumUnifiedCard();
                if (mAviumFreeformOverlay != null) {
                    mAviumFreeformOverlay.dismiss(/* immediate= */ false);
                }
            } else {
                dismissAviumFreeformOverlay(/* immediate= */ true);
            }
            endTarget = calculatedEndTarget;
        }
        // Set the state, but don't notify until the animation completes
        mGestureState.setEndTarget(endTarget, false /* isAtomic */);
        mAnimationFactory.setEndTarget(endTarget);

        if (mIsTransientTaskbar && mContainerInterface.getTaskbarInteractor() != null) {
            mContainerInterface.getTaskbarInteractor()
                    .setUserIsNotGoingHome(endTarget != HOME);
        }

        float endShift = endTarget.isLauncher ? 1 : 0;
        final float startShift;
        if (!isFling) {
            long expectedDuration = Math.abs(Math.round((endShift - currentShift)
                    * MAX_SWIPE_DURATION * SWIPE_DURATION_MULTIPLIER));
            duration = Math.min(MAX_SWIPE_DURATION, expectedDuration);
            startShift = currentShift;
        } else {
            startShift = Utilities.boundToRange(currentShift - velocityPxPerMs.y
                    * getSingleFrameMs(mContext) / mTransitionDragLength, 0, mDragLengthFactor);
            if (mTransitionDragLength > 0) {
                float distanceToTravel = (endShift - currentShift) * mTransitionDragLength;

                // we want the page's snap velocity to approximately match the velocity at
                // which the user flings, so we scale the duration by a value near to the
                // derivative of the scroll interpolator at zero, ie. 2.
                long baseDuration = Math.round(Math.abs(distanceToTravel / velocityPxPerMs.y));
                duration = Math.min(MAX_SWIPE_DURATION, 2 * baseDuration);
            }
        }
        Interpolator interpolator;
        STATE state = mContainerInterface.stateFromGestureEndTarget(endTarget);
        if (isKeyboardTaskFocusPending()) {
            interpolator = EMPHASIZED;
        } else if (state.displayOverviewTasksAsGrid(mDp)) {
            interpolator = ACCELERATE_DECELERATE;
        } else if (endTarget == RECENTS) {
            interpolator = OVERSHOOT_1_2;
        } else {
            interpolator = DECELERATE;
        }

        if (endTarget.isLauncher) {
            mInputConsumerProxy.enable();
        }
        if (endTarget == HOME) {
            boolean isPinnedTaskbar = !mIsTransientTaskbar;
            boolean isThreeButton = DisplayController.getNavigationMode(mContext)
                    == NavigationMode.THREE_BUTTONS;
            boolean isNotInDesktop = !DesktopVisibilityController.INSTANCE.get(
                    mContext).isInDesktopMode(mContext.getDisplayId());
            duration = mContainer != null
                    && mContainer.getDeviceProfile().getDeviceProperties()
                    .getTaskbarConfiguration()
                    .isTaskbarPresent()
                    ? QuickstepTransitionManager.getTaskbarToHomeDuration(
                    (isThreeButton || isPinnedTaskbar) && isNotInDesktop)
                    : StaggeredWorkspaceAnim.DURATION_MS;
            SystemUiProxy.INSTANCE.get(mContext).updateContextualEduStats(
                    mGestureState.isTrackpadGesture(), GestureType.HOME);
        } else if (endTarget == REJECT_HOME && !mAviumFreeformCommitPending) {
            interpolator = ACCELERATE_DECELERATE;
            duration = Math.max(REJECT_HOME_ANIM_DURATION_MS, duration);
        } else if (endTarget == RECENTS) {
            if (mRecentsView != null) {
                int nearestPage = mRecentsView.getDestinationPage();
                if (nearestPage == INVALID_PAGE) {
                    // Allow the snap to invalid page to catch future error cases.
                    Log.e(TAG,
                            "RecentsView destination page is invalid",
                            new IllegalStateException());
                }

                boolean isScrolling = false;
                if (mRecentsView.getNextPage() != nearestPage) {
                    // We shouldn't really scroll to the next page when swiping up to recents.
                    // Only allow settling on the next page if it's nearest to the center.
                    mRecentsView.snapToPage(nearestPage, Math.toIntExact(duration));
                    isScrolling = true;
                }
                if (mRecentsView.getScroller().getDuration() > MAX_SWIPE_DURATION) {
                    mRecentsView.snapToPage(mRecentsView.getNextPage(), (int) MAX_SWIPE_DURATION);
                    isScrolling = true;
                }
                if (!mGestureState.isHandlingAtomicEvent() || isScrolling) {
                    duration = Math.max(duration, mRecentsView.getScroller().getDuration());
                }
                if (mAviumSyncReturnActive) {
                    duration = Math.max(duration, mAviumSyncReturnDurationMs);
                }
            }
            SystemUiProxy.INSTANCE.get(mContext).updateContextualEduStats(
                    mGestureState.isTrackpadGesture(), GestureType.OVERVIEW);
        } else if (endTarget == LAST_TASK && mRecentsView != null
                && mRecentsView.getNextPage() != mRecentsView.getRunningTaskIndex()) {
            mRecentsView.snapToPage(mRecentsView.getRunningTaskIndex(), Math.toIntExact(duration));
        }

        // Let RecentsView handle the scrolling to the task, which we launch in startNewTask()
        // or resumeLastTask().
        Runnable onPageTransitionEnd = () -> {
            mGestureState.setState(STATE_RECENTS_SCROLLING_FINISHED);
            setClampScrollOffset(false);
        };

        if (DesktopModeStatus.canEnterDesktopMode(mContext)
                && !DesktopModeFlags.ENABLE_DESKTOP_WINDOWING_WALLPAPER_ACTIVITY.isTrue()) {
            if (mRecentsView != null && (mRecentsView.getCurrentPageTaskView() != null
                    && !(mRecentsView.getCurrentPageTaskView() instanceof DesktopTaskView))) {
                ActiveGestureLog.INSTANCE.trackEvent(ActiveGestureErrorDetector.GestureEvent
                        .SET_ON_PAGE_TRANSITION_END_CALLBACK);
                mRecentsView.setOnPageTransitionEndCallback(onPageTransitionEnd);
            } else {
                onPageTransitionEnd.run();
            }
        } else {
            if (mRecentsView != null) {
                ActiveGestureLog.INSTANCE.trackEvent(
                        ActiveGestureErrorDetector
                                .GestureEvent.SET_ON_PAGE_TRANSITION_END_CALLBACK);
                mRecentsView.setOnPageTransitionEndCallback(onPageTransitionEnd);
            } else {
                onPageTransitionEnd.run();
            }
        }
        long finalDuration = duration;
        Interpolator finalInterpolator = interpolator;
        runOnRecentsAnimationStart(() -> {
            animateGestureEnd(
                startShift, endShift, finalDuration, finalInterpolator, endTarget, velocityPxPerMs);
        });
    }

    @UiThread
    protected void animateGestureEnd(
            float startShift,
            float endShift,
            long duration,
            @NonNull Interpolator interpolator,
            @NonNull GestureEndTarget endTarget,
            @NonNull PointF velocityPxPerMs) {
        animateToProgressInternal(
                startShift, endShift, duration, interpolator, endTarget, velocityPxPerMs);
    }

    private void doLogGesture(GestureEndTarget endTarget, @Nullable TaskView targetTaskView) {
        if (mDp == null || !mDp.getDeviceProperties().getDeviceConfiguration().isGestureMode()) {
            // We probably never received an animation controller, skip logging.
            return;
        }

        ArrayList<StatsLogManager.EventEnum> events = new ArrayList<>();
        switch (endTarget) {
            case HOME:
                events.add(LAUNCHER_HOME_GESTURE);
                break;
            case RECENTS:
                events.add(LAUNCHER_OVERVIEW_GESTURE);
                break;
            case LAST_TASK:
            case NEW_TASK:
                events.add(mLogDirectionUpOrLeft ? LAUNCHER_QUICKSWITCH_LEFT
                        : LAUNCHER_QUICKSWITCH_RIGHT);
                if (targetTaskView != null && DesktopModeStatus.canEnterDesktopMode(mContext)) {
                    if (targetTaskView.getType() == TaskViewType.DESKTOP) {
                        events.add(LAUNCHER_QUICKSWITCH_ENTER_DESKTOP_MODE);
                    } else if (mPreviousTaskViewType == TaskViewType.DESKTOP) {
                        events.add(LAUNCHER_QUICKSWITCH_EXIT_DESKTOP_MODE);
                    }
                }
                break;
            // TODO(b/378443899): add event for the reject home case
            default:
                events.add(IGNORE);
        }
        StatsLogger logger = StatsLogManager.newInstance(
                        mContainer != null ? mContainer.asContext() : mContext).logger()
                .withSrcState(LAUNCHER_STATE_BACKGROUND)
                .withDstState(endTarget.containerType)
                .withInputType(mGestureState.isTrackpadGesture()
                        ? SysUiStatsLog.LAUNCHER_UICHANGED__INPUT_TYPE__TRACKPAD
                        : SysUiStatsLog.LAUNCHER_UICHANGED__INPUT_TYPE__TOUCH);
        if (targetTaskView != null) {
            logger.withItemInfo(targetTaskView.getItemInfo());
        }

        int pageIndex = endTarget == LAST_TASK || mRecentsView == null
                ? LOG_NO_OP_PAGE_INDEX
                : mRecentsView.getNextPage();
        logger.withRank(pageIndex);
        events.forEach(logger::log);
    }

    protected abstract HomeAnimationFactory createHomeAnimationFactory(
            List<IBinder> launchCookies,
            long duration,
            boolean isTargetTranslucent,
            boolean appCanEnterPip,
            RemoteAnimationTarget runningTaskTarget,
            @Nullable TaskView targetTaskView);

    private final ActivityRestartAttemptListener mActivityRestartListener =
            new ActivityRestartAttemptListener(this);

    @UiThread
    void onActivityRestartAttempt(@NonNull ActivityManager.RunningTaskInfo task) {
        boolean isRunningTask = false;
        for (int taskId : mGestureState.getRunningTaskIds(true)) {
            if (task.taskId == taskId) {
                isRunningTask = true;
                break;
            }
        }
        boolean isHome =
                task.configuration.windowConfiguration.getActivityType() == ACTIVITY_TYPE_HOME;
        if (!isRunningTask || isHome) {
            return;
        }

        endRunningWindowAnim(true);
        mActivityRestartListener.unregister();
        ActivityManagerWrapper.getInstance().startActivityFromRecents(task.taskId, null);
    }

    @UiThread
    private void animateToProgressInternal(float start, float end, long duration,
            Interpolator interpolator, GestureEndTarget target, PointF velocityPxPerMs) {
        maybeUpdateRecentsAttachedState();

        // If we are transitioning to launcher, then listen for the activity to be restarted while
        // the transition is in progress
        if (mGestureState.getEndTarget().isLauncher) {
            // This is also called when the launcher is resumed, in order to clear the pending
            // widgets that have yet to be configured.
            if (mContainer != null) {
                DragView.removeAllViews(mContainer);
            }

            mActivityRestartListener.register();

            final long parallelDuration = mGestureState.getEndTarget() == RECENTS
                    ? Math.max(duration, 250L) : duration;
            mParallelRunningAnim = mContainerInterface.getParallelAnimationToGestureEndTarget(
                    mGestureState.getEndTarget(), parallelDuration,
                    mTaskAnimationManager.getCurrentCallbacks());
            if (mParallelRunningAnim != null) {
                mParallelRunningAnim.addListener(new AnimatorListenerAdapter() {
                    final DesktopVisibilityController desktopVisibilityController =
                            DesktopVisibilityController.INSTANCE.get(mContext);
                    final boolean isInDesktopMode =
                            desktopVisibilityController.isInDesktopMode(mContext.getDisplayId());
                    @Override
                    public void onAnimationStart(Animator animation) {
                        if (isInDesktopMode && mGestureState.getEndTarget() == HOME) {
                            // Set launcher animation started, so we don't notify from
                            // desktop visibility controller
                            desktopVisibilityController.setLauncherAnimationRunning(true);
                        }
                    }

                    @Override
                    public void onAnimationEnd(Animator animation) {
                        mParallelRunningAnim = null;
                        mStateCallback.setStateOnUiThread(STATE_PARALLEL_ANIM_FINISHED);
                        // Swipe to home animation finished, notify DesktopVisibilityController
                        // to recreate Taskbar
                        if (isInDesktopMode && mGestureState.getEndTarget() == HOME) {
                            desktopVisibilityController.onLauncherAnimationFromDesktopEnd();
                        }
                    }
                });
                mParallelRunningAnim.start();
            } else {
                mStateCallback.setStateOnUiThread(STATE_PARALLEL_ANIM_FINISHED);
            }
        }


        if (mGestureState.getEndTarget() == HOME) {
            getOrientationHandler().adjustFloatingIconStartVelocity(velocityPxPerMs);
            // Take first task ID, if there are multiple we don't have any special home
            // animation so doesn't matter for splitscreen.. though the "allowEnterPip" might change
            // depending on which task it is..
            final RemoteAnimationTarget runningTaskTarget = mRecentsAnimationTargets != null
                    ? mRecentsAnimationTargets
                    .findTask(mGestureState.getTopRunningTaskId())
                    : null;
            final ArrayList<IBinder> cookies = runningTaskTarget != null
                    ? runningTaskTarget.taskInfo.launchCookies
                    : new ArrayList<>();
            boolean isTranslucent = runningTaskTarget != null && runningTaskTarget.isTranslucent;
            boolean hasValidLeash = runningTaskTarget != null
                    && runningTaskTarget.leash != null
                    && runningTaskTarget.leash.isValid();
            final boolean swipeUpInDesktopWindowing =
                    runningTaskTarget != null
                            && runningTaskTarget.taskInfo.getWindowingMode()
                            == WINDOWING_MODE_FREEFORM;
            boolean appCanEnterPip = !mDeviceState.isPipActive()
                    && hasValidLeash
                    && runningTaskTarget.allowEnterPip
                    && runningTaskTarget.taskInfo.pictureInPictureParams != null
                    && runningTaskTarget.taskInfo.pictureInPictureParams.isAutoEnterEnabled()
                    && !swipeUpInDesktopWindowing;

            HomeAnimationFactory homeAnimFactory = createHomeAnimationFactory(
                    cookies,
                    duration,
                    isTranslucent,
                    appCanEnterPip,
                    runningTaskTarget,
                    mRecentsView == null
                            || mRecentsView.getCurrentPage() == mRecentsView.getRunningTaskIndex()
                            ? null : mRecentsView.getCurrentPageTaskView());
            SwipePipToHomeAnimator swipePipToHomeAnimator = !mIsSwipeForSplit && appCanEnterPip
                    ? createWindowAnimationToPip(homeAnimFactory, runningTaskTarget, null, start)
                    : null;
            mIsSwipingPipToHome = swipePipToHomeAnimator != null;
            final RectFSpringAnim[] windowAnim;
            if (mIsSwipingPipToHome) {
                mSwipePipToHomeAnimator = swipePipToHomeAnimator;
                // Animate all targets into the PiP window bounds, but all but the PiP task itself
                // will fade out (e.g. if assistant or other translucent activity is on top).
                SwipePipToHomeAnimator[] swipePipToHomeAnimators = new SwipePipToHomeAnimator[
                        mRecentsAnimationTargets.apps.length];
                swipePipToHomeAnimators[0] = mSwipePipToHomeAnimator;
                int nextPipAnimatorIndex = 1;
                for (RemoteAnimationTarget nonRunningTarget : mRecentsAnimationTargets.apps) {
                    if (nonRunningTarget == runningTaskTarget) continue;
                    swipePipToHomeAnimators[nextPipAnimatorIndex++] = createWindowAnimationToPip(
                            homeAnimFactory, runningTaskTarget, nonRunningTarget, start);
                }

                if (mSwipePipToHomeReleaseCheck != null) {
                    mSwipePipToHomeReleaseCheck.setCanRelease(false);
                }

                // grab a screenshot before the PipContentOverlay gets parented on top of the task
                UI_HELPER_EXECUTOR.execute(() -> {
                    if (mRecentsAnimationController == null) {
                        return;
                    }
                    // Directly use top task, split to pip handled on shell side
                    final int taskId = mGestureState.getTopRunningTaskId();
                    mTaskSnapshotCache.put(taskId,
                            mRecentsAnimationController.screenshotTask(taskId));
                });

                // let SystemUi reparent the overlay leash as soon as possible;
                // make sure to pass in an empty src-rect-hint if overlay is present, since we
                // use our own calculated source-rect-hint for the animation.
                SystemUiProxy.INSTANCE.get(mContext).stopSwipePipToHome(
                        mSwipePipToHomeAnimator.getTaskId(),
                        mSwipePipToHomeAnimator.getComponentName(),
                        mSwipePipToHomeAnimator.getDestinationBounds(),
                        mSwipePipToHomeAnimator.getContentOverlay(),
                        mSwipePipToHomeAnimator.getAppBounds(),
                        mSwipePipToHomeAnimator.getContentOverlay() != null ? new Rect()
                                : mSwipePipToHomeAnimator.getSourceRectHint());

                windowAnim = swipePipToHomeAnimators;
            } else {
                mSwipePipToHomeAnimator = null;
                if (mSwipePipToHomeReleaseCheck != null) {
                    mSwipePipToHomeReleaseCheck.setCanRelease(true);
                    mSwipePipToHomeReleaseCheck = null;
                }
                windowAnim = createWindowAnimationToHome(start, homeAnimFactory);

                if (mHandOffAnimationToHome) {
                    handOffAnimation(velocityPxPerMs);
                }
                windowAnim[0].addAnimatorListener(new AnimationSuccessListener() {
                    @Override
                    public void onAnimationSuccess(Animator animator) {
                        if (mRecentsAnimationController == null) {
                            // If the recents animation is interrupted, we still end the running
                            // animation (not canceled) so this is still called. In that case,
                            // we can skip doing any future work here for the current gesture.
                            return;
                        }
                        // Finalize the state and notify of the change
                        mGestureState.setState(STATE_END_TARGET_ANIMATION_FINISHED);
                    }
                });
            }
            mRunningWindowAnim = new RunningWindowAnim[windowAnim.length];
            for (int i = 0, windowAnimLength = windowAnim.length; i < windowAnimLength; i++) {
                RectFSpringAnim windowAnimation = windowAnim[i];
                if (windowAnimation == null) {
                    continue;
                }
                DeviceProfile dp = mContainer == null ? null : mContainer.getDeviceProfile();
                mRunningWindowAnim[i] = RunningWindowAnim.wrap(windowAnimation);
                windowAnimation.start(mContext, dp, velocityPxPerMs);
            }
            homeAnimFactory.setSwipeVelocity(velocityPxPerMs.y);
            homeAnimFactory.playAtomicAnimation(velocityPxPerMs.y);
            mLauncherTransitionController = null;

            if (mRecentsView != null) {
                AnimatorSet animatorSet = new AnimatorSet();
                mRecentsView.onPrepareGestureEndAnimation(animatorSet, mGestureState.getEndTarget(),
                        mRemoteTargetHandles, /* isHandlingAtomicEvent= */ true);
                animatorSet.setDuration(0).start();
            }
        } else if (mGestureState.getEndTarget() == REJECT_HOME) {
            if (mAviumFreeformCommitPending) {
                startAviumFreeformPullAnimation(start, velocityPxPerMs);
            } else {
                AnimatorSet animatorSet = new AnimatorSet();
                AnimationSuccessListener successListener = new AnimationSuccessListener() {
                    @Override
                    public void onAnimationSuccess(Animator animator) {
                        mGestureState.setState(STATE_END_TARGET_ANIMATION_FINISHED);
                    }
                };
                if (start > REJECT_HOME_ANIM_MINIMUM_SHIFT) {
                    // Animate directly from start to 0
                    ValueAnimator directAnim = mCurrentShift.animateToValue(start, 0f);
                    directAnim.setDuration(duration);
                    directAnim.setInterpolator(interpolator);
                    directAnim.addListener(successListener);
                    animatorSet.play(directAnim);
                } else {
                    // Animate from start to REJECT_HOME_ANIM_MINIMUM_SHIFT
                    // Then from REJECT_HOME_ANIM_MINIMUM_SHIFT to 0
                    //
                    // Calculate the duration of each animation based on the proportion of the total
                    // effect. EG down and up should go at the same rate (~handwaving interpolation~)
                    // Down displacement is always MINIMUM_SHIFT to 0
                    // Up displacement is from start to MINIMUM_SHIFT
                    float goingUpDistance = REJECT_HOME_ANIM_MINIMUM_SHIFT - start;
                    float goingDownDistance = REJECT_HOME_ANIM_MINIMUM_SHIFT;
                    float totalDistanceToCover = goingUpDistance + goingDownDistance;
                    long goingUpDuration =
                            (long) (duration * (goingUpDistance / totalDistanceToCover));
                    long goingDownDuration = duration - goingUpDuration;

                    ValueAnimator goingUpAnim = mCurrentShift.animateToValue(
                            start, REJECT_HOME_ANIM_MINIMUM_SHIFT);
                    ValueAnimator goingDownAnim = mCurrentShift.animateToValue(
                            REJECT_HOME_ANIM_MINIMUM_SHIFT, 0f);
                    goingUpAnim.setDuration(goingUpDuration);
                    goingDownAnim.setDuration(goingDownDuration);
                    goingDownAnim.addListener(successListener);
                    animatorSet.play(goingUpAnim);
                    animatorSet.play(goingDownAnim).after(goingUpAnim);
                }
                animatorSet.setInterpolator(interpolator);
                animatorSet.start();
                mRunningWindowAnim = new RunningWindowAnim[]{RunningWindowAnim.wrap(animatorSet)};
            }
        } else {
            AnimatorSet animatorSet = new AnimatorSet();
            ValueAnimator windowAnim = mCurrentShift.animateToValue(start, end);
            windowAnim.addUpdateListener(valueAnimator -> {
                computeRecentsScrollIfInvisible();
            });
            windowAnim.addListener(new AnimationSuccessListener() {
                @Override
                public void onAnimationSuccess(Animator animator) {
                    if (mRecentsAnimationController == null) {
                        // If the recents animation is interrupted, we still end the running
                        // animation (not canceled) so this is still called. In that case, we can
                        // skip doing any future work here for the current gesture.
                        return;
                    }
                    if (mRecentsView != null) {
                        int taskToLaunch = mRecentsView.getNextPage();
                        int runningTask = getLastAppearedTaskIndex();
                        boolean hasStartedNewTask = hasStartedNewTask();
                        if (target == NEW_TASK && taskToLaunch == runningTask
                                && !hasStartedNewTask) {
                            // We are about to launch the current running task, so use LAST_TASK
                            // state instead of NEW_TASK. This could happen, for example, if our
                            // scroll is aborted after we determined the target to be NEW_TASK.
                            mGestureState.setEndTarget(LAST_TASK);
                        } else if (target == LAST_TASK && hasStartedNewTask) {
                            // We are about to re-launch the previously running task, but we can't
                            // just finish the controller like we normally would because that would
                            // instead resume the last task that appeared, and not ensure that this
                            // task is restored to the top. To address this, re-launch the task as
                            // if it were a new task.
                            mGestureState.setEndTarget(NEW_TASK);
                        }
                    }
                    mGestureState.setState(STATE_END_TARGET_ANIMATION_FINISHED);
                }
            });
            animatorSet.play(windowAnim);
            if (mRecentsView != null) {
                mRecentsView.onPrepareGestureEndAnimation(
                        animatorSet,
                        mGestureState.getEndTarget(),
                        mRemoteTargetHandles,
                        mGestureState.isHandlingAtomicEvent());
            }
            animatorSet.setDuration(duration).setInterpolator(interpolator);
            animatorSet.start();
            mRunningWindowAnim = new RunningWindowAnim[]{RunningWindowAnim.wrap(animatorSet)};
        }
    }

    private void handOffAnimation(PointF velocityPxPerMs) {
        // This function is not guaranteed to be called inside a frame. We try to access the frame
        // time immediately, but if we're not inside a frame we must post a callback to be run at
        // the beginning of the next frame.
        try  {
            handOffAnimationInternal(Choreographer.getInstance().getFrameTime(), velocityPxPerMs);
        } catch (IllegalStateException e) {
            Choreographer.getInstance().postFrameCallback(
                    frameTimeNanos -> handOffAnimationInternal(
                            frameTimeNanos / TimeUtils.NANOS_PER_MS, velocityPxPerMs));
        }
    }

    private void handOffAnimationInternal(long timestamp, PointF velocityPxPerMs) {
        if (mRecentsAnimationController == null) {
            return;
        }

        Pair<RemoteAnimationTarget[], WindowAnimationState[]> targetsAndStates =
                extractTargetsAndStates(
                        mRemoteTargetHandles, timestamp, velocityPxPerMs);
        mRecentsAnimationController.handOffAnimation(
                targetsAndStates.first, targetsAndStates.second);
        ActiveGestureProtoLogProxy.logHandOffAnimation();
    }

    private int calculateWindowRotation(RemoteAnimationTarget runningTaskTarget,
            RecentsOrientedState orientationState) {
        if (runningTaskTarget.rotationChange != 0) {
            return Math.abs(runningTaskTarget.rotationChange) == ROTATION_90
                    ? ROTATION_270 : ROTATION_90;
        } else {
            return orientationState.getDisplayRotation();
        }
    }

    /**
     * Creates the animation from full screen task to Picture-in-Picture window.
     * @param runningTaskTarget The target that is entering PiP.
     * @param fadeOutTarget If not null, a target that animates alongside the PiP target,
     *                      but fades out during the transition. Shares bounds from PiP target.
     */
    @Nullable
    private SwipePipToHomeAnimator createWindowAnimationToPip(HomeAnimationFactory homeAnimFactory,
            RemoteAnimationTarget runningTaskTarget, @Nullable RemoteAnimationTarget fadeOutTarget,
            float startProgress) {
        if (mRecentsView == null) {
            // Overview was destroyed, bail early.
            return null;
        }
        // Directly animate the app to PiP (picture-in-picture) mode
        final ActivityManager.RunningTaskInfo taskInfo = runningTaskTarget.taskInfo;
        final RecentsOrientedState orientationState = mRemoteTargetHandles[0].getTaskViewSimulator()
                .getOrientationState();
        final int windowRotation = calculateWindowRotation(runningTaskTarget, orientationState);
        final int homeRotation = orientationState.getRecentsActivityRotation();

        final Matrix[] homeToWindowPositionMaps = new Matrix[mRemoteTargetHandles.length];
        final RectF startRect = updateProgressForStartRect(homeToWindowPositionMaps,
                startProgress)[0];
        final Matrix homeToWindowPositionMap = homeToWindowPositionMaps[0];
        // Move the startRect to Launcher space as floatingIconView runs in Launcher
        final Matrix windowToHomePositionMap = new Matrix();
        homeToWindowPositionMap.invert(windowToHomePositionMap);
        windowToHomePositionMap.mapRect(startRect);

        final Rect hotseatKeepClearArea = getKeepClearAreaForHotseat();
        final Rect destinationBounds = SystemUiProxy.INSTANCE.get(mContext)
                .startSwipePipToHome(taskInfo,
                        homeRotation,
                        hotseatKeepClearArea);
        if (destinationBounds == null) {
            // No destination bounds returned from SystemUI, bail early.
            return null;
        }
        final SwipePipToHomeAnimator.Builder builder = new SwipePipToHomeAnimator.Builder()
                .setContext(mContext)
                .setTaskId(runningTaskTarget.taskId)
                .setActivityInfo(taskInfo.topActivityInfo)
                .setAppIconSizePx(mDp.getWorkspaceProfile().getIconSizePx())
                .setLeash(fadeOutTarget != null ? fadeOutTarget.leash : runningTaskTarget.leash)
                .setSourceRectHint(
                        runningTaskTarget.taskInfo.pictureInPictureParams.getSourceRectHint())
                .setAppBounds(taskInfo.configuration.windowConfiguration.getBounds())
                .setHomeToWindowPositionMap(homeToWindowPositionMap)
                .setStartBounds(startRect)
                .setDestinationBounds(destinationBounds)
                .setPipResources(mRecentsView.getPipResources())
                .setAttachedView(mRecentsView)
                .setFadeOut(fadeOutTarget != null);
        // We would assume home and app window always in the same rotation While homeRotation
        // is not ROTATION_0 (which implies the rotation is turned on in launcher settings).
        if (homeRotation == ROTATION_0
                && (windowRotation == ROTATION_90 || windowRotation == ROTATION_270)) {
            builder.setFromRotation(mRemoteTargetHandles[0].getTaskViewSimulator(), windowRotation,
                    taskInfo.displayCutoutInsets);
        } else if (taskInfo.displayCutoutInsets != null) {
            builder.setDisplayCutoutInsets(taskInfo.displayCutoutInsets);
        }
        final SwipePipToHomeAnimator swipePipToHomeAnimator = builder.build();
        AnimatorPlaybackController activityAnimationToHome =
                homeAnimFactory.createActivityAnimationToHome();
        swipePipToHomeAnimator.addAnimatorListener(new AnimatorListenerAdapter() {
            private boolean mHasAnimationEnded;
            @Override
            public void onAnimationStart(Animator animation) {
                if (mHasAnimationEnded) return;
                // Ensure Launcher ends in NORMAL state
                activityAnimationToHome.dispatchOnStart();
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (mHasAnimationEnded) return;
                mHasAnimationEnded = true;
                activityAnimationToHome.getAnimationPlayer().end();
                if (mRecentsAnimationController == null) {
                    // If the recents animation is interrupted, we still end the running
                    // animation (not canceled) so this is still called. In that case, we can
                    // skip doing any future work here for the current gesture.
                    return;
                }
                // Finalize the state and notify of the change
                mGestureState.setState(STATE_END_TARGET_ANIMATION_FINISHED);
            }
        });
        setupWindowAnimationToHome(new RectFSpringAnim[]{swipePipToHomeAnimator});
        return swipePipToHomeAnimator;
    }

    private Rect getKeepClearAreaForHotseat() {
        Rect keepClearArea;
        final int heightPx = mDp.getDeviceProperties().getHeightPx();
        final int widthPx = mDp.getDeviceProperties().getWidthPx();
        // the keep clear area in global screen coordinates, in pixels
        if (mDp.getDeviceProperties().isPhone()) {
            if (mDp.isSeascape()) {
                // in seascape the Hotseat is on the left edge of the screen
                keepClearArea = new Rect(
                        0,
                        0,
                        mDp.getHotseatProfile().getBarSizePx(),
                        heightPx
                );
            } else if (mDp.getDeviceProperties().isLandscape()) {
                // in landscape the Hotseat is on the right edge of the screen
                keepClearArea = new Rect(widthPx - mDp.getHotseatProfile().getBarSizePx(), 0,
                        widthPx, heightPx);
            } else {
                // in portrait mode the Hotseat is at the bottom of the screen
                keepClearArea = new Rect(
                        0,
                        heightPx - mDp.getHotseatProfile().getBarSizePx(),
                        widthPx,
                        heightPx
                );
            }
        } else {
            // large screens have Hotseat always at the bottom of the screen
            keepClearArea = new Rect(0, heightPx - mDp.getHotseatProfile().getBarSizePx(),
                    widthPx, heightPx);
        }
        return keepClearArea;
    }

    /**
     * Notifies to start intercepting touches in the app window and hide the divider bar if needed.
     * @see RecentsAnimationController#enableInputConsumer()
     */
    private void startInterceptingTouchesForGesture() {
        if (mRecentsAnimationController == null || !mStartMovingTasks) {
            return;
        }

        mRecentsAnimationController.enableInputConsumer();

        // Hide the divider as it starts intercepting touches in the app window.
        setDividerShown(false /*showDivider*/);
    }

    private void computeRecentsScrollIfInvisible() {
        if (mRecentsView != null && mRecentsView.getVisibility() != View.VISIBLE) {
            // Views typically don't compute scroll when invisible as an optimization,
            // but in our case we need to since the window offset depends on the scroll.
            mRecentsView.computeScroll();
        }
    }

    private void continueComputingRecentsScrollIfNecessary() {
        if (!mGestureState.hasState(STATE_RECENTS_SCROLLING_FINISHED)
                && !mStateCallback.hasStates(STATE_HANDLER_INVALIDATED)
                && !mAnimationCanceled
                && mRecentsView != null) {
            computeRecentsScrollIfInvisible();
            mRecentsView.postOnAnimation(this::continueComputingRecentsScrollIfNecessary);
        }
    }

    /**
     * Creates an animation that transforms the current app window into the home app.
     * @param startProgress The progress of {@link #mCurrentShift} to start the window from.
     * @param homeAnimationFactory The home animation factory.
     */
    @Override
    protected RectFSpringAnim[] createWindowAnimationToHome(float startProgress,
            HomeAnimationFactory homeAnimationFactory) {
        RectFSpringAnim[] anim =
                super.createWindowAnimationToHome(startProgress, homeAnimationFactory);
        setupWindowAnimationToHome(anim);
        return anim;
    }

    @VisibleForTesting
    @NonNull
    protected AnimationSuccessListener getWindowAnimationToHomeListener() {
        return new AnimationSuccessListener() {

            @Override
            public void onAnimationEnd(Animator animation) {
                super.onAnimationEnd(animation);
                if (mRecentsView != null) {
                    final RECENTS_VIEW rv = mRecentsView;
                    rv.post(rv::resetTaskVisuals);
                }
            }

            @Override
            public void onAnimationSuccess(Animator animator) {
                // Make sure recents is in its final state
                maybeUpdateRecentsAttachedState(false);
                mContainerInterface.onSwipeUpToHomeComplete();
            }
        };
    }

    private void setupWindowAnimationToHome(RectFSpringAnim[] anims) {
        anims[0].addOnUpdateListener((r, p) -> {
            updateSysUiFlags(Math.max(p, getCurrentShiftValue()));
        });
        anims[0].addAnimatorListener(getWindowAnimationToHomeListener());
        if (mRecentsAnimationTargets != null) {
            mRecentsAnimationTargets.addReleaseCheck(anims[0]);
        }
    }

    public void onConsumerAboutToBeSwitched() {
        // In the off chance that the gesture ends before Launcher is started, we should clear
        // the callback here so that it doesn't update with the wrong state
        resetLauncherListeners();
        if (mGestureState.isRecentsAnimationRunning() && mGestureState.getEndTarget() != null
                && !mGestureState.getEndTarget().isLauncher) {
            // Continued quick switch.
            cancelCurrentAnimation();
        } else {
            mStateCallback.setStateOnUiThread(STATE_FINISH_WITH_NO_END);
            reset();
        }
    }

    @UiThread
    private void resumeLastTask() {
        if (mAnimationCanceled) {
            ActiveGestureProtoLogProxy.logEarlyExitForCanceledAnimation("resumeLastTask");
            return;
        }
        if (mRecentsAnimationController != null) {
            mRecentsAnimationController.finish(
                    /* toHome= */ false,
                    /* onFinishComplete= */ null,
                    /* reason= */ new ActiveGestureLog.CompoundString(
                            "AbsSwipeUpHandler.resumeLastTask"));
        }
        doLogGesture(LAST_TASK, null);
        reset();
    }

    @UiThread
    private void finishRejectHome() {
        if (mAnimationCanceled) {
            ActiveGestureProtoLogProxy.logEarlyExitForCanceledAnimation("finishRejectHome");
            return;
        }
        final boolean toHome = mAviumFreeformFinishToHome;
        mAviumFreeformFinishToHome = false;
        if (mRecentsAnimationController != null) {
            mRecentsAnimationController.finish(
                    /* toHome= */ toHome,
                    /* onFinishComplete= */ null,
                    /* reason= */ new ActiveGestureLog.CompoundString(
                            toHome ? "AbsSwipeUpHandler.finishAviumFreeform"
                                   : "AbsSwipeUpHandler.finishRejectHome"));
        }
        doLogGesture(REJECT_HOME, null);
        reset();
    }

    @UiThread
    private void startNewTask() {
        // Launch the task user scrolled to (mRecentsView.getNextPage()).
        startNewTask(mRecentsView == null ? null : mRecentsView.getNextPageTaskView());
    }

    @UiThread
    private void startNewTask(@Nullable TaskView taskToLaunch) {
        doLogGesture(NEW_TASK, taskToLaunch);
        startNewTask(taskToLaunch, success -> {
            if (!success) {
                reset();
                // We couldn't launch the task, so take user to overview so they can
                // decide what to do instead of staying in this broken state.
                endLauncherTransitionController();
                updateSysUiFlags(1 /* windowProgress == overview */);
            }
        });
    }

    /**
     * Called when we successfully startNewTask() on the task that was previously running. Normally
     * we call resumeLastTask() when returning to the previously running task, but this handles a
     * specific edge case: if we switch from A to B, and back to A before B appears, we need to
     * start A again to ensure it stays on top.
     */
    @CallSuper
    protected void onRestartPreviouslyAppearedTask() {
        // Finish the controller here, since we won't get onTaskAppeared() for a task that already
        // appeared.
        if (mRecentsAnimationController != null) {
            mRecentsAnimationController.finish(
                    /* toHome= */ false,
                    /* onfinishComplete= */ null,
                    /* reason= */ new ActiveGestureLog.CompoundString(
                            "AbsSwipeUpHandler.onRestartPreviouslyAppearedTask"));
        }
        reset();
    }

    private void reset() {
        mStateCallback.setStateOnUiThread(STATE_HANDLER_INVALIDATED);
        if (mContainer != null) {
            mContainer.removeEventCallback(EVENT_DESTROYED, mLauncherOnDestroyCallback);
        }
        resetOverviewGestureState();
    }

    /**
     * Cancels any running animation so that the active target can be overriden by a new swipe
     * handler (in case of quick switch).
     */
    private void cancelCurrentAnimation() {
        ActiveGestureProtoLogProxy.logAbsSwipeUpHandlerCancelCurrentAnimation();
        mAnimationCanceled = true;
        mAviumGestureEnded = true;
        dismissAviumFreeformOverlay(/* immediate= */ true);
        mCurrentShift.cancelAnimation();
        resetOverviewGestureState();

        // Cleanup when switching handlers
        mInputConsumerProxy.unregisterOnTouchDownCallback();
        mContextInitListener.unregister("AbsSwipeUpHandler.cancelCurrentAnimation");
        mActivityRestartListener.unregister();
        mTaskSnapshotCache.clear();
    }


    private void invalidateHandler() {
        if (!mContainerInterface.isInLiveTileMode() || mGestureState.getEndTarget() != RECENTS) {
            mInputConsumerProxy.destroy();
            mTaskAnimationManager.setLiveTileCleanUpHandler(null);
        }
        mInputConsumerProxy.unregisterOnTouchDownCallback();
        endRunningWindowAnim(false);

        if (mGestureEndCallback != null) {
            mGestureEndCallback.run();
        }
        finishGestureAnimationIfLauncherIsGone();

        mContextInitListener.unregister("AbsSwipeUpHandler.invalidateHandler");
        mActivityRestartListener.unregister();
        mTaskSnapshotCache.clear();

        updateDeferStateForFlag(HANDLER_VALID, false);
    }

    private void updateDeferStateForFlag(@DeferLifecycleOnDestroyFlag int flag, boolean enabled) {
        if (enabled) {
            mDeferLifecycleOnDestroyFlags |= flag;
        } else {
            mDeferLifecycleOnDestroyFlags &= ~flag;
        }
        if (mDeferLifecycleOnDestroyFlags == 0) {
            for (LifecycleTracker tracker:
                    LauncherComponentProvider.get(mContext).getLifecycleTrackers()) {
                tracker.trackLifecycleOnDestroy(this, 1000L);
            }
        }
    }

    private void invalidateHandlerWithLauncher() {
        mAviumGestureEnded = true;
        if (mAviumFreeformLaunched
                && mContainer instanceof QuickstepLauncher
                && mRecentsView != null) {
            mRecentsView.setAlpha(0f);
        }
        endLauncherTransitionController();
        dismissAviumOverlayPreserveBackdropExit();
        if (!mAviumFreeformLaunched
                && mAviumBackdropExitAnim != null
                && mAviumBackdropExitAnim.isRunning()) {
            reapplyAviumBackdropExitFrame();
        }

        if (mAviumFreeformLaunched && mContainer instanceof QuickstepLauncher) {
            ((QuickstepLauncher) mContainer).getStateManager()
                    .goToState(LauncherState.NORMAL, /* animated= */ false);
            finishAviumReleaseBlur();
        }

        if (mRecentsView != null) {
            mRecentsView.onGestureAnimationEnd();
            if (mAviumFreeformLaunched) {
                mRecentsView.setAlpha(1f);
            }
        }
        runGestureAnimationEndCallback(GestureAnimationEndResult.NORMAL);
        resetLauncherListeners();
    }

    private void finishGestureAnimationIfLauncherIsGone() {
        if (mStateCallback.hasStates(STATE_LAUNCHER_PRESENT)) {
            return;
        }
        if (mGestureAnimationEndCallback == null) {
            return;
        }
        // A pending recents animation can still finish back to the previous app after Launcher is
        // destroyed. Wait for TaskAnimationManager to force-finish it before retrying the command.
        Log.w(TAG, "Recovering overview command after Launcher was destroyed during recents");
        ActiveGestureProtoLogProxy.logOverviewCommandRecoveredAfterLauncherGone();
        mTaskAnimationManager.onLauncherDestroyed(
                () -> runGestureAnimationEndCallback(GestureAnimationEndResult.LAUNCHER_DESTROYED));
    }

    private void runGestureAnimationEndCallback(GestureAnimationEndResult result) {
        mGestureAnimationEndResult = result;
        Runnable callback = mGestureAnimationEndCallback;
        mGestureAnimationEndCallback = null;
        if (callback != null) {
            callback.run();
        }
    }

    private void endLauncherTransitionController() {
        mHasEndedLauncherTransition = true;

        if (mLauncherTransitionController != null) {
            if (mAviumFreeformLaunched) {
                mLauncherTransitionController.getNormalController().getAnimationPlayer().cancel();
            } else {
                // End the animation, but stay at the same visual progress.
                mLauncherTransitionController.getNormalController().dispatchSetInterpolator(
                        t -> Utilities.boundToRange(getCurrentShiftValue(), 0, 1));
                mLauncherTransitionController.getNormalController().getAnimationPlayer().end();
            }
            mLauncherTransitionController = null;
        }

        if (mRecentsView != null) {
            mRecentsView.abortScrollerAnimation();
        }
    }

    /**
     * Unlike invalidateHandlerWithLauncher, this is called even when switching consumers, e.g. on
     * continued quick switch gesture, which cancels the previous handler but doesn't invalidate it.
     */
    private void resetLauncherListeners() {
        if (mContainer != null) {
            mContainer.removeEventCallback(EVENT_STARTED, mLauncherOnStartCallback);
            mContainer.removeEventCallback(EVENT_DESTROYED, mLauncherOnDestroyCallback);

            mContainer.getRootView().setOnApplyWindowInsetsListener(null);
        }
        if (mRecentsView != null) {
            mRecentsView.removeOnScrollChangedListener(mOnRecentsScrollListener);
        }
        mGestureState.getContainerInterface().setOnDeferredActivityLaunchCallback(null);
    }

    private void resetStateForAnimationCancel() {
        if (mAviumFreeformLaunched && mContainer instanceof QuickstepLauncher) {
            dismissAviumFreeformOverlay(/* immediate= */ true);
            ((QuickstepLauncher) mContainer).getStateManager()
                    .goToState(LauncherState.NORMAL, /* animated= */ false);
            finishAviumReleaseBlur();
            if (mRecentsView != null) {
                mRecentsView.setAlpha(1f);
            }
        } else {
            boolean wasVisible = mWasLauncherAlreadyVisible || mGestureStarted;
            mContainerInterface.onTransitionCancelled(wasVisible, mGestureState.getEndTarget());
            dismissAviumFreeformOverlay(/* immediate= */ true);
        }

        // Leave the pending invisible flag, as it may be used by wallpaper open animation.
        if (mContainer != null) {
            mContainer.clearForceInvisibleFlag(INVISIBLE_BY_STATE_HANDLER);
        }
    }

    protected void switchToScreenshot() {
        if (!hasTargets()) {
            // If there are no targets, then we don't need to capture anything
            mStateCallback.setStateOnUiThread(STATE_SCREENSHOT_CAPTURED);
        } else {
            // If we already have cached screenshot(s) from running tasks, skip update
            boolean shouldUpdate = false;
            int[] runningTaskIds = mGestureState.getRunningTaskIds(mIsSwipeForSplit);
            for (int id : runningTaskIds) {
                if (!mTaskSnapshotCache.containsKey(id)) {
                    shouldUpdate = true;
                    break;
                }
            }

            if (mRecentsAnimationController != null) {
                // Update the screenshot of the task
                if (shouldUpdate) {
                    UI_HELPER_EXECUTOR.execute(() -> {
                        RecentsAnimationController recentsAnimationController =
                                mRecentsAnimationController;
                        if (recentsAnimationController == null) return;
                        for (int id : runningTaskIds) {
                            mTaskSnapshotCache.put(
                                    id, recentsAnimationController.screenshotTask(id));
                        }

                        MAIN_EXECUTOR.execute(() -> {
                            updateThumbnail();
                            setScreenshotCapturedState();
                        });
                    });
                    return;
                }

                updateThumbnail();
            }

            setScreenshotCapturedState();
        }
    }

    // Returns whether finish transition was posted.
    private void updateThumbnail() {
        if (mGestureState.getEndTarget() == HOME
                || mGestureState.getEndTarget() == NEW_TASK
                || mRecentsView == null) {
            // Capture the screenshot before finishing the transition to home or quickswitching to
            // ensure it's taken in the correct orientation, but no need to update the thumbnail.
            return;
        }
    }

    private void setScreenshotCapturedState() {
        // If we haven't posted a draw callback, set the state immediately.
        TraceHelper.INSTANCE.beginSection(SCREENSHOT_CAPTURED_EVT);
        mStateCallback.setStateOnUiThread(STATE_SCREENSHOT_CAPTURED);
        TraceHelper.INSTANCE.endSection();
    }

    private void finishCurrentTransitionToRecents() {
        mAviumGestureEnded = true;
        dismissAviumOverlayPreserveBackdropExit();
        mStateCallback.setStateOnUiThread(STATE_CURRENT_TASK_FINISHED);
        if (mRecentsAnimationController != null) {
            mRecentsAnimationController.detachNavigationBarFromApp(true);
        }
    }

    private void finishCurrentTransitionToHome() {
        mAviumGestureEnded = true;
        dismissAviumOverlayPreserveBackdropExit();
        if (!hasTargets() || mRecentsAnimationController == null) {
            // If there are no targets or the animation not started, then there is nothing to finish
            mStateCallback.setStateOnUiThread(STATE_CURRENT_TASK_FINISHED);
            maybeAbortSwipePipToHome();
        } else {
            maybeFinishSwipePipToHome();
            finishRecentsControllerToHome(
                    () -> mStateCallback.setStateOnUiThread(STATE_CURRENT_TASK_FINISHED));
        }
        if (mSwipePipToHomeReleaseCheck != null) {
            mSwipePipToHomeReleaseCheck.setCanRelease(true);
            mSwipePipToHomeReleaseCheck = null;
        }
        doLogGesture(HOME, mRecentsView == null ? null : mRecentsView.getCurrentPageTaskView());
    }

    /**
     * Notifies SysUI that transition is aborted if applicable and also pass leash transactions
     * from Launcher to WM.
     */
    private void maybeAbortSwipePipToHome() {
        if (mIsSwipingPipToHome && mSwipePipToHomeAnimator != null) {
            SystemUiProxy.INSTANCE.get(mContext).abortSwipePipToHome(
                    mSwipePipToHomeAnimator.getTaskId(),
                    mSwipePipToHomeAnimator.getComponentName());
            mIsSwipingPipToHome = false;
        }
    }

    /**
     * Notifies SysUI that transition is finished if applicable and also pass leash transactions
     * from Launcher to WM.
     * This should happen before {@link #finishRecentsControllerToHome(Runnable)}.
     */
    private void maybeFinishSwipePipToHome() {
        if (mRecentsAnimationController == null) {
            return;
        }
        if (mIsSwipingPipToHome && mSwipePipToHomeAnimator != null) {
            mRecentsAnimationController.setFinishTaskTransaction(
                    mSwipePipToHomeAnimator.getTaskId(),
                    mSwipePipToHomeAnimator.getFinishTransaction(),
                    mSwipePipToHomeAnimator.getContentOverlay());
            mIsSwipingPipToHome = false;
        } else if (mIsSwipeForSplit && !PipFlags.isPip2ExperimentEnabled()) {
            // Transaction to hide the task to avoid flicker for entering PiP from split-screen.
            // Note: PiP2 handles entering differently, so skip if enable_pip2=true
            PictureInPictureSurfaceTransaction tx =
                    new PictureInPictureSurfaceTransaction.Builder()
                            .setAlpha(0f)
                            .build();
            tx.setShouldDisableCanAffectSystemUiFlags(false);
            int[] taskIds = TopTaskTracker.INSTANCE.get(mContext).getRunningSplitTaskIds();
            for (int taskId : taskIds) {
                mRecentsAnimationController.setFinishTaskTransaction(taskId,
                        tx, null /* overlay */);
            }
        }
    }

    protected abstract void finishRecentsControllerToHome(Runnable callback);

    private void setupLauncherUiAfterSwipeUpToRecentsAnimation() {
        if (mStateCallback.hasStates(STATE_HANDLER_INVALIDATED) || mRecentsView == null) {
            return;
        }
        endLauncherTransitionController();
        mRecentsView.onSwipeUpAnimationSuccess();
        mTaskAnimationManager.setLiveTileCleanUpHandler(() -> {
            mRecentsView.cleanupRemoteTargets();
            mInputConsumerProxy.destroy();
        });
        mTaskAnimationManager.enableLiveTileRestartListener();

        if (!betterDeskDeactivationInRecentsTransition()) {
            SystemUiProxy.INSTANCE.get(mContext).onOverviewShown(false, TAG);
        }
        doLogGesture(RECENTS, mRecentsView.getCurrentPageTaskView());
        reset();
    }

    private static boolean isNotInRecents(RemoteAnimationTarget app) {
        return app.isNotInRecents
                || app.windowConfiguration.getActivityType() == ACTIVITY_TYPE_HOME;
    }

    private boolean isOverviewGestureEnabled() {
        return LauncherPrefs.FREEFORM_GESTURE.get(mContext);
    }

    private boolean isSplitScreenOverviewGestureAction() {
        return OVERVIEW_GESTURE_ACTION_SPLIT_SCREEN.equals(
                LauncherPrefs.OVERVIEW_GESTURE_ACTION.get(mContext));
    }

    private float getOverviewGestureThreshold() {
        int progress = LauncherPrefs.FREEFORM_GESTURE_PROGRESS.get(mContext);
        return Utilities.boundToRange(progress / 10f, 1f, 5f);
    }

    private boolean mHasSplitScreenGestureStarted = false;
    private boolean mIsFreeformVibrating = false;

    private final Runnable mFreeformVibrateRunnable = new Runnable() {
        @Override
        public void run() {
            if (mIsFreeformVibrating) {
                VibratorWrapper.INSTANCE.get(mContext).vibrate(
                        android.os.VibrationEffect.createPredefined(
                                android.os.VibrationEffect.EFFECT_TICK));
                MAIN_EXECUTOR.getHandler().postDelayed(this, 50);
            }
        }
    };

    private void startFreeformVibration() {
        if (!mIsFreeformVibrating) {
            mIsFreeformVibrating = true;
            Toast.makeText(
                    mContext,
                    R.string.freeform_gesture_threshold_reached,
                    Toast.LENGTH_SHORT).show();
            mFreeformVibrateRunnable.run();
            animateFreeformScale(true);
        }
    }

    private void resetOverviewGestureState() {
        stopFreeformFeedback();
        mHasSplitScreenGestureStarted = false;
    }

    private void stopFreeformFeedback() {
        if (mIsFreeformVibrating) {
            mIsFreeformVibrating = false;
            MAIN_EXECUTOR.getHandler().removeCallbacks(mFreeformVibrateRunnable);
            animateFreeformScale(false);
        }
    }

    private ValueAnimator mFreeformScaleAnimator;
    private final Matrix mFreeformScaleMatrix = new Matrix();
    private float mCurrentFreeformScale = 1f;

    private void animateFreeformScale(boolean isScalingDown) {
        if (mFreeformScaleAnimator != null) {
            mFreeformScaleAnimator.cancel();
        }
        float targetScale = isScalingDown ? 0.95f : 1f;
        mFreeformScaleAnimator = ValueAnimator.ofFloat(mCurrentFreeformScale, targetScale);
        mFreeformScaleAnimator.setDuration(150);
        mFreeformScaleAnimator.setInterpolator(com.android.app.animation.Interpolators.DECELERATE);
        mFreeformScaleAnimator.addUpdateListener(animation -> {
            mCurrentFreeformScale = (float) animation.getAnimatedValue();
            float pivotX = mDp.getDeviceProperties().getWidthPx() / 2f;
            float pivotY = mDp.getDeviceProperties().getHeightPx() / 2f;
            mFreeformScaleMatrix.setScale(mCurrentFreeformScale, mCurrentFreeformScale, pivotX, pivotY);

            float radiusProgress = (1f - mCurrentFreeformScale) / 0.05f;
            float maxRadius = com.android.quickstep.util.TaskCornerRadius.get(mContext);
            float radius = radiusProgress * maxRadius;

            if (mRemoteTargetHandles != null) {
                for (RemoteTargetHandle handle : mRemoteTargetHandles) {
                    TaskViewSimulator tvs = handle.getTaskViewSimulator();
                    TransformParams params = handle.getTransformParams();
                    tvs.setTaskRectTransform(mCurrentFreeformScale == 1f ? null : mFreeformScaleMatrix);
                    params.setCornerRadius(radius <= 0f ? -1f : radius);
                    tvs.apply(params);
                }
            }
        });
        mFreeformScaleAnimator.start();
    }

    private void updateOverviewGestureProgress(float windowProgress) {
        if (!isOverviewGestureEnabled()
                || (isAviumGestureEnabled() && !isSplitScreenOverviewGestureAction())) {
            return;
        }

        if (isSplitScreenOverviewGestureAction()) {
            updateSplitScreenGestureProgress(windowProgress);
            return;
        }

        if (windowProgress >= getOverviewGestureThreshold()) {
            startFreeformVibration();
        } else {
            stopFreeformFeedback();
        }
    }

    private void updateSplitScreenGestureProgress(float windowProgress) {
        if (windowProgress < getOverviewGestureThreshold() || mHasSplitScreenGestureStarted) {
            return;
        }

        TaskInfo runningTask = getRunningTaskInfo();
        if (runningTask == null || runningTask.taskId == -1) {
            return;
        }

        TaskView taskView = getGestureSplitTaskView(runningTask.taskId);
        if (taskView == null) {
            return;
        }

        mHasSplitScreenGestureStarted = true;
        VibratorWrapper.INSTANCE.get(mContext).vibrate(
                android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_TICK));
        finishRecentsTouchForSplit(taskView);
        postStartSplitScreenFromGesture(runningTask.taskId);
    }

    @Nullable
    private TaskView getGestureSplitTaskView(int taskId) {
        if (mRecentsView == null) {
            return null;
        }
        TaskView taskView = mRecentsView.getTaskViewByTaskId(taskId);
        if (taskView != null) {
            return taskView;
        }
        return mRecentsView.getCurrentPageTaskView();
    }

    private void finishRecentsTouchForSplit(TaskView taskView) {
        if (mRecentsView == null) {
            return;
        }
        mRecentsView.prepareForGestureSplitSelect(taskView);
    }

    private void postStartSplitScreenFromGesture(int taskId) {
        MAIN_EXECUTOR.post(() -> {
            if (mRecentsView == null) {
                return;
            }
            mRecentsView.runOnPageScrollsInitialized(() ->
                    mRecentsView.postOnAnimation(() -> mRecentsView.postOnAnimation(() -> {
                        if (mHasSplitScreenGestureStarted) {
                            startSplitScreenFromGesture(taskId);
                        }
                    })));
        });
    }

    private GestureEndTarget maybeStartOverviewGestureAction() {
        if (!isOverviewGestureEnabled()) {
            return null;
        }
        if (!isSplitScreenOverviewGestureAction() && isAviumGestureEnabled()) {
            return null;
        }
        if (isSplitScreenOverviewGestureAction()) {
            return mHasSplitScreenGestureStarted ? RECENTS : null;
        }
        if (mCurrentShift.value < getOverviewGestureThreshold()) {
            return null;
        }

        TaskInfo runningTask = getRunningTaskInfo();
        if (runningTask == null || runningTask.taskId == -1) {
            return null;
        }
        startFreeformByLmoBroadcast(runningTask);
        return HOME;
    }

    private boolean startSplitScreenFromGesture(int taskId) {
        if (mRecentsView == null || mContainer == null) {
            return false;
        }
        TaskView taskView = mRecentsView.getTaskViewByTaskId(taskId);
        if (taskView == null) {
            taskView = mRecentsView.getCurrentPageTaskView();
        }
        if (taskView == null) {
            return false;
        }

        TaskContainer taskContainer = taskView.getTaskContainerById(taskId);
        if (taskContainer == null) {
            taskContainer = taskView.getFirstTaskContainer();
        }
        if (taskContainer == null) {
            return false;
        }

        List<SplitPositionOption> splitOptions = mRecentsView.getPagedOrientationHandler()
                .getSplitPositionOptions(mContainer.getDeviceProfile());
        if (splitOptions.isEmpty()) {
            return false;
        }

        mRecentsView.initiateSplitSelect(
                taskContainer,
                splitOptions.get(0).stagePosition,
                StatsLogManager.LauncherEvent.LAUNCHER_OVERVIEW_ACTIONS_SPLIT);
        return true;
    }

    @Nullable
    private TaskInfo getRunningTaskInfo() {
        TopTaskTracker.CachedTaskInfo runningTask = mGestureState.getRunningTask();
        return runningTask == null ? null : runningTask.getLegacyBaseTask();
    }

    private void startFreeformByLmoBroadcast(@NonNull TaskInfo taskInfo) {
        Intent intent = new Intent(LMO_FREEFORM_INTENT).setPackage(LMO_FREEFORM_PACKAGE);

        ComponentName topActivity = taskInfo.topActivity != null
                ? taskInfo.topActivity
                : taskInfo.baseActivity;
        String packageName = topActivity != null
                ? topActivity.getPackageName()
                : null;
        String activityName = topActivity != null
                ? topActivity.getClassName()
                : null;

        if (packageName == null || activityName == null) {
            return;
        }

        final boolean useAvium = Settings.System.getInt(
                mContext.getContentResolver(), SETTING_FREEFORM_BACKEND, 0) == FREEFORM_BACKEND_AVIUM;
        if (useAvium) {
            Intent aviumIntent = new Intent(AVIUM_POPUP_INTENT);
            aviumIntent.putExtra("packageName", packageName);
            aviumIntent.putExtra("activityName", activityName);
            mContext.sendBroadcast(aviumIntent);
            return;
        }

        intent.putExtra("packageName", packageName);
        intent.putExtra("activityName", activityName);
        intent.putExtra("userId", taskInfo.userId);
        intent.putExtra("taskId", taskInfo.taskId);
        mContext.sendBroadcast(intent);
    }

    protected void performHapticFeedback() {
        if (msdlFeedback()) {
            mMSDLPlayerWrapper.playToken(MSDLToken.SWIPE_THRESHOLD_INDICATOR);
        } else {
            VibratorWrapper.INSTANCE.get(mContext).vibrate(OVERVIEW_HAPTIC);
        }
    }

    /**
     * The returned Consumer has strong ref to RecentsView and thus Launcher activity. Caller should
     * ensure it clears the ref to returned consumer once gesture is ended.
     */
    public Consumer<MotionEvent> getRecentsViewDispatcher(float navbarRotation) {
        if (mRecentsView == null) {
            return null;
        }
        Consumer<MotionEvent> recentsDispatcher = mRecentsView.getEventDispatcher(navbarRotation);
        return ev -> {
            if (mHasSplitScreenGestureStarted) {
                return;
            }
            recentsDispatcher.accept(ev);
        };
    }

    public void setGestureEndCallback(Runnable gestureEndCallback) {
        mGestureEndCallback = gestureEndCallback;
    }

    public void setGestureAnimationEndCallback(Runnable gestureAnimationEndCallback) {
        mGestureAnimationEndCallback = gestureAnimationEndCallback;
    }

    public GestureAnimationEndResult getGestureAnimationEndResult() {
        return mGestureAnimationEndResult;
    }

    public enum GestureAnimationEndResult {
        NORMAL,
        LAUNCHER_DESTROYED,
    }

    protected void linkRecentsViewScroll() {
        if (mRecentsView == null) {
            return;
        }
        SurfaceTransactionApplier applier = new SurfaceTransactionApplier(mRecentsView);
        runActionOnRemoteHandles(remoteTargetHandle -> remoteTargetHandle.getTransformParams()
                        .setSyncTransactionApplier(applier));
        runOnRecentsAnimationStart(() ->
                mRecentsAnimationTargets.addReleaseCheck(applier));

        mRecentsView.addOnScrollChangedListener(mOnRecentsScrollListener);
        runOnRecentsAnimationStart(() -> {
            if (mRecentsView == null) {
                return;
            }
            mRecentsView.setRecentsAnimationTargets(
                    mRecentsAnimationController, mRecentsAnimationTargets);
        });

        if (DesktopModeStatus.canEnterDesktopMode(mContext)
                && !DesktopModeFlags.ENABLE_DESKTOP_WINDOWING_WALLPAPER_ACTIVITY.isTrue()) {
            if (mRecentsView.getNextPageTaskView() instanceof DesktopTaskView
                    || mRecentsView.getCurrentPageTaskView() instanceof DesktopTaskView) {
                mRecentsViewScrollLinked = false;
                return;
            }
        }

        // Disable scrolling in RecentsView for trackpad 3-finger swipe up gesture.
        if (!mGestureState.isThreeFingerTrackpadGesture()) {
            mRecentsViewScrollLinked = true;
        }
    }

    private boolean shouldLinkRecentsViewScroll() {
        return mRecentsViewScrollLinked && !isKeyboardTaskFocusPending();
    }

    private boolean isKeyboardTaskFocusPending() {
        return mRecentsView != null && mRecentsView.isKeyboardTaskFocusPending();
    }

    private void onRecentsViewScroll() {
        if (!moveWindowWithRecentsScroll()) return;
        onCurrentShiftUpdated();
    }

    protected void startNewTask(@Nullable TaskView taskToLaunch, Consumer<Boolean> resultCallback) {
        if (mAnimationCanceled) {
            ActiveGestureProtoLogProxy.logEarlyExitForCanceledAnimation("startNewTask");
            return;
        }
        if (taskToLaunch == null) {
            mContainerInterface.onLaunchTaskFailed();
            Toast.makeText(mContext, R.string.activity_not_available, LENGTH_SHORT).show();
            if (mRecentsAnimationController != null) {
                mRecentsAnimationController.finish(
                        /* toHome= */ true,
                        /* onFinishComplete= */ null,
                        /* reason= */ new ActiveGestureLog.CompoundString(
                                "AbsSwipeUpHander.startNewTask: missing task to launch"));
            }
            return;
        }
        int[] taskIds = taskToLaunch.getTaskIds();
        ActiveGestureLog.CompoundString nextTaskLog =
                ActiveGestureLog.CompoundString.newEmptyString();
        for (TaskContainer container : taskToLaunch.getTaskContainers()) {
            nextTaskLog.append("[id: %d, pkg: %s] | ",
                    container.getTask().key.id,
                    container.getTask().key.getPackageName());
        }
        mGestureState.updateLastStartedTaskIds(taskIds);
        boolean hasTaskPreviouslyAppeared = Arrays.stream(taskIds).anyMatch(
                        taskId -> mGestureState.getPreviouslyAppearedTaskIds()
                                .contains(taskId));
        if (!hasTaskPreviouslyAppeared) {
            ActiveGestureLog.INSTANCE.trackEvent(EXPECTING_TASK_APPEARED);
        }
        ActiveGestureProtoLogProxy.logStartNewTask(nextTaskLog);
        updateDeferStateForFlag(LAUNCH_WITHOUT_ANIMATION_CALLBACK_PENDING, true);
        taskToLaunch.launchWithoutAnimation(true, success -> {
            resultCallback.accept(success);
            if (success) {
                if (hasTaskPreviouslyAppeared) {
                    onRestartPreviouslyAppearedTask();
                }
            } else {
                mContainerInterface.onLaunchTaskFailed();
                if (mRecentsAnimationController != null) {
                    mRecentsAnimationController.finish(
                            /* toHome= */ true,
                            /* onFinishComplete= */ null,
                            /* reason= */ new ActiveGestureLog.CompoundString(
                                    "AbsSwipeUpHander.startNewTask: "
                                            + "launchWithoutAnimation failed"));
                }
            }
            updateDeferStateForFlag(LAUNCH_WITHOUT_ANIMATION_CALLBACK_PENDING, false);
            return Unit.INSTANCE;
        }  /* freezeTaskList */);
    }

    /**
     * Runs the given {@param action} if the recents animation has already started, or queues it
     * to be run when it this next happens.
     */
    private void runOnRecentsAnimationStart(Runnable action) {
        if (mRecentsAnimationTargets == null) {
            mRecentsAnimationStartCallbacks.add(action);
        } else {
            action.run();
        }
    }

    /**
     * TODO can we remove this now that we don't finish the controller until onTaskAppeared()?
     * @return whether the recents animation has started and there are valid app targets.
     */
    protected boolean hasTargets() {
        return mRecentsAnimationTargets != null && mRecentsAnimationTargets.hasTargets();
    }

    @Override
    public void onRecentsAnimationFinished(@NonNull RecentsAnimationController controller) {
        mRecentsAnimationController = null;
        mRecentsAnimationTargets = null;
        if (mRecentsView != null) {
            mRecentsView.setRecentsAnimationTargets(null, null);
        }
    }

    private boolean hasStartedTaskBefore(@NonNull RemoteAnimationTarget[] appearedTaskTargets) {
        return Arrays.stream(appearedTaskTargets)
                .anyMatch(mGestureState.getLastStartedTaskIdPredicate());
    }

    @Override
    public void onTasksAppeared(@NonNull RemoteAnimationTarget[] appearedTaskTargets,
            @Nullable TransitionInfo transitionInfo) {
        if (mRecentsAnimationController == null) {
            return;
        }
        final Runnable onFinishComplete = () -> {
            ActiveGestureProtoLogProxy.logAbsSwipeUpHandlerOnTasksAppeared();
            mStateCallback.setStateOnUiThread(STATE_GESTURE_CANCELLED | STATE_HANDLER_INVALIDATED);
        };
        if (!mStateCallback.hasStates(STATE_GESTURE_COMPLETED)
                && !hasStartedTaskBefore(appearedTaskTargets)) {
            // This is a special case, if a task is started mid-gesture that wasn't a part of a
            // previous quickswitch task launch, then cancel the animation back to the app
            RemoteAnimationTarget appearedTaskTarget = appearedTaskTargets[0];
            TaskInfo taskInfo = appearedTaskTarget.taskInfo;
            onInvalidTasksAppeared(
                    () -> {
                        onFinishComplete.run();
                        maybeHandleUnfinishedTaskLaunch(
                                "onTasksAppeared: unexpected task appeared mid-gesture");
                    },
                    new ActiveGestureLog.CompoundString(
                            "Unexpected task appeared id=%d, pkg=%s",
                            taskInfo.taskId,
                            taskInfo.baseIntent.getComponent().getPackageName()));
            return;
        }
        ActiveGestureLog.CompoundString forceFinishReason =
                ActiveGestureLog.CompoundString.newEmptyString();
        if (mStateCallback.hasStates(STATE_HANDLER_INVALIDATED)) {
            forceFinishReason.append("State handler was invalidated");
            onInvalidTasksAppeared(onFinishComplete, forceFinishReason);
            return;
        }
        if (!mStateCallback.hasStates(STATE_START_NEW_TASK)) {
            forceFinishReason.append("STATE_START_NEW_TASK was never set");
            onInvalidTasksAppeared(onFinishComplete, forceFinishReason);
            return;
        }
        if (!hasStartedTaskBefore(appearedTaskTargets)) {
            TaskInfo taskInfo = appearedTaskTargets[0].taskInfo;
            forceFinishReason.append("Unexpected task appeared id=%d, pkg=%s",
                    taskInfo.taskId,
                    taskInfo.baseIntent.getComponent().getPackageName());
            onInvalidTasksAppeared(() -> {
                onFinishComplete.run();
                maybeHandleUnfinishedTaskLaunch("onTasksAppeared: unexpected task appeared");
            }, forceFinishReason);
            return;
        }
        reset();
        RemoteAnimationTarget[] taskTargets = Arrays.stream(appearedTaskTargets)
                .filter(mGestureState.getLastStartedTaskIdPredicate())
                .toArray(RemoteAnimationTarget[]::new);
        if (taskTargets.length == 0) {
            forceFinishReason.append("No appeared task matching started task id");
            onInvalidTasksAppeared(onFinishComplete, forceFinishReason);
            return;
        }
        RemoteAnimationTarget taskTarget = taskTargets[0];
        TaskView taskView = mRecentsView == null
                ? null : mRecentsView.getTaskViewByTaskId(taskTarget.taskId);
        if (taskView == null || taskView.getTaskContainers().stream().noneMatch(
                TaskContainer::getShouldShowSplashView)) {
            forceFinishReason.append("Splash not needed");
            onInvalidTasksAppeared(onFinishComplete, forceFinishReason);
            return;
        }
        if (mContainer == null) {
            forceFinishReason.append("Activity destroyed");
            onInvalidTasksAppeared(onFinishComplete, forceFinishReason);
            return;
        }
        animateSplashScreenExit(mContainer, appearedTaskTargets, taskTargets);
    }

    private void maybeHandleUnfinishedTaskLaunch(@NonNull String reason) {
        GestureEndTarget endTarget = mGestureState.getEndTarget();
        // Edge cases where a gesture that would have launched/resumed a task was interrupted.
        // These are just fallback cases to prevent leaving the user in a broken state.
        ActiveGestureLog.CompoundString msg = new ActiveGestureLog.CompoundString(reason);
        if (endTarget == NEW_TASK || endTarget == LAST_TASK) {
            if (endTarget == NEW_TASK && mRecentsView != null) {
                int nextTaskIndex = mRecentsView.getCurrentPage() + 1;
                msg.append(". Attempting to start new task at index %d.", nextTaskIndex);
                startNewTask(mRecentsView.getTaskViewAt(nextTaskIndex));
            } else if (endTarget == LAST_TASK) {
                msg.append(". Attempting to resume last task.");
                resumeLastTask();
            }
            ActiveGestureProtoLogProxy.logHandleUnfinishedTaskLaunch(endTarget.toString(), msg);
        }
    }

    private void animateSplashScreenExit(
            @NonNull RECENTS_CONTAINER activity,
            @NonNull RemoteAnimationTarget[] appearedTaskTargets,
            @NonNull RemoteAnimationTarget[] animatingTargets) {
        ViewGroup splashView = activity.getDragLayer();
        final QuickstepLauncher quickstepLauncher = activity instanceof QuickstepLauncher
                ? (QuickstepLauncher) activity : null;
        if (quickstepLauncher != null) {
            quickstepLauncher.getDepthController().pauseBlursOnWindows(true);
        }

        // When revealing the app with launcher splash screen, make the app visible
        // and behind the splash view before the splash is animated away.
        SurfaceTransactionApplier surfaceApplier =
                new SurfaceTransactionApplier(splashView);
        SurfaceTransaction transaction = new SurfaceTransaction();
        for (RemoteAnimationTarget target : appearedTaskTargets) {
            transaction.forSurface(target.leash).setAlpha(1).setLayer(-1).setShow();
        }
        surfaceApplier.scheduleApply(transaction);

        for (RemoteAnimationTarget target : animatingTargets) {
            SplashScreenExitAnimationUtils.startAnimations(splashView, target.leash,
                    mSplashMainWindowShiftLength, new TransactionPool(), target.screenSpaceBounds,
                    SPLASH_ANIMATION_DURATION, SPLASH_FADE_OUT_DURATION,
                    /* iconStartAlpha= */ 0, /* brandingStartAlpha= */ 0,
                    SPLASH_APP_REVEAL_DELAY, SPLASH_APP_REVEAL_DURATION,
                    new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            // Hiding launcher which shows the app surface behind, then
                            // finishing recents to the app. After transition finish, showing
                            // the views on launcher again, so it can be visible when next
                            // animation starts.
                            splashView.setAlpha(0);
                            if (quickstepLauncher != null) {
                                quickstepLauncher.getDepthController()
                                        .pauseBlursOnWindows(false);
                            }
                            if (mRecentsAnimationController != null) {
                                mRecentsAnimationController.finish(
                                        /* toHome= */ false,
                                        /* onFinishComplete= */ () -> splashView.setAlpha(1),
                                        /* reason= */ new ActiveGestureLog.CompoundString(
                                                "AbsSwipeUpHandler.animateSplashScreenExit"));
                            }
                        }
                    });
        }
    }

    private void onInvalidTasksAppeared(
            Runnable onFinishComplete, ActiveGestureLog.CompoundString failureReason) {
        ActiveGestureProtoLogProxy.logOnInvalidTasksAppeared(failureReason);
        if (mRecentsAnimationController != null) {
            mRecentsAnimationController.finish(
                    /* toHome= */ false,
                    onFinishComplete,
                    new ActiveGestureLog.CompoundString(
                            "AbsSwipeUpHandler.onInvalidTasksAppeared"));
        }
    }

    /**
     * @return The index of the TaskView in RecentsView whose taskId matches the task that will
     * resume if we finish the controller.
     */
    protected int getLastAppearedTaskIndex() {
        if (mRecentsView == null) {
            return -1;
        }

        OptionalInt firstValidTaskId = Arrays.stream(mGestureState.getLastAppearedTaskIds())
                .filter(i -> i != -1)
                .findFirst();
        return firstValidTaskId.isPresent()
                ? mRecentsView.getTaskIndexForId(firstValidTaskId.getAsInt())
                : mRecentsView.getRunningTaskIndex();
    }

    /**
     * @return Whether we are continuing a gesture that already landed on a new task,
     * but before that task appeared.
     */
    protected boolean hasStartedNewTask() {
        return mGestureState.getLastStartedTaskIds()[0] != -1;
    }

    /**
     * Registers a callback to run when the activity is ready.
     */
    public void initWhenReady(String reasonString) {
        // Preload the plan
        RecentsModel.INSTANCE.get(mContext).getTasks(null);

        mContextInitListener.register(reasonString);
    }

    private boolean shouldFadeOutTargetsForKeyboardQuickSwitch(
            TransformParams transformParams,
            TaskViewSimulator taskViewSimulator,
            float progress) {
        // Do not fade out if the focus isn't changing to a different task.
        if (mRecentsView != null && mRecentsView.getKeyboardFocusTaskView()
                == mRecentsView.getCurrentPageTaskView()) {
            return false;
        }
        RemoteAnimationTargets targets = transformParams.getTargetSet();
        boolean fadeAppTargets = isKeyboardTaskFocusPending()
                && targets != null
                && targets.apps != null
                && targets.apps.length > 0;
        float fadeProgress = Utilities.mapBoundToRange(
                progress,
                /* lowerBound= */ 0f,
                /* upperBound= */ KQS_TASK_FADE_ANIMATION_FRACTION,
                /* toMin= */ 0f,
                /* toMax= */ 1f,
                LINEAR);
        if (!fadeAppTargets || Float.compare(fadeProgress, 1f) == 0) {
            return false;
        }
        SurfaceTransaction surfaceTransaction =
                transformParams.createSurfaceParams(taskViewSimulator);
        SurfaceControl.Transaction transaction = surfaceTransaction.getTransaction();

        for (RemoteAnimationTarget app : targets.apps) {
            transaction.setAlpha(app.leash, 1f - fadeProgress);
            transaction.setPosition(app.leash,
                    /* x= */ app.startBounds.left
                            + (
                            mContainer.getDeviceProfile().getOverviewProfile().getPageSpacing()
                            * (mRecentsView.isRtl() ? fadeProgress : -fadeProgress)),
                    /* y= */ 0f);
            transaction.setScale(app.leash, 1f, 1f);
            taskViewSimulator.taskPrimaryTranslation.value =
                    mRecentsView.getScrollOffsetForKeyboardTaskFocus();
            taskViewSimulator.apply(transformParams, surfaceTransaction);
        }
        return true;
    }

    /**
     * Applies the transform on the recents animation
     */
    protected void applyScrollAndTransform() {
        // No need to apply any transform if there is ongoing swipe-to-home animator
        //    swipe-to-pip handles the leash solely
        //    swipe-to-icon animation is handled by RectFSpringAnim anim
        boolean notSwipingToHome = mRecentsAnimationTargets != null
                && mGestureState.getEndTarget() != HOME
                && !mAviumFreeformPullAnimating
                && !mAviumFreeformCommitPending
                && !mAviumFreeformLaunched;
        boolean setRecentsScroll = shouldLinkRecentsViewScroll() && mRecentsView != null;
        float progress = Math.max(getCurrentShiftValue(), getScaleProgressDueToScroll());

        int scrollOffset = setRecentsScroll ? mRecentsView.getScrollOffset() : 0;
        if (!mStartMovingTasks && (progress > 0 || scrollOffset != 0)) {
            mStartMovingTasks = true;
            startInterceptingTouchesForGesture();
        }
        float hoverT = notSwipingToHome ? computeAviumHoverProgress() : 0f;
        boolean syncReturnOverride = notSwipingToHome && mAviumSyncReturnActive;
        boolean unifiedCardOverride = notSwipingToHome && !syncReturnOverride
                && (mAviumCardActive || hoverT > 0.002f || mAviumGestureArmed);
        boolean customOverride = syncReturnOverride || unifiedCardOverride;
        for (RemoteTargetHandle remoteHandle : mRemoteTargetHandles) {
            AnimatorControllerWithResistance playbackController =
                    remoteHandle.getPlaybackController();
            if (playbackController != null) {
                playbackController.setProgress(progress, mDragLengthFactor);
            }

            if (notSwipingToHome && !customOverride) {
                TaskViewSimulator taskViewSimulator = remoteHandle.getTaskViewSimulator();
                if (setRecentsScroll) {
                    taskViewSimulator.setScroll(scrollOffset);
                }
                if (mRecentsView != null) {
                    mRecentsView.updateRecentsStyle(remoteHandle);
                }
                TransformParams transformParams = remoteHandle.getTransformParams();
                if (shouldFadeOutTargetsForKeyboardQuickSwitch(
                        transformParams, taskViewSimulator, progress)) {
                    continue;
                }
                taskViewSimulator.apply(transformParams);
            } else if (notSwipingToHome && customOverride) {
                TaskViewSimulator taskViewSimulator = remoteHandle.getTaskViewSimulator();
                if (setRecentsScroll) {
                    taskViewSimulator.setScroll(scrollOffset);
                }
                mAviumScratchProgressTarget = remoteHandle.getTransformParams();
                try {
                    taskViewSimulator.apply(mAviumScratchTransformParams);
                } finally {
                    mAviumScratchProgressTarget = null;
                }
            }
        }
        if (syncReturnOverride) {
            applyAviumSynchronizedReturnToRecents();
            mAviumAppliedInScrollTransform = true;
        } else if (unifiedCardOverride) {
            updateAviumUnifiedCardTarget();
            mAviumAppliedInScrollTransform = true;
        } else if (notSwipingToHome && mAviumFreeformOverlay != null) {
            updateAviumOverlayWindowBounds();
        }
    }

    // Scaling of RecentsView during quick switch based on amount of recents scroll
    private float getScaleProgressDueToScroll() {
        if (mContainer == null || mRecentsView == null
                || !mContainer.getDeviceProfile().getDeviceProperties().isLargeScreen()
                || !shouldLinkRecentsViewScroll()) {
            return 0;
        }

        float scrollOffset = Math.abs(mRecentsView.getScrollOffset(mRecentsView.getCurrentPage()));
        Rect carouselTaskSize = mRecentsView.getLastComputedTaskSize();
        int maxScrollOffset = mRecentsView.getPagedOrientationHandler().getPrimaryValue(
                carouselTaskSize.width(), carouselTaskSize.height());
        maxScrollOffset += mRecentsView.getPageSpacing();

        float maxScaleProgress =
                MAX_QUICK_SWITCH_RECENTS_SCALE_PROGRESS * mRecentsView.getMaxScaleForFullScreen();
        float scaleProgress = maxScaleProgress;

        if (scrollOffset < mQuickSwitchScaleScrollThreshold) {
            scaleProgress = Utilities.mapToRange(scrollOffset, 0, mQuickSwitchScaleScrollThreshold,
                    0, maxScaleProgress, ACCELERATE_DECELERATE);
        } else if (scrollOffset > (maxScrollOffset - mQuickSwitchScaleScrollThreshold)) {
            scaleProgress = Utilities.mapToRange(scrollOffset,
                    (maxScrollOffset - mQuickSwitchScaleScrollThreshold), maxScrollOffset,
                    maxScaleProgress, 0, ACCELERATE_DECELERATE);
        }

        return scaleProgress;
    }

    /**
     * Overrides the gesture displacement to keep the app window at the bottom of the screen while
     * the transient taskbar is being swiped in.
     *
     * There is also a catch up period so that the window can start moving 1:1 with the swipe.
     */
    @Override
    protected float overrideDisplacementForTransientTaskbar(float displacement) {
        if (!shouldAllowTaskbarToAutoStash()) {
            return displacement;
        }

        if (mTaskbarAlreadyOpen || mIsTaskbarAllAppsOpen || mGestureState.isTrackpadGesture()) {
            return displacement;
        }

        if (displacement < mTaskbarAppWindowThreshold) {
            return 0;
        }

        // "Catch up" with the displacement at mTaskbarCatchUpThreshold.
        if (displacement < mTaskbarCatchUpThreshold) {
            return Utilities.mapToRange(displacement, mTaskbarAppWindowThreshold,
                    mTaskbarCatchUpThreshold, 0, mTaskbarCatchUpThreshold, ACCELERATE_DECELERATE);
        }

        return displacement;
    }

    private boolean shouldAllowTaskbarToAutoStash() {
        return mContainerInterface.getTaskbarInteractor() == null
                ? mIsTransientTaskbar
                : mContainerInterface.getTaskbarInteractor().shouldAllowTaskbarToAutoStash();
    }

    private void setDividerShown(boolean showDivider) {
        if (mRecentsAnimationTargets == null || mIsDividerShown == showDivider) {
            return;
        }
        mIsDividerShown = showDivider;
        RemoteAnimationTarget[] nonApps = mRecentsAnimationTargets.nonApps;
        if (nonApps.length == 0) {
            return;
        }

        SplitRecentsAnimUtils splitRecentsAnimUtils = new SplitRecentsAnimUtils(nonApps);
        if (showDivider) {
            splitRecentsAnimUtils.fadeInDivider(/* immediate= */ true);
        } else {
            splitRecentsAnimUtils.fadeOutDivider(/* immediate= */ true);
        }
    }

    /**
     * Should only be called when foreground animating tasks in recents are in split screen.
     * Starts an animator to fade away the split dim layer
     */
    private void hideDimLayer(boolean immediate) {
        if (mRecentsAnimationTargets == null || mRecentsAnimationTargets.nonApps.length == 0) {
            return;
        }
        RemoteAnimationTarget[] nonApps = mRecentsAnimationTargets.nonApps;
        SplitRecentsAnimUtils splitRecentsAnimUtils = new SplitRecentsAnimUtils(nonApps);
        Animator dimAnimator = splitRecentsAnimUtils.fadeOutDimLayer(immediate);
        if (dimAnimator != null) {
            dimAnimator.start();
        }
    }

    public interface Factory {
        @Nullable
        AbsSwipeUpHandler<?, ?, ?> newHandler(GestureState gestureState, long touchTimeMs);
    }

    static final class ActivityRestartAttemptListener implements TaskStackChangeListener {

        private final WeakReference<AbsSwipeUpHandler<?, ?, ?>> mHandlerRef;

        ActivityRestartAttemptListener(@NonNull AbsSwipeUpHandler<?, ?, ?> handler) {
            mHandlerRef = new WeakReference<>(handler);
        }

        @Override
        @UiThread
        public void onActivityRestartAttempt(
                ActivityManager.RunningTaskInfo task,
                boolean homeTaskVisible,
                boolean clearedTask,
                boolean wasVisible) {
            final AbsSwipeUpHandler<?, ?, ?> handler = mHandlerRef.get();
            if (handler == null) {
                unregister();
                return;
            }

            if (task != null) {
                handler.onActivityRestartAttempt(task);
            }
        }

        @UiThread
        void register() {
            if (mHandlerRef.get() != null) {
                TaskStackChangeListeners.getInstance().registerTaskStackListener(this);
            }
        }

        @UiThread
        void unregister() {
            TaskStackChangeListeners.getInstance().unregisterTaskStackListener(this);
        }
    }

    @Override
    protected RectF[] updateProgressForStartRect(Matrix[] outMatrix, float startProgress) {
        RectF[] startRects = super.updateProgressForStartRect(outMatrix, startProgress);
        if (!mAviumHomeStartWindowRect.isEmpty() && startRects != null && startRects.length > 0) {
            startRects[0].set(mAviumHomeStartWindowRect);
            mAviumHomeStartWindowRect.setEmpty();
        }
        return startRects;
    }

    private void startAviumFreeformPullAnimation(
            float startProgress, @Nullable PointF velocityPxPerMs) {
        if (isAviumFreeformGestureBlocked()
                || mAnimationCanceled
                || mStateCallback.hasStates(
                        STATE_GESTURE_CANCELLED | STATE_HANDLER_INVALIDATED)) {
            mAviumFreeformCommitPending = false;
            mAviumFreeformPullAnimating = false;
            clearAviumUnifiedCard();
            dismissAviumFreeformOverlay(/* immediate= */ true);
            mGestureState.setState(STATE_END_TARGET_ANIMATION_FINISHED);
            return;
        }
        if (!hasTargets()
                || mRemoteTargetHandles == null
                || mRemoteTargetHandles.length == 0
                || mDp == null) {
            mAviumFreeformCommitPending = false;
            mAviumFreeformPullAnimating = false;
            clearAviumUnifiedCard();
            dismissAviumFreeformOverlay(/* immediate= */ true);
            mAviumFreeformFinishToHome = true;
            launchAviumFreeformOnce();
            mGestureState.setState(STATE_END_TARGET_ANIMATION_FINISHED);
            return;
        }

        final RectF fullCropRectF = new RectF();
        final RectF startRectHome = new RectF();
        final Matrix primaryHomeToWindow = new Matrix();
        final float startCropRadius;
        cancelAviumBackdropExitAnim();
        final float initialBlurLevel;
        final float startDockReveal;
        final boolean wasNearCradle;
        final float currentHoldMorph = mAviumFreeformOverlay != null
                ? mAviumFreeformOverlay.getHoldMorphProgress() : 0f;

        if (mAviumCardActive && !mAviumCardRectHome.isEmpty() && !mAviumCardCropRectF.isEmpty()) {
            fullCropRectF.set(mAviumCardCropRectF);
            startRectHome.set(mAviumCardRectHome);
            primaryHomeToWindow.set(mAviumCardHomeToWindowMatrix);
            startCropRadius = mAviumCardCropRadius;
            startDockReveal = computeAviumDockRevealProgress(mAviumBlurValue, currentHoldMorph);
            initialBlurLevel = mAviumBlurValue > 0.02f
                    ? mAviumBlurValue : (mAviumDockEffectsActive ? 0.75f : 0f);
            wasNearCradle = currentHoldMorph >= 0.65f;
            clearAviumUnifiedCard();
        } else {
            clearAviumUnifiedCard();
            final Matrix[] homeToWindowMaps = new Matrix[mRemoteTargetHandles.length];
            final RectF[] startRectsWindow =
                    updateProgressForStartRect(homeToWindowMaps, startProgress);
            final TaskViewSimulator primarySimulator =
                    mRemoteTargetHandles[0].getTaskViewSimulator();
            if (!resolveAviumFullUncroppedBounds(fullCropRectF)) {
                fullCropRectF.set(primarySimulator.getCurrentCropRect());
            }
            startCropRadius = primarySimulator.getCurrentCornerRadius();
            primaryHomeToWindow.set(homeToWindowMaps[0]);

            final Matrix windowToHomeMap = new Matrix();
            startRectHome.set(startRectsWindow[0]);
            if (primaryHomeToWindow.invert(windowToHomeMap)) {
                windowToHomeMap.mapRect(startRectHome);
            }
            startDockReveal = mAviumDockEffectsActive ? 1f : 0f;
            initialBlurLevel = mAviumDockEffectsActive ? 1f : 0.75f;
            wasNearCradle = false;
        }
        if (mContainer instanceof QuickstepLauncher) {
            DepthController<?, ?> releaseDc = ((QuickstepLauncher) mContainer).getDepthController();
            if (releaseDc != null) {
                mAviumReleaseStartDepth = releaseDc.stateDepth.getValue();
                releaseDc.setWorkspaceBlurOverride(true);
            } else {
                mAviumReleaseStartDepth = AVIUM_DOCK_WALLPAPER_DEPTH * initialBlurLevel;
            }
        } else {
            mAviumReleaseStartDepth = AVIUM_DOCK_WALLPAPER_DEPTH * initialBlurLevel;
        }
        final float releaseBlurDenom = initialBlurLevel;

        if (fullCropRectF.isEmpty() || startRectHome.isEmpty()) {
            mAviumFreeformCommitPending = false;
            mAviumFreeformPullAnimating = false;
            dismissAviumFreeformOverlay(/* immediate= */ true);
            mAviumFreeformFinishToHome = true;
            launchAviumFreeformOnce();
            mGestureState.setState(STATE_END_TARGET_ANIMATION_FINISHED);
            return;
        }

        final AviumFreeformGestureOverlayView overlay = ensureAviumFreeformOverlay();
        final RectF targetRectHome = new RectF();
        final Rect fullCropRect = new Rect();
        fullCropRectF.roundOut(fullCropRect);
        final float screenW = Math.max(1f, mDp.getDeviceProperties().getAvailableWidthPx());
        final float screenH = Math.max(1f, mDp.getDeviceProperties().getAvailableHeightPx());
        if (overlay != null) {
            overlay.setTabletLandscapeApp(isAviumTabletLandscapeApp());
            overlay.computeTopRightLandingRect(fullCropRectF, targetRectHome);
            overlay.beginReleaseAnimation();
        } else {
            float fallbackDensity = mContext != null
                    ? mContext.getResources().getDisplayMetrics().density : 1f;
            float wmFullW;
            float wmFullH;
            float gapRight;
            float gapTop;
            if (isAviumTablet()) {
                boolean isLandApp = isAviumTabletLandscapeApp();
                wmFullW = (isLandApp ? 340f : 220f) * fallbackDensity;
                wmFullH = isLandApp
                        ? (wmFullW / AVIUM_POPUP_DEFAULT_RATIO)
                        : (wmFullW * AVIUM_POPUP_DEFAULT_RATIO);
                gapRight = 24f * fallbackDensity;
                gapTop = 56f * fallbackDensity;
                float maxPadW = (screenW - gapRight * 2f) * 0.42f;
                float maxPadH = (screenH - gapTop - 52f * fallbackDensity) * 0.56f;
                float padFit = Math.min(1f, Math.min(
                        maxPadW / Math.max(1f, wmFullW), maxPadH / Math.max(1f, wmFullH)));
                wmFullW *= padFit;
                wmFullH *= padFit;
            } else {
                wmFullW = screenH >= screenW
                        ? screenW * 0.28f : screenH * 0.28f * AVIUM_POPUP_DEFAULT_RATIO;
                wmFullH = screenH >= screenW
                        ? screenW * 0.28f * AVIUM_POPUP_DEFAULT_RATIO : screenH * 0.28f;
                gapRight = 44f;
                gapTop = 88f;
            }
            float startLeft = (screenW - gapRight) - wmFullW + wmFullW * 0.02f;
            float startTop = gapTop + wmFullH * 0.02f;
            targetRectHome.set(startLeft, startTop,
                    startLeft + wmFullW * 0.96f, startTop + wmFullH * 0.96f);
        }

        final float density = mContext != null
                ? mContext.getResources().getDisplayMetrics().density : 1f;
        final float maxCropRadius = Math.min(
                fullCropRectF.width(), fullCropRectF.height()) * 0.5f;
        final float endCropRadius = Math.min(
                maxCropRadius, getAviumPinnedBufferCornerRadiusPx());

        final float startCx = startRectHome.centerX();
        final float startCy = startRectHome.centerY();
        final float startW = startRectHome.width();
        final float startH = startRectHome.height();
        final float endCx = targetRectHome.centerX();
        final float endCy = targetRectHome.centerY();
        final float endW = targetRectHome.width();
        final float endH = targetRectHome.height();

        final float vx = velocityPxPerMs != null ? velocityPxPerMs.x : 0f;
        final float vy = velocityPxPerMs != null ? velocityPxPerMs.y : 0f;
        final float speedPxPerMs = (float) Math.hypot(vx, vy);

        final float distToTarget = (float) Math.hypot(endCx - startCx, endCy - startCy);
        final float distNorm = Utilities.boundToRange(distToTarget / (screenW * 0.75f), 0f, 1f);
        final long pullDurationMs = Math.round(Utilities.mapRange(
                distNorm,
                AVIUM_RELEASE_DOCKED_DURATION_MS,
                AVIUM_RELEASE_FLICK_MAX_DURATION_MS));
        final float preLaunchFraction = 0.94f;

        final float dist = (float) Math.hypot(endCx - startCx, endCy - startCy);
        final float arcScale = Math.min(1f, dist / (140f * density));
        float baseCtrlX = startCx + (endCx - startCx) * 0.42f + 14f * density * arcScale;
        float baseCtrlY = Math.min(startCy, endCy) - 12f * density * arcScale;
        if (!wasNearCradle && speedPxPerMs > 0.25f) {
            float throwScaleMs = pullDurationMs * 0.14f;
            float throwX = Utilities.boundToRange(vx * throwScaleMs, -72f * density, 72f * density);
            float throwY = Utilities.boundToRange(vy * throwScaleMs, -85f * density, 32f * density);
            baseCtrlX = Utilities.boundToRange(baseCtrlX + throwX, 0.15f * screenW, 0.92f * screenW);
            baseCtrlY = Utilities.boundToRange(baseCtrlY + throwY, 0.06f * screenH, 0.85f * screenH);
        }
        final float ctrlX = baseCtrlX;
        final float ctrlY = baseCtrlY;

        final Matrix drawMatrix = new Matrix();
        final RectF currentHomeRect = new RectF();
        final RectF currentWindowRect = new RectF();

        mAviumFreeformPullAnimating = true;

        ValueAnimator pullAnim = ValueAnimator.ofFloat(0f, 1f);
        pullAnim.setDuration(pullDurationMs);
        pullAnim.setInterpolator(LINEAR);
        pullAnim.addUpdateListener(anim -> {
            if (!mAviumFreeformPullAnimating || mRemoteTargetHandles == null) {
                return;
            }
            float rawT = (float) anim.getAnimatedValue();
            float moveT = AVIUM_PULL_INTERPOLATOR.getInterpolation(rawT);

            if (!mAnimationCanceled
                    && !mStateCallback.hasStates(
                            STATE_GESTURE_CANCELLED | STATE_HANDLER_INVALIDATED)
                    && !mAviumFreeformLaunched
                    && rawT >= preLaunchFraction) {
                mAviumFreeformFinishToHome = true;
                launchAviumFreeformOnce();
            }

            float revealT = Utilities.mapRange(
                    aviumSmoothstep(0.0f, 0.45f, rawT), startDockReveal, 1f);
            float unblurT = aviumSmoothstep(0.06f, 0.96f, rawT);
            float blurT = releaseBlurDenom * (1f - unblurT);
            mAviumBlurValue = releaseBlurDenom;
            applyAviumDockVisuals(revealT, blurT, 1f, /* releaseMode= */ true);

            float invU = 1f - moveT;
            float cx = invU * invU * startCx + 2f * invU * moveT * ctrlX + moveT * moveT * endCx;
            float cy = invU * invU * startCy + 2f * invU * moveT * ctrlY + moveT * moveT * endCy;
            float w = Utilities.mapRange(moveT, startW, endW);
            float h = Utilities.mapRange(moveT, startH, endH);
            currentHomeRect.set(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f);

            for (int i = 0; i < mRemoteTargetHandles.length; i++) {
                TransformParams params = mRemoteTargetHandles[i].getTransformParams();
                if (i == 0) {
                    primaryHomeToWindow.mapRect(currentWindowRect, currentHomeRect);
                    computeAviumUniformCropAndMatrix(
                            fullCropRectF, currentWindowRect, fullCropRect, drawMatrix);
                    float cropRadius = Utilities.mapRange(moveT, startCropRadius, endCropRadius);
                    params.setTargetAlpha(1f).setCornerRadius(cropRadius);
                    params.applySurfaceParams(params.createSurfaceParams(
                            (builder, app, p) -> builder
                                    .setMatrix(drawMatrix)
                                    .setWindowCrop(fullCropRect)
                                    .setCornerRadius(p.getCornerRadius())));
                    if (overlay != null) {
                        float visibleRadius = drawMatrix.mapRadius(cropRadius);
                        overlay.updateReleaseAnimation(currentHomeRect, visibleRadius, rawT);
                    }
                } else {
                    float secondaryAlpha = Math.max(0f, 1f - rawT * 2.5f);
                    params.setTargetAlpha(secondaryAlpha);
                    params.applySurfaceParams(params.createSurfaceParams(
                            mRemoteTargetHandles[i].getTaskViewSimulator()));
                }
            }
        });
        pullAnim.addListener(new AnimationSuccessListener() {
            @Override
            public void onAnimationSuccess(Animator animator) {
                if (mAviumFreeformPullAnim == animator) {
                    mAviumFreeformPullAnim = null;
                }
                mAviumFreeformPullAnimating = false;
                mAviumFreeformCommitPending = false;
                finishAviumReleaseBlur();
                if (mAviumFreeformOverlay != null) {
                    mAviumFreeformOverlay.finishReleaseAnimation();
                    mAviumFreeformOverlay = null;
                }
                if (mContainer != null && mContainer.getDragLayer() instanceof BaseDragLayer<?>) {
                    AviumFreeformGestureOverlayView.removeAllFrom(
                            (BaseDragLayer<?>) mContainer.getDragLayer());
                }
                if (!mAnimationCanceled
                        && !mStateCallback.hasStates(
                                STATE_GESTURE_CANCELLED | STATE_HANDLER_INVALIDATED)) {
                    mAviumFreeformFinishToHome = true;
                    launchAviumFreeformOnce();
                    MAIN_EXECUTOR.getHandler().postDelayed(() -> {
                        if (!mStateCallback.hasStates(STATE_HANDLER_INVALIDATED)) {
                            mGestureState.setState(STATE_END_TARGET_ANIMATION_FINISHED);
                        }
                    }, AVIUM_LAUNCH_FINISH_FALLBACK_MS);
                } else {
                    mGestureState.setState(STATE_END_TARGET_ANIMATION_FINISHED);
                }
            }

            @Override
            public void onAnimationCancel(Animator animation) {
                super.onAnimationCancel(animation);
                if (mAviumFreeformPullAnim == animation) {
                    mAviumFreeformPullAnim = null;
                }
                mAviumFreeformPullAnimating = false;
                mAviumFreeformCommitPending = false;
                if (mAviumFreeformLaunched) {
                    finishAviumReleaseBlur();
                }
                dismissAviumFreeformOverlay(/* immediate= */ true);
            }
        });
        mAviumFreeformPullAnim = pullAnim;
        pullAnim.start();
        mRunningWindowAnim = new RunningWindowAnim[]{RunningWindowAnim.wrap(pullAnim)};
    }

    private void launchAviumFreeformOnce() {
        if (mAviumFreeformLaunched) {
            return;
        }
        mAviumFreeformLaunched = true;
        onAviumFloatWindowGesture();
    }

    private void onAviumFloatWindowGesture() {
        if (mContext == null) {
            return;
        }

        int taskId = mGestureState != null ? mGestureState.getTopRunningTaskId() : -1;
        if (taskId <= 0) {
            final ActivityManager am =
                    (ActivityManager) mContext.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) {
                return;
            }
            final List<ActivityManager.RecentTaskInfo> recentTasks =
                    am.getRecentTasks(2, ActivityManager.RECENT_WITH_EXCLUDED);

            if (recentTasks == null || recentTasks.isEmpty()) {
                return;
            }
            final ActivityManager.RecentTaskInfo currentTask = recentTasks.get(0);
            final String launcherPackageName = mContext.getPackageName();
            if (currentTask.baseIntent != null
                    && currentTask.baseIntent.getComponent() != null
                    && launcherPackageName.equals(
                            currentTask.baseIntent.getComponent().getPackageName())) {
                return;
            }
            taskId = currentTask.id;
        }

        if (taskId <= 0) {
            return;
        }

        final ActivityOptions options = ActivityOptions.makeBasic();
        options.setLaunchWindowingMode(WindowConfiguration.WINDOWING_MODE_PINNED_WINDOW_EXT);

        try {
            ActivityTaskManager.getService().startActivityFromRecents(taskId, options.toBundle());
        } catch (Exception e) {
            Log.w("AviumLauncher", "Failed to launch task " + taskId + " in freeform", e);
        }
    }
}
