/*
 * Copyright (C) 2025 AxionOS Project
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
package com.android.quickstep.util

import android.app.AppGlobals
import android.app.AxSandboxManager
import android.content.Context
import android.os.UserHandle
import android.util.Log
import com.android.internal.app.IAppLockStateListener
import java.util.concurrent.ConcurrentHashMap

class AxAppLockerHelper private constructor(context: Context?) {

    companion object {
        private const val TAG = "AxAppLockerHelper"

        @Volatile
        private var instance: AxAppLockerHelper? = null

        @JvmStatic
        fun get(): AxAppLockerHelper {
            instance?.let { return it }
            val app = AppGlobals.getInitialApplication() ?: return AxAppLockerHelper(null)
            return synchronized(this) {
                instance ?: AxAppLockerHelper(app).also { instance = it }
            }
        }
    }

    private val sandboxManager: AxSandboxManager? =
        context?.getSystemService(AxSandboxManager::class.java)
    private val appLockCache = ConcurrentHashMap<String, Boolean>()

    private val listener = object : IAppLockStateListener.Stub() {
        override fun onAppLockStateChanged(packageName: String, locked: Boolean) {
            if (packageName.isBlank()) return
            appLockCache[packageName] = locked
        }
    }

    init {
        try {
            sandboxManager?.registerAppLockStateListener(listener)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed to register listener", e)
        }
    }

    fun isAppLocked(packageName: String): Boolean {
        if (packageName.isBlank()) return false

        appLockCache[packageName]?.let { return it }

        val manager = sandboxManager ?: return false
        return try {
            val locked =
                manager.getAppLockState(packageName, UserHandle.USER_SYSTEM).hasAppLock()
            appLockCache[packageName] = locked
            locked
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed to get app lock state", e)
            false
        }
    }

    fun isAppLockedWithoutCache(packageName: String): Boolean {
        val manager = sandboxManager ?: return false
        return try {
            manager.getAppLockState(packageName, UserHandle.USER_SYSTEM).hasAppLock()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed to get app lock state without cache", e)
            false
        }
    }
}
