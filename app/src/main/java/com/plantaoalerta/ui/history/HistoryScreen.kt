package com.plantaoalerta.ui.history

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.ReportProblem
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.plantaoalerta.data.local.db.IgnoredMessageEntity
import com.plantaoalerta.data.local.db.ShiftAlertEntity
import com.plantaoalerta.domain.model.AlertActionTaken
import com.plantaoalerta.domain.model.ApprovalMethod
import com.plantaoalerta.domain.model.DiscardReason
import com.plantaoalerta.shizuku.ShizukuListenerDiagnostic
import com.plantaoalerta.shizuku.ShizukuStatusSnapshot
import com.plantaoalerta.ui.theme.PlantaoColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    initialTab: Int = 0,
    onShowSnackbar: (String) -> Unit = {},
    viewModel: HistoryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val feedback by viewModel.feedbackMessage.collectAsState()
    var selectedTab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab) }
    var falseAlarmTarget by remember { mutableStateOf<ShiftAlertEntity?>(null) }

    LaunchedEffect(feedback) {
        feedback?.let { msg ->
            onShowSnackbar(msg)
            viewModel.clearFeedback()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = PlantaoColors.SurfaceCard,
            contentColor = PlantaoColors.PurpleAccent
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Plantões (${uiState.totalAlertsCount})", fontWeight = FontWeight.SemiBold) },
                icon = { Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Diagnóstico (${uiState.ignoredMessages.size}/30)", fontWeight = FontWeight.SemiBold) },
                icon = { Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(18.dp)) }
            )
        }

        if (selectedTab == 0) {
            ShiftAlertsTabContent(
                uiState = uiState,
                onSearchChange = viewModel::updateSearch,
                onDateFilterChange = viewModel::updateDateFilter,
                onToggleShift = viewModel::toggleShiftFilter,
                onToggleAction = viewModel::toggleActionFilter,
                onMarkFalseAlarm = { alert -> falseAlarmTarget = alert },
                onClearHistory = viewModel::clearHistory
            )
        } else {
            DiagnosticLogTabContent(
                ignoredMessages = uiState.ignoredMessages,
                shizukuStatus = uiState.shizukuStatus,
                shizukuDiagnostic = uiState.shizukuDiagnostic,
                isRunningDiagnostic = uiState.isRunningShizukuDiagnostic,
                onRunShizukuDiagnostic = viewModel::runShizukuListenerDiagnostic,
                onReconnectListener = viewModel::reconnectNotificationListenerOneTap,
                onClearLog = viewModel::clearIgnoredLog
            )
        }
    }

    falseAlarmTarget?.let { target ->
        val suggestions = remember(target.id) { viewModel.suggestNegativeTerms(target.originalMessage) }
        FalseAlarmActionDialog(
            alert = target,
            suggestedTerms = suggestions,
            onDismiss = { falseAlarmTarget = null },
            onBlockGroup = {
                viewModel.blockGroupFromFalseAlarm(target.groupTitle)
                falseAlarmTarget = null
            },
            onAddNegativeTerm = { term ->
                viewModel.addBlacklistTermFromFalseAlarm(term)
                falseAlarmTarget = null
            }
        )
    }
}

@Composable
private fun ShiftAlertsTabContent(
    uiState: HistoryUiState,
    onSearchChange: (String) -> Unit,
    onDateFilterChange: (DateFilterOption) -> Unit,
    onToggleShift: (String?) -> Unit,
    onToggleAction: (AlertActionTaken?) -> Unit,
    onMarkFalseAlarm: (ShiftAlertEntity) -> Unit,
    onClearHistory: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("dd/MM HH:mm", Locale("pt", "BR")) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = uiState.filter.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("Filtrar por grupo, turno ou texto...", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.filter.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Rounded.Clear, contentDescription = "Limpar")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
            if (uiState.totalAlertsCount > 0) {
                IconButton(onClick = onClearHistory) {
                    Icon(
                        Icons.Rounded.DeleteSweep,
                        contentDescription = "Limpar histórico",
                        tint = PlantaoColors.TextSecondary
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DateFilterOption.entries.forEach { option ->
                FilterChip(
                    selected = uiState.filter.dateFilter == option,
                    onClick = { onDateFilterChange(option) },
                    label = { Text(option.label, fontSize = 12.sp) }
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                AlertActionTaken.OPENED,
                AlertActionTaken.SNOOZED,
                AlertActionTaken.DISMISSED,
                AlertActionTaken.CANCELLED,
                AlertActionTaken.EXPIRED
            ).forEach { status ->
                FilterChip(
                    selected = uiState.filter.selectedAction == status,
                    onClick = { onToggleAction(status) },
                    label = { Text(status.label, fontSize = 12.sp) }
                )
            }

            uiState.availableShifts.forEach { shift ->
                FilterChip(
                    selected = uiState.filter.selectedShift == shift,
                    onClick = { onToggleShift(shift) },
                    label = { Text("Turno: $shift", fontSize = 12.sp) }
                )
            }
        }

        if (uiState.alerts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Nenhum plantão identificado com os filtros atuais.\nUse \"Testar Alarme\" em Configurações para validar o fluxo.",
                    color = PlantaoColors.TextMuted,
                    fontSize = 14.sp
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(uiState.alerts, key = { it.id }) { alert ->
                    ShiftHistoryCard(
                        alert = alert,
                        formattedTime = dateFormat.format(Date(alert.timestamp)),
                        onMarkFalseAlarm = { onMarkFalseAlarm(alert) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ShiftHistoryCard(
    alert: ShiftAlertEntity,
    formattedTime: String,
    onMarkFalseAlarm: () -> Unit
) {
    var expanded by rememberSaveable(alert.id) { mutableStateOf(false) }
    var isTextTruncated by remember(alert.id) { mutableStateOf(false) }

    val actionColor = when (alert.actionTaken) {
        AlertActionTaken.OPENED -> PlantaoColors.GreenBorder
        AlertActionTaken.SNOOZED -> PlantaoColors.YellowBorder
        AlertActionTaken.DISMISSED -> PlantaoColors.RedBorder
        AlertActionTaken.CANCELLED -> PlantaoColors.LightBlueBorder
        AlertActionTaken.RULE_PAUSED -> PlantaoColors.PurpleBorder
        AlertActionTaken.EXPIRED, AlertActionTaken.PENDING -> PlantaoColors.TextMuted
    }

    val methodColor = when (alert.approvalMethod) {
        ApprovalMethod.LOCAL -> Color(0xFF34D399)
        ApprovalMethod.AI -> Color(0xFFA78BFA)
        ApprovalMethod.LOCAL_AI -> Color(0xFF60A5FA)
        ApprovalMethod.SOFFIA_WEB -> Color(0xFF2DD4BF)
        ApprovalMethod.FALLBACK -> Color(0xFFFBBF24)
        ApprovalMethod.TEST -> Color(0xFF38BDF8)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = PlantaoColors.SurfaceCard),
        border = BorderStroke(
            width = 1.dp,
            color = if (expanded) PlantaoColors.PurpleAccent.copy(alpha = 0.65f) else PlantaoColors.BorderSubtle
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { expanded = !expanded }
            .animateContentSize()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = alert.groupTitle,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = if (expanded) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = formattedTime,
                    color = PlantaoColors.TextMuted,
                    fontSize = 12.sp
                )
            }

            if (alert.senderName.isNotBlank() && alert.senderName != alert.groupTitle) {
                Text(
                    text = "${alert.senderName} • ${alert.appName}",
                    color = PlantaoColors.TextSecondary,
                    fontSize = 12.sp
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = alert.originalMessage,
                color = Color(0xFFE4E4E7),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = if (expanded) TextOverflow.Clip else TextOverflow.Ellipsis,
                onTextLayout = { layoutResult ->
                    if (!expanded) {
                        isTextTruncated = layoutResult.hasVisualOverflow
                    }
                }
            )

            if (isTextTruncated || expanded) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = PlantaoColors.PurpleAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (expanded) "Recolher detalhes" else "Toque para ler mensagem completa",
                        color = PlantaoColors.PurpleAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (expanded) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = PlantaoColors.BorderSubtle
                )
                Text(
                    text = buildString {
                        append("Origem: ${alert.appName}")
                        if (alert.aiModelUsed.isNotBlank()) {
                            append(" • Motor: ${alert.aiModelUsed}")
                        }
                    },
                    color = PlantaoColors.TextSecondary,
                    fontSize = 12.sp
                )
                if (alert.approvalDetail.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Motivo: ${alert.approvalDetail}",
                        color = PlantaoColors.TextMuted,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(
                    text = "${alert.detectedShift} • ${alert.detectedCategory}",
                    color = PlantaoColors.PurpleAccent
                )
                StatusPill(
                    text = alert.approvalMethod.label,
                    color = methodColor
                )
                Spacer(modifier = Modifier.weight(1f))
                StatusPill(
                    text = alert.actionTaken.label,
                    color = actionColor
                )
            }

            // Ação rápida "Alarme falso" diretamente no card do Histórico
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Surface(
                    onClick = onMarkFalseAlarm,
                    shape = RoundedCornerShape(8.dp),
                    color = PlantaoColors.RedBorder.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, PlantaoColors.RedBorder.copy(alpha = 0.45f))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ReportProblem,
                            contentDescription = "Alarme falso",
                            tint = Color(0xFFFCA5A5),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "Alarme falso",
                            color = Color(0xFFFCA5A5),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FalseAlarmActionDialog(
    alert: ShiftAlertEntity,
    suggestedTerms: List<String>,
    onDismiss: () -> Unit,
    onBlockGroup: () -> Unit,
    onAddNegativeTerm: (String) -> Unit
) {
    var negativeTermDraft by remember { mutableStateOf(suggestedTerms.firstOrNull().orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlantaoColors.SurfaceCard,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ReportProblem, contentDescription = null, tint = PlantaoColors.RedBorder)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Marcar como Alarme Falso", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Escolha como impedir alertas semelhantes:",
                    color = PlantaoColors.TextSecondary,
                    fontSize = 13.sp
                )

                // Opção 1: Bloquear grupo/remetente
                OutlinedButton(
                    onClick = onBlockGroup,
                    border = BorderStroke(1.dp, PlantaoColors.RedBorder),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Block, contentDescription = null, tint = PlantaoColors.RedBorder, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Bloquear \"${alert.groupTitle.take(28)}\"",
                        color = Color(0xFFFECACA),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                HorizontalDivider(color = PlantaoColors.BorderSubtle)

                // Opção 2: Adicionar termo à lista negativa (Blacklist)
                Text(
                    text = "Ou adicione um termo à lista negativa (Blacklist):",
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )

                if (suggestedTerms.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        suggestedTerms.forEach { word ->
                            SuggestionChip(
                                onClick = { negativeTermDraft = word },
                                label = { Text(word, fontSize = 11.sp) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = negativeTermDraft,
                    onValueChange = { negativeTermDraft = it },
                    label = { Text("Palavra ou frase para bloquear") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = { if (negativeTermDraft.isNotBlank()) onAddNegativeTerm(negativeTermDraft) },
                    enabled = negativeTermDraft.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = PlantaoColors.PurpleAccent),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Adicionar Termo à Blacklist", fontWeight = FontWeight.Bold)
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar", color = PlantaoColors.TextSecondary)
            }
        }
    )
}

@Composable
private fun DiagnosticLogTabContent(
    ignoredMessages: List<IgnoredMessageEntity>,
    shizukuStatus: ShizukuStatusSnapshot,
    shizukuDiagnostic: ShizukuListenerDiagnostic?,
    isRunningDiagnostic: Boolean,
    onRunShizukuDiagnostic: () -> Unit,
    onReconnectListener: () -> Unit,
    onClearLog: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("dd/MM HH:mm:ss", Locale("pt", "BR")) }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Card de diagnóstico e recuperação de notificações via Shizuku (dumpsys notification)
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = PlantaoColors.SurfaceCard),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (shizukuStatus.isReady) PlantaoColors.LightBlueBorder.copy(alpha = 0.55f) else PlantaoColors.BorderSubtle
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Terminal,
                            contentDescription = null,
                            tint = PlantaoColors.LightBlueBorder,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Diagnóstico do Listener (dumpsys notification)",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }

                    Text(
                        text = if (shizukuStatus.isReady) {
                            "Shizuku ativo: inspecione diretamente o NotificationManagerService do sistema para detectar se o serviço travou."
                        } else {
                            "Shizuku ${shizukuStatus.status.label.lowercase()}: ative o Shizuku para inspeção via dumpsys ou use Reconectar padrão abaixo."
                        },
                        color = PlantaoColors.TextSecondary,
                        fontSize = 12.sp
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onRunShizukuDiagnostic,
                            enabled = shizukuStatus.isReady && !isRunningDiagnostic,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isRunningDiagnostic) {
                                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                            } else {
                                Text("Verificar dumpsys", fontSize = 12.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = onReconnectListener,
                            border = BorderStroke(1.dp, PlantaoColors.PurpleAccent),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Reconectar", fontSize = 12.sp)
                        }
                    }

                    shizukuDiagnostic?.let { diag ->
                        val color = if (diag.isSystemBound) PlantaoColors.GreenBorder else PlantaoColors.YellowBorder
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = color.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, color.copy(alpha = 0.5f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = if (diag.isSystemBound) Icons.Rounded.CheckCircle else Icons.Rounded.ReportProblem,
                                        contentDescription = null,
                                        tint = color,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(diag.summary, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                if (diag.snippet.isNotBlank()) {
                                    Text(
                                        text = diag.snippet,
                                        color = PlantaoColors.TextMuted,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 6,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Cabeçalho do buffer circular de descartes
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Buffer circular das últimas 30 mensagens descartadas (texto resumido em até 160 chars):",
                    color = PlantaoColors.TextSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
                if (ignoredMessages.isNotEmpty()) {
                    IconButton(onClick = onClearLog) {
                        Icon(
                            Icons.Rounded.DeleteSweep,
                            contentDescription = "Limpar diagnóstico",
                            tint = PlantaoColors.TextSecondary
                        )
                    }
                }
            }
        }

        if (ignoredMessages.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Nenhuma mensagem ignorada registrada ainda.",
                        color = PlantaoColors.TextMuted,
                        fontSize = 14.sp
                    )
                }
            }
        } else {
            items(ignoredMessages, key = { it.id }) { item ->
                IgnoredMessageCard(
                    item = item,
                    formattedTime = dateFormat.format(Date(item.timestamp))
                )
            }
        }
    }
}

@Composable
private fun IgnoredMessageCard(
    item: IgnoredMessageEntity,
    formattedTime: String
) {
    val reasonColor = when (item.discardReason) {
        DiscardReason.OUTSIDE_WHITELIST, DiscardReason.GROUP_BLACKLISTED -> PlantaoColors.YellowBorder
        DiscardReason.KEYWORD_BLACKLISTED, DiscardReason.CATEGORY_EXCLUDED, DiscardReason.SEMANTIC_EXCLUSION -> PlantaoColors.RedBorder
        DiscardReason.DUPLICATE -> PlantaoColors.LightBlueBorder
        DiscardReason.QUIET_HOURS, DiscardReason.MONITORING_PAUSED, DiscardReason.RULE_PAUSED -> PlantaoColors.PurpleBorder
        DiscardReason.AI_REJECTED, DiscardReason.AI_TIMEOUT_DISCARDED -> Color(0xFFF97316)
        else -> PlantaoColors.TextSecondary
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = PlantaoColors.SurfaceCard),
        border = BorderStroke(1.dp, reasonColor.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.groupTitle,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = formattedTime,
                    color = PlantaoColors.TextMuted,
                    fontSize = 11.sp
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = item.messageText,
                color = PlantaoColors.TextSecondary,
                fontSize = 13.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StatusPill(text = item.discardReason.label, color = reasonColor)
                Text(
                    text = item.reasonDetail,
                    color = PlantaoColors.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(50),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}
