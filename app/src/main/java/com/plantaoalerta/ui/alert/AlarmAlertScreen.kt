package com.plantaoalerta.ui.alert

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.AccessTime
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plantaoalerta.data.local.db.PauseScope
import com.plantaoalerta.domain.model.PauseDurationOption
import com.plantaoalerta.domain.model.ShiftAlertPayload
import com.plantaoalerta.service.AlarmQueueState
import com.plantaoalerta.ui.theme.PlantaoColors

@Composable
fun AlarmAlertScreen(
    queueState: AlarmQueueState,
    snoozeMinutes: Int,
    shakeEnabled: Boolean,
    onSnooze: () -> Unit,
    onOpenNotification: () -> Unit,
    onDismissNotification: () -> Unit,
    onCancelAlarm: () -> Unit,
    onPauseRule: (PauseDurationOption, PauseScope) -> Unit
) {
    val alert: ShiftAlertPayload = queueState.currentAlert ?: return
    var showPauseDialog by remember { mutableStateOf(false) }

    val pulseTransition = rememberInfiniteTransition(label = "bell_pulse")
    val bellScale by pulseTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bell_scale"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PlantaoColors.PureBlack)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // ===== TOPO: Ícone circular roxo de sino + subtítulo + badge de fila =====
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 12.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(72.dp)
                        .scale(if (queueState.isRinging) bellScale else 1f)
                        .clip(CircleShape)
                        .background(PlantaoColors.PurpleAccent)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsActive,
                        contentDescription = "Alarme de plantão",
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = when {
                        alert.isTest -> "Teste de Plantão - ${alert.appName}"
                        alert.isSoffiaOrigin -> "Plantão Detectado - Soffia Web"
                        else -> "Plantão Detectado - ${alert.appName}"
                    },
                    color = Color.White.copy(alpha = 0.90f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center
                )

                if (alert.isSoffiaOrigin && alert.soffiaModality.isNotBlank()) {
                    val isTroca = alert.soffiaModality.equals("TROCA", ignoreCase = true)
                    val badgeColor = if (isTroca) PlantaoColors.YellowBorder else PlantaoColors.GreenBorder
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = badgeColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, badgeColor)
                    ) {
                        Text(
                            text = if (isTroca) "SOFFIA • TROCA" else "SOFFIA • CESSÃO",
                            color = badgeColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }

                if (queueState.hasQueueBadge) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color(0xFF1F1633),
                        border = BorderStroke(1.dp, PlantaoColors.PurpleAccent.copy(alpha = 0.65f))
                    ) {
                        Text(
                            text = queueState.queueBadgeText,
                            color = Color(0xFFD8B4FE),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // ===== CENTRO (DESTAQUE): Nome do grupo em negrito + turno/mensagem =====
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
            ) {
                Text(
                    text = alert.groupTitle.uppercase(),
                    color = Color.White,
                    fontSize = 30.sp,
                    lineHeight = 36.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = buildString {
                        append(alert.detectedShift)
                        if (alert.detectedCategory.isNotBlank() && alert.detectedCategory != "Geral") {
                            append(" • ")
                            append(alert.detectedCategory)
                        }
                    },
                    color = Color(0xFFD4D4D8),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Prévia discreta da mensagem original para contexto imediato
                Text(
                    text = alert.originalMessage,
                    color = Color(0xFF9CA3AF),
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }

            // ===== BASE: Botões de ação com bordas coloridas e fundo escuro translúcido =====
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // 1. Botão largo superior (borda amarela): Adiar
                AlertOutlinedActionButton(
                    text = "Adiar ($snoozeMinutes min)",
                    icon = Icons.Rounded.AccessTime,
                    borderColor = PlantaoColors.YellowBorder,
                    backgroundColor = PlantaoColors.YellowBorder.copy(alpha = 0.10f),
                    contentColor = Color(0xFFFEF08A),
                    onClick = onSnooze,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    horizontalLayout = true
                )

                Spacer(modifier = Modifier.height(12.dp))

                // 2. Grade 2x2 abaixo
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Esquerda superior (borda verde): Abrir notificação
                    AlertOutlinedActionButton(
                        text = "Abrir notificação",
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                        borderColor = PlantaoColors.GreenBorder,
                        backgroundColor = PlantaoColors.GreenBorder.copy(alpha = 0.12f),
                        contentColor = Color(0xFFBBF7D0),
                        onClick = onOpenNotification,
                        modifier = Modifier
                            .weight(1f)
                            .height(86.dp),
                        horizontalLayout = false
                    )

                    // Direita superior (borda vermelha): Dispensar notificação
                    AlertOutlinedActionButton(
                        text = "Dispensar notificação",
                        icon = Icons.Rounded.DeleteOutline,
                        borderColor = PlantaoColors.RedBorder,
                        backgroundColor = PlantaoColors.RedBorder.copy(alpha = 0.11f),
                        contentColor = Color(0xFFFECACA),
                        onClick = onDismissNotification,
                        modifier = Modifier
                            .weight(1f)
                            .height(86.dp),
                        horizontalLayout = false
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Esquerda inferior (borda azul clara): Cancelar alarme
                    AlertOutlinedActionButton(
                        text = "Cancelar alarme",
                        icon = Icons.AutoMirrored.Rounded.VolumeOff,
                        borderColor = PlantaoColors.LightBlueBorder,
                        backgroundColor = PlantaoColors.LightBlueBorder.copy(alpha = 0.11f),
                        contentColor = Color(0xFFBAE6FD),
                        onClick = onCancelAlarm,
                        modifier = Modifier
                            .weight(1f)
                            .height(86.dp),
                        horizontalLayout = false
                    )

                    // Direita inferior (borda roxa): Desativar regra por...
                    AlertOutlinedActionButton(
                        text = "Desativar regra por...",
                        icon = Icons.Rounded.PauseCircleOutline,
                        borderColor = PlantaoColors.PurpleBorder,
                        backgroundColor = PlantaoColors.PurpleBorder.copy(alpha = 0.12f),
                        contentColor = Color(0xFFE9D5FF),
                        onClick = { showPauseDialog = true },
                        modifier = Modifier
                            .weight(1f)
                            .height(86.dp),
                        horizontalLayout = false
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                // ===== RODAPÉ =====
                Text(
                    text = if (shakeEnabled) {
                        "Dica: você pode sacudir o dispositivo para cancelar um alarme"
                    } else {
                        "Cancelamento por sacudida desativado nas configurações"
                    },
                    color = Color(0xFF71717A),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
        }
    }

    if (showPauseDialog) {
        PauseRuleDialog(
            groupTitle = alert.groupTitle,
            onDismiss = { showPauseDialog = false },
            onConfirm = { option, scope ->
                showPauseDialog = false
                onPauseRule(option, scope)
            }
        )
    }
}

@Composable
private fun AlertOutlinedActionButton(
    text: String,
    icon: ImageVector,
    borderColor: Color,
    backgroundColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    horizontalLayout: Boolean
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = backgroundColor,
        border = BorderStroke(1.5.dp, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        if (horizontalLayout) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = text,
                    tint = borderColor,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = text,
                    color = contentColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = text,
                    tint = borderColor,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = text,
                    color = contentColor,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PauseRuleDialog(
    groupTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (PauseDurationOption, PauseScope) -> Unit
) {
    var selectedScope by remember { mutableStateOf(PauseScope.GROUP) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = PlantaoColors.SurfaceCard,
        title = {
            Text(
                text = "Desativar regra por...",
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Escolha o escopo da pausa temporária:",
                    color = PlantaoColors.TextSecondary,
                    fontSize = 13.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedScope == PauseScope.GROUP,
                        onClick = { selectedScope = PauseScope.GROUP },
                        label = { Text("Este grupo", maxLines = 1) }
                    )
                    FilterChip(
                        selected = selectedScope == PauseScope.GLOBAL,
                        onClick = { selectedScope = PauseScope.GLOBAL },
                        label = { Text("Todos os alertas", maxLines = 1) }
                    )
                }
                if (selectedScope == PauseScope.GROUP) {
                    Text(
                        text = "Grupo: $groupTitle",
                        color = PlantaoColors.PurpleAccent,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                PauseDurationOption.entries.forEach { option ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = PlantaoColors.SurfaceElevated,
                        border = BorderStroke(1.dp, PlantaoColors.PurpleBorder.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onConfirm(option, selectedScope) }
                    ) {
                        Text(
                            text = option.label,
                            color = Color.White,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )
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
