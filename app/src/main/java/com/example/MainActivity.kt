package com.example

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.view.WindowCompat
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.PostAdd
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.sync.DeviceApprovalStatus
import com.example.ui.components.ColonyAppHeader
import com.example.ui.components.SettingsSheet
import com.example.ui.screens.CollectionScreen
import com.example.ui.screens.DeviceApprovalScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.theme.HortiWasteTheme
import com.example.ui.theme.ThemeMode
import com.example.ui.viewmodel.CollectionViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MainApp()
        }
    }
}

@Composable
fun MainApp(
    viewModel: CollectionViewModel = viewModel()
) {
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val feedbackMessage by viewModel.feedbackMessage.collectAsStateWithLifecycle()
    val deviceApprovalState by viewModel.deviceApprovalState.collectAsStateWithLifecycle()
    val userName by viewModel.userName.collectAsStateWithLifecycle()
    val showUserNameDialog by viewModel.showUserNameDialog.collectAsStateWithLifecycle()
    val showSettingsSheet by viewModel.showSettingsSheet.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(feedbackMessage) {
        feedbackMessage?.let { msg ->
            snackbarHostState.showSnackbar(
                message = msg,
                duration = SnackbarDuration.Short
            )
            viewModel.clearFeedback()
        }
    }

    // Determine whether dark theme is effectively active
    val isDarkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        LaunchedEffect(isDarkTheme) {
            val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
            val barColor = if (isDarkTheme) Color(0xFF1C1E1D) else Color.White
            val style = if (isDarkTheme) {
                SystemBarStyle.dark(barColor.toArgb())
            } else {
                SystemBarStyle.light(barColor.toArgb(), barColor.toArgb())
            }
            (view.context as? ComponentActivity)?.enableEdgeToEdge(
                statusBarStyle = style,
                navigationBarStyle = style
            )
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !isDarkTheme
            controller.isAppearanceLightNavigationBars = !isDarkTheme
        }
    }

    val toggleTheme = remember(themeMode, viewModel) {
        {
            val nextMode = when (themeMode) {
                ThemeMode.DARK -> ThemeMode.LIGHT
                else -> ThemeMode.DARK
            }
            viewModel.setThemeMode(nextMode)
        }
    }

    // Handle back button: if on History, navigate back to Collection tab
    BackHandler(enabled = deviceApprovalState.status == DeviceApprovalStatus.APPROVED && selectedTab != 0) {
        viewModel.selectTab(0)
    }

    HortiWasteTheme(themeMode = themeMode) {
        if (deviceApprovalState.status != DeviceApprovalStatus.APPROVED) {
            val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
            DeviceApprovalScreen(
                state = deviceApprovalState,
                initialName = userName,
                syncStatus = syncStatus,
                themeMode = themeMode,
                isDarkTheme = isDarkTheme,
                onThemeToggle = toggleTheme,
                onSubmitRequest = viewModel::submitDeviceAccessRequest,
                onUpdatePendingName = viewModel::updatePendingDeviceName,
                onRefreshStatus = viewModel::refreshDeviceApproval
            )
            return@HortiWasteTheme
        }

        if (showUserNameDialog) {
            com.example.ui.components.UserNameDialog(
                currentName = userName,
                onSave = { name -> viewModel.saveUserName(name) },
                onDismiss = { viewModel.closeUserNameDialog() }
            )
        }

        if (showSettingsSheet) {
            val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
            val autoIncrement by viewModel.autoIncrement.collectAsStateWithLifecycle()
            val hapticsEnabled by viewModel.hapticsEnabled.collectAsStateWithLifecycle()
            val defaultHouseType by viewModel.defaultHouseType.collectAsStateWithLifecycle()
            SettingsSheet(
                userName = userName,
                deviceState = deviceApprovalState,
                syncStatus = syncStatus,
                isDarkTheme = isDarkTheme,
                autoIncrement = autoIncrement,
                hapticsEnabled = hapticsEnabled,
                defaultHouseType = defaultHouseType,
                houseTypes = viewModel.houseTypes,
                onDismiss = { viewModel.closeSettingsSheet() },
                onEditName = { viewModel.openUserNameDialog() },
                onRefreshAccess = { viewModel.refreshDeviceApproval() },
                onToggleDarkTheme = { enabled ->
                    viewModel.setThemeMode(if (enabled) ThemeMode.DARK else ThemeMode.LIGHT)
                },
                onToggleAutoIncrement = { enabled -> viewModel.setAutoIncrement(enabled) },
                onToggleHaptics = { enabled -> viewModel.setHapticsEnabled(enabled) },
                onSelectDefaultHouseType = { type -> viewModel.setDefaultHouseType(type) },
                onClearLocalCache = {
                    viewModel.clearAllRecords()
                    viewModel.closeSettingsSheet()
                },
                onLogout = { viewModel.logoutDevice() }
            )
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                MainTopBar(
                    viewModel = viewModel,
                    themeMode = themeMode,
                    userName = userName,
                    onThemeToggle = toggleTheme
                )
            },
            bottomBar = {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp,
                    modifier = Modifier.testTag("bottom_nav_bar")
                ) {
                    val navColors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    val haptic = LocalHapticFeedback.current

                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = {
                            if (selectedTab != 0) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.selectTab(0)
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = Icons.Default.PostAdd,
                                contentDescription = "Log Waste"
                            )
                        },
                        label = {
                            Text(
                                text = "Log Waste",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = navColors,
                        modifier = Modifier.testTag("nav_tab_collect")
                    )

                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = {
                            if (selectedTab != 1) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.selectTab(1)
                            }
                        },
                        icon = {
                            Icon(
                                imageVector = Icons.Default.Assessment,
                                contentDescription = "History & Totals"
                            )
                        },
                        label = {
                            Text(
                                text = "History & Totals",
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = navColors,
                        modifier = Modifier.testTag("nav_tab_history")
                    )
                }
            },
            snackbarHost = {
                SnackbarHost(hostState = snackbarHostState)
            }
        ) { innerPadding ->
            Box(modifier = Modifier.padding(innerPadding)) {
                when (selectedTab) {
                    0 -> CollectionScreen(
                        viewModel = viewModel,
                        isDarkTheme = isDarkTheme,
                        onNavigateToReport = { viewModel.selectTab(1) }
                    )
                    else -> HistoryScreen(
                        viewModel = viewModel,
                        isDarkTheme = isDarkTheme
                    )
                }
            }
        }
    }
}

@Composable
private fun MainTopBar(
    viewModel: CollectionViewModel,
    themeMode: ThemeMode,
    userName: String,
    onThemeToggle: () -> Unit
) {
    val todaySummary by viewModel.todaySummary.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val todayProgressText = remember(todaySummary) {
        if (todaySummary.totalHouses > 0) {
            "Today: ${todaySummary.segregatedCount}/${todaySummary.totalHouses} Segregated (${todaySummary.segregationPercentage}%)"
        } else {
            "Today: Ready to collect"
        }
    }

    ColonyAppHeader(
        themeMode = themeMode,
        onThemeToggle = onThemeToggle,
        todayProgressText = todayProgressText,
        userName = userName,
        onEditUserName = { viewModel.openUserNameDialog() },
        onOpenSettings = { viewModel.openSettingsSheet() },
        syncStatus = syncStatus
    )
}
