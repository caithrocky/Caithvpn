package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.AccountStatus
import com.example.data.DevicePeer
import com.example.data.PeerStatus
import com.example.data.ServerStatus
import com.example.data.SystemConfig
import com.example.data.UserAccount
import com.example.data.UserRole
import com.example.data.VpnServer
import com.example.security.DeviceKeyMaterial
import com.example.security.LocalVpnPreferences
import com.example.ui.screens.RegistrationScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VpnDashboardScreen
import com.example.ui.screens.WelcomeOnboardingScreen
import com.example.ui.theme.CaithVpnTheme
import com.example.ui.viewmodel.DashboardBundle
import com.example.vpn.VpnConnectionState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CaithVpnUiRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleBundle(): DashboardBundle = DashboardBundle(
        userAccount = UserAccount(
            id = "uid_test",
            userId = "uid_test",
            email = "member@example.com",
            displayName = "Test Member",
            accountStatus = AccountStatus.ACTIVE.name,
            role = UserRole.USER.name,
            assignedIp = "10.20.0.2",
            bandwidthLimitMbPerDay = 2048L,
            bytesUsedTotal = 52428800L,
        ),
        devices = listOf(
            DevicePeer(
                id = "dev_test_01",
                userId = "uid_test",
                deviceName = "Pixel Test",
                publicKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                assignedIp = "10.20.0.2",
                serverId = "home_primary",
                peerStatus = PeerStatus.ACTIVE.name,
            )
        ),
        servers = listOf(
            VpnServer(
                id = "home_primary",
                ownerId = "admin_1",
                name = "Home Fiber Gateway",
                region = "Home Wi-Fi",
                endpointHost = "home.example.org",
                listenPort = 51820L,
                serverPublicKey = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=",
                serverStatus = ServerStatus.ONLINE.name,
            )
        ),
        systemConfig = null,
        localKeyMaterial = DeviceKeyMaterial(
            deviceId = "dev_test_01",
            publicKeyBase64 = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            privateKeyBase64 = "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC=",
        ),
        preferences = LocalVpnPreferences(),
        selectedServerId = "home_primary",
        isAdmin = false,
    )

    @Test
    fun `welcome onboarding renders brand and triggers continue callback`() {
        var continued = false
        composeRule.setContent {
            CaithVpnTheme {
                WelcomeOnboardingScreen(onContinueToLogin = { continued = true })
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("CAITHVPN").assertIsDisplayed()
        composeRule.onNodeWithTag("onboarding_continue_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(continued)
    }

    @Test
    fun `dashboard renders Disconnected state and triggers connect`() {
        var connectClicked = false
        composeRule.setContent {
            CaithVpnTheme {
                VpnDashboardScreen(
                    bundle = sampleBundle(),
                    vpnState = VpnConnectionState.Disconnected,
                    actionMessage = null,
                    onConnectClick = { connectClicked = true },
                    onDisconnectClick = {},
                    onSelectServer = {},
                    onRequestBackendProvisioning = {},
                    onOpenDiagnostics = {},
                    onOpenAdmin = {},
                    onClearMessage = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("vpn_status_badge").assertIsDisplayed()
        composeRule.onNodeWithText("DISCONNECTED", ignoreCase = true).assertIsDisplayed()
        composeRule.onNodeWithText("10.20.0.2").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("vpn_connect_button").performScrollTo().performClick()
        assertTrue(connectClicked)
    }

    @Test
    fun `dashboard renders Connecting state`() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CaithVpnTheme {
                VpnDashboardScreen(
                    bundle = sampleBundle(),
                    vpnState = VpnConnectionState.Connecting(
                        serverName = "Home Fiber Gateway",
                        stage = "Awaiting WireGuard peer handshake",
                    ),
                    actionMessage = null,
                    onConnectClick = {},
                    onDisconnectClick = {},
                    onSelectServer = {},
                    onRequestBackendProvisioning = {},
                    onOpenDiagnostics = {},
                    onOpenAdmin = {},
                    onClearMessage = {},
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.onNodeWithTag("vpn_status_badge").assertIsDisplayed()
        composeRule.onNodeWithText("CONNECTING", ignoreCase = true).assertIsDisplayed()
        composeRule.onNodeWithText("Awaiting WireGuard peer handshake").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `dashboard renders Connected state with telemetry and disconnect`() {
        var disconnectClicked = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CaithVpnTheme {
                VpnDashboardScreen(
                    bundle = sampleBundle(),
                    vpnState = VpnConnectionState.Connected(
                        serverId = "home_primary",
                        serverName = "Home Fiber Gateway",
                        endpointHost = "home.example.org",
                        listenPort = 51820,
                        assignedIp = "10.20.0.2",
                        connectedSinceEpochMs = System.currentTimeMillis() - 12_000L,
                        rxBytes = 2_097_152L,
                        txBytes = 1_048_576L,
                        rxBytesPerSec = 512_000L,
                        txBytesPerSec = 128_000L,
                        lastHandshakeEpochMs = System.currentTimeMillis(),
                        networkLabel = "Wi-Fi",
                    ),
                    actionMessage = null,
                    onConnectClick = {},
                    onDisconnectClick = { disconnectClicked = true },
                    onSelectServer = {},
                    onRequestBackendProvisioning = {},
                    onOpenDiagnostics = {},
                    onOpenAdmin = {},
                    onClearMessage = {},
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(100)
        composeRule.onNodeWithTag("vpn_status_badge").assertIsDisplayed()
        composeRule.onNodeWithText("CONNECTED", ignoreCase = true).assertIsDisplayed()
        composeRule.onNodeWithTag("vpn_connect_button").performScrollTo().performClick()
        assertTrue(disconnectClicked)
    }

    @Test
    fun `dashboard renders ConnectionFailed state with failure details`() {
        composeRule.setContent {
            CaithVpnTheme {
                VpnDashboardScreen(
                    bundle = sampleBundle(),
                    vpnState = VpnConnectionState.ConnectionFailed(
                        serverName = "Home Fiber Gateway",
                        reason = "WireGuard handshake timed out after 15s (check router port 51820/UDP or CGNAT).",
                        errorCode = "HANDSHAKE_TIMEOUT",
                    ),
                    actionMessage = null,
                    onConnectClick = {},
                    onDisconnectClick = {},
                    onSelectServer = {},
                    onRequestBackendProvisioning = {},
                    onOpenDiagnostics = {},
                    onOpenAdmin = {},
                    onClearMessage = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("vpn_status_badge").assertIsDisplayed()
        composeRule.onNodeWithText("CONNECTION FAILED", ignoreCase = true).assertIsDisplayed()
        composeRule.onNodeWithText("Tunnel Failed (HANDSHAKE_TIMEOUT)").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `welcome onboarding renders offline peer pass button and triggers callback`() {
        var offlineClicked = false
        composeRule.setContent {
            CaithVpnTheme {
                WelcomeOnboardingScreen(
                    onContinueToLogin = {},
                    onConnectOffline = { offlineClicked = true },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("onboarding_offline_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(offlineClicked)
    }

    @Test
    fun `registration screen shows direct Admin Console button for admin`() {
        var openedAdmin = false
        composeRule.setContent {
            CaithVpnTheme {
                RegistrationScreen(
                    defaultEmail = "caithrocky4@gmail.com",
                    defaultDisplayName = "Rocky Admin",
                    localPublicKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                    deviceId = "dev_admin_01",
                    isSubmitting = false,
                    actionMessage = null,
                    isAdmin = true,
                    allowPublicSignup = false,
                    onOpenAdminDirect = { openedAdmin = true },
                    onSubmitRegistration = { _, _, _ -> },
                    onSignOut = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("reg_open_admin_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(openedAdmin)
    }

    @Test
    fun `registration screen locks public signup and offers offline peer pass for non-admin`() {
        var offlineClicked = false
        composeRule.setContent {
            CaithVpnTheme {
                RegistrationScreen(
                    defaultEmail = "friend@example.com",
                    defaultDisplayName = "Friend",
                    localPublicKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                    deviceId = "dev_friend_01",
                    isSubmitting = false,
                    actionMessage = null,
                    isAdmin = false,
                    allowPublicSignup = false,
                    onConnectOffline = { offlineClicked = true },
                    onSubmitRegistration = { _, _, _ -> },
                    onSignOut = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("register_submit_button")
            .performScrollTo()
            .assertIsNotEnabled()
        composeRule.onNodeWithTag("reg_locked_offline_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(offlineClicked)
    }

    @Test
    fun `settings screen shows big Release Internet button only for admin and toggles state`() {
        var toggledValue: Boolean? = null
        val adminBundle = sampleBundle().copy(
            isAdmin = true,
            systemConfig = SystemConfig(internetReleased = false),
        )
        composeRule.setContent {
            CaithVpnTheme {
                SettingsScreen(
                    bundle = adminBundle,
                    isSubmitting = false,
                    actionMessage = null,
                    onSaveSettings = { _, _, _, _, _, _, _, _ -> },
                    onRotateKeys = {},
                    onOpenPrivacy = {},
                    onSignOut = {},
                    onToggleInternetRelease = { toggledValue = it },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("RELEASE INTERNET").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("release_internet_hero_button").performScrollTo().performClick()
        assertTrue(toggledValue == true)
    }

    @Test
    fun `settings screen hides Release Internet button for non-admin user`() {
        composeRule.setContent {
            CaithVpnTheme {
                SettingsScreen(
                    bundle = sampleBundle().copy(isAdmin = false),
                    isSubmitting = false,
                    actionMessage = null,
                    onSaveSettings = { _, _, _, _, _, _, _, _ -> },
                    onRotateKeys = {},
                    onOpenPrivacy = {},
                    onSignOut = {},
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("release_internet_hero_button").assertDoesNotExist()
    }
}
