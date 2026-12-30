package com.plantaoalerta.ui.navigation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.plantaoalerta.ui.history.HistoryScreen
import com.plantaoalerta.ui.onboarding.OnboardingScreen
import com.plantaoalerta.ui.settings.SettingsScreen
import com.plantaoalerta.ui.settings.SettingsViewModel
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

    // Mostra onboarding guiado na primeira abertura até o usuário concluir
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
                    }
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
                    label = { Text("Histórico") }
                )
                NavigationBarItem(
                    selected = selectedRoute == 1,
                    onClick = {
                        historyInitialTab = 1
                        selectedRoute = 1
                    },
                    icon = { Icon(Icons.Rounded.BugReport, contentDescription = "Diagnóstico") },
                    label = { Text("Diagnóstico") }
                )
                NavigationBarItem(
                    selected = selectedRoute == 2,
                    onClick = { selectedRoute = 2 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = "Ajustes") },
                    label = { Text("Ajustes") }
                )
                NavigationBarItem(
                    selected = selectedRoute == 3,
                    onClick = { selectedRoute = 3 },
                    icon = { Icon(Icons.Rounded.Security, contentDescription = "Permissões") },
                    label = { Text("Permissões") }
                )
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedRoute) {
                0 -> HistoryScreen(initialTab = 0)
                1 -> HistoryScreen(initialTab = 1)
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
                3 -> OnboardingScreen(showFinishButton = false)
            }
        }
    }
}
