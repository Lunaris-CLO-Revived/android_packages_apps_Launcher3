/*
 * Copyright (C) 2026 Lunaris CLO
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

package com.android.launcher3.util;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.Settings;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.launcher3.LauncherPrefs;

/**
 * Keeps Launcher3's screen-off animation preference in sync with both
 * SystemUI's gesture animator and DisplayPowerController's power-button setting.
 */
public final class ScreenOffAnimationSync {

    public static final int STYLE_SUCTION = 0;
    public static final int STYLE_BURN = 1;
    public static final int STYLE_PULSE = 2;
    public static final int STYLE_SHATTER = 3;
    public static final int STYLE_NEON = 4;
    public static final int STYLE_HALFTONE = 5;
    public static final int STYLE_FLASH = 6;
    public static final int STYLE_THERMAL = 7;
    public static final int STYLE_PEEL = 8;
    public static final int STYLE_RIPPLE = 9;
    public static final int STYLE_COLORFADE = 10;
    public static final int STYLE_CRT = 11;
    public static final int STYLE_SCALE = 12;

    // Settings.System.SCREEN_OFF_ANIMATION values read by DisplayPowerController.
    private static final int SYSTEM_FADE = 0;
    private static final int SYSTEM_CRT = 1;
    private static final int SYSTEM_SCALE = 2;
    private static final int SYSTEM_IRIS = 3;
    private static final int SYSTEM_BLACKHOLE = 6;
    private static final int SYSTEM_BURN = 7;
    private static final int SYSTEM_SHATTER = 9;
    private static final int SYSTEM_NEON = 10;
    private static final int SYSTEM_HALFTONE = 11;
    private static final int SYSTEM_FLASH = 12;
    private static final int SYSTEM_THERMAL = 13;
    private static final int SYSTEM_PEEL = 14;
    private static final int SYSTEM_RIPPLE = 15;

    private ScreenOffAnimationSync() { }

    public static int styleFromPref(@Nullable String value) {
        if (value == null) {
            return STYLE_SUCTION;
        }
        switch (value) {
            case "burn":
                return STYLE_BURN;
            case "pulse":
                return STYLE_PULSE;
            case "shatter":
                return STYLE_SHATTER;
            case "neon":
                return STYLE_NEON;
            case "halftone":
                return STYLE_HALFTONE;
            case "flash":
                return STYLE_FLASH;
            case "thermal":
                return STYLE_THERMAL;
            case "peel":
                return STYLE_PEEL;
            case "ripple":
                return STYLE_RIPPLE;
            case "colorfade":
                return STYLE_COLORFADE;
            case "crt":
                return STYLE_CRT;
            case "scale":
                return STYLE_SCALE;
            default:
                return STYLE_SUCTION;
        }
    }

    public static int systemStyleFromPref(@Nullable String value) {
        if (value == null) {
            return SYSTEM_BLACKHOLE;
        }
        switch (value) {
            case "burn":
                return SYSTEM_BURN;
            case "pulse":
                return SYSTEM_IRIS;
            case "shatter":
                return SYSTEM_SHATTER;
            case "neon":
                return SYSTEM_NEON;
            case "halftone":
                return SYSTEM_HALFTONE;
            case "flash":
                return SYSTEM_FLASH;
            case "thermal":
                return SYSTEM_THERMAL;
            case "peel":
                return SYSTEM_PEEL;
            case "ripple":
                return SYSTEM_RIPPLE;
            case "colorfade":
                return SYSTEM_FADE;
            case "crt":
                return SYSTEM_CRT;
            case "scale":
                return SYSTEM_SCALE;
            default:
                return SYSTEM_BLACKHOLE;
        }
    }

    public static void sync(@NonNull Context context) {
        final boolean enabled = LauncherPrefs.SLEEP_GESTURE_ANIMATION.get(context);
        final String pref = LauncherPrefs.SLEEP_GESTURE_ANIMATION_STYLE.get(context);
        final ContentResolver cr = context.getContentResolver();
        Settings.System.putInt(cr, "screen_off_animation_enabled", enabled ? 1 : 0);
        Settings.System.putInt(cr, "screen_off_animation_style", styleFromPref(pref));
        Settings.System.putInt(cr, "screen_off_animation",
                enabled ? systemStyleFromPref(pref) : SYSTEM_FADE);
    }
}
