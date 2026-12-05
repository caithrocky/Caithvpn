package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.CaithVpnApplication
import com.example.data.AdminRepository
import com.example.data.CaithVpnRepository
import com.example.data.ProvisioningApiClient
import com.example.data.SystemConfig
import com.example.ui.screens.AdminDashboardScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.DiagnosticsScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.OfflineVpnScreen
import com.example.ui.screens.PrivacySecurityScreen
import com.example.ui.screens.RegistrationScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.VpnDashboardScreen
import com.example.ui.screens.WelcomeOnboardingScreen
import com.example.ui.screens.signOutFromFirebase
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.NavyDeep
import com.example.ui.theme.NavySurface
import com.example.ui.viewmodel.AdminViewModel
import com.example.ui.viewmodel.MainViewModel
import com.example.ui.viewmodel.UiState
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private object CaithRoutes {
    const val DASHBOARD = "dashboard"
    const val HISTORY = "history"
    const val DIAGNOSTICS = "diagnostics"
    const val SETTINGS = "settings"
    const val PRIVACY = "privacy"
    const val ADMIN = "admin"
}

private data class NavTab(
    val route: String,
    val label: String,
    val icon: ImageVector,
)

@Composable
fun AppContent() {
    val appContext = LocalContext.current.applicationContext as CaithVpnApplication
    var firebaseAuth by remember { mutableStateOf<FirebaseAuth?>(null) }
    var currentUser by remember { mutableStateOf<FirebaseUser?>(null) }
    var authReady by remember { mutableStateOf(false) }
    var showOnboarding by remember { mutableStateOf(true) }
    var useOfflineMode by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val (authInstance, savedOfflinePass) = withContext(Dispatchers.IO) {
            Firebase.auth to appContext.identityStore.getOfflinePass()
        }
        firebaseAuth = authInstance
        currentUser = authInstance.currentUser
        if (authInstance.currentUser == null && savedOfflinePass != null) {
            useOfflineMode = true
        }
        authReady = true
    }

    DisposableEffect(firebaseAuth) {
        val auth = firebaseAuth
        if (auth == null) {
            onDispose { }
        } else {
            val listener = FirebaseAuth.AuthStateListener { state ->
                currentUser = state.currentUser
            }
            auth.addAuthStateListener(listener)
            onDispose { auth.removeAuthStateListener(listener) }
        }
    }

    if (!authReady) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(NavyDeep),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = CyberCyan)
        }
        return
    }

    val user = currentUser
    if (useOfflineMode) {
        OfflineVpnScreen(
            onBack = { useOfflineMode = false },
            onAdminSignInClick = {
                useOfflineMode = false
                showOnboarding = false
            },
        )
    } else if (user == null) {
        if (showOnboarding) {
            WelcomeOnboardingScreen(
                onContinueToLogin = { showOnboarding = false },
                onConnectOffline = { useOfflineMode = true },
            )
        } else {
            AuthScreen(
                onAuthSuccess = { currentUser = firebaseAuth?.currentUser },
                onShowOnboarding = { showOnboarding = true },
                onConnectOffline = { useOfflineMode = true },
            )
        }
    } else {
        key(user.uid) {
            AuthenticatedCaithApp(
                currentUserId = user.uid,
                userEmail = user.email.orEmpty(),
                userDisplayName = user.displayName.orEmpty(),
                onEnterOfflineMode = { useOfflineMode = true },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AuthenticatedCaithApp(
    currentUserId: String,
    userEmail: String,
    userDisplayName: String,
    onEnterOfflineMode: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember { CredentialManager.create(context) }

    val mainViewModel: MainViewModel = viewModel(
        key = currentUserId,
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as CaithVpnApplication
                val repo = CaithVpnRepository(app.firestore)
                MainViewModel(
                    repository = repo,
                    identityStore = app.identityStore,
                    vpnController = app.vpnController,
                    provisioningApiClient = ProvisioningApiClient(),
                    appContext = app.applicationContext,
                    currentUserId = currentUserId,
                    adminRepository = AdminRepository(app.firestore),
                )
            }
        }
    )

    val dashboardUiState by mainViewModel.dashboardState.collectAsStateWithLifecycle()
    val vpnState by mainViewModel.vpnState.collectAsStateWithLifecycle()
    val logsState by mainViewModel.connectionLogsState.collectAsStateWithLifecycle()
    val diagReport by mainViewModel.diagnosticReport.collectAsStateWithLifecycle()
    val isRunningDiag by mainViewModel.isRunningDiagnostics.collectAsStateWithLifecycle()
    val actionMessage by mainViewModel.actionMessage.collectAsStateWithLifecycle()
    val isSubmitting by mainViewModel.isSubmittingAction.collectAsStateWithLifecycle()

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { /* Connect proceeds regardless; notification improves UX if granted */ }
    )

    val vpnConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        onResult = { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                mainViewModel.connectVpn()
            }
        }
    )

    fun triggerVpnConnectFlow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        val consentIntent = mainViewModel.prepareVpnIntent()
        if (consentIntent != null) {
            vpnConsentLauncher.launch(consentIntent)
        } else {
            mainViewModel.connectVpn()
        }
    }

    fun handleSignOut() {
        mainViewModel.disconnectVpn()
        signOutFromFirebase(credentialManager = credentialManager, scope = scope)
    }

    when (val state = dashboardUiState) {
        is UiState.Loading -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CyberCyan)
            }
        }
        is UiState.Error -> {
            Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(state.message, color = MaterialTheme.colorScheme.error)
            }
        }
        is UiState.Success -> {
            val bundle = state.data
            if (bundle.userAccount == null) {
                var openAdminFromRegistration by remember { mutableStateOf(false) }
                if (bundle.isAdmin && openAdminFromRegistration) {
                    BackHandler { openAdminFromRegistration = false }
                    Scaffold(
                        containerColor = NavyDeep,
                        contentWindowInsets = WindowInsets.safeDrawing,
                        topBar = {
                            TopAppBar(
                                title = { Text("CAITHVPN Admin") },
                                navigationIcon = {
                                    IconButton(onClick = { openAdminFromRegistration = false }) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Registration")
                                    }
                                },
                                colors = TopAppBarDefaults.topAppBarColors(containerColor = NavySurface),
                            )
                        },
                    ) { innerPadding ->
                        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                            AdminConsoleContainer(
                                currentUserId = currentUserId,
                                systemConfig = bundle.systemConfig,
                            )
                        }
                    }
                } else {
                    RegistrationScreen(
                        defaultEmail = userEmail,
                        defaultDisplayName = userDisplayName,
                        localPublicKey = bundle.localKeyMaterial?.publicKeyBase64.orEmpty(),
                        deviceId = bundle.localKeyMaterial?.deviceId.orEmpty(),
                        isSubmitting = isSubmitting,
                        actionMessage = actionMessage,
                        isAdmin = bundle.isAdmin,
                        allowPublicSignup = bundle.systemConfig?.allowPublicSignup ?: true,
                        onOpenAdminDirect = { openAdminFromRegistration = true },
                        onConnectOffline = onEnterOfflineMode,
                        onSubmitRegistration = { name, devName, net ->
                            mainViewModel.registerProfileAndDevice(name, devName, net)
                        },
                        onSignOut = { handleSignOut() },
                    )
                }
            } else {
                val navController = rememberNavController()
                val backStackEntry by navController.currentBackStackEntryAsState()
                val currentRoute = backStackEntry?.destination?.route ?: CaithRoutes.DASHBOARD

                val tabs = buildList {
                    add(NavTab(CaithRoutes.DASHBOARD, "VPN", Icons.Filled.Shield))
                    add(NavTab(CaithRoutes.HISTORY, "History", Icons.Filled.History))
                    add(NavTab(CaithRoutes.DIAGNOSTICS, "Diagnostics", Icons.Filled.NetworkCheck))
                    add(NavTab(CaithRoutes.SETTINGS, "Settings", Icons.Filled.Settings))
                    if (bundle.isAdmin) {
                        add(NavTab(CaithRoutes.ADMIN, "Admin", Icons.Filled.AdminPanelSettings))
                    }
                }

                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val useRail = maxWidth >= 700.dp

                    Scaffold(
                        containerColor = NavyDeep,
                        contentWindowInsets = WindowInsets.safeDrawing,
                        bottomBar = {
                            if (!useRail && currentRoute != CaithRoutes.PRIVACY) {
                                NavigationBar(containerColor = NavySurface) {
                                    tabs.forEach { tab ->
                                        NavigationBarItem(
                                            selected = currentRoute == tab.route,
                                            onClick = {
                                                navController.navigate(tab.route) {
                                                    popUpTo(navController.graph.findStartDestination().id) {
                                                        saveState = true
                                                    }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            },
                                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                                            label = { Text(tab.label) },
                                        )
                                    }
                                }
                            }
                        },
                    ) { innerPadding ->
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                        ) {
                            if (useRail && currentRoute != CaithRoutes.PRIVACY) {
                                NavigationRail(containerColor = NavySurface) {
                                    tabs.forEach { tab ->
                                        NavigationRailItem(
                                            selected = currentRoute == tab.route,
                                            onClick = {
                                                navController.navigate(tab.route) {
                                                    popUpTo(navController.graph.findStartDestination().id) {
                                                        saveState = true
                                                    }
                                                    launchSingleTop = true
                                                    restoreState = true
                                                }
                                            },
                                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                                            label = { Text(tab.label) },
                                        )
                                    }
                                }
                            }

                            NavHost(
                                navController = navController,
                                startDestination = CaithRoutes.DASHBOARD,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                composable(CaithRoutes.DASHBOARD) {
                                    VpnDashboardScreen(
                                        bundle = bundle,
                                        vpnState = vpnState,
                                        actionMessage = actionMessage,
                                        onConnectClick = { triggerVpnConnectFlow() },
                                        onDisconnectClick = { mainViewModel.disconnectVpn() },
                                        onSelectServer = { mainViewModel.selectServer(it) },
                                        onRequestBackendProvisioning = { mainViewModel.requestBackendProvisioning() },
                                        onOpenDiagnostics = { navController.navigate(CaithRoutes.DIAGNOSTICS) },
                                        onOpenAdmin = {
                                            if (bundle.isAdmin) navController.navigate(CaithRoutes.ADMIN)
                                        },
                                        onClearMessage = { mainViewModel.clearMessage() },
                                    )
                                }
                                composable(CaithRoutes.HISTORY) {
                                    HistoryScreen(logsState = logsState)
                                }
                                composable(CaithRoutes.DIAGNOSTICS) {
                                    val srv = bundle.servers.firstOrNull { it.id == bundle.selectedServerId }
                                        ?: bundle.servers.firstOrNull()
                                    DiagnosticsScreen(
                                        report = diagReport,
                                        isRunning = isRunningDiag,
                                        serverHost = srv?.endpointHost.orEmpty(),
                                        serverPort = bundle.preferences.customPortOverride
                                            ?: srv?.listenPort?.toInt()
                                            ?: 51820,
                                        onRunDiagnostics = { mainViewModel.runDiagnostics() },
                                    )
                                }
                                composable(CaithRoutes.SETTINGS) {
                                    SettingsScreen(
                                        bundle = bundle,
                                        isSubmitting = isSubmitting,
                                        actionMessage = actionMessage,
                                        onSaveSettings = { name, net, dns, port, mtu, ipv6, autoRec, url ->
                                            mainViewModel.updateSettings(name, net, dns, port, mtu, ipv6, autoRec, url)
                                        },
                                        onRotateKeys = { devName -> mainViewModel.rotateDeviceKeys(devName) },
                                        onOpenPrivacy = { navController.navigate(CaithRoutes.PRIVACY) },
                                        onSignOut = { handleSignOut() },
                                        onToggleInternetRelease = { released ->
                                            mainViewModel.toggleAdminInternetRelease(released)
                                        },
                                        onOpenAdmin = {
                                            if (bundle.isAdmin) navController.navigate(CaithRoutes.ADMIN)
                                        },
                                    )
                                }
                                composable(CaithRoutes.PRIVACY) {
                                    PrivacySecurityScreen(onBack = { navController.popBackStack() })
                                }
                                if (bundle.isAdmin) {
                                    composable(CaithRoutes.ADMIN) {
                                        AdminConsoleContainer(
                                            currentUserId = currentUserId,
                                            systemConfig = bundle.systemConfig,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminConsoleContainer(
    currentUserId: String,
    systemConfig: SystemConfig?,
) {
    val adminViewModel: AdminViewModel = viewModel(
        key = "admin_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) as CaithVpnApplication
                AdminViewModel(AdminRepository(app.firestore), currentUserId)
            }
        }
    )
    val usersState by adminViewModel.usersState.collectAsStateWithLifecycle()
    val serversState by adminViewModel.serversState.collectAsStateWithLifecycle()
    val errorsState by adminViewModel.errorsState.collectAsStateWithLifecycle()
    val auditsState by adminViewModel.auditLogsState.collectAsStateWithLifecycle()
    val selectedDevices by adminViewModel.selectedUserDevices.collectAsStateWithLifecycle()
    val generatedOfflinePass by adminViewModel.generatedOfflinePass.collectAsStateWithLifecycle()
    val banner by adminViewModel.adminBanner.collectAsStateWithLifecycle()
    val busy by adminViewModel.isBusy.collectAsStateWithLifecycle()

    AdminDashboardScreen(
        usersState = usersState,
        serversState = serversState,
        errorsState = errorsState,
        auditLogsState = auditsState,
        systemConfig = systemConfig,
        selectedUserDevices = selectedDevices,
        generatedOfflinePass = generatedOfflinePass,
        adminBanner = banner,
        isBusy = busy,
        onLoadUserDevices = { adminViewModel.loadDevicesForUser(it) },
        onApproveProvisionUser = { uid, devId, srvId, ip ->
            adminViewModel.approveAndProvisionUser(uid, devId, srvId, ip)
        },
        onCreateAccount = { id, email, name, cap, act, srvId ->
            adminViewModel.createPreprovisionedAccount(id, email, name, cap, act, srvId)
        },
        onGenerateOfflinePass = { label, server, capMb ->
            adminViewModel.generateOfflinePeerPass(label, server, capMb)
        },
        onClearGeneratedOfflinePass = { adminViewModel.clearGeneratedOfflinePass() },
        onToggleInternetRelease = { released, serverId ->
            adminViewModel.toggleInternetRelease(released, serverId)
        },
        onSetUserDisabled = { uid, dis, srvId ->
            adminViewModel.setUserDisabled(uid, dis, srvId)
        },
        onRevokePeer = { uid, devId, srvId ->
            adminViewModel.revokePeer(uid, devId, srvId)
        },
        onSetBandwidthLimit = { uid, cap ->
            adminViewModel.setBandwidthLimit(uid, cap)
        },
        onSaveServer = { id, n, reg, host, port, key, dns, mtu, st, note, maxP ->
            adminViewModel.saveVpnServer(id, n, reg, host, port, key, dns, mtu, st, note, maxP)
        },
        onSaveSystemConfig = { maxU, port, dns, url, allowPublicSignup ->
            adminViewModel.updateSystemConfig(maxU, port, dns, url, allowPublicSignup)
        },
        onClearBanner = { adminViewModel.clearBanner() },
    )
}
