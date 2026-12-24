/*
 * Copyright 2026 RethinkDNS and its authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.celzero.bravedns.service

import android.app.PendingIntent
import android.app.UiModeManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import androidx.lifecycle.Observer
import com.celzero.bravedns.R
import com.celzero.bravedns.database.WgConfigFilesImmutable
import com.celzero.bravedns.receiver.WgCommandError
import com.celzero.bravedns.receiver.WgCommands
import com.celzero.bravedns.ui.activity.AppLockActivity
import com.celzero.bravedns.ui.activity.MiscSettingsActivity
import com.celzero.bravedns.ui.activity.WgMainActivity
import com.celzero.bravedns.util.Logger
import com.celzero.bravedns.util.Utilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

@RequiresApi(api = Build.VERSION_CODES.N)
class WgTileService : TileService(), KoinComponent {

    private val persistentState by inject<PersistentState>()
    internal var wgCommands: WgCommands = WgCommands()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val tileObserver = Observer<Boolean> { updateTile() }
    private val connectionStateObserver = Observer<BraveVPNService.State?> { updateTile() }

    override fun onStartListening() {
        super.onStartListening()
        try {
            persistentState.vpnEnabledLiveData.observeForever(tileObserver)
        } catch (e: Exception) {
            Logger.w(Logger.LOG_TAG_UI, "WG tile: err in observing VPN state", e)
        }
        try {
            VpnController.connectionStatus.observeForever(connectionStateObserver)
        } catch (e: Exception) {
            Logger.w(Logger.LOG_TAG_UI, "WG tile: err in observing connection state", e)
        }
        updateTile()
    }

    override fun onStopListening() {
        try {
            persistentState.vpnEnabledLiveData.removeObserver(tileObserver)
        } catch (e: Exception) {
            Logger.w(Logger.LOG_TAG_UI, "WG tile: err in removing observer", e)
        }
        try {
            VpnController.connectionStatus.removeObserver(connectionStateObserver)
        } catch (e: Exception) {
            Logger.w(Logger.LOG_TAG_UI, "WG tile: err in removing connection observer", e)
        }
        super.onStopListening()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        updateTile()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun targetMapping(configId: Int): WgConfigFilesImmutable? {
        if (configId == WireguardManager.INVALID_CONF_ID) return null
        return WireguardManager.getConfigFilesById(configId)
    }

    private fun isUsableTarget(configId: Int, mapping: WgConfigFilesImmutable?): Boolean {
        return mapping != null && !mapping.oneWireGuard && WireguardManager.isValidConfig(configId)
    }

    private fun updateTile() {
        val configId = persistentState.wgTileConfigId
        val mapping = targetMapping(configId)
        val usable = isUsableTarget(configId, mapping)
        val state = WgTileStateResolver.resolve(
            configId = configId,
            mapping = mapping,
            hasValidConfig = usable,
            hasTunnel = VpnController.hasTunnel()
        )
        val label = if (state == WgTileVisualState.UNAVAILABLE) {
            getString(R.string.wg_tile_label)
        } else {
            mapping?.name?.takeIf { it.isNotBlank() } ?: getString(R.string.wg_tile_label)
        }
        qsTile?.apply {
            this.label = label
            this.state = when (state) {
                WgTileVisualState.ACTIVE -> Tile.STATE_ACTIVE
                WgTileVisualState.INACTIVE -> Tile.STATE_INACTIVE
                WgTileVisualState.UNAVAILABLE -> Tile.STATE_UNAVAILABLE
            }
            updateTile()
        }
    }

    private fun isAppRunningOnTv(): Boolean {
        return try {
            val uiModeManager: UiModeManager = getSystemService(UI_MODE_SERVICE) as UiModeManager
            uiModeManager.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        } catch (_: Exception) {
            false
        }
    }

    private fun isAppLockEnabled(): Boolean {
        if (isAppRunningOnTv()) return false
        return MiscSettingsActivity.BioMetricType.fromValue(persistentState.biometricAuthType).enabled()
    }

    override fun onClick() {
        super.onClick()
        if (isAppLockEnabled()) {
            openAppLock()
            return
        }

        val configId = persistentState.wgTileConfigId
        val mapping = targetMapping(configId)
        if (!isUsableTarget(configId, mapping)) {
            openTilePicker()
            return
        }

        if (!VpnController.hasTunnel()) {
            openWgScreen(WgCommandError.VPN_OFF.msgRes)
            return
        }

        val shouldStop = mapping?.isActive == true
        serviceScope.launch {
            val failures = if (shouldStop) {
                wgCommands.stop(listOf(configId))
            } else {
                wgCommands.start(listOf(configId))
            }
            val failure = failures.firstOrNull()
            if (failure == null) {
                updateTile()
                QuickSettingsTileHelper.requestWgTileUpdate(applicationContext)
            } else {
                Logger.w(Logger.LOG_TAG_VPN, "WG tile: command failed: ${failure.error.name}")
                if (failure.error == WgCommandError.INVALID_CONFIG) {
                    openTilePicker()
                } else {
                    openWgScreen(failure.error.msgRes)
                }
            }
        }
    }

    private fun openAppLock() {
        openActivity(Intent(this, AppLockActivity::class.java), REQUEST_APP_LOCK)
    }

    private fun openTilePicker() {
        val intent = Intent(this, MiscSettingsActivity::class.java)
        intent.putExtra(MiscSettingsActivity.EXTRA_OPEN_WG_TILE_PICKER, true)
        openActivity(intent, REQUEST_TILE_PICKER)
    }

    private fun openWgScreen(errorRes: Int) {
        val intent = Intent(this, WgMainActivity::class.java)
        intent.putExtra(WgMainActivity.EXTRA_WG_TILE_ERROR_RES, errorRes)
        openActivity(intent, REQUEST_WG_SCREEN)
    }

    private fun openActivity(intent: Intent, requestCode: Int) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pendingIntent = PendingIntent.getActivity(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            if (Utilities.isAtleastU()) {
                startActivityAndCollapse(pendingIntent)
            } else {
                startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } catch (e: UnsupportedOperationException) {
            Logger.w(Logger.LOG_TAG_UI, "WG tile: unsupported operation, using pending intent", e)
            try {
                pendingIntent.send()
            } catch (sendError: Exception) {
                Logger.w(Logger.LOG_TAG_UI, "WG tile: err in sending pending intent", sendError)
            }
        } catch (e: Exception) {
            Logger.w(Logger.LOG_TAG_UI, "WG tile: err in starting activity", e)
        }
    }

    companion object {
        private const val REQUEST_APP_LOCK = 100
        private const val REQUEST_TILE_PICKER = 101
        private const val REQUEST_WG_SCREEN = 102
    }
}
