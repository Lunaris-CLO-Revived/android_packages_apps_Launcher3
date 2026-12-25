/*
 * Copyright (C) 2026 Lunaris CLO
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.launcher3.folder

import android.content.Context
import android.util.AttributeSet
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.android.launcher3.R

class PopupFolderPreviewPreference @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : Preference(context, attrs) {

    private var previewView: PopupFolderPreviewView? = null

    init {
        layoutResource = R.layout.popup_folder_preview_pref
        isSelectable = false
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        previewView = holder.findViewById(R.id.popup_folder_preview_view) as? PopupFolderPreviewView
        previewView?.refresh(animate = false)
    }

    fun refresh(animate: Boolean) {
        previewView?.refresh(animate = animate)
    }
}
