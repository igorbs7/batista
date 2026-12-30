package com.plantaoalerta.ui.settings

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.plantaoalerta.data.local.db.PauseScope
import com.plantaoalerta.domain.model.AiFallbackPolicy
import com.plantaoalerta.domain.model.AiProvider
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.domain.model.FilterMode
import com.plantaoalerta.domain.model.QuietWindow
import com.plantaoalerta.domain.model.SourceFilterMode
import com.plantaoalerta.domain.model.VibrationPattern
import com.plantaoalerta.ui.theme.PlantaoColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onOpenPermissions: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onShowSnackbar: (String) -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val settings = uiState.settings

    LaunchedEffect(uiState.feedbackMessage) {
        uiState.feedbackMessage?.let { msg ->
            onShowSnackbar(msg)
            viewModel.clearFeedback()
        }
    }

    // SAF Export JSON
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let(viewModel::exportRules) }

    // SAF Import JSON
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(viewModel::importRules) }

    // Ringtone Picker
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

                // Botão "Testar Alarme" obrigatório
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

                // Regras pausadas temporariamente (se houver)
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

        // ===== 2. APPS MONITORADOS, WHITELIST/BLACKLIST & DEDUPLICAÇÃO =====
        item {
            SettingsCard(title = "Apps Monitorados, Whitelist & Deduplicação") {
                SettingSwitchRow(
                    title = "Monitorar qualquer aplicativo",
                    subtitle = "Ignora a seleção abaixo e analisa notificações de todos os apps",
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
                        label = { Text("Whitelist (Só permitidos)") }
                    )
                    FilterChip(
                        selected = settings.sourceFilterMode == SourceFilterMode.BLACKLIST,
                        onClick = { viewModel.updateSettings { it.copy(sourceFilterMode = SourceFilterMode.BLACKLIST) } },
                        label = { Text("Blacklist (Exceto bloqueados)") }
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (settings.sourceFilterMode == SourceFilterMode.WHITELIST) {
                    EditableChipListSection(
                        title = "Grupos/Contatos Permitidos (Whitelist)",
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
                        placeholder = "Ex: Família, Futebol",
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
                Text(
                    text = "Ignora mensagens idênticas do mesmo grupo dentro deste intervalo.",
                    color = PlantaoColors.TextSecondary,
                    fontSize = 12.sp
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

        // ===== 4. MOTOR DE FILTRAGEM INTELIGENTE (3 MODOS + IA + FALLBACK) =====
        item {
            SettingsCard(title = "Motor de Classificação Inteligente") {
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

                if (settings.filterMode != FilterMode.LOCAL_ONLY) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Provedor de IA:", color = PlantaoColors.TextSecondary, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.aiProvider == AiProvider.GEMINI,
                            onClick = {
                                viewModel.updateSettings {
                                    it.copy(aiProvider = AiProvider.GEMINI, aiModel = "gemini-2.5-flash")
                                }
                            },
                            label = { Text("Google Gemini") }
                        )
                        FilterChip(
                            selected = settings.aiProvider == AiProvider.OPENAI,
                            onClick = {
                                viewModel.updateSettings {
                                    it.copy(aiProvider = AiProvider.OPENAI, aiModel = "gpt-4o-mini")
                                }
                            },
                            label = { Text("OpenAI") }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    var modelDraft by remember(settings.aiModel) { mutableStateOf(settings.aiModel) }
                    OutlinedTextField(
                        value = modelDraft,
                        onValueChange = {
                            modelDraft = it
                            viewModel.updateSettings { s -> s.copy(aiModel = it) }
                        },
                        label = { Text("Modelo (ex: gemini-2.5-flash ou gpt-4o-mini)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("API Key (Android Keystore)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(
                                text = if (uiState.hasApiKeyConfigured) "Configurada e criptografada localmente"
                                else "Nenhuma chave configurada",
                                color = if (uiState.hasApiKeyConfigured) PlantaoColors.GreenBorder else PlantaoColors.YellowBorder,
                                fontSize = 12.sp
                            )
                        }
                        OutlinedButton(onClick = { showApiKeyDialog = true }) {
                            Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (uiState.hasApiKeyConfigured) "Alterar" else "Definir")
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Timeout da IA: ${settings.aiTimeoutSeconds} segundos",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Slider(
                        value = settings.aiTimeoutSeconds.toFloat(),
                        onValueChange = { v ->
                            viewModel.updateSettings { it.copy(aiTimeoutSeconds = v.toInt()) }
                        },
                        valueRange = 1f..10f,
                        steps = 8
                    )

                    Text("Fallback de Segurança (Sem internet / Timeout / Erro):", color = PlantaoColors.TextSecondary, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = settings.aiFallbackPolicy == AiFallbackPolicy.TREAT_AS_VALID,
                            onClick = { viewModel.updateSettings { it.copy(aiFallbackPolicy = AiFallbackPolicy.TREAT_AS_VALID) } },
                            label = { Text("Aprovar ambígua (Padrão)") }
                        )
                        FilterChip(
                            selected = settings.aiFallbackPolicy == AiFallbackPolicy.DISCARD,
                            onClick = { viewModel.updateSettings { it.copy(aiFallbackPolicy = AiFallbackPolicy.DISCARD) } },
                            label = { Text("Descartar") }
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

                // Opt-in Auto PIN com aviso de segurança explícito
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
                                "Alguns fabricantes bloqueiam acessibilidade na tela de bloqueio — nesse caso ocorre fallback silencioso para desbloqueio manual.",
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
            title = "Configurar API Key (${settings.aiProvider.name})",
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
