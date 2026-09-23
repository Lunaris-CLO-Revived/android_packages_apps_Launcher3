/*
 * Copyright (C) 2015 The Android Open Source Project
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

package com.android.launcher3.settings;

import static androidx.preference.PreferenceFragmentCompat.ARG_PREFERENCE_ROOT;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.MenuItem;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceFragmentCompat.OnPreferenceStartFragmentCallback;
import androidx.preference.PreferenceFragmentCompat.OnPreferenceStartScreenCallback;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceGroup.PreferencePositionCallback;
import androidx.preference.PreferenceScreen;
import androidx.preference.ListPreference;
import androidx.preference.TwoStatePreference;
import androidx.recyclerview.widget.RecyclerView;

import com.android.launcher3.BuildConfig;
import com.android.launcher3.Flags;
import com.android.launcher3.LauncherAppState;
import com.android.launcher3.LauncherFiles;
import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;
import com.android.launcher3.search.universal.CalendarProvider;
import com.android.launcher3.search.universal.ContactProvider;
import com.android.launcher3.search.universal.MediaProvider;
import com.android.launcher3.allapps.AppDrawerStyle;
import com.android.launcher3.Utilities;
import com.android.launcher3.util.Executors;
import com.android.launcher3.util.SettingsCache;

import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity;
import com.android.settingslib.widget.SettingsBasePreferenceFragment;

/**
 * Settings activity for Launcher.
 */
public class SettingsAppDrawer extends CollapsingToolbarBaseActivity
        implements OnPreferenceStartFragmentCallback, OnPreferenceStartScreenCallback,
        SharedPreferences.OnSharedPreferenceChangeListener {

    public static final String EXTRA_FRAGMENT_ARGS = ":settings:fragment_args";

    // Intent extra to indicate the pref-key to highlighted when opening the settings activity
    public static final String EXTRA_FRAGMENT_HIGHLIGHT_KEY = ":settings:fragment_args_key";
    // Intent extra to indicate the pref-key of the root screen when opening the settings activity
    public static final String EXTRA_FRAGMENT_ROOT_KEY = ARG_PREFERENCE_ROOT;

    private static final int DELAY_HIGHLIGHT_DURATION_MILLIS = 600;
    public static final String SAVE_HIGHLIGHTED_KEY = "android:preference_highlighted";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.settings_activity);

        Intent intent = getIntent();

        if (savedInstanceState == null) {
            Bundle args = intent.getBundleExtra(EXTRA_FRAGMENT_ARGS);
            if (args == null) {
                args = new Bundle();
            }

            String highlight = intent.getStringExtra(EXTRA_FRAGMENT_HIGHLIGHT_KEY);
            if (!TextUtils.isEmpty(highlight)) {
                args.putString(EXTRA_FRAGMENT_HIGHLIGHT_KEY, highlight);
            }
            String root = intent.getStringExtra(EXTRA_FRAGMENT_ROOT_KEY);
            if (!TextUtils.isEmpty(root)) {
                args.putString(EXTRA_FRAGMENT_ROOT_KEY, root);
            }

            final FragmentManager fm = getSupportFragmentManager();
            final Fragment f = fm.getFragmentFactory().instantiate(getClassLoader(),
                    getString(R.string.app_drawer_settings_fragment_name));
            f.setArguments(args);
            // Display the fragment as the main content.
            fm.beginTransaction().replace(com.android.settingslib.collapsingtoolbar.R.id.content_frame, f).commit();
        }
        LauncherPrefs.getPrefs(this).registerOnSharedPreferenceChangeListener(this);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        LauncherPrefs.getPrefs(this).unregisterOnSharedPreferenceChangeListener(this);
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        if (LauncherPrefs.ALL_APPS_SEARCH_PLACEMENT.getSharedPrefKey().equals(key) ||
                LauncherPrefs.ALL_APPS_DARK_TEXT.getSharedPrefKey().equals(key) ||
                LauncherPrefs.APP_DRAWER_STYLE.getSharedPrefKey().equals(key) ||
                LauncherPrefs.APP_DRAWER_CUSTOM_COLOR_ENABLED.getSharedPrefKey().equals(key) ||
                LauncherPrefs.APP_DRAWER_CUSTOM_COLOR_LIGHT.getSharedPrefKey().equals(key) ||
                LauncherPrefs.APP_DRAWER_CUSTOM_COLOR_DARK.getSharedPrefKey().equals(key) ||
                LauncherPrefs.DRAWER_SCROLLBAR.getSharedPrefKey().equals(key) ||
                LauncherPrefs.APP_DRAWER_SORT_MODE.getSharedPrefKey().equals(key)) {
            LauncherAppState.setNeedsRestart();
        }

        if (LauncherPrefs.DRAWER_LIST.getSharedPrefKey().equals(key)) {
            // Trigger a refresh of the app list without requiring a restart
            // This will cause onAppsUpdated() to be called, which will recategorize apps
            try {
                LauncherAppState appState = LauncherAppState.getInstance(this);
                appState.getModel().rebindCallbacks();
            } catch (Exception e) {
                // Fallback to restart if rebind fails
                LauncherAppState.setNeedsRestart();
            }
        }
    }

    private boolean startPreference(String fragment, Bundle args, String key) {
        if (getSupportFragmentManager().isStateSaved()) {
            // Sometimes onClick can come after onPause because of being posted on the handler.
            // Skip starting new preferences in that case.
            return false;
        }
        final FragmentManager fm = getSupportFragmentManager();
        final Fragment f = fm.getFragmentFactory().instantiate(getClassLoader(), fragment);
        if (f instanceof DialogFragment) {
            f.setArguments(args);
            ((DialogFragment) f).show(fm, key);
        } else {
            startActivity(new Intent(this, SettingsAppDrawer.class)
                    .putExtra(EXTRA_FRAGMENT_ARGS, args));
        }
        return true;
    }

    @Override
    public boolean onPreferenceStartFragment(
            PreferenceFragmentCompat preferenceFragment, Preference pref) {
        return startPreference(pref.getFragment(), pref.getExtras(), pref.getKey());
    }

    @Override
    public boolean onPreferenceStartScreen(PreferenceFragmentCompat caller, PreferenceScreen pref) {
        Bundle args = new Bundle();
        args.putString(ARG_PREFERENCE_ROOT, pref.getKey());
        return startPreference(getString(R.string.app_drawer_category_title), args, pref.getKey());
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /**
     * This fragment shows the launcher preferences.
     */
    public static class AppDrawerSettingsFragment extends SettingsBasePreferenceFragment implements
            SettingsCache.OnChangeListener,
            SharedPreferences.OnSharedPreferenceChangeListener {

        private static final int REQUEST_READ_CONTACTS = 40;
        private static final int REQUEST_READ_CALENDAR = 41;
        private static final int REQUEST_READ_MEDIA = 42;

        private boolean mRestartOnResume = false;

        private String mHighLightKey;

        private boolean mPreferenceHighlighted = false;

        private static final String KEY_SEARCH_PLACEMENT = "pref_allapps_search_placement";
        private static final String KEY_OPEN_KEYBOARD = "pref_drawer_open_keyboard";
        private static final String KEY_APP_DRAWER_STYLE = "pref_app_drawer_style";

        private ListPreference mSearchPlacementPref;
        private ListPreference mDrawerStylePref;
        private Preference mOpenKeyboardPref;

        @Override
        public void onCreate(@Nullable Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
        }

        private static final int REQUEST_READ_MEDIA_PHOTOS = 43;

        @Override
        public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
            final Bundle args = getArguments();
            mHighLightKey = args == null ? null : args.getString(EXTRA_FRAGMENT_HIGHLIGHT_KEY);

            if (savedInstanceState != null) {
                mPreferenceHighlighted = savedInstanceState.getBoolean(SAVE_HIGHLIGHTED_KEY);
            }

            getPreferenceManager().setSharedPreferencesName(LauncherFiles.SHARED_PREFERENCES_KEY);
            setPreferencesFromResource(R.xml.launcher_app_drawer_preferences, rootKey);

            PreferenceScreen screen = getPreferenceScreen();
            wireContactsToggle(screen);
            wireCalendarToggle(screen);
            wireFilesToggle(screen);
            wireMediaToggle(screen, LauncherPrefs.SEARCH_PHOTOS.getSharedPrefKey(),
                    REQUEST_READ_MEDIA_PHOTOS);

            mSearchPlacementPref = screen.findPreference(KEY_SEARCH_PLACEMENT);
            mDrawerStylePref = screen.findPreference(KEY_APP_DRAWER_STYLE);
            mOpenKeyboardPref = screen.findPreference(KEY_OPEN_KEYBOARD);
            updateOpenKeyboardEnabled();
            updateDrawerStyleSummary();

            Preference pinnedAppsPref = screen.findPreference("pref_pinned_apps_list");
            if (pinnedAppsPref != null) {
                pinnedAppsPref.setOnPreferenceClickListener(preference -> {
                    Intent intent = new Intent(getActivity(), PinnedAppsActivity.class);
                    startActivity(intent);
                    return true;
                });
            }

            // If the target preference is not in the current preference screen, find the parent
            // preference screen that contains the target preference and set it as the preference
            // screen.
            if (mHighLightKey != null
                    && !isKeyInPreferenceGroup(mHighLightKey, screen)) {
                final PreferenceScreen parentPreferenceScreen =
                        findParentPreference(screen, mHighLightKey);
                if (parentPreferenceScreen != null && getActivity() != null) {
                    if (!TextUtils.isEmpty(parentPreferenceScreen.getTitle())) {
                        getActivity().setTitle(parentPreferenceScreen.getTitle());
                    }
                    setPreferenceScreen(parentPreferenceScreen);
                    return;
                }
            }

            if (getActivity() != null && !TextUtils.isEmpty(getPreferenceScreen().getTitle())) {
                getActivity().setTitle(getPreferenceScreen().getTitle());
            }

            getPreferenceManager().getSharedPreferences()
                    .registerOnSharedPreferenceChangeListener(this);
        }

        private void wireMediaToggle(PreferenceScreen screen, String key, int requestCode) {
            if (!(screen.findPreference(key) instanceof TwoStatePreference toggle)) {
                return;
            }
            if (toggle.isChecked() && !MediaProvider.hasPermission(requireContext())) {
                toggle.setChecked(false);
            }
            toggle.setOnPreferenceChangeListener((preference, value) -> {
                if (!((Boolean) value) || MediaProvider.hasPermission(requireContext())) {
                    return true;
                }
                requestPermissions(MediaProvider.PERMISSIONS, requestCode);
                return false;
            });
        }

        private void wireFilesToggle(PreferenceScreen screen) {
            Preference pref = screen.findPreference(
                    LauncherPrefs.SEARCH_FILES.getSharedPrefKey());
            if (!(pref instanceof TwoStatePreference toggle)) {
                return;
            }
            if (toggle.isChecked() && !MediaProvider.hasPermission(requireContext())) {
                toggle.setChecked(false);
            }
            toggle.setOnPreferenceChangeListener((preference, value) -> {
                if (!((Boolean) value) || MediaProvider.hasPermission(requireContext())) {
                    return true;
                }
                requestPermissions(MediaProvider.PERMISSIONS, REQUEST_READ_MEDIA);
                return false;
            });
        }

        private void wireCalendarToggle(PreferenceScreen screen) {
            Preference pref = screen.findPreference(
                    LauncherPrefs.SEARCH_EVENTS.getSharedPrefKey());
            if (!(pref instanceof TwoStatePreference toggle)) {
                return;
            }
            if (toggle.isChecked() && !CalendarProvider.hasPermission(requireContext())) {
                toggle.setChecked(false);
            }
            toggle.setOnPreferenceChangeListener((preference, value) -> {
                if (!((Boolean) value) || CalendarProvider.hasPermission(requireContext())) {
                    return true;
                }
                requestPermissions(
                        new String[]{android.Manifest.permission.READ_CALENDAR},
                        REQUEST_READ_CALENDAR);
                return false;
            });
        }

        private void wireContactsToggle(PreferenceScreen screen) {
            Preference pref = screen.findPreference(
                    LauncherPrefs.SEARCH_CONTACTS.getSharedPrefKey());
            if (!(pref instanceof TwoStatePreference toggle)) {
                return;
            }
            if (toggle.isChecked() && !ContactProvider.hasPermission(requireContext())) {
                toggle.setChecked(false);
            }
            toggle.setOnPreferenceChangeListener((preference, value) -> {
                if (!((Boolean) value) || ContactProvider.hasPermission(requireContext())) {
                    return true;
                }
                requestPermissions(
                        new String[]{android.Manifest.permission.READ_CONTACTS},
                        REQUEST_READ_CONTACTS);
                return false;
            });
        }

        @Override
        public void onRequestPermissionsResult(int requestCode, String[] permissions,
                int[] grantResults) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults);
            if (getPreferenceScreen() == null) {
                return;
            }
            String key;
            if (requestCode == REQUEST_READ_CONTACTS) {
                key = LauncherPrefs.SEARCH_CONTACTS.getSharedPrefKey();
            } else if (requestCode == REQUEST_READ_CALENDAR) {
                key = LauncherPrefs.SEARCH_EVENTS.getSharedPrefKey();
            } else if (requestCode == REQUEST_READ_MEDIA) {
                key = LauncherPrefs.SEARCH_FILES.getSharedPrefKey();
            } else if (requestCode == REQUEST_READ_MEDIA_PHOTOS) {
                key = LauncherPrefs.SEARCH_PHOTOS.getSharedPrefKey();
            } else {
                return;
            }
            boolean granted = false;
            for (int result : grantResults) {
                granted |= result == android.content.pm.PackageManager.PERMISSION_GRANTED;
            }
            Preference pref = getPreferenceScreen().findPreference(key);
            if (granted && pref instanceof TwoStatePreference toggle) {
                toggle.setChecked(true);
            }
        }

        private boolean isKeyInPreferenceGroup(String targetKey, PreferenceGroup parent) {
            for (int i = 0; i < parent.getPreferenceCount(); i++) {
                Preference pref = parent.getPreference(i);
                if (pref.getKey() != null && pref.getKey().equals(targetKey)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Finds the parent preference screen for the given target key.
         *
         * @param parent the parent preference screen
         * @param targetKey the key of the preference to find
         * @return the parent preference screen that contains the target preference
         */
        @Nullable
        private PreferenceScreen findParentPreference(PreferenceScreen parent, String targetKey) {
            for (int i = 0; i < parent.getPreferenceCount(); i++) {
                Preference pref = parent.getPreference(i);
                if (pref instanceof PreferenceScreen) {
                    PreferenceScreen foundKey = findParentPreference((PreferenceScreen) pref,
                            targetKey);
                    if (foundKey != null) {
                        return foundKey;
                    }
                } else if (pref.getKey() != null && pref.getKey().equals(targetKey)) {
                    return parent;
                }
            }
            return null;
        }

        @Override
        public void onViewCreated(View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            View listView = getListView();
            final int bottomPadding = listView.getPaddingBottom();
            listView.setOnApplyWindowInsetsListener((v, insets) -> {
                v.setPadding(
                        v.getPaddingLeft(),
                        v.getPaddingTop(),
                        v.getPaddingRight(),
                        bottomPadding + insets.getSystemWindowInsetBottom());
                return insets.consumeSystemWindowInsets();
            });

            // Overriding Text Direction in the Androidx preference library to support RTL
            view.setTextDirection(View.TEXT_DIRECTION_LOCALE);
        }

        @Override
        public void onSaveInstanceState(Bundle outState) {
            super.onSaveInstanceState(outState);
            outState.putBoolean(SAVE_HIGHLIGHTED_KEY, mPreferenceHighlighted);
        }

        @Override
        public void onResume() {
            super.onResume();

            if (isAdded() && !mPreferenceHighlighted) {
                PreferenceHighlighter highlighter = createHighlighter();
                if (highlighter != null) {
                    getView().postDelayed(highlighter, DELAY_HIGHLIGHT_DURATION_MILLIS);
                    mPreferenceHighlighted = true;
                }
            }

            if (mRestartOnResume) {
                recreateActivityNow();
            }
        }

        @Override
        public void onDestroy() {
            super.onDestroy();
            getPreferenceManager().getSharedPreferences()
                    .unregisterOnSharedPreferenceChangeListener(this);
        }

        @Override
        public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
            if (KEY_SEARCH_PLACEMENT.equals(key) || KEY_APP_DRAWER_STYLE.equals(key)) {
                updateOpenKeyboardEnabled();
                updateDrawerStyleSummary();
            }
        }

        private void updateOpenKeyboardEnabled() {
            if (mOpenKeyboardPref == null || mSearchPlacementPref == null) return;
            boolean searchVisible = !"hidden".equals(mSearchPlacementPref.getValue());
            String style = mDrawerStylePref == null
                    ? AppDrawerStyle.NORMAL : mDrawerStylePref.getValue();
            mOpenKeyboardPref.setEnabled(searchVisible && !AppDrawerStyle.isIos(style));
        }

        private void updateDrawerStyleSummary() {
            if (mDrawerStylePref == null) {
                return;
            }
            String style = mDrawerStylePref.getValue();
            mDrawerStylePref.setSummary(mDrawerStylePref.getEntry());
        }

        @Override
        public void onSettingsChanged(boolean isEnabled) {
            // Developer options changed, try recreate
            tryRecreateActivity();
        }

        /**
         * Tries to recreate the preference
         */
        protected void tryRecreateActivity() {
            if (isResumed()) {
                recreateActivityNow();
            } else {
                mRestartOnResume = true;
            }
        }

        private void recreateActivityNow() {
            Activity activity = getActivity();
            if (activity != null) {
                activity.recreate();
            }
        }

        private PreferenceHighlighter createHighlighter() {
            if (TextUtils.isEmpty(mHighLightKey)) {
                return null;
            }

            PreferenceScreen screen = getPreferenceScreen();
            if (screen == null) {
                return null;
            }

            RecyclerView list = getListView();
            PreferencePositionCallback callback = (PreferencePositionCallback) list.getAdapter();
            int position = callback.getPreferenceAdapterPosition(mHighLightKey);
            return position >= 0 ? new PreferenceHighlighter(
                    list, position, screen.findPreference(mHighLightKey))
                    : null;
        }
    }
}
