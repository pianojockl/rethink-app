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

import com.celzero.bravedns.database.WgConfigFilesImmutable

enum class WgTileVisualState {
    ACTIVE,
    INACTIVE,
    UNAVAILABLE,
}

/**
 * Resolves the tile appearance from live app state. The tile is active only while the selected
 * Advanced-mode config is enabled in a running Rethink tunnel.
 */
object WgTileStateResolver {

    fun resolve(
        configId: Int,
        mapping: WgConfigFilesImmutable?,
        hasValidConfig: Boolean,
        hasTunnel: Boolean,
    ): WgTileVisualState {
        if (
            configId == WireguardManager.INVALID_CONF_ID ||
            mapping == null ||
            mapping.oneWireGuard ||
            !hasValidConfig
        ) {
            return WgTileVisualState.UNAVAILABLE
        }
        return if (hasTunnel && mapping.isActive) {
            WgTileVisualState.ACTIVE
        } else {
            WgTileVisualState.INACTIVE
        }
    }
}
