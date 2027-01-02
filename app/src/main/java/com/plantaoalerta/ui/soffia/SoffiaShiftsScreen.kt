package com.plantaoalerta.ui.soffia

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.plantaoalerta.data.local.db.SoffiaShiftEntity
import com.plantaoalerta.soffia.SoffiaMonitorStatus
import com.plantaoalerta.ui.theme.PlantaoColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SoffiaShiftsScreen(
    onShowSnackbar: (String) -> Unit,
    viewModel: SoffiaShiftsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val syncEvent by viewModel.lastSyncEvent.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val timeFmt = remember { SimpleDateFormat("dd/MM HH:mm:ss", Locale("pt", "BR")) }

    // Ao retornar da tela "Conectar Soffia" (botão ✓ Concluir), dispara Testar & Sincronizar automaticamente
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onScreenResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Sem redirecionamento automático em falha (evita loop infinito de login):
    // apenas exibe o status real e o motivo no card, mantendo a reabertura de login no botão manual "Conectar"
    LaunchedEffect(syncEvent) {
        syncEvent?.let { result ->
            onShowSnackbar(result.message)
            viewModel.consumeSyncEvent()
        }
    }

    val statusColor = when (uiState.runtime.status) {
        SoffiaMonitorStatus.CONNECTED -> PlantaoColors.GreenBorder
        SoffiaMonitorStatus.CHECKING -> PlantaoColors.LightBlueBorder
        SoffiaMonitorStatus.SESSION_EXPIRED, SoffiaMonitorStatus.DOM_ERROR -> PlantaoColors.RedBorder
        SoffiaMonitorStatus.WAITING_NETWORK, SoffiaMonitorStatus.PAUSED_QUIET_HOURS -> PlantaoColors.YellowBorder
        else -> PlantaoColors.TextMuted
    }
    val statusBadgeText = if (uiState.runtime.status == SoffiaMonitorStatus.CONNECTED && uiState.allShifts.isEmpty()) {
        "Conectado (0 plantões)"
    } else {
        uiState.runtime.status.label
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Cabeçalho de Status + Sincronização Rápida + Conectar Soffia
        Card(
            colors = CardDefaults.cardColors(containerColor = PlantaoColors.SurfaceCard),
            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Plantões Soffia (${uiState.allShifts.size})",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            text = if (uiState.runtime.lastSyncMillis > 0L) {
                                "Última sincronização: ${timeFmt.format(Date(uiState.runtime.lastSyncMillis))}"
                            } else {
                                "Ainda não sincronizado"
                            },
                            color = PlantaoColors.TextMuted,
                            fontSize = 11.sp
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = statusColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = statusBadgeText,
                            color = statusColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                // Linha discreta com URL atual e motivo técnico para diagnóstico imediato
                if (uiState.runtime.lastStatusDetail.isNotBlank()) {
                    Text(
                        text = uiState.runtime.lastStatusDetail,
                        color = PlantaoColors.TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = viewModel::testConnectionAndSync,
                        enabled = !uiState.isSyncingNow,
                        colors = ButtonDefaults.buttonColors(containerColor = PlantaoColors.PurpleAccent),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (uiState.isSyncingNow) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sincronizando...", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Testar e Sincronizar", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    OutlinedButton(
                        onClick = { context.startActivity(Intent(context, SoffiaConnectActivity::class.java)) },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Conectar", fontSize = 12.sp)
                    }
                }
            }
        }

        // Chips rápidos de filtro visual
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SoffiaVisualFilter.entries.forEach { filter ->
                FilterChip(
                    selected = uiState.visualFilter == filter,
                    onClick = { viewModel.selectVisualFilter(filter) },
                    label = { Text(filter.label, fontSize = 12.sp) }
                )
            }
        }

        if (uiState.filteredShifts.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (uiState.allShifts.isEmpty()) {
                        "Nenhum plantão disponível na Soffia no momento.\nConecte sua conta e toque em \"Testar e Sincronizar\"."
                    } else {
                        "Nenhum plantão corresponde ao filtro visual selecionado."
                    },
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
                items(uiState.filteredShifts, key = { it.normalizedHash }) { shift ->
                    SoffiaShiftMirrorCard(
                        shift = shift,
                        onOpenSoffia = { viewModel.openSoffia(context, forceWebView = false) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SoffiaShiftMirrorCard(
    shift: SoffiaShiftEntity,
    onOpenSoffia: () -> Unit
) {
    val isTroca = shift.modalidade == "TROCA"
    val modalityColor = if (isTroca) PlantaoColors.YellowBorder else PlantaoColors.GreenBorder
    val modalityLabel = if (isTroca) "Troca" else "Cessão"

    Card(
        colors = CardDefaults.cardColors(containerColor = PlantaoColors.SurfaceCard),
        border = BorderStroke(
            width = 1.dp,
            color = if (shift.matchesUserFilter) PlantaoColors.PurpleAccent.copy(alpha = 0.55f) else PlantaoColors.BorderSubtle
        ),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = shift.grupo,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = modalityColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, modalityColor.copy(alpha = 0.65f))
                ) {
                    Text(
                        text = modalityLabel,
                        color = modalityColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }

            if (shift.local.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.LocationOn, contentDescription = null, tint = PlantaoColors.TextMuted, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(text = shift.local, color = PlantaoColors.TextSecondary, fontSize = 13.sp)
                }
            }

            if (shift.colega.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Person, contentDescription = null, tint = PlantaoColors.TextMuted, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(text = shift.colega, color = PlantaoColors.TextSecondary, fontSize = 13.sp)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (shift.dataHora.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.CalendarMonth, contentDescription = null, tint = PlantaoColors.LightBlueBorder, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = shift.dataHora,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = PlantaoColors.PurpleAccent.copy(alpha = 0.18f),
                    border = BorderStroke(1.dp, PlantaoColors.PurpleAccent.copy(alpha = 0.55f))
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Icon(Icons.Rounded.Schedule, contentDescription = null, tint = PlantaoColors.PurpleAccent, modifier = Modifier.size(13.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = shift.turno,
                            color = Color(0xFFE9D5FF),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (shift.matchesUserFilter) "Compatível com seus filtros" else shift.filterRejectReason.ifBlank { "Fora dos filtros de alarme" },
                    color = if (shift.matchesUserFilter) PlantaoColors.GreenBorder else PlantaoColors.TextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onOpenSoffia,
                    border = BorderStroke(1.dp, PlantaoColors.GreenBorder),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = PlantaoColors.GreenBorder,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("Abrir na Soffia", color = Color(0xFFBBF7D0), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
