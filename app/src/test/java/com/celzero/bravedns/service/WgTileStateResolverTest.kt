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
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class WgTileStateResolverTest {

    private fun mapping(
        isActive: Boolean = false,
        oneWireGuard: Boolean = false,
    ): WgConfigFilesImmutable {
        val m = mockk<WgConfigFilesImmutable>()
        every { m.isActive } returns isActive
        every { m.oneWireGuard } returns oneWireGuard
        return m
    }

    @Test
    fun `no selected config is unavailable`() {
        val state = WgTileStateResolver.resolve(
            configId = WireguardManager.INVALID_CONF_ID,
            mapping = null,
            hasValidConfig = false,
            hasTunnel = true
        )
        assertEquals(WgTileVisualState.UNAVAILABLE, state)
    }

    @Test
    fun `missing config is unavailable`() {
        val state = WgTileStateResolver.resolve(
            configId = 7,
            mapping = null,
            hasValidConfig = false,
            hasTunnel = true
        )
        assertEquals(WgTileVisualState.UNAVAILABLE, state)
    }

    @Test
    fun `invalid config is unavailable`() {
        val state = WgTileStateResolver.resolve(
            configId = 7,
            mapping = mapping(),
            hasValidConfig = false,
            hasTunnel = true
        )
        assertEquals(WgTileVisualState.UNAVAILABLE, state)
    }

    @Test
    fun `one wireguard config is unavailable`() {
        val state = WgTileStateResolver.resolve(
            configId = 7,
            mapping = mapping(oneWireGuard = true),
            hasValidConfig = true,
            hasTunnel = true
        )
        assertEquals(WgTileVisualState.UNAVAILABLE, state)
    }

    @Test
    fun `active config in running tunnel is active`() {
        val state = WgTileStateResolver.resolve(
            configId = 7,
            mapping = mapping(isActive = true),
            hasValidConfig = true,
            hasTunnel = true
        )
        assertEquals(WgTileVisualState.ACTIVE, state)
    }

    @Test
    fun `active config with vpn off is inactive`() {
        val state = WgTileStateResolver.resolve(
            configId = 7,
            mapping = mapping(isActive = true),
            hasValidConfig = true,
            hasTunnel = false
        )
        assertEquals(WgTileVisualState.INACTIVE, state)
    }

    @Test
    fun `inactive config is inactive while vpn is running`() {
        val state = WgTileStateResolver.resolve(
            configId = 7,
            mapping = mapping(isActive = false),
            hasValidConfig = true,
            hasTunnel = true
        )
        assertEquals(WgTileVisualState.INACTIVE, state)
    }
}
