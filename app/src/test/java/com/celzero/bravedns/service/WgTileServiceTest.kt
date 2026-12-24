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

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import android.service.quicksettings.Tile
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.MutableLiveData
import com.celzero.bravedns.database.WgConfigFilesImmutable
import com.celzero.bravedns.receiver.WgCommandError
import com.celzero.bravedns.receiver.WgCommands
import com.celzero.bravedns.ui.activity.AppLockActivity
import com.celzero.bravedns.ui.activity.MiscSettingsActivity
import com.celzero.bravedns.ui.activity.WgMainActivity
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class WgTileServiceTest {

    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    private lateinit var persistentState: PersistentState
    private lateinit var vpnEnabledLiveData: MutableLiveData<Boolean>
    private lateinit var connectionStatusLiveData: MutableLiveData<BraveVPNService.State?>
    private lateinit var wgCommands: WgCommands
    private lateinit var service: WgTileService

    private var selectedId = 7
    private var mapping: WgConfigFilesImmutable? = null
    private var validConfig = true
    private var hasTunnel = false
    private var alwaysOn = false

    @Before
    fun setUp() {
        if (GlobalContext.getOrNull() != null) {
            stopKoin()
        }
        vpnEnabledLiveData = MutableLiveData()
        connectionStatusLiveData = MutableLiveData()
        persistentState = mockk(relaxed = true)
        every { persistentState.vpnEnabledLiveData } returns vpnEnabledLiveData
        every { persistentState.biometricAuthType } returns MiscSettingsActivity.BioMetricType.OFF.action
        every { persistentState.wgTileConfigId } answers { selectedId }

        startKoin {
            modules(module {
                single { persistentState }
            })
        }

        mockkObject(VpnController)
        every { VpnController.connectionStatus } returns connectionStatusLiveData
        every { VpnController.hasTunnel() } answers { hasTunnel }
        every { VpnController.isAlwaysOn(any()) } answers { alwaysOn }

        mockkObject(WireguardManager)
        every { WireguardManager.getConfigFilesById(any()) } answers {
            if (firstArg<Int>() == selectedId) mapping else null
        }
        every { WireguardManager.isValidConfig(any()) } answers {
            firstArg<Int>() == selectedId && validConfig
        }
        every { WireguardManager.getConfigName(any()) } answers {
            if (firstArg<Int>() == selectedId) mapping?.name ?: "" else ""
        }

        val uiModeManager =
            RuntimeEnvironment.getApplication().getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        Shadows.shadowOf(uiModeManager).setCurrentModeType(Configuration.UI_MODE_TYPE_NORMAL)

        wgCommands = mockk()
        coEvery { wgCommands.start(any()) } returns emptyList()
        coEvery { wgCommands.stop(any()) } returns emptyList()

        service = Robolectric.buildService(WgTileService::class.java).create().get()
        service.wgCommands = wgCommands
    }

    @After
    fun tearDown() {
        unmockkAll()
        VpnController.onVpnDestroyed()
        stopKoin()
    }

    private fun mapping(
        id: Int = 7,
        name: String = "wg-$id",
        isActive: Boolean = false,
        oneWireGuard: Boolean = false,
    ): WgConfigFilesImmutable {
        val m = mockk<WgConfigFilesImmutable>()
        every { m.id } returns id
        every { m.name } returns name
        every { m.isActive } returns isActive
        every { m.oneWireGuard } returns oneWireGuard
        return m
    }

    private fun idleMain() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun startedActivity() =
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity

    @Test
    fun `onStartListening marks active target in running tunnel as active`() {
        mapping = mapping(isActive = true)
        hasTunnel = true

        service.onStartListening()

        assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
        assertEquals("wg-7", service.qsTile.label.toString())
    }

    @Test
    fun `active target with vpn off is shown inactive`() {
        mapping = mapping(isActive = true)
        hasTunnel = false

        service.onStartListening()

        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
    }

    @Test
    fun `no selected target is unavailable`() {
        selectedId = WireguardManager.INVALID_CONF_ID

        service.onStartListening()

        assertEquals(Tile.STATE_UNAVAILABLE, service.qsTile.state)
    }

    @Test
    fun `missing or one-wireguard target is unavailable`() {
        mapping = mapping(oneWireGuard = true)
        hasTunnel = true

        service.onStartListening()
        assertEquals(Tile.STATE_UNAVAILABLE, service.qsTile.state)

        mapping = null
        service.onStartListening()
        assertEquals(Tile.STATE_UNAVAILABLE, service.qsTile.state)
    }

    @Test
    fun `onClick stops active target including when always-on is enabled`() {
        mapping = mapping(isActive = true)
        hasTunnel = true
        alwaysOn = true

        service.onClick()
        idleMain()

        coVerify(exactly = 1) { wgCommands.stop(listOf(7)) }
        coVerify(exactly = 0) { wgCommands.start(any()) }
        verify(exactly = 0) { VpnController.stop(any(), any(), any()) }
    }

    @Test
    fun `onClick starts inactive target`() {
        mapping = mapping(isActive = false)
        hasTunnel = true

        service.onClick()
        idleMain()

        coVerify(exactly = 1) { wgCommands.start(listOf(7)) }
        coVerify(exactly = 0) { wgCommands.stop(any()) }
    }

    @Test
    fun `onClick with vpn off opens wireguard screen without running a command`() {
        mapping = mapping(isActive = true)
        hasTunnel = false

        service.onClick()
        idleMain()

        coVerify(exactly = 0) { wgCommands.start(any()) }
        coVerify(exactly = 0) { wgCommands.stop(any()) }
        val started = startedActivity()
        assertNotNull(started)
        assertEquals(WgMainActivity::class.java.name, started.component?.className)
        assertEquals(
            WgCommandError.VPN_OFF.msgRes,
            started.getIntExtra(WgMainActivity.EXTRA_WG_TILE_ERROR_RES, 0)
        )
    }

    @Test
    fun `onClick with app lock opens app lock without toggling`() {
        mapping = mapping(isActive = true)
        hasTunnel = true
        every { persistentState.biometricAuthType } returns
            MiscSettingsActivity.BioMetricType.IMMEDIATE.action

        service.onClick()
        idleMain()

        coVerify(exactly = 0) { wgCommands.start(any()) }
        coVerify(exactly = 0) { wgCommands.stop(any()) }
        val started = startedActivity()
        assertNotNull(started)
        assertEquals(AppLockActivity::class.java.name, started.component?.className)
    }

    @Test
    fun `onClick with missing target opens tile picker`() {
        mapping = null

        service.onClick()
        idleMain()

        val started = startedActivity()
        assertNotNull(started)
        assertEquals(MiscSettingsActivity::class.java.name, started.component?.className)
        assertTrue(started.getBooleanExtra(MiscSettingsActivity.EXTRA_OPEN_WG_TILE_PICKER, false))
    }

    @Test
    fun `onClick opens wireguard screen with existing error message on command failure`() {
        mapping = mapping(isActive = false)
        hasTunnel = true
        coEvery { wgCommands.start(listOf(7)) } returns listOf(
            WgCommands.Failure(7, WgCommandError.DNS_MODE)
        )

        service.onClick()
        idleMain()

        val started = startedActivity()
        assertNotNull(started)
        assertEquals(WgMainActivity::class.java.name, started.component?.className)
        assertEquals(
            WgCommandError.DNS_MODE.msgRes,
            started.getIntExtra(WgMainActivity.EXTRA_WG_TILE_ERROR_RES, 0)
        )
    }

    @Test
    fun `onClick opens tile picker when config becomes invalid during command`() {
        mapping = mapping(isActive = false)
        hasTunnel = true
        coEvery { wgCommands.start(listOf(7)) } returns listOf(
            WgCommands.Failure(7, WgCommandError.INVALID_CONFIG)
        )

        service.onClick()
        idleMain()

        val started = startedActivity()
        assertNotNull(started)
        assertEquals(MiscSettingsActivity::class.java.name, started.component?.className)
    }

    @Test
    fun `onClick reports catch-all stop failure through wireguard screen`() {
        mapping = mapping(isActive = true)
        hasTunnel = true
        coEvery { wgCommands.stop(listOf(7)) } returns listOf(
            WgCommands.Failure(7, WgCommandError.DISABLE_CATCH_ALL)
        )

        service.onClick()
        idleMain()

        val started = startedActivity()
        assertNotNull(started)
        assertEquals(WgMainActivity::class.java.name, started.component?.className)
        assertEquals(
            WgCommandError.DISABLE_CATCH_ALL.msgRes,
            started.getIntExtra(WgMainActivity.EXTRA_WG_TILE_ERROR_RES, 0)
        )
    }
}
