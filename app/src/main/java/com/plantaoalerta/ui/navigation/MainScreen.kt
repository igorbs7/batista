package com.plantaoalerta.ui.navigation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.plantaoalerta.ui.history.HistoryScreen
import com.plantaoalerta.ui.onboarding.OnboardingScreen
import com.plantaoalerta.ui.onboarding.PermissionChecker
import com.plantaoalerta.ui.settings.SettingsScreen
import com.plantaoalerta.ui.settings.SettingsViewModel
import com.plantaoalerta.ui.soffia.SoffiaShiftsScreen
import com.plantaoalerta.ui.theme.PlantaoColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    settingsViewModel: SettingsViewModel = hiltViewModel()
) {
    val uiState by settingsViewModel.uiState.collectAsState()
    val settings = uiState.settings
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isNotificationPermissionGranted by remember {
        mutableStateOf(PermissionChecker.isNotificationListenerEnabled(context))
    }

    // Reavalia permissão de NotificationListener e status do Shizuku ao abrir/retornar ao app
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                isNotificationPermissionGranted = PermissionChecker.isNotificationListenerEnabled(context)
                settingsViewModel.refreshShizukuStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Se feedback vier do banner de reconexão fora da aba Settings, exibe na snackbar global
    LaunchedEffect(uiState.feedbackMessage) {
        uiState.feedbackMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            settingsViewModel.clearFeedback()
        }
    }

    if (!settings.onboardingCompleted) {
        Scaffold(
            containerColor = PlantaoColors.BackgroundDark,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "${settings.appDisplayName} • Configuração Inicial",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = PlantaoColors.SurfaceCard)
                )
            }
        ) { innerPadding ->
            Box(modifier = Modifier.padding(innerPadding)) {
                OnboardingScreen(
                    showFinishButton = true,
                    onFinishOnboarding = {
                        settingsViewModel.updateSettings { it.copy(onboardingCompleted = true) }
                    },
                    settingsViewModel = settingsViewModel
                )
            }
        }
        return
    }

    var selectedRoute by rememberSaveable { mutableIntStateOf(0) }
    var historyInitialTab by rememberSaveable { mutableIntStateOf(0) }

    val isQuietNow = settings.isWithinQuietHours()
    val statusText = when {
        !settings.isMonitoringEnabled -> "Pausado"
        isQuietNow -> "Silêncio"
        else -> "Monitorando"
    }
    val statusColor = when {
        !settings.isMonitoringEnabled -> PlantaoColors.RedBorder
        isQuietNow -> PlantaoColors.YellowBorder
        else -> PlantaoColors.GreenBorder
    }

    // Detecta serviço desconectado/inconsistente após atualização de APK
    val needsServiceRebind = isNotificationPermissionGranted && !uiState.isNotificationListenerConnected

    Scaffold(
        containerColor = PlantaoColors.BackgroundDark,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PlantaoColors.SurfaceCard),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = PlantaoColors.PurpleAccent,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = settings.appDisplayName,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                    }
                },
                actions = {
                    Surface(
                        onClick = {
                            settingsViewModel.updateSettings { it.copy(isMonitoringEnabled = !it.isMonitoringEnabled) }
                        },
                        shape = RoundedCornerShape(50),
                        color = statusColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.6f)),
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                        ) {
                            Text(
                                text = statusText,
                                color = statusColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = PlantaoColors.SurfaceCard) {
                NavigationBarItem(
                    selected = selectedRoute == 0,
                    onClick = {
                        historyInitialTab = 0
                        selectedRoute = 0
                    },
                    icon = { Icon(Icons.Rounded.History, contentDescription = "Histórico") },
                    label = { Text("Histórico", fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = selectedRoute == 4,
                    onClick = { selectedRoute = 4 },
                    icon = { Icon(Icons.Rounded.Language, contentDescription = "Plantões Soffia") },
                    label = { Text("Soffia", fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = selectedRoute == 1,
                    onClick = {
                        historyInitialTab = 1
                        selectedRoute = 1
                    },
                    icon = { Icon(Icons.Rounded.BugReport, contentDescription = "Diagnóstico") },
                    label = { Text("Diagnóstico", fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = selectedRoute == 2,
                    onClick = { selectedRoute = 2 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = "Ajustes") },
                    label = { Text("Ajustes", fontSize = 11.sp) }
                )
                NavigationBarItem(
                    selected = selectedRoute == 3,
                    onClick = { selectedRoute = 3 },
                    icon = { Icon(Icons.Rounded.Security, contentDescription = "Permissões") },
                    label = { Text("Permissões", fontSize = 11.sp) }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Banner de Reconexão Pós-Atualização do NotificationListenerService
            if (needsServiceRebind) {
                ServiceRebindBanner(
                    onRebind = settingsViewModel::requestNotificationListenerRebind,
                    onOpenSettings = {
                        runCatching { context.startActivity(PermissionChecker.notificationListenerIntent()) }
                    }
                )
            }

            Box(modifier = Modifier.weight(1f)) {
                when (selectedRoute) {
                    0 -> HistoryScreen(
                        initialTab = 0,
                        onShowSnackbar = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
                    )
                    1 -> HistoryScreen(
                        initialTab = 1,
                        onShowSnackbar = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
                    )
                    2 -> SettingsScreen(
                        onOpenPermissions = { selectedRoute = 3 },
                        onOpenDiagnostics = {
                            historyInitialTab = 1
                            selectedRoute = 1
                        },
                        onShowSnackbar = { msg ->
                            scope.launch { snackbarHostState.showSnackbar(msg) }
                        },
                        viewModel = settingsViewModel
                    )
                    3 -> OnboardingScreen(
                        showFinishButton = false,
                        settingsViewModel = settingsViewModel
                    )
                    4 -> SoffiaShiftsScreen(
                        onShowSnackbar = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
                    )
                }
            }
        }
    }
}

@Composable
private fun ServiceRebindBanner(
    onRebind: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Surface(
        color = Color(0xFF261A0A),
        border = BorderStroke(1.dp, PlantaoColors.YellowBorder.copy(alpha = 0.7f)),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.SyncProblem,
                    contentDescription = null,
                    tint = PlantaoColors.YellowBorder,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Serviço de Notificações desconectado (comum após atualizar o APK).",
                    color = Color(0xFFFEF08A),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onRebind,
                    border = BorderStroke(1.dp, PlantaoColors.YellowBorder),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = PlantaoColors.YellowBorder, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Reconectar", color = Color(0xFFFEF08A), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onOpenSettings,
                    border = BorderStroke(1.dp, PlantaoColors.BorderSubtle),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Abrir Acesso", color = Color.White, fontSize = 12.sp)
                }
            }
        }
    }
}
