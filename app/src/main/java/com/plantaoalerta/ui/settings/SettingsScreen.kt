package com.plantaoalerta.ui.settings

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WifiFind
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.plantaoalerta.data.local.db.PauseScope
import com.plantaoalerta.domain.ai.LocalModelDownloadState
import com.plantaoalerta.domain.ai.ModelDownloadStatus
import com.plantaoalerta.domain.ai.dto.LocalModelItemDto
import com.plantaoalerta.domain.model.AiConnectionTestResult
import com.plantaoalerta.domain.model.AiProvider
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.domain.model.FilterMode
import com.plantaoalerta.domain.model.QuietWindow
import com.plantaoalerta.domain.model.SoffiaOpenTarget
import com.plantaoalerta.domain.model.SourceFilterMode
import com.plantaoalerta.domain.model.VibrationPattern
import com.plantaoalerta.shizuku.ShizukuStatus
import com.plantaoalerta.soffia.InstalledLaunchableApp
import com.plantaoalerta.soffia.SoffiaMonitorStatus
import com.plantaoalerta.ui.soffia.SoffiaConnectActivity
import com.plantaoalerta.ui.theme.PlantaoColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onOpenPermissions: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onShowSnackbar: (String) -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val aiState by viewModel.aiState.collectAsState()
    val shizukuState by viewModel.shizukuUiState.collectAsState()
    val soffiaState by viewModel.soffiaUiState.collectAsState()
    val soffiaSyncEvent by viewModel.soffiaSyncEvent.collectAsState()
    val settings = uiState.settings
    val context = LocalContext.current

    // Sem redirecionamento automático em falha (evita loop de login): consome evento silenciosamente
    LaunchedEffect(soffiaSyncEvent) {
        if (soffiaSyncEvent != null) {
            viewModel.consumeSoffiaSyncEvent()
        }
    }

    // Se o usuário retornou da tela Conectar Soffia (✓ Concluir) estando em Ajustes, sincroniza automaticamente
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.onSoffiaResumeCheck()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let(viewModel::exportRules) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(viewModel::importRules) }

    val ringtoneLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            @Suppress("DEPRECATION")
            val pickedUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            viewModel.updateSettings { it.copy(ringtoneUri = pickedUri?.toString().orEmpty()) }
        }
    }

    var showApiKeyDialog by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showPerGroupReplyDialog by remember { mutableStateOf(false) }
    var showSoffiaCredsDialog by remember { mutableStateOf(false) }
    var showSoffiaAppPickerDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ===== 1. TESTAR ALARME + CONTROLE GERAL =====
        item {
            SettingsCard(title = "Controle Geral & Teste Rápido") {
                SettingSwitchRow(
                    title = "Monitoramento Ativo",
                    subtitle = "Pode ser alternado com 1 toque pelo Quick Settings Tile",
                    checked = settings.isMonitoringEnabled,
                    onCheckedChange = { enabled ->
                        viewModel.updateSettings { it.copy(isMonitoringEnabled = enabled) }
                    }
                )

                Spacer(modifier = Modifier.height(8.dp))

                var appNameDraft by remember(settings.appDisplayName) { mutableStateOf(settings.appDisplayName) }
                OutlinedTextField(
                    value = appNameDraft,
                    onValueChange = {
                        appNameDraft = it
                        viewModel.updateSettings { s -> s.copy(appDisplayName = it.ifBlank { "PlantãoAlerta" }) }
                    },
                    label = { Text("Nome do Aplicativo / Alerta") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                Button(
                    onClick = viewModel::triggerTestAlarm,
                    colors = ButtonDefaults.buttonColors(containerColor = PlantaoColors.PurpleAccent),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(Icons.Rounded.NotificationsActive, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Testar Alarme (Simulação Completa)", fontWeight = FontWeight.Bold)
                }

                if (uiState.activePausedRules.isNotEmpty()) {
                    val timeFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")) }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Regras Pausadas Temporariamente:",
                        color = PlantaoColors.YellowBorder,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    uiState.activePausedRules.forEach { rule ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (rule.scope == PauseScope.GLOBAL) {
                                    "Global até ${timeFmt.format(Date(rule.resumeAtMillis))}"
                                } else {
                                    "${rule.groupPattern} até ${timeFmt.format(Date(rule.resumeAtMillis))}"
                                },
                                color = Color.White,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = { viewModel.removePausedRule(rule.id) }) {
                                Text("Reativar", color = PlantaoColors.GreenBorder, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }

        // ===== 1.5 SOFFIA WEB (RASTREAMENTO WEB.SOFFIA.CO) =====
        item {
            SoffiaWebSettingsCard(
                settings = settings,
                soffiaState = soffiaState,
                onToggleEnabled = viewModel::setSoffiaEnabled,
                onIntervalChange = viewModel::setSoffiaCheckInterval,
                onTestAndSync = viewModel::testSoffiaConnectionAndSync,
                onOpenConnectWebView = {
                    context.startActivity(Intent(context, SoffiaConnectActivity::class.java))
                },
                onToggleQuickLogin = { enabled ->
                    if (enabled && !soffiaState.hasSavedCredentials) {
                        showSoffiaCredsDialog = true
                    } else {
                        viewModel.updateSettings { it.copy(soffiaQuickLoginEnabled = enabled) }
                    }
                },
                onEditCredentials = { showSoffiaCredsDialog = true },
                onClearCredentials = viewModel::clearSoffiaCredentials,
                onToggleAlertCessao = { v -> viewModel.updateSettings { it.copy(soffiaAlertCessao = v) } },
                onToggleAlertTroca = { v -> viewModel.updateSettings { it.copy(soffiaAlertTroca = v) } },
                onToggleAlertFirstSync = { v -> viewModel.updateSettings { it.copy(soffiaAlertOnFirstSync = v) } },
                onAddAllowedGroup = { g ->
                    viewModel.updateSettings { it.copy(soffiaAllowedGroups = (it.soffiaAllowedGroups + g).distinct()) }
                },
                onRemoveAllowedGroup = { g ->
                    viewModel.updateSettings { it.copy(soffiaAllowedGroups = it.soffiaAllowedGroups - g) }
                },
                onAddBlockedLocation = { loc ->
                    viewModel.updateSettings { it.copy(soffiaBlockedLocations = (it.soffiaBlockedLocations + loc).distinct()) }
                },
                onRemoveBlockedLocation = { loc ->
                    viewModel.updateSettings { it.copy(soffiaBlockedLocations = it.soffiaBlockedLocations - loc) }
                },
                onSelectOpenTarget = { target ->
                    viewModel.updateSettings { it.copy(soffiaOpenTarget = target) }
                },
                onOpenManualAppPicker = {
                    viewModel.loadLaunchableAppsForSoffiaPicker()
                    showSoffiaAppPickerDialog = true
                },
                onCopyDomSnippet = viewModel::copySoffiaDomSnippet,
                onResetSession = viewModel::resetSoffiaSession
            )
        }

        // ===== 2. APPS MONITORADOS, WHITELIST ESTRITA & DEDUPLICAÇÃO =====
        item {
            SettingsCard(title = "Apps Monitorados, Whitelist Estrita & Deduplicação") {
                SettingSwitchRow(
                    title = "Monitorar outros apps além dos marcados",
                    subtitle = "Recomendado manter DESATIVADO (apps de e-mail, lojas e promoções são sempre bloqueados)",
                    checked = settings.monitorAllApps,
                    onCheckedChange = { all ->
                        viewModel.updateSettings { it.copy(monitorAllApps = all) }
                    }
                )

                if (!settings.monitorAllApps) {
                    Spacer(modifier = Modifier.height(6.dp))
                    val knownApps = listOf(
                        "com.whatsapp" to "WhatsApp",
                        "com.whatsapp.w4b" to "WhatsApp Business",
                        "org.telegram.messenger" to "Telegram"
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        knownApps.forEach { (pkg, label) ->
                            val selected = pkg in settings.monitoredPackages
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    viewModel.updateSettings { s ->
                                        val next = if (selected) s.monitoredPackages - pkg else s.monitoredPackages + pkg
                                        s.copy(monitoredPackages = next)
                                    }
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = PlantaoColors.BorderSubtle)

                Text("Modo de Filtro de Grupos / Origem", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(modifier = Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.sourceFilterMode == SourceFilterMode.WHITELIST,
                        onClick = { viewModel.updateSettings { it.copy(sourceFilterMode = SourceFilterMode.WHITELIST) } },
                        label = { Text("Whitelist Estrita") }
                    )
                    FilterChip(
                        selected = settings.sourceFilterMode == SourceFilterMode.BLACKLIST,
                        onClick = { viewModel.updateSettings { it.copy(sourceFilterMode = SourceFilterMode.BLACKLIST) } },
                        label = { Text("Blacklist") }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (settings.sourceFilterMode == SourceFilterMode.WHITELIST) {
                    EditableChipListSection(
                        title = "Grupos/Contatos Permitidos (Correspondência Estrita)",
                        placeholder = "Ex: UPA HORIZONTE - FIXOS",
                        items = settings.whitelistedGroups,
                        onAdd = { item ->
                            viewModel.updateSettings { it.copy(whitelistedGroups = (it.whitelistedGroups + item).distinct()) }
                        },
                        onRemove = { item ->
                            viewModel.updateSettings { it.copy(whitelistedGroups = it.whitelistedGroups - item) }
                        }
                    )
                } else {
                    EditableChipListSection(
                        title = "Grupos/Contatos Bloqueados (Blacklist)",
                        placeholder = "Ex: Família, Futebol, MedCof",
                        items = settings.blacklistedGroups,
                        onAdd = { item ->
                            viewModel.updateSettings { it.copy(blacklistedGroups = (it.blacklistedGroups + item).distinct()) }
                        },
                        onRemove = { item ->
                            viewModel.updateSettings { it.copy(blacklistedGroups = it.blacklistedGroups - item) }
                        }
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = PlantaoColors.BorderSubtle)

                Text(
                    text = "Janela de Deduplicação: ${settings.dedupWindowMinutes} min",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(1, 3, 5, 10, 15, 30).forEach { min ->
                        FilterChip(
                            selected = settings.dedupWindowMinutes == min,
                            onClick = { viewModel.updateSettings { it.copy(dedupWindowMinutes = min) } },
                            label = { Text("$min min") }
                        )
                    }
                }
            }
        }

        // ===== 3. HORÁRIO DE SILÊNCIO =====
        item {
            val quietWindow = settings.quietWindows.firstOrNull() ?: QuietWindow()
            SettingsCard(title = "Janela de Monitoramento / Horário de Silêncio") {
                SettingSwitchRow(
                    title = "Ativar Horário de Silêncio Automático",
                    subtitle = "Silencia alertas durante seus próprios plantões ou folgas",
                    checked = quietWindow.enabled,
                    onCheckedChange = { enabled ->
                        viewModel.updateSettings {
                            it.copy(quietWindows = listOf(quietWindow.copy(enabled = enabled)))
                        }
                    }
                )

                if (quietWindow.enabled) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Dias da semana ativos no silêncio:", color = PlantaoColors.TextSecondary, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    val days = listOf(
                        Calendar.SUNDAY to "D",
                        Calendar.MONDAY to "S",
                        Calendar.TUESDAY to "T",
                        Calendar.WEDNESDAY to "Q",
                        Calendar.THURSDAY to "Q",
                        Calendar.FRIDAY to "S",
                        Calendar.SATURDAY to "S"
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        days.forEach { (calDay, label) ->
                            val selected = calDay in quietWindow.daysOfWeek
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val nextDays = if (selected) quietWindow.daysOfWeek - calDay
                                    else quietWindow.daysOfWeek + calDay
                                    viewModel.updateSettings {
                                        it.copy(quietWindows = listOf(quietWindow.copy(daysOfWeek = nextDays)))
                                    }
                                },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Início: %02d:%02d".format(quietWindow.startHour, quietWindow.startMinute),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Slider(
                                value = quietWindow.startHour.toFloat(),
                                onValueChange = { h ->
                                    viewModel.updateSettings {
                                        it.copy(quietWindows = listOf(quietWindow.copy(startHour = h.toInt())))
                                    }
                                },
                                valueRange = 0f..23f,
                                steps = 22
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Fim: %02d:%02d".format(quietWindow.endHour, quietWindow.endMinute),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Slider(
                                value = quietWindow.endHour.toFloat(),
                                onValueChange = { h ->
                                    viewModel.updateSettings {
                                        it.copy(quietWindows = listOf(quietWindow.copy(endHour = h.toInt())))
                                    }
                                },
                                valueRange = 0f..23f,
                                steps = 22
                            )
                        }
                    }
                }
            }
        }

        // ===== 4. CONFIGURAÇÕES DE IA (NUVEM + LOCAL ON-DEVICE + TESTE DE CONEXÃO) =====
        item {
            SettingsCard(title = "Motor de IA (Nuvem & Local On-Device)") {
                Text("Modo de Operação:", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.filterMode == FilterMode.LOCAL_ONLY,
                        onClick = { viewModel.updateSettings { it.copy(filterMode = FilterMode.LOCAL_ONLY) } },
                        label = { Text("Apenas Local") }
                    )
                    FilterChip(
                        selected = settings.filterMode == FilterMode.HYBRID,
                        onClick = { viewModel.updateSettings { it.copy(filterMode = FilterMode.HYBRID) } },
                        label = { Text("Híbrido (Recomendado)") }
                    )
                    FilterChip(
                        selected = settings.filterMode == FilterMode.AI_ONLY,
                        onClick = { viewModel.updateSettings { it.copy(filterMode = FilterMode.AI_ONLY) } },
                        label = { Text("Apenas IA") }
                    )
                }

                // Aviso de Política Anti-Alarme Falso (Fallback invertido)
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xFF102218),
                    border = BorderStroke(1.dp, PlantaoColors.GreenBorder.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Proteção Anti-Alarme Falso ativa: em caso de timeout, erro HTTP, JSON inválido ou falha do modelo local, a mensagem é descartada silenciosamente e registrada no Diagnóstico.",
                        color = Color(0xFFBBF7D0),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                if (settings.filterMode != FilterMode.LOCAL_ONLY) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Provedor de IA:", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AiProvider.entries.forEach { provider ->
                            FilterChip(
                                selected = settings.aiProvider == provider,
                                onClick = { viewModel.selectAiProvider(provider) },
                                label = { Text(provider.displayName, fontSize = 12.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    if (settings.aiProvider != AiProvider.LOCAL_ON_DEVICE) {
                        CloudAiConfigurationSection(
                            settings = settings,
                            hasApiKey = uiState.hasApiKeyConfigured,
                            aiState = aiState,
                            onOpenApiKeyDialog = { showApiKeyDialog = true },
                            onBaseUrlChange = { url -> viewModel.updateSettings { it.copy(customAiBaseUrl = url) } },
                            onSelectModel = { model -> viewModel.updateSettings { it.copy(aiModel = model) } },
                            onRefreshModels = { viewModel.refreshCloudModels(silentOnError = false) },
                            onTimeoutChange = { sec -> viewModel.updateSettings { it.copy(aiTimeoutSeconds = sec) } }
                        )
                    } else {
                        LocalOnDeviceModelSection(
                            settings = settings,
                            aiState = aiState,
                            onCatalogUrlChange = { url -> viewModel.updateSettings { it.copy(localCatalogUrl = url) } },
                            onRefreshCatalog = viewModel::refreshLocalCatalog,
                            onDownloadOrResume = viewModel::downloadOrResumeLocalModel,
                            onPause = viewModel::pauseLocalModelDownload,
                            onDelete = viewModel::deleteLocalModel,
                            onSelectModel = viewModel::selectLocalModel,
                            onUnloadRam = viewModel::unloadLocalModelFromRam
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Botão "Testar Conexão da IA" (Nuvem ou Local)
                    Button(
                        onClick = viewModel::testAiConnection,
                        enabled = !aiState.isTestingConnection,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        if (aiState.isTestingConnection) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Testando IA...", fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Rounded.WifiFind, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Testar Conexão da IA", fontWeight = FontWeight.Bold)
                        }
                    }

                    aiState.connectionTestResult?.let { testResult ->
                        Spacer(modifier = Modifier.height(10.dp))
                        AiConnectionTestResultCard(
                            result = testResult,
                            onDismiss = viewModel::dismissConnectionTestResult
                        )
                    }
                }
            }
        }

        // ===== 5. CATEGORIAS, TURNOS & EXCLUSÕES =====
        item {
            SettingsCard(title = "Tipos de Plantão, Turnos & Blacklist") {
                Text("Categorias Permitidas:", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.includeClinico,
                        onClick = { viewModel.updateSettings { it.copy(includeClinico = !it.includeClinico) } },
                        label = { Text("Clínico") }
                    )
                    FilterChip(
                        selected = settings.includePediatria,
                        onClick = { viewModel.updateSettings { it.copy(includePediatria = !it.includePediatria) } },
                        label = { Text("Pediatria") }
                    )
                    FilterChip(
                        selected = settings.includeFlex,
                        onClick = { viewModel.updateSettings { it.copy(includeFlex = !it.includeFlex) } },
                        label = { Text("Flex") }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                EditableChipListSection(
                    title = "Categorias Customizadas",
                    placeholder = "Ex: UTI, Sala Vermelha, Ortopedia",
                    items = settings.customCategoryKeywords,
                    onAdd = { item ->
                        viewModel.updateSettings { it.copy(customCategoryKeywords = (it.customCategoryKeywords + item).distinct()) }
                    },
                    onRemove = { item ->
                        viewModel.updateSettings { it.copy(customCategoryKeywords = it.customCategoryKeywords - item) }
                    }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = PlantaoColors.BorderSubtle)

                Text("Turnos e Abreviações Monitorados:", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(modifier = Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppSettings.DEFAULT_SHIFTS.forEach { shift ->
                        val enabled = shift in settings.enabledShifts
                        FilterChip(
                            selected = enabled,
                            onClick = {
                                viewModel.updateSettings { s ->
                                    val next = if (enabled) s.enabledShifts - shift else s.enabledShifts + shift
                                    s.copy(enabledShifts = next)
                                }
                            },
                            label = { Text(shift) }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                EditableChipListSection(
                    title = "Sinônimos / Turnos Customizados",
                    placeholder = "Ex: CORUJAO, SD, CINDERELA",
                    items = settings.customShiftKeywords,
                    onAdd = { item ->
                        viewModel.updateSettings { it.copy(customShiftKeywords = (it.customShiftKeywords + item).distinct()) }
                    },
                    onRemove = { item ->
                        viewModel.updateSettings { it.copy(customShiftKeywords = it.customShiftKeywords - item) }
                    }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = PlantaoColors.BorderSubtle)

                EditableChipListSection(
                    title = "Blacklist de Exclusão (Locais ou Palavras)",
                    placeholder = "Ex: Telemedicina, Hospital X",
                    items = settings.blacklistKeywords,
                    onAdd = { item ->
                        viewModel.updateSettings { it.copy(blacklistKeywords = (it.blacklistKeywords + item).distinct()) }
                    },
                    onRemove = { item ->
                        viewModel.updateSettings { it.copy(blacklistKeywords = it.blacklistKeywords - item) }
                    }
                )
            }
        }

        // ===== 6. ALARME, ÁUDIO, VIBRAÇÃO & ADIAMENTO =====
        item {
            SettingsCard(title = "Alarme, Áudio, Vibração & Snooze") {
                OutlinedButton(
                    onClick = {
                        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                            if (settings.ringtoneUri.isNotBlank()) {
                                putExtra(
                                    RingtoneManager.EXTRA_RINGTONE_EXISTING_URI,
                                    Uri.parse(settings.ringtoneUri)
                                )
                            }
                        }
                        ringtoneLauncher.launch(intent)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (settings.ringtoneUri.isBlank()) "Toque: Alarme Padrão do Sistema" else "Alterar Toque Personalizado")
                }

                Spacer(modifier = Modifier.height(8.dp))
                SettingSwitchRow(
                    title = "Contornar modo silencioso / vibratório",
                    subtitle = "Usa AudioAttributes.USAGE_ALARM (canal de alarme)",
                    checked = settings.bypassSilentMode,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(bypassSilentMode = v) } }
                )

                SettingSwitchRow(
                    title = "Tocar sempre no alto-falante (ignorar Bluetooth)",
                    subtitle = "Roteia o alarme para o alto-falante interno mesmo com fone/carro Bluetooth conectado e restaura ao encerrar",
                    checked = settings.forceSpeakerOutput,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(forceSpeakerOutput = v) } }
                )

                SettingSwitchRow(
                    title = "Forçar volume mínimo durante o alarme",
                    subtitle = "Salva e restaura automaticamente o volume original ao encerrar",
                    checked = settings.forceMinVolumeEnabled,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(forceMinVolumeEnabled = v) } }
                )

                if (settings.forceMinVolumeEnabled) {
                    Text("Volume mínimo forçado: ${settings.minVolumePercent}%", color = Color.White, fontSize = 13.sp)
                    Slider(
                        value = settings.minVolumePercent.toFloat(),
                        onValueChange = { v -> viewModel.updateSettings { it.copy(minVolumePercent = v.toInt()) } },
                        valueRange = 20f..100f
                    )
                }

                SettingSwitchRow(
                    title = "Vibração ativa",
                    subtitle = "Padrão e intensidade personalizáveis",
                    checked = settings.vibrationEnabled,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(vibrationEnabled = v) } }
                )

                if (settings.vibrationEnabled) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VibrationPattern.entries.forEach { pattern ->
                            FilterChip(
                                selected = settings.vibrationPattern == pattern,
                                onClick = { viewModel.updateSettings { it.copy(vibrationPattern = pattern) } },
                                label = { Text(pattern.displayName) }
                            )
                        }
                    }
                    Text("Intensidade da vibração: ${(settings.vibrationIntensity * 100) / 255}%", color = Color.White, fontSize = 13.sp)
                    Slider(
                        value = settings.vibrationIntensity.toFloat(),
                        onValueChange = { v -> viewModel.updateSettings { it.copy(vibrationIntensity = v.toInt()) } },
                        valueRange = 40f..255f
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = PlantaoColors.BorderSubtle)

                Text("Tempo de Adiar (Snooze): ${settings.snoozeMinutes} min", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(1, 3, 5, 10, 15).forEach { min ->
                        FilterChip(
                            selected = settings.snoozeMinutes == min,
                            onClick = { viewModel.updateSettings { it.copy(snoozeMinutes = min) } },
                            label = { Text("$min min") }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text("Auto-silenciar após: ${settings.autoSilenceSeconds}s", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(30, 60, 120, 180, 300).forEach { sec ->
                        FilterChip(
                            selected = settings.autoSilenceSeconds == sec,
                            onClick = { viewModel.updateSettings { it.copy(autoSilenceSeconds = sec) } },
                            label = { Text("${sec}s") }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                SettingSwitchRow(
                    title = "Sacudir para cancelar alarme",
                    subtitle = "Usa acelerômetro com proteção anti-toque acidental",
                    checked = settings.shakeToCancelEnabled,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(shakeToCancelEnabled = v) } }
                )
            }
        }

        // ===== 7. RESPOSTA AUTOMÁTICA & DESBLOQUEIO PIN (OPT-IN) =====
        item {
            SettingsCard(title = "Pré-preenchimento & Desbloqueio Rápido") {
                var defaultReplyDraft by remember(settings.defaultReplyMessage) {
                    mutableStateOf(settings.defaultReplyMessage)
                }
                OutlinedTextField(
                    value = defaultReplyDraft,
                    onValueChange = {
                        defaultReplyDraft = it
                        viewModel.updateSettings { s -> s.copy(defaultReplyMessage = it.ifBlank { "Eu" }) }
                    },
                    label = { Text("Mensagem padrão (sem envio automático)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(8.dp))
                SettingSwitchRow(
                    title = "Pré-preencher automaticamente via Acessibilidade",
                    subtitle = "Insere o texto na caixa de mensagem ao abrir o chat (Plano B: sempre copia no Clipboard)",
                    checked = settings.autoPrefillEnabled,
                    onCheckedChange = { v -> viewModel.updateSettings { it.copy(autoPrefillEnabled = v) } }
                )

                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { showPerGroupReplyDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Mensagens personalizadas por grupo (${settings.perGroupReplyMessages.size})")
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp), color = PlantaoColors.BorderSubtle)

                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF211414)),
                    border = BorderStroke(1.dp, PlantaoColors.RedBorder.copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = PlantaoColors.RedBorder, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Recurso Avançado: Desbloqueio por PIN (Opt-in)",
                                color = Color(0xFFFECACA),
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Desativado por padrão. O PIN é criptografado localmente via Android Keystore e nunca é exportado. " +
                                "Caso o fabricante bloqueie acessibilidade na tela de bloqueio, ocorre fallback silencioso para desbloqueio manual.",
                            color = PlantaoColors.TextSecondary,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        SettingSwitchRow(
                            title = "Ativar desbloqueio automático via PIN",
                            subtitle = if (uiState.hasUnlockPinConfigured) "PIN cadastrado com criptografia local" else "Cadastre um PIN abaixo",
                            checked = settings.autoPinUnlockEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled && !uiState.hasUnlockPinConfigured) {
                                    showPinDialog = true
                                } else {
                                    viewModel.updateSettings { it.copy(autoPinUnlockEnabled = enabled) }
                                }
                            }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showPinDialog = true }, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (uiState.hasUnlockPinConfigured) "Alterar PIN" else "Cadastrar PIN")
                            }
                            if (uiState.hasUnlockPinConfigured) {
                                OutlinedButton(onClick = viewModel::clearUnlockPin) {
                                    Text("Remover", color = PlantaoColors.RedBorder)
                                }
                            }
                        }
                    }
                }
            }
        }

        // ===== 7.5 MODO TURBO (SHIZUKU — OPCIONAL COM FALLBACK AUTOMÁTICO) =====
        item {
            ShizukuTurboCard(
                settings = settings,
                shizukuState = shizukuState,
                onToggleTurbo = { enabled -> viewModel.updateSettings { it.copy(shizukuTurboEnabled = enabled) } },
                onRefreshStatus = viewModel::refreshShizukuStatus,
                onRequestPermission = viewModel::requestShizukuPermission,
                onApplyPermissions = { includeAcc -> viewModel.applyPermissionsViaShizuku(includeAcc) },
                onShieldBattery = viewModel::shieldBatteryViaShizuku
            )
        }

        // ===== 8. BACKUP JSON, DIAGNÓSTICO & PERMISSÕES =====
        item {
            SettingsCard(title = "Backup de Regras (JSON), Diagnóstico & Permissões") {
                Text(
                    text = "Exporta whitelists, blacklists, turnos, horários e mensagens padrão. API Key e PIN são sempre excluídos por segurança.",
                    color = PlantaoColors.TextSecondary,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { exportLauncher.launch("plantaoalerta_regras.json") },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Exportar JSON")
                    }
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/json", "text/*")) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Importar JSON")
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onOpenDiagnostics, modifier = Modifier.weight(1f)) {
                        Text("Log de Diagnóstico (30)")
                    }
                    OutlinedButton(onClick = onOpenPermissions, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Permissões & OEM")
                    }
                }
            }
        }
    }

    if (showApiKeyDialog) {
        SecretInputDialog(
            title = "Configurar API Key (${settings.aiProvider.displayName})",
            label = "Cole sua API Key",
            isNumeric = false,
            hasExisting = uiState.hasApiKeyConfigured,
            onDismiss = { showApiKeyDialog = false },
            onSave = { key ->
                viewModel.saveApiKey(key)
                showApiKeyDialog = false
            },
            onClear = {
                viewModel.clearApiKey()
                showApiKeyDialog = false
            }
        )
    }

    if (showPinDialog) {
        SecretInputDialog(
            title = "Cadastrar PIN de Desbloqueio (Opt-in)",
            label = "Digite seu PIN numérico (4 a 16 dígitos)",
            isNumeric = true,
            hasExisting = uiState.hasUnlockPinConfigured,
            onDismiss = { showPinDialog = false },
            onSave = { pin ->
                viewModel.saveUnlockPin(pin)
                viewModel.updateSettings { it.copy(autoPinUnlockEnabled = true) }
                showPinDialog = false
            },
            onClear = {
                viewModel.clearUnlockPin()
                showPinDialog = false
            }
        )
    }

    if (showPerGroupReplyDialog) {
        PerGroupReplyDialog(
            entries = settings.perGroupReplyMessages,
            onDismiss = { showPerGroupReplyDialog = false },
            onPut = { group, msg ->
                viewModel.updateSettings { it.copy(perGroupReplyMessages = it.perGroupReplyMessages + (group to msg)) }
            },
            onRemove = { group ->
                viewModel.updateSettings { it.copy(perGroupReplyMessages = it.perGroupReplyMessages - group) }
            }
        )
    }

    if (showSoffiaCredsDialog) {
        SoffiaCredentialsDialog(
            hasExisting = soffiaState.hasSavedCredentials,
            onDismiss = { showSoffiaCredsDialog = false },
            onSave = { email, password ->
                viewModel.saveSoffiaCredentials(email, password)
                showSoffiaCredsDialog = false
            },
            onClear = {
                viewModel.clearSoffiaCredentials()
                showSoffiaCredsDialog = false
            }
        )
    }

    if (showSoffiaAppPickerDialog) {
        SoffiaAppPickerDialog(
            apps = soffiaState.launchableApps,
            currentManualPackage = settings.soffiaManualAppPackage,
            onDismiss = { showSoffiaAppPickerDialog = false },
            onSelectPackage = { pkg ->
                viewModel.selectManualSoffiaApp(pkg)
                showSoffiaAppPickerDialog = false
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CloudAiConfigurationSection(
    settings: AppSettings,
    hasApiKey: Boolean,
    aiState: AiManagementState,
    onOpenApiKeyDialog: () -> Unit,
    onBaseUrlChange: (String) -> Unit,
    onSelectModel: (String) -> Unit,
    onRefreshModels: () -> Unit,
    onTimeoutChange: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // API Key criptografada
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("API Key (Android Keystore)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(
                    text = if (hasApiKey) "Configurada e criptografada localmente"
                    else "Nenhuma chave configurada",
                    color = if (hasApiKey) PlantaoColors.GreenBorder else PlantaoColors.YellowBorder,
                    fontSize = 12.sp
                )
            }
            OutlinedButton(onClick = onOpenApiKeyDialog) {
                Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (hasApiKey) "Alterar" else "Definir")
            }
        }

        // Base URL para provedores OpenAI-compatíveis (Groq / OpenRouter / Custom)
        if (settings.aiProvider == AiProvider.OPENAI_COMPATIBLE) {
            var baseUrlDraft by remember(settings.customAiBaseUrl) { mutableStateOf(settings.customAiBaseUrl) }
            OutlinedTextField(
                value = baseUrlDraft,
                onValueChange = {
                    baseUrlDraft = it
                    onBaseUrlChange(it)
                },
                label = { Text("Base URL da API (compatível OpenAI)") },
                placeholder = { Text("https://api.groq.com/openai/v1") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.customAiBaseUrl.contains("groq", ignoreCase = true),
                    onClick = { onBaseUrlChange("https://api.groq.com/openai/v1") },
                    label = { Text("Preset Groq", fontSize = 11.sp) }
                )
                FilterChip(
                    selected = settings.customAiBaseUrl.contains("openrouter", ignoreCase = true),
                    onClick = { onBaseUrlChange("https://openrouter.ai/api/v1") },
                    label = { Text("Preset OpenRouter", fontSize = 11.sp) }
                )
            }
        }

        // Dropdown Dinâmico de Modelos + Botão "Atualizar modelos"
        var dropdownExpanded by remember { mutableStateOf(false) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ExposedDropdownMenuBox(
                expanded = dropdownExpanded,
                onExpandedChange = { dropdownExpanded = it },
                modifier = Modifier.weight(1f)
            ) {
                OutlinedTextField(
                    value = settings.aiModel.ifBlank { settings.aiProvider.defaultModel },
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Modelos disponíveis (${aiState.availableCloudModels.size})") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = dropdownExpanded) },
                    singleLine = true,
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = dropdownExpanded,
                    onDismissRequest = { dropdownExpanded = false }
                ) {
                    aiState.availableCloudModels.forEach { modelId ->
                        DropdownMenuItem(
                            text = { Text(modelId, fontSize = 13.sp) },
                            onClick = {
                                onSelectModel(modelId)
                                dropdownExpanded = false
                            }
                        )
                    }
                }
            }

            OutlinedButton(
                onClick = onRefreshModels,
                enabled = !aiState.isFetchingCloudModels,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
            ) {
                if (aiState.isFetchingCloudModels) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Atualizar modelos", modifier = Modifier.size(18.dp))
                }
            }
        }

        // Campo manual de ID/versão do modelo logo abaixo
        var manualModelDraft by remember(settings.aiModel) { mutableStateOf(settings.aiModel) }
        OutlinedTextField(
            value = manualModelDraft,
            onValueChange = {
                manualModelDraft = it
                onSelectModel(it)
            },
            label = { Text("ID/Versão manual do modelo (opcional)") },
            placeholder = { Text("Ex: ${settings.aiProvider.defaultModel}") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Text(
            text = "Timeout máximo da IA: ${settings.aiTimeoutSeconds}s (temperature=0, max_tokens=40)",
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
        Slider(
            value = settings.aiTimeoutSeconds.toFloat(),
            onValueChange = { v -> onTimeoutChange(v.toInt()) },
            valueRange = 1f..10f,
            steps = 8
        )
    }
}

@Composable
private fun LocalOnDeviceModelSection(
    settings: AppSettings,
    aiState: AiManagementState,
    onCatalogUrlChange: (String) -> Unit,
    onRefreshCatalog: () -> Unit,
    onDownloadOrResume: (LocalModelItemDto) -> Unit,
    onPause: (String) -> Unit,
    onDelete: (LocalModelItemDto) -> Unit,
    onSelectModel: (LocalModelItemDto) -> Unit,
    onUnloadRam: () -> Unit
) {
    val resources = aiState.deviceResources

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Resumo de RAM e Armazenamento do dispositivo
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = PlantaoColors.SurfaceElevated,
            border = BorderStroke(1.dp, PlantaoColors.BorderSubtle),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Memory, contentDescription = null, tint = PlantaoColors.LightBlueBorder, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Recursos do Dispositivo (LiteRT / MediaPipe)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
                Text(
                    text = "RAM livre: ${resources.availableRamMb} MB / ${resources.totalRamMb} MB • Disco livre: ${resources.freeStorageMb} MB",
                    color = PlantaoColors.TextSecondary,
                    fontSize = 12.sp
                )
                Text(
                    text = "Fila sequencial (Mutex) + Lazy Load + auto-descarregamento após 4 min ocioso.",
                    color = PlantaoColors.TextMuted,
                    fontSize = 11.sp
                )

                aiState.loadedLocalModelInRam?.let { loadedName ->
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Em RAM agora: $loadedName",
                            color = PlantaoColors.GreenBorder,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onUnloadRam) {
                            Text("Descarregar RAM", color = PlantaoColors.YellowBorder, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // URL configurável do manifesto remoto + botão "Atualizar catálogo local"
        var catalogUrlDraft by remember(settings.localCatalogUrl) { mutableStateOf(settings.localCatalogUrl) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = catalogUrlDraft,
                onValueChange = {
                    catalogUrlDraft = it
                    onCatalogUrlChange(it)
                },
                label = { Text("URL do Catálogo JSON Local") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = onRefreshCatalog,
                enabled = !aiState.isRefreshingLocalCatalog,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp)
            ) {
                if (aiState.isRefreshingLocalCatalog) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                } else {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Atualizar catálogo local", modifier = Modifier.size(18.dp))
                }
            }
        }

        // Cards do catálogo de modelos locais com Download Atômico (.tmp)
        aiState.localCatalog.forEach { model ->
            val dlState = aiState.localDownloadStates[model.id] ?: LocalModelDownloadState(model.id)
            val isSelected = settings.selectedLocalModelId == model.id

            LocalModelCatalogItemCard(
                model = model,
                downloadState = dlState,
                isSelected = isSelected,
                onDownloadOrResume = { onDownloadOrResume(model) },
                onPause = { onPause(model.id) },
                onDelete = { onDelete(model) },
                onSelect = { onSelectModel(model) }
            )
        }
    }
}

@Composable
private fun LocalModelCatalogItemCard(
    model: LocalModelItemDto,
    downloadState: LocalModelDownloadState,
    isSelected: Boolean,
    onDownloadOrResume: () -> Unit,
    onPause: () -> Unit,
    onDelete: () -> Unit,
    onSelect: () -> Unit
) {
    val borderColor = when {
        isSelected && downloadState.status == ModelDownloadStatus.DOWNLOADED -> PlantaoColors.GreenBorder
        downloadState.status == ModelDownloadStatus.ERROR -> PlantaoColors.RedBorder
        else -> PlantaoColors.BorderSubtle
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = PlantaoColors.SurfaceElevated),
        border = BorderStroke(1.dp, borderColor),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = model.name,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f)
                )
                if (isSelected && downloadState.status == ModelDownloadStatus.DOWNLOADED) {
                    Text(
                        text = "ATIVO",
                        color = PlantaoColors.GreenBorder,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 11.sp
                    )
                }
            }

            Text(
                text = "Tamanho: ~${model.sizeMb} MB • RAM estimada: ~${model.estimatedRamMb} MB",
                color = PlantaoColors.LightBlueBorder,
                fontSize = 12.sp
            )

            if (model.description.isNotBlank()) {
                Text(text = model.description, color = PlantaoColors.TextSecondary, fontSize = 12.sp)
            }

            if (downloadState.status == ModelDownloadStatus.DOWNLOADING || downloadState.status == ModelDownloadStatus.PAUSED) {
                val downloadedMb = downloadState.downloadedBytes / (1024 * 1024)
                val totalMb = maxOf(downloadState.totalBytes / (1024 * 1024), model.sizeMb.toLong())
                LinearProgressIndicator(
                    progress = { downloadState.progressFraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = if (downloadState.status == ModelDownloadStatus.PAUSED) PlantaoColors.YellowBorder else PlantaoColors.PurpleAccent,
                    trackColor = PlantaoColors.SurfaceCard
                )
                Text(
                    text = if (downloadState.status == ModelDownloadStatus.PAUSED) {
                        "Pausado (.tmp salvo): $downloadedMb MB / $totalMb MB"
                    } else {
                        "Baixando (.tmp atômico): $downloadedMb MB / $totalMb MB (${(downloadState.progressFraction * 100).toInt()}%)"
                    },
                    color = PlantaoColors.TextMuted,
                    fontSize = 11.sp
                )
            }

            downloadState.errorMessage?.let { err ->
                Text(text = err, color = PlantaoColors.RedBorder, fontSize = 11.sp)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (downloadState.status) {
                    ModelDownloadStatus.NOT_DOWNLOADED, ModelDownloadStatus.ERROR -> {
                        OutlinedButton(onClick = onDownloadOrResume, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Baixar", fontSize = 12.sp)
                        }
                    }
                    ModelDownloadStatus.DOWNLOADING -> {
                        OutlinedButton(onClick = onPause, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pausar", fontSize = 12.sp)
                        }
                    }
                    ModelDownloadStatus.PAUSED -> {
                        OutlinedButton(onClick = onDownloadOrResume, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Retomar", fontSize = 12.sp)
                        }
                    }
                    ModelDownloadStatus.DOWNLOADED -> {
                        Button(
                            onClick = onSelect,
                            enabled = !isSelected,
                            colors = ButtonDefaults.buttonColors(containerColor = PlantaoColors.PurpleAccent),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(if (isSelected) "Selecionado" else "Usar Modelo", fontSize = 12.sp)
                        }
                    }
                }

                if (downloadState.status != ModelDownloadStatus.NOT_DOWNLOADED) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "Excluir modelo",
                            tint = PlantaoColors.RedBorder
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AiConnectionTestResultCard(
    result: AiConnectionTestResult,
    onDismiss: () -> Unit
) {
    val accent = if (result.success) PlantaoColors.GreenBorder else PlantaoColors.RedBorder
    val bg = if (result.success) Color(0xFF0E2116) else Color(0xFF241114)

    Card(
        colors = CardDefaults.cardColors(containerColor = bg),
        border = BorderStroke(1.dp, accent),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (result.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (result.success) "Teste de IA: Sucesso (${result.latencyMs} ms)"
                        else "Teste de IA: Falha (${result.latencyMs} ms)",
                        color = accent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Fechar", tint = PlantaoColors.TextSecondary, modifier = Modifier.size(16.dp))
                }
            }

            Text(
                text = "Provedor: ${result.providerName} • Modelo: ${result.modelName}",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = result.diagnosticMessage,
                color = PlantaoColors.TextSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
            result.rawResponseSnippet?.takeIf { it.isNotBlank() }?.let { raw ->
                Text(
                    text = "JSON recebido: $raw",
                    color = PlantaoColors.TextMuted,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SoffiaWebSettingsCard(
    settings: AppSettings,
    soffiaState: SoffiaSettingsUiState,
    onToggleEnabled: (Boolean) -> Unit,
    onIntervalChange: (Int) -> Unit,
    onTestAndSync: () -> Unit,
    onOpenConnectWebView: () -> Unit,
    onToggleQuickLogin: (Boolean) -> Unit,
    onEditCredentials: () -> Unit,
    onClearCredentials: () -> Unit,
    onToggleAlertCessao: (Boolean) -> Unit,
    onToggleAlertTroca: (Boolean) -> Unit,
    onToggleAlertFirstSync: (Boolean) -> Unit,
    onAddAllowedGroup: (String) -> Unit,
    onRemoveAllowedGroup: (String) -> Unit,
    onAddBlockedLocation: (String) -> Unit,
    onRemoveBlockedLocation: (String) -> Unit,
    onSelectOpenTarget: (SoffiaOpenTarget) -> Unit,
    onOpenManualAppPicker: () -> Unit,
    onCopyDomSnippet: () -> Unit,
    onResetSession: () -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")) }
    var showResetConfirmDialog by remember { mutableStateOf(false) }
    val status = soffiaState.runtime.status
    val statusColor = when (status) {
        SoffiaMonitorStatus.CONNECTED -> PlantaoColors.GreenBorder
        SoffiaMonitorStatus.CHECKING -> PlantaoColors.LightBlueBorder
        SoffiaMonitorStatus.SESSION_EXPIRED, SoffiaMonitorStatus.DOM_ERROR -> PlantaoColors.RedBorder
        SoffiaMonitorStatus.WAITING_NETWORK, SoffiaMonitorStatus.PAUSED_QUIET_HOURS -> PlantaoColors.YellowBorder
        else -> PlantaoColors.TextMuted
    }

    SettingsCard(title = "Soffia Web (web.soffia.co)") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.Language, contentDescription = null, tint = statusColor, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Column {
                    val statusLabel = if (status == SoffiaMonitorStatus.CONNECTED && soffiaState.runtime.activeShiftsCount == 0) {
                        "Conectado (0 plantões)"
                    } else {
                        status.label
                    }
                    Text(text = statusLabel, color = statusColor, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(
                        text = buildString {
                            append("Sync: ")
                            append(if (soffiaState.runtime.lastSyncMillis > 0L) timeFmt.format(Date(soffiaState.runtime.lastSyncMillis)) else "—")
                            append(" • Login: ")
                            append(if (soffiaState.runtime.lastLoginMillis > 0L) timeFmt.format(Date(soffiaState.runtime.lastLoginMillis)) else "—")
                        },
                        color = PlantaoColors.TextMuted,
                        fontSize = 11.sp
                    )
                    if (soffiaState.runtime.lastStatusDetail.isNotBlank()) {
                        Text(
                            text = soffiaState.runtime.lastStatusDetail,
                            color = PlantaoColors.TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        SettingSwitchRow(
            title = "Monitorar seção \"Disponíveis\" da Soffia Web",
            subtitle = "Agendamento exato em segundo plano (sem depender de push do app nativo)",
            checked = settings.soffiaEnabled,
            onCheckedChange = onToggleEnabled
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onTestAndSync,
                enabled = !soffiaState.isSyncing,
                colors = ButtonDefaults.buttonColors(containerColor = PlantaoColors.PurpleAccent),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (soffiaState.isSyncing) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Verificando...", fontSize = 12.sp)
                } else {
                    Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Testar Conexão e Sincronizar", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
            OutlinedButton(
                onClick = onOpenConnectWebView,
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Rounded.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Login", fontSize = 12.sp)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text("Intervalo de checagem: ${settings.soffiaCheckIntervalMinutes} min", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(2, 3, 5, 10).forEach { min ->
                FilterChip(
                    selected = settings.soffiaCheckIntervalMinutes == min,
                    onClick = { onIntervalChange(min) },
                    label = { Text("$min min") }
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = PlantaoColors.BorderSubtle)

        // Critérios dedicados da Soffia (Modalidade, 1ª sync e filtros)
        Text("Filtros Dedicados (pula IA do WhatsApp)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        SettingSwitchRow(
            title = "Alertar Cessões / Passagens",
            subtitle = "Plantões disponíveis para assumir diretamente (padrão ativado)",
            checked = settings.soffiaAlertCessao,
            onCheckedChange = onToggleAlertCessao
        )
        SettingSwitchRow(
            title = "Alertar Trocas",
            subtitle = "Opcional: dispara alarme também para cards com badge Troca/Swap",
            checked = settings.soffiaAlertTroca,
            onCheckedChange = onToggleAlertTroca
        )
        SettingSwitchRow(
            title = "Alertar tudo na 1ª sincronização pós-login",
            subtitle = "Desativado por padrão: popula o cache inicial silenciosamente sem rajada de alarmes",
            checked = settings.soffiaAlertOnFirstSync,
            onCheckedChange = onToggleAlertFirstSync
        )

        Spacer(modifier = Modifier.height(6.dp))
        EditableChipListSection(
            title = "Escalas/Grupos Permitidos na Soffia (vazio = todos)",
            placeholder = "Ex: CLINICOS, FLEX, REFORÇO",
            items = settings.soffiaAllowedGroups,
            onAdd = onAddAllowedGroup,
            onRemove = onRemoveAllowedGroup
        )
        Spacer(modifier = Modifier.height(8.dp))
        EditableChipListSection(
            title = "Locais Bloqueados na Soffia",
            placeholder = "Ex: UPA LESTE",
            items = settings.soffiaBlockedLocations,
            onAdd = onAddBlockedLocation,
            onRemove = onRemoveBlockedLocation
        )

        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = PlantaoColors.BorderSubtle)

        // Destino ao abrir + Seletor Manual do App
        Text("Destino ao Abrir Plantão da Soffia", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SoffiaOpenTarget.entries.forEach { target ->
                FilterChip(
                    selected = settings.soffiaOpenTarget == target,
                    onClick = { onSelectOpenTarget(target) },
                    label = { Text(target.label, fontSize = 12.sp) }
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        val detectedLabel = soffiaState.resolvedNativeApp?.let { "${it.label} (${it.packageName})" }
            ?: "Nenhum app nativo encontrado (usará WebView interna)"
        Text(
            text = "App atual: $detectedLabel",
            color = PlantaoColors.TextSecondary,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedButton(
            onClick = onOpenManualAppPicker,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Selecionar app da Soffia manualmente", fontSize = 12.sp)
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp), color = PlantaoColors.BorderSubtle)

        // Preenchimento rápido de login (opt-in, EncryptedSharedPreferences)
        SettingSwitchRow(
            title = "Preenchimento rápido de login (Opt-in)",
            subtitle = "Preenche e-mail e senha no /login com segurança (hCaptcha e clique em Entrar continuam manuais)",
            checked = settings.soffiaQuickLoginEnabled,
            onCheckedChange = onToggleQuickLogin
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onEditCredentials, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (soffiaState.hasSavedCredentials) "Alterar Credenciais" else "Salvar Credenciais", fontSize = 12.sp)
            }
            if (soffiaState.hasSavedCredentials) {
                OutlinedButton(onClick = onClearCredentials) {
                    Text("Limpar", color = PlantaoColors.RedBorder, fontSize = 12.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Botão diagnóstico "Copiar trecho do DOM"
        OutlinedButton(
            onClick = onCopyDomSnippet,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Copiar trecho do DOM (Diagnóstico)", fontSize = 12.sp)
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Botão "Desconectar / Resetar Sessão" (limpa cookies, WebStorage, localStorage/sessionStorage e recarrega)
        OutlinedButton(
            onClick = { showResetConfirmDialog = true },
            enabled = !soffiaState.isSyncing,
            border = BorderStroke(1.dp, PlantaoColors.RedBorder.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.Logout, contentDescription = null, tint = PlantaoColors.RedBorder, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Desconectar / Resetar Sessão", color = Color(0xFFFECACA), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    if (showResetConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showResetConfirmDialog = false },
            containerColor = PlantaoColors.SurfaceCard,
            title = { Text("Desconectar / Resetar Sessão?", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "Isso limpará todos os cookies, cache, localStorage e sessionStorage da WebView da Soffia e recarregará web.soffia.co do zero. Útil se a sessão corromper ou travar.",
                    color = PlantaoColors.TextSecondary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetConfirmDialog = false
                        onResetSession()
                    }
                ) {
                    Text("Resetar Sessão", color = PlantaoColors.RedBorder, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirmDialog = false }) {
                    Text("Cancelar", color = PlantaoColors.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun SoffiaCredentialsDialog(
    hasExisting: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String) -> Unit,
    onClear: () -> Unit
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlantaoColors.SurfaceCard,
        title = { Text("Credenciais Soffia (Criptografadas)", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Salvas exclusivamente no Android Keystore (EncryptedSharedPreferences). Nunca são exportadas nem gravadas em logs.",
                    color = PlantaoColors.TextSecondary,
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("E-mail / Usuário") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Senha") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = "Mostrar/Ocultar senha"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (email.isNotBlank() && password.isNotBlank()) onSave(email, password) }
            ) {
                Text("Salvar", color = PlantaoColors.PurpleAccent, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row {
                if (hasExisting) {
                    TextButton(onClick = onClear) {
                        Text("Limpar", color = PlantaoColors.RedBorder)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancelar", color = PlantaoColors.TextSecondary)
                }
            }
        }
    )
}

@Composable
private fun SoffiaAppPickerDialog(
    apps: List<InstalledLaunchableApp>,
    currentManualPackage: String,
    onDismiss: () -> Unit,
    onSelectPackage: (String) -> Unit
) {
    var search by remember { mutableStateOf("") }
    val filtered = remember(apps, search) {
        val q = search.trim()
        if (q.isEmpty()) apps
        else apps.filter {
            it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlantaoColors.SurfaceCard,
        title = { Text("Selecionar App da Soffia", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Pesquisar nome ou package...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedButton(
                    onClick = { onSelectPackage("") },
                    border = BorderStroke(
                        1.dp,
                        if (currentManualPackage.isBlank()) PlantaoColors.GreenBorder else PlantaoColors.BorderSubtle
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Usar detecção automática (\"soffia\")", fontSize = 12.sp)
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filtered.size) { index ->
                        val app = filtered[index]
                        val selected = currentManualPackage == app.packageName
                        val ctx = LocalContext.current
                        val appIconBitmap = remember(app.packageName) {
                            runCatching {
                                ctx.packageManager.getApplicationIcon(app.packageName)
                                    .toBitmap(width = 64, height = 64)
                                    .asImageBitmap()
                            }.getOrNull()
                        }
                        Surface(
                            onClick = { onSelectPackage(app.packageName) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) PlantaoColors.PurpleAccent.copy(alpha = 0.2f) else PlantaoColors.SurfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                when {
                                    selected -> PlantaoColors.PurpleAccent
                                    app.isAutoDetectedSoffia -> PlantaoColors.GreenBorder.copy(alpha = 0.6f)
                                    else -> PlantaoColors.BorderSubtle
                                }
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (appIconBitmap != null) {
                                    Image(
                                        bitmap = appIconBitmap,
                                        contentDescription = app.label,
                                        modifier = Modifier.size(28.dp)
                                    )
                                } else {
                                    Icon(
                                        Icons.Rounded.Apps,
                                        contentDescription = null,
                                        tint = if (app.isAutoDetectedSoffia) PlantaoColors.GreenBorder else PlantaoColors.TextSecondary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (app.isAutoDetectedSoffia) "${app.label} ★" else app.label,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        text = app.packageName,
                                        color = PlantaoColors.TextMuted,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Fechar", color = PlantaoColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun ShizukuTurboCard(
    settings: AppSettings,
    shizukuState: ShizukuUiState,
    onToggleTurbo: (Boolean) -> Unit,
    onRefreshStatus: () -> Unit,
    onRequestPermission: () -> Unit,
    onApplyPermissions: (Boolean) -> Unit,
    onShieldBattery: () -> Unit
) {
    var includeAccessibilityInOneClick by remember { mutableStateOf(true) }
    val snap = shizukuState.snapshot
    val statusColor = when (snap.status) {
        ShizukuStatus.ACTIVE_AND_AUTHORIZED -> PlantaoColors.GreenBorder
        ShizukuStatus.NEEDS_PERMISSION -> PlantaoColors.YellowBorder
        ShizukuStatus.DISCONNECTED -> Color(0xFFF97316)
        ShizukuStatus.NOT_INSTALLED -> PlantaoColors.TextMuted
    }

    SettingsCard(title = "Modo Turbo (Shizuku — Opcional)") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = Icons.Rounded.Bolt,
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Column {
                    Text(
                        text = snap.status.label,
                        color = statusColor,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                    if (snap.apiVersion > 0) {
                        Text(
                            text = "Shizuku API v${snap.apiVersion}",
                            color = PlantaoColors.TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            }
            IconButton(onClick = onRefreshStatus) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Atualizar status Shizuku", tint = PlantaoColors.TextSecondary)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Aviso obrigatório sobre Depuração sem fio pós-reboot e fallback automático
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = PlantaoColors.SurfaceElevated,
            border = BorderStroke(1.dp, PlantaoColors.BorderSubtle),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Aviso: no modo sem root, o Shizuku precisa ser reativado pela Depuração sem fio após reiniciar o aparelho. " +
                    "Caso esteja desligado ou não instalado, o PlantãoAlerta continua operando normalmente no modo padrão (fallback automático).",
                color = PlantaoColors.TextSecondary,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(10.dp)
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        SettingSwitchRow(
            title = "Usar aceleração Shizuku quando disponível",
            subtitle = "Prioriza desbloqueio por PIN, contorno BAL (Android 14+) e colagem rápida com suporte a acentos/emojis",
            checked = settings.shizukuTurboEnabled,
            onCheckedChange = onToggleTurbo
        )

        Spacer(modifier = Modifier.height(8.dp))

        if (snap.status == ShizukuStatus.NEEDS_PERMISSION) {
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(containerColor = PlantaoColors.YellowBorder),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Solicitar Permissão do Shizuku", color = Color.Black, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        if (snap.isReady) {
            SettingSwitchRow(
                title = "Incluir Acessibilidade no 1 clique",
                subtitle = "Preserva todos os demais serviços de acessibilidade já ativos no Android",
                checked = includeAccessibilityInOneClick,
                onCheckedChange = { includeAccessibilityInOneClick = it }
            )

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = { onApplyPermissions(includeAccessibilityInOneClick) },
                enabled = !shizukuState.isBusy,
                colors = ButtonDefaults.buttonColors(containerColor = PlantaoColors.PurpleAccent),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (shizukuState.isBusy) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Executando via Shizuku...")
                } else {
                    Icon(Icons.Rounded.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Aplicar Permissões (1 clique)", fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedButton(
                onClick = onShieldBattery,
                enabled = !shizukuState.isBusy,
                border = BorderStroke(1.dp, PlantaoColors.GreenBorder),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.BatteryChargingFull, contentDescription = null, tint = PlantaoColors.GreenBorder, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    "Blindar Bateria — App + WhatsApp (Anti-Kill)",
                    color = Color(0xFFBBF7D0),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            }
        }

        shizukuState.lastResult?.let { res ->
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (res.success) Color(0xFF0E2116) else Color(0xFF241114),
                border = BorderStroke(1.dp, if (res.success) PlantaoColors.GreenBorder else PlantaoColors.RedBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(res.summary, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    res.details.forEach { line ->
                        Text("• $line", color = PlantaoColors.TextSecondary, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = PlantaoColors.SurfaceCard),
        border = BorderStroke(1.dp, PlantaoColors.BorderSubtle),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                color = PlantaoColors.PurpleAccent,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, color = Color.White, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Text(text = subtitle, color = PlantaoColors.TextSecondary, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditableChipListSection(
    title: String,
    placeholder: String,
    items: List<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit
) {
    var draft by remember { mutableStateOf("") }

    Column {
        Text(text = title, color = Color.White, fontWeight = FontWeight.Medium, fontSize = 13.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(placeholder, fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(
                onClick = {
                    val cleaned = draft.trim()
                    if (cleaned.isNotBlank()) {
                        onAdd(cleaned)
                        draft = ""
                    }
                }
            ) {
                Icon(Icons.Rounded.Add, contentDescription = "Adicionar", tint = PlantaoColors.PurpleAccent)
            }
        }
        if (items.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items.forEach { item ->
                    InputChip(
                        selected = false,
                        onClick = { onRemove(item) },
                        label = { Text(item, fontSize = 12.sp) },
                        trailingIcon = {
                            Icon(Icons.Rounded.Close, contentDescription = "Remover", modifier = Modifier.size(14.dp))
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun SecretInputDialog(
    title: String,
    label: String,
    isNumeric: Boolean,
    hasExisting: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    onClear: () -> Unit
) {
    var value by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlantaoColors.SurfaceCard,
        title = { Text(title, color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = if (isNumeric) it.filter { c -> c.isDigit() } else it },
                label = { Text(label) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (isNumeric) KeyboardType.NumberPassword else KeyboardType.Password
                ),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (value.isNotBlank()) onSave(value) }
            ) {
                Text("Salvar", color = PlantaoColors.PurpleAccent, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row {
                if (hasExisting) {
                    TextButton(onClick = onClear) {
                        Text("Limpar", color = PlantaoColors.RedBorder)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancelar", color = PlantaoColors.TextSecondary)
                }
            }
        }
    )
}

@Composable
private fun PerGroupReplyDialog(
    entries: Map<String, String>,
    onDismiss: () -> Unit,
    onPut: (String, String) -> Unit,
    onRemove: (String) -> Unit
) {
    var groupDraft by remember { mutableStateOf("") }
    var messageDraft by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlantaoColors.SurfaceCard,
        title = { Text("Mensagem por Grupo", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = groupDraft,
                    onValueChange = { groupDraft = it },
                    label = { Text("Nome do grupo (ex: UPA HORIZONTE)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = messageDraft,
                    onValueChange = { messageDraft = it },
                    label = { Text("Mensagem (ex: Eu pego!)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (groupDraft.isNotBlank() && messageDraft.isNotBlank()) {
                            onPut(groupDraft.trim(), messageDraft.trim())
                            groupDraft = ""
                            messageDraft = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Adicionar Regra")
                }

                entries.forEach { (group, msg) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$group → \"$msg\"",
                            color = Color.White,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { onRemove(group) }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Remover", tint = PlantaoColors.RedBorder)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Concluir", color = PlantaoColors.PurpleAccent)
            }
        }
    )
}
