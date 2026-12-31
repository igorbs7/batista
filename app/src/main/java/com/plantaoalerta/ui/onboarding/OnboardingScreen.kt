package com.plantaoalerta.ui.onboarding

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.plantaoalerta.shizuku.ShizukuStatus
import com.plantaoalerta.ui.settings.SettingsViewModel
import com.plantaoalerta.ui.theme.PlantaoColors

@Composable
fun OnboardingScreen(
    showFinishButton: Boolean = false,
    onFinishOnboarding: (() -> Unit)? = null,
    settingsViewModel: SettingsViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val shizukuState by settingsViewModel.shizukuUiState.collectAsState()
    var audit by remember { mutableStateOf(PermissionChecker.audit(context)) }

    // Atualiza o status das permissões automaticamente ao retornar das Configurações do Android
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                audit = PermissionChecker.audit(context)
                settingsViewModel.refreshShizukuStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val postNotificationsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        audit = PermissionChecker.audit(context)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column {
                Text(
                    text = "Permissões e Proteção do Sistema",
                    color = Color.White,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Para garantir que o PlantãoAlerta nunca perca uma passagem de plantão no Android 13, 14 e 15+, conclua cada item abaixo.",
                    color = PlantaoColors.TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Progresso: ${audit.completedCount} de 6 configuradas",
                        color = PlantaoColors.PurpleAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${(audit.completedCount * 100) / 6}%",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { audit.completedCount / 6f },
                    modifier = Modifier.fillMaxWidth(),
                    color = PlantaoColors.PurpleAccent,
                    trackColor = PlantaoColors.SurfaceElevated
                )
            }
        }

        // Atalho opcional de 1 clique via Shizuku (quando instalado/disponível)
        if (shizukuState.snapshot.status != ShizukuStatus.NOT_INSTALLED) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF151226)),
                    border = BorderStroke(1.dp, PlantaoColors.PurpleAccent.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Bolt, contentDescription = null, tint = PlantaoColors.PurpleAccent)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Modo Turbo (Shizuku): ${shizukuState.snapshot.status.label}",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                        Text(
                            text = "Com o Shizuku ativo, você pode liberar Configurações Restritas (Sideloading), Notificações, Tela Cheia, Alarmes Exatos e Acessibilidade em 1 clique.",
                            color = PlantaoColors.TextSecondary,
                            fontSize = 12.sp
                        )
                        when (shizukuState.snapshot.status) {
                            ShizukuStatus.NEEDS_PERMISSION -> {
                                Button(
                                    onClick = settingsViewModel::requestShizukuPermission,
                                    colors = ButtonDefaults.buttonColors(containerColor = PlantaoColors.YellowBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Solicitar Permissão do Shizuku", color = Color.Black, fontWeight = FontWeight.Bold)
                                }
                            }
                            ShizukuStatus.ACTIVE_AND_AUTHORIZED -> {
                                Button(
                                    onClick = {
                                        settingsViewModel.applyPermissionsViaShizuku(
                                            includeAccessibility = true,
                                            onCompleted = { audit = PermissionChecker.audit(context) }
                                        )
                                    },
                                    enabled = !shizukuState.isBusy,
                                    colors = ButtonDefaults.buttonColors(containerColor = PlantaoColors.PurpleAccent),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        if (shizukuState.isBusy) "Aplicando via Shizuku..." else "Aplicar Permissões via Shizuku",
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }

        // Passo 1: POST_NOTIFICATIONS (Android 13+)
        item {
            PermissionStepCard(
                title = "1. Enviar Notificações (Android 13+)",
                description = "Permite exibir o alerta de alta prioridade e manter o serviço de alarme visível.",
                icon = Icons.Rounded.NotificationsNone,
                granted = audit.postNotificationsGranted,
                buttonLabel = "Permitir Notificações",
                onAction = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        postNotificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        runCatching { context.startActivity(PermissionChecker.appDetailsIntent(context)) }
                    }
                }
            )
        }

        // Passo 2: FullScreenIntent (Android 14+)
        item {
            PermissionStepCard(
                title = "2. Alerta em Tela Cheia (Android 14+)",
                description = "Essencial para acender a tela bloqueada com o alarme persistente assim que um plantão chegar.",
                icon = Icons.Rounded.Fullscreen,
                granted = audit.fullScreenIntentGranted,
                buttonLabel = "Liberar Tela Cheia",
                onAction = {
                    runCatching { context.startActivity(PermissionChecker.fullScreenIntentSettingsIntent(context)) }
                }
            )
        }

        // Passo 3: SCHEDULE_EXACT_ALARM
        item {
            PermissionStepCard(
                title = "3. Alarmes Exatos (Doze Mode)",
                description = "Garante que 'Adiar' e 'Desativar regra por...' disparem no minuto exato mesmo em sono profundo.",
                icon = Icons.Rounded.Alarm,
                granted = audit.exactAlarmGranted,
                buttonLabel = "Permitir Alarmes Exatos",
                onAction = {
                    runCatching { context.startActivity(PermissionChecker.exactAlarmSettingsIntent(context)) }
                }
            )
        }

        // Card Visual de Configurações Restritas (Sideloading Android 13+)
        item {
            RestrictedSettingsVisualGuideCard(
                onOpenAppInfo = {
                    runCatching { context.startActivity(PermissionChecker.appDetailsIntent(context)) }
                }
            )
        }

        // Passo 4: Acesso a Notificações (NotificationListenerService)
        item {
            PermissionStepCard(
                title = "4. Leitura de Notificações",
                description = "Lê em tempo real mensagens individuais (MessagingStyle) dos grupos de WhatsApp/Telegram na Whitelist.",
                icon = Icons.Rounded.NotificationsActive,
                granted = audit.notificationListenerGranted,
                buttonLabel = "Ativar Acesso a Notificações",
                onAction = {
                    runCatching { context.startActivity(PermissionChecker.notificationListenerIntent()) }
                }
            )
        }

        // Passo 5: Acessibilidade (Pré-preenchimento "Eu" + PIN Opt-in)
        item {
            PermissionStepCard(
                title = "5. Serviço de Acessibilidade (Opcional / Recomendado)",
                description = "Preenche automaticamente sua resposta (ex: \"Eu\") no chat SEM enviar sozinho. Se ficar desativado, o app usa o Plano B (Clipboard).",
                icon = Icons.Rounded.AccessibilityNew,
                granted = audit.accessibilityGranted,
                buttonLabel = "Ativar Acessibilidade",
                onAction = {
                    runCatching { context.startActivity(PermissionChecker.accessibilitySettingsIntent()) }
                }
            )
        }

        // Passo 6: Otimização de Bateria
        item {
            PermissionStepCard(
                title = "6. Isenção de Otimização de Bateria",
                description = "Impede o Android de encerrar o monitoramento de plantões em segundo plano.",
                icon = Icons.Rounded.BatteryChargingFull,
                granted = audit.batteryOptimizationIgnored,
                buttonLabel = "Definir Sem Restrições",
                onAction = {
                    runCatching { context.startActivity(PermissionChecker.batteryOptimizationIntent(context)) }
                }
            )
        }

        // Guia de Proteção contra Fabricantes (OEM)
        item {
            OemProtectionGuideSection()
        }

        if (showFinishButton && onFinishOnboarding != null) {
            item {
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = onFinishOnboarding,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PlantaoColors.PurpleAccent),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = if (audit.corePermissionsReady) "Concluir e Ir para o App" else "Continuar Mesmo Assim",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun PermissionStepCard(
    title: String,
    description: String,
    icon: ImageVector,
    granted: Boolean,
    buttonLabel: String,
    onAction: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = PlantaoColors.SurfaceCard),
        border = BorderStroke(
            width = 1.dp,
            color = if (granted) PlantaoColors.GreenBorder.copy(alpha = 0.55f) else PlantaoColors.BorderSubtle
        ),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (granted) PlantaoColors.GreenBorder else PlantaoColors.PurpleAccent,
                    modifier = Modifier.size(26.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                }
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (granted) PlantaoColors.GreenBorder.copy(alpha = 0.16f)
                    else PlantaoColors.YellowBorder.copy(alpha = 0.16f)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        if (granted) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = PlantaoColors.GreenBorder,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Text(
                            text = if (granted) "Ativo" else "Pendente",
                            color = if (granted) PlantaoColors.GreenBorder else PlantaoColors.YellowBorder,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = description,
                color = PlantaoColors.TextSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )

            if (!granted) {
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onAction,
                    border = BorderStroke(1.dp, PlantaoColors.PurpleAccent),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(text = buttonLabel, color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun RestrictedSettingsVisualGuideCard(
    onOpenAppInfo: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1F180D)),
        border = BorderStroke(1.dp, PlantaoColors.YellowBorder.copy(alpha = 0.65f)),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                    tint = PlantaoColors.YellowBorder,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Android 13+ (APK / Sideloading): Configurações Restritas",
                    color = Color(0xFFFEF08A),
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Se o Android bloquear os itens 4 ou 5 com o aviso \"Configuração restrita\", siga estes 3 passos:",
                color = PlantaoColors.TextSecondary,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "1. Toque em \"Abrir Informações do App\" abaixo.\n" +
                    "2. Toque nos 3 pontinhos (⋮) no canto superior direito.\n" +
                    "3. Selecione \"Permitir configurações restritas\" e confirme com digital/PIN.\n" +
                    "4. Volte e ative Notificações e Acessibilidade normalmente.",
                color = Color.White,
                fontSize = 13.sp,
                lineHeight = 20.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = onOpenAppInfo,
                border = BorderStroke(1.dp, PlantaoColors.YellowBorder),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Abrir Informações do App", color = Color(0xFFFEF08A), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun OemProtectionGuideSection() {
    val guides = remember {
        listOf(
            "Samsung (One UI)" to
                "• Informações do App > Bateria > selecione \"Não restrito\".\n" +
                "• Assistência do Aparelho > Bateria > Limites de uso em 2º plano > adicione o PlantãoAlerta em \"Apps nunca suspensos\".\n" +
                "• Na tela de Apps Recentes, toque no ícone do app > \"Manter aberto\".",
            "Xiaomi / Redmi / POCO (MIUI / HyperOS)" to
                "• Informações do App > Economia de bateria > selecione \"Sem restrições\".\n" +
                "• Ative \"Início automático em segundo plano\" (Autostart).\n" +
                "• Outras permissões > habilite \"Mostrar na tela de bloqueio\" e \"Exibir janelas pop-up em segundo plano\".\n" +
                "• Nos Apps Recentes, segure o card do app e toque no cadeado para fixar.",
            "Motorola (MyUX / Hello UI)" to
                "• Informações do App > Bateria do app > marque \"Sem restrições\".\n" +
                "• Configurações > Bateria > Bateria adaptável > desative se notar atrasos nos alertas.\n" +
                "• Garanta que o \"Gerenciamento em segundo plano\" permita execução livre.",
            "Realme / Oppo / OnePlus (ColorOS / OxygenOS)" to
                "• Informações do App > Uso da bateria > habilite \"Permitir atividade em segundo plano\" e \"Permitir inicialização automática\".\n" +
                "• Nos Apps Recentes, toque nos 3 pontos do card > \"Bloquear\" (Lock)."
        )
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = PlantaoColors.SurfaceCard),
        border = BorderStroke(1.dp, PlantaoColors.BorderSubtle),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.PhoneAndroid,
                    contentDescription = null,
                    tint = PlantaoColors.LightBlueBorder,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Guia de Proteção por Fabricante (OEM)",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Fabricantes encerram apps em segundo plano para economizar bateria. Toque na sua marca:",
                color = PlantaoColors.TextSecondary,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(10.dp))

            guides.forEach { (brand, steps) ->
                var expanded by remember { mutableStateOf(false) }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = PlantaoColors.SurfaceElevated,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clickable { expanded = !expanded }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = brand,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                            Icon(
                                imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = PlantaoColors.TextSecondary
                            )
                        }
                        AnimatedVisibility(visible = expanded) {
                            Text(
                                text = steps,
                                color = PlantaoColors.TextSecondary,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
