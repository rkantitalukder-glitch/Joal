package com.example

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.UiState
import com.example.ui.screens.AdminKeysScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.LicenseAndGuideScreen
import com.example.ui.screens.LicenseGateScreen
import com.example.ui.screens.RunnerScreen
import com.example.ui.screens.VaultScreen
import com.example.ui.theme.AutoTaskTheme
import com.example.viewmodel.MainViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AppTab(
    val labelRes: Int,
    val icon: ImageVector,
    val testTag: String
) {
    RUNNER(R.string.tab_runner, Icons.Rounded.PlayCircle, "nav_tab_runner"),
    VAULT(R.string.tab_vault, Icons.Rounded.Inventory2, "nav_tab_vault"),
    LICENSE(R.string.tab_license, Icons.Rounded.VerifiedUser, "nav_tab_license"),
    ADMIN(R.string.tab_admin, Icons.Rounded.AdminPanelSettings, "nav_tab_admin")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )
        setContent {
            AutoTaskTheme(darkTheme = true) {
                AutoTaskRoot()
            }
        }
    }
}

@Composable
private fun AutoTaskRoot() {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    if (currentUser == null) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing
        ) { innerPadding ->
            AuthScreen(
                onAuthSuccess = { currentUser = Firebase.auth.currentUser },
                modifier = Modifier.padding(innerPadding)
            )
        }
    } else {
        val uid = currentUser!!.uid
        val email = currentUser!!.email ?: ""
        key(uid) {
            AuthenticatedShell(
                currentUserId = uid,
                userEmail = email,
                onSignedOut = { currentUser = Firebase.auth.currentUser }
            )
        }
    }
}

@Composable
private fun AuthenticatedShell(
    currentUserId: String,
    userEmail: String,
    onSignedOut: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    val viewModel: MainViewModel = viewModel(
        key = currentUserId,
        factory = remember(currentUserId) {
            MainViewModel.provideFactory(context, currentUserId)
        }
    )

    val isAdmin by viewModel.isAdmin.collectAsStateWithLifecycle()
    val myLicensesState by viewModel.myLicensesState.collectAsStateWithLifecycle()
    val activeLicense by viewModel.activeLicense.collectAsStateWithLifecycle()
    val isActivatingKey by viewModel.isActivatingKey.collectAsStateWithLifecycle()
    val activationMessage by viewModel.activationMessage.collectAsStateWithLifecycle()
    val adminLicensesState by viewModel.adminLicensesState.collectAsStateWithLifecycle()
    val isGeneratingKey by viewModel.isGeneratingKey.collectAsStateWithLifecycle()
    val adminActionMessage by viewModel.adminActionMessage.collectAsStateWithLifecycle()
    val telegramConfig by viewModel.telegramConfig.collectAsStateWithLifecycle()
    val hasJoinedTelegram by viewModel.hasJoinedTelegramChannel.collectAsStateWithLifecycle()
    val isSavingTelegramConfig by viewModel.isSavingTelegramConfig.collectAsStateWithLifecycle()

    val activeTabIndex by viewModel.activeTabIndex.collectAsStateWithLifecycle()
    val tabStates by viewModel.tabStates.collectAsStateWithLifecycle()
    val tabWebViewEpochs by viewModel.tabWebViewEpochs.collectAsStateWithLifecycle()
    val savedPassword by viewModel.savedPassword.collectAsStateWithLifecycle()
    val selectedCountry by viewModel.selectedCountry.collectAsStateWithLifecycle()
    val selectedMode by viewModel.selectedMode.collectAsStateWithLifecycle()
    val savedAccounts by viewModel.savedAccounts.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableStateOf(AppTab.RUNNER) }
    var gateShowsAdmin by remember { mutableStateOf(false) }
    var openAdminTelegramSection by remember { mutableStateOf(false) }
    var prefillLicenseKey by remember { mutableStateOf("") }

    val runningTabCount = remember(tabStates) { tabStates.count { it.isRunning } }

    val performSignOut: () -> Unit = {
        viewModel.stopAllTabs()
        signOutGoogle(credentialManager, scope, onSignedOut)
    }

    // Loading state while initial license query connects
    if (myLicensesState is UiState.Loading && activeLicense == null && !gateShowsAdmin) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        }
        return
    }

    // Gate automation behind active license unless admin chooses Key Admin
    if (activeLicense == null) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { innerPadding ->
            if (isAdmin && gateShowsAdmin) {
                AdminKeysScreen(
                    licensesState = adminLicensesState,
                    isGenerating = isGeneratingKey,
                    actionMessage = adminActionMessage,
                    telegramConfig = telegramConfig,
                    isSavingTelegramConfig = isSavingTelegramConfig,
                    initialShowTelegramTab = openAdminTelegramSection,
                    showBackNavigation = true,
                    onBack = {
                        openAdminTelegramSection = false
                        gateShowsAdmin = false
                    },
                    onUseKeyOnDevice = { keyCode ->
                        prefillLicenseKey = keyCode
                        openAdminTelegramSection = false
                        gateShowsAdmin = false
                        viewModel.activateLicense(keyCode)
                    },
                    onGenerateKey = viewModel::generateAdminLicense,
                    onToggleRevoke = viewModel::toggleRevokeAdmin,
                    onResetDevices = viewModel::resetDevicesAdmin,
                    onDeleteKey = viewModel::deleteLicenseAdmin,
                    onSaveTelegramConfig = viewModel::saveTelegramConfigAdmin,
                    modifier = Modifier.padding(innerPadding)
                )
            } else {
                LicenseGateScreen(
                    userEmail = userEmail,
                    deviceId = viewModel.deviceId,
                    isAdmin = isAdmin,
                    isActivating = isActivatingKey,
                    activationMessage = activationMessage,
                    prefillKey = prefillLicenseKey,
                    telegramConfig = telegramConfig,
                    hasJoinedTelegram = hasJoinedTelegram,
                    onTelegramOpened = viewModel::markTelegramChannelJoined,
                    onActivateKey = viewModel::activateLicense,
                    onOpenAdminPanel = {
                        openAdminTelegramSection = false
                        gateShowsAdmin = true
                    },
                    onOpenAdminTelegramSetup = {
                        openAdminTelegramSection = true
                        gateShowsAdmin = true
                    },
                    onSignOut = performSignOut,
                    modifier = Modifier.padding(innerPadding)
                )
            }
        }
        return
    }

    val visibleTabs = remember(isAdmin) {
        if (isAdmin) AppTab.entries else listOf(AppTab.RUNNER, AppTab.VAULT, AppTab.LICENSE)
    }
    if (!visibleTabs.contains(selectedTab)) {
        selectedTab = AppTab.RUNNER
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 720.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useRail) {
                    Column {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                        )
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            tonalElevation = 0.dp
                        ) {
                            visibleTabs.forEach { tab ->
                                val selected = selectedTab == tab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = {
                                        if (tab != AppTab.ADMIN) openAdminTelegramSection = false
                                        selectedTab = tab
                                    },
                                    icon = {
                                        if (tab == AppTab.RUNNER && runningTabCount > 0) {
                                            BadgedBox(
                                                badge = {
                                                    Badge(
                                                        containerColor = MaterialTheme.colorScheme.primary,
                                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                                    ) {
                                                        Text("$runningTabCount")
                                                    }
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = tab.icon,
                                                    contentDescription = stringResource(tab.labelRes)
                                                )
                                            }
                                        } else if (tab == AppTab.VAULT && savedAccounts.isNotEmpty()) {
                                            BadgedBox(
                                                badge = {
                                                    Badge(
                                                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                                        contentColor = MaterialTheme.colorScheme.tertiary
                                                    ) {
                                                        Text("${savedAccounts.size}")
                                                    }
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = tab.icon,
                                                    contentDescription = stringResource(tab.labelRes)
                                                )
                                            }
                                        } else {
                                            Icon(
                                                imageVector = tab.icon,
                                                contentDescription = stringResource(tab.labelRes)
                                            )
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = stringResource(tab.labelRes),
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier.testTag(tab.testTag)
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        visibleTabs.forEach { tab ->
                            NavigationRailItem(
                                selected = selectedTab == tab,
                                onClick = {
                                    if (tab != AppTab.ADMIN) openAdminTelegramSection = false
                                    selectedTab = tab
                                },
                                icon = {
                                    Icon(
                                        imageVector = tab.icon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    when (selectedTab) {
                        AppTab.RUNNER -> RunnerScreen(
                            tabStates = tabStates,
                            activeTabIndex = activeTabIndex,
                            tabWebViewEpochs = tabWebViewEpochs,
                            savedPassword = savedPassword,
                            selectedCountry = selectedCountry,
                            selectedMode = selectedMode,
                            telegramConfig = telegramConfig,
                            hasJoinedTelegram = hasJoinedTelegram,
                            onTelegramOpened = viewModel::markTelegramChannelJoined,
                            onSelectTab = viewModel::selectTab,
                            onAttachWebView = viewModel::attachWebView,
                            onDetachWebView = viewModel::detachWebView,
                            onPasswordChange = viewModel::updatePassword,
                            onCountryChange = viewModel::updateCountry,
                            onModeChange = viewModel::updateAutomationMode,
                            onStartTab = { idx, pwd, country -> viewModel.startTab(idx, pwd, country, selectedMode) },
                            onStopTab = viewModel::stopTab,
                            onStartBoth = { pwd, country -> viewModel.startBothTabs(pwd, country, selectedMode) },
                            onStopAll = viewModel::stopAllTabs,
                            onWipeTab = viewModel::wipeTabSession,
                            onClearTabLogs = viewModel::clearTabLogs
                        )

                        AppTab.VAULT -> VaultScreen(
                            accounts = savedAccounts,
                            onClearAll = viewModel::clearSavedAccounts
                        )

                        AppTab.LICENSE -> LicenseAndGuideScreen(
                            activeLicense = activeLicense,
                            userEmail = userEmail,
                            deviceId = viewModel.deviceId,
                            isAdmin = isAdmin,
                            telegramConfig = telegramConfig,
                            hasJoinedTelegram = hasJoinedTelegram,
                            onTelegramOpened = viewModel::markTelegramChannelJoined,
                            onOpenAdminTelegramSetup = if (isAdmin) {
                                {
                                    openAdminTelegramSection = true
                                    selectedTab = AppTab.ADMIN
                                }
                            } else null,
                            onSignOut = performSignOut
                        )

                        AppTab.ADMIN -> AdminKeysScreen(
                            licensesState = adminLicensesState,
                            isGenerating = isGeneratingKey,
                            actionMessage = adminActionMessage,
                            telegramConfig = telegramConfig,
                            isSavingTelegramConfig = isSavingTelegramConfig,
                            initialShowTelegramTab = openAdminTelegramSection,
                            showBackNavigation = false,
                            onGenerateKey = viewModel::generateAdminLicense,
                            onToggleRevoke = viewModel::toggleRevokeAdmin,
                            onResetDevices = viewModel::resetDevicesAdmin,
                            onDeleteKey = viewModel::deleteLicenseAdmin,
                            onSaveTelegramConfig = viewModel::saveTelegramConfigAdmin
                        )
                    }
                }
            }
        }
    }
}

private fun signOutGoogle(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w("Auth", "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}
