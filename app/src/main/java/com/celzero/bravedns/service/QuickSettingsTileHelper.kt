/*
Copyright 2026 RethinkDNS and its authors

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

https://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
*/

package com.celzero.bravedns.service

import android.app.StatusBarManager
import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.celzero.bravedns.R
import com.celzero.bravedns.util.Logger
import com.celzero.bravedns.util.Utilities

/**
 * Stands between callers and the API-24-only quick-settings tile machinery.
 *
 * fix lint error
 */
object QuickSettingsTileHelper {

    private fun isTvDevice(context: Context): Boolean {
        if (Utilities.isTvFlavour()) return true
        return try {
            val uiModeManager =
                context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
            uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        } catch (_: Exception) {
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.N)
    private fun requestTileListeningState(
        context: Context,
        serviceClass: Class<out TileService>,
    ) {
        if (isTvDevice(context)) return
        try {
            TileService.requestListeningState(
                context,
                ComponentName(context, serviceClass)
            )
        } catch (e: Exception) {
            Logger.w(Logger.LOG_TAG_VPN, "Tile: err in requesting listening state", e)
        }
    }

    // rebind the tiles so onStartListening() can get their current state. tile
    // updates pushed while a tile is not listening are silently dropped by
    // SystemUI; without this push, a tile keeps showing its last state.
    fun requestTileUpdate(context: Context) {
        // TileService.requestListeningState() is API 24+; minSdk is 23.
        if (!Utilities.isAtleastN()) return
        requestTileListeningState(context, BraveTileService::class.java)
        requestTileListeningState(context, WgTileService::class.java)
    }

    fun requestWgTileUpdate(context: Context) {
        if (!Utilities.isAtleastN()) return
        requestTileListeningState(context, WgTileService::class.java)
    }

    /**
     * Ask Android 13+ to show the system "add tile" prompt. Returns false below API 33 (or on
     * failure); callers should then show the manual Quick Settings instructions.
     */
    fun requestAddWgTile(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        if (isTvDevice(context)) return false
        return try {
            requestAddWgTileApi33(context)
            true
        } catch (e: Exception) {
            Logger.w(Logger.LOG_TAG_VPN, "Tile: err in requesting add tile", e)
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun requestAddWgTileApi33(context: Context) {
        val statusBarManager = context.getSystemService(StatusBarManager::class.java) ?: return
        statusBarManager.requestAddTileService(
            ComponentName(context, WgTileService::class.java),
            context.getString(R.string.wg_tile_label),
            Icon.createWithResource(context, R.drawable.ic_wg_tile),
            ContextCompat.getMainExecutor(context)
        ) { result: Int ->
            Logger.i(Logger.LOG_TAG_VPN, "Tile: add tile result: $result")
        }
    }
}
