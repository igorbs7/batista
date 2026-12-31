package com.plantaoalerta.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import com.plantaoalerta.BuildConfig
import com.plantaoalerta.service.NotificationListenerStateMonitor
import com.plantaoalerta.service.PlantaoAccessibilityService
import com.plantaoalerta.service.PlantaoNotificationListenerService
import com.plantaoalerta.ui.alert.AlarmAlertActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

enum class ShizukuStatus(val label: String) {
    NOT_INSTALLED("Não instalado"),
    DISCONNECTED("Desativado / Reinicie via Depuração sem fio"),
    NEEDS_PERMISSION("Instalado — aguardando permissão"),
    ACTIVE_AND_AUTHORIZED("Ativo e autorizado")
}

data class ShizukuStatusSnapshot(
    val status: ShizukuStatus = ShizukuStatus.NOT_INSTALLED,
    val apiVersion: Int = -1,
    val isUserServiceBound: Boolean = false
) {
    val isReady: Boolean get() = status == ShizukuStatus.ACTIVE_AND_AUTHORIZED
}

data class ShizukuCommandBatchResult(
    val success: Boolean,
    val summary: String,
    val details: List<String> = emptyList()
)

data class ShizukuListenerDiagnostic(
    val executed: Boolean,
    val isSystemBound: Boolean,
    val summary: String,
    val snippet: String = ""
)

/**
 * Gerenciador central do "Modo Turbo (Shizuku)" com fallback automático e seguro.
 * - Detecta binder, versão da API e permissão em tempo real.
 * - Executa comandos privilegiados (`shell`) exclusivamente via UserService AIDL com timeout curto.
 * - Nunca bloqueia a Main Thread e nunca registra PINs ou segredos em logs.
 */
@Singleton
class ShizukuManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val listenerStateMonitor: NotificationListenerStateMonitor
) {
    private val initialized = AtomicBoolean(false)
    private val serviceBindMutex = Mutex()

    @Volatile
    private var shellService: IShellUserService? = null

    @Volatile
    private var pendingConnection: CompletableDeferred<IShellUserService?>? = null

    private val _status = MutableStateFlow(ShizukuStatusSnapshot())
    val status: StateFlow<ShizukuStatusSnapshot> = _status.asStateFlow()

    private val userServiceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(context, ShizukuShellUserService::class.java))
            .daemon(false)
            .processNameSuffix("shizuku_shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val stub = if (binder != null && binder.pingBinder()) {
                IShellUserService.Stub.asInterface(binder)
            } else {
                null
            }
            shellService = stub
            pendingConnection?.complete(stub)
            refreshStatus()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
            pendingConnection?.complete(null)
            refreshStatus()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        shellService = null
        pendingConnection?.complete(null)
        refreshStatus()
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
                refreshStatus()
                if (grantResult != PackageManager.PERMISSION_GRANTED) {
                    shellService = null
                }
            }
        }

    fun initialize() {
        if (!initialized.compareAndSet(false, true)) {
            refreshStatus()
            return
        }
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        }
        refreshStatus()
    }

    fun isReady(): Boolean {
        refreshStatus()
        return _status.value.isReady
    }

    fun refreshStatus(): ShizukuStatusSnapshot {
        val installed = isShizukuAppInstalled()
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val version = if (binderAlive) runCatching { Shizuku.getVersion() }.getOrDefault(-1) else -1
        val isPreV11 = binderAlive && runCatching { Shizuku.isPreV11() }.getOrDefault(false)

        val currentStatus = when {
            !binderAlive && !installed -> ShizukuStatus.NOT_INSTALLED
            !binderAlive -> ShizukuStatus.DISCONNECTED
            isPreV11 -> ShizukuStatus.DISCONNECTED
            runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false) ->
                ShizukuStatus.ACTIVE_AND_AUTHORIZED
            else -> ShizukuStatus.NEEDS_PERMISSION
        }

        val snapshot = ShizukuStatusSnapshot(
            status = currentStatus,
            apiVersion = version,
            isUserServiceBound = shellService?.asBinder()?.pingBinder() == true
        )
        _status.value = snapshot
        return snapshot
    }

    fun requestPermission(): Boolean {
        val current = refreshStatus()
        if (current.status != ShizukuStatus.NEEDS_PERMISSION) return false
        return runCatching {
            if (!Shizuku.isPreV11() && !Shizuku.shouldShowRequestPermissionRationale()) {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                true
            } else {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                true
            }
        }.getOrDefault(false)
    }

    /**
     * Garante o bind do UserService AIDL sob Mutex e executa o comando com timeout curto.
     */
    suspend fun execShellOutput(command: String, timeoutMillis: Long = 3_500L): Result<String> =
        withContext(Dispatchers.IO) {
            if (!isReady()) {
                return@withContext Result.failure(IllegalStateException("Shizuku inativo ou sem permissão"))
            }
            val service = getOrBindService()
                ?: return@withContext Result.failure(IllegalStateException("Falha ao conectar UserService AIDL do Shizuku"))

            runCatching {
                val out = withTimeoutOrNull(timeoutMillis + 500L) {
                    service.exec(command, timeoutMillis)
                } ?: error("Timeout executando comando via Shizuku")
                if (out == "TIMEOUT") error("Timeout interno no UserService Shizuku")
                out
            }.onFailure {
                // Reseta referência se o binder remoto tiver caído
                if (shellService?.asBinder()?.pingBinder() != true) {
                    shellService = null
                    refreshStatus()
                }
            }
        }

    suspend fun execShellExitCode(command: String, timeoutMillis: Long = 3_500L): Int =
        withContext(Dispatchers.IO) {
            if (!isReady()) return@withContext -1
            val service = getOrBindService() ?: return@withContext -1
            runCatching {
                withTimeoutOrNull(timeoutMillis + 500L) {
                    service.execExitCode(command, timeoutMillis)
                } ?: -2
            }.getOrElse {
                if (shellService?.asBinder()?.pingBinder() != true) {
                    shellService = null
                    refreshStatus()
                }
                -1
            }
        }

    // ===== 1. CONCESSÃO E RECUPERAÇÃO DE PERMISSÕES EM 1 CLIQUE =====

    suspend fun applyAllPermissionsOneClick(includeAccessibility: Boolean): ShizukuCommandBatchResult =
        withContext(Dispatchers.IO) {
            if (!isReady()) {
                return@withContext ShizukuCommandBatchResult(
                    success = false,
                    summary = "Shizuku não está ativo/autorizado."
                )
            }

            val pkg = context.packageName
            val details = mutableListOf<String>()
            var okCount = 0

            // 1. Configurações Restritas (Android 13+ Sideloading)
            val restrictedCode = execShellExitCode("appops set $pkg ACCESS_RESTRICTED_SETTINGS allow")
            if (restrictedCode == 0) {
                okCount++
                details.add("Configurações Restritas (Sideloading): OK")
            } else {
                details.add("Configurações Restritas: não suportado ou já liberado (código $restrictedCode)")
            }

            // 2. NotificationListenerService + requestRebind()
            val listenerComp = "$pkg/${PlantaoNotificationListenerService::class.java.name}"
            val listenerCode = execShellExitCode("cmd notification allow_listener $listenerComp")
            if (listenerCode == 0) {
                okCount++
                listenerStateMonitor.requestRebind(context)
                details.add("Acesso a Notificações + Reconexão: OK")
            } else {
                details.add("Acesso a Notificações: falhou (código $listenerCode)")
            }

            // 3. FullScreenIntent (Android 14+) e Alarmes Exatos
            val fsiCode = execShellExitCode("appops set $pkg USE_FULL_SCREEN_INTENT allow")
            if (fsiCode == 0) {
                okCount++
                details.add("Tela Cheia (USE_FULL_SCREEN_INTENT): OK")
            }
            val exactCode = execShellExitCode("appops set $pkg SCHEDULE_EXACT_ALARM allow")
            if (exactCode == 0) {
                okCount++
                details.add("Alarmes Exatos (SCHEDULE_EXACT_ALARM): OK")
            }

            // 4. AccessibilityService (preservando os demais serviços já ativos!)
            if (includeAccessibility) {
                val accComp = "$pkg/${PlantaoAccessibilityService::class.java.name}"
                val existingRaw = execShellOutput("settings get secure enabled_accessibility_services")
                    .getOrDefault("")
                    .trim()
                    .takeUnless { it.equals("null", ignoreCase = true) }
                    .orEmpty()

                val existingList = existingRaw
                    .split(':')
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .toMutableList()

                if (existingList.none { it == accComp }) {
                    existingList.add(accComp)
                }
                val merged = existingList.joinToString(":")
                val putCode = execShellExitCode("settings put secure enabled_accessibility_services '$merged'")
                val enableCode = execShellExitCode("settings put secure accessibility_enabled 1")
                if (putCode == 0 && enableCode == 0) {
                    okCount++
                    details.add("Acessibilidade (preservando serviços existentes): OK")
                } else {
                    details.add("Acessibilidade: falhou (códigos $putCode/$enableCode)")
                }
            }

            ShizukuCommandBatchResult(
                success = okCount > 0,
                summary = if (okCount > 0) "Permissões aplicadas via Shizuku ($okCount etapas OK)." else "Nenhuma permissão pôde ser aplicada.",
                details = details
            )
        }

    // ===== 2. IMORTALIDADE EM SEGUNDO PLANO (PLANTÃOALERTA + WHATSAPP) =====

    suspend fun shieldBatteryAndBackground(): ShizukuCommandBatchResult =
        withContext(Dispatchers.IO) {
            if (!isReady()) {
                return@withContext ShizukuCommandBatchResult(
                    success = false,
                    summary = "Shizuku não está ativo/autorizado."
                )
            }

            val targets = buildList {
                add(context.packageName to "PlantãoAlerta")
                if (isPackageInstalled("com.whatsapp")) add("com.whatsapp" to "WhatsApp")
                if (isPackageInstalled("com.whatsapp.w4b")) add("com.whatsapp.w4b" to "WhatsApp Business")
            }

            val details = mutableListOf<String>()
            var shieldedApps = 0

            for ((pkg, label) in targets) {
                val c1 = execShellExitCode("dumpsys deviceidle whitelist +$pkg")
                val c2 = execShellExitCode("am set-standby-bucket $pkg active")
                val c3 = execShellExitCode("appops set $pkg RUN_ANY_IN_BACKGROUND allow")
                if (c1 == 0 || c2 == 0 || c3 == 0) {
                    shieldedApps++
                    details.add("$label: Doze=${okTag(c1)}, Bucket=${okTag(c2)}, Background=${okTag(c3)}")
                } else {
                    details.add("$label: falhou ao blindar")
                }
            }

            ShizukuCommandBatchResult(
                success = shieldedApps > 0,
                summary = "Blindagem Anti-Kill aplicada em $shieldedApps de ${targets.size} app(s).",
                details = details
            )
        }

    // ===== 3. DESBLOQUEIO POR PIN EM NÍVEL DE SISTEMA (COORDENADAS DINÂMICAS) =====

    /**
     * Desbloqueia o aparelho via Shizuku usando dimensões reais da tela (DisplayMetrics/WindowMetrics).
     * NUNCA registra o PIN em logs.
     */
    suspend fun unlockScreenWithPin(rawPin: String): Boolean = withContext(Dispatchers.IO) {
        if (!isReady()) return@withContext false
        val safePin = rawPin.filter { it.isDigit() }
        if (safePin.length !in 4..16) return@withContext false

        val (width, height) = getScreenDimensions()
        val centerX = (width / 2).coerceAtLeast(100)
        val startY = (height * 0.85f).toInt().coerceAtLeast(300)
        val endY = (height * 0.25f).toInt().coerceAtLeast(100)

        // 1. Acorda a tela (KEYCODE_WAKEUP = 224)
        val wakeCode = execShellExitCode("input keyevent 224", timeoutMillis = 2_000L)
        if (wakeCode != 0) return@withContext false
        delay(220L)

        // 2. Desliza proporcionalmente à tela real para abrir o teclado numérico
        execShellExitCode("input swipe $centerX $startY $centerX $endY 250", timeoutMillis = 2_000L)
        delay(380L)

        // 3. Digita o PIN (somente dígitos validados) e confirma (KEYCODE_ENTER = 66)
        val pinCode = execShellExitCode("input text $safePin", timeoutMillis = 2_500L)
        if (pinCode != 0) return@withContext false
        delay(160L)
        execShellExitCode("input keyevent 66", timeoutMillis = 2_000L)
        true
    }

    // ===== 4. ABERTURA DE TELA CHEIA E CHAT SEM BLOQUEIO BAL (ANDROID 14+) =====

    suspend fun launchAlertActivityAux(): Boolean {
        if (!isReady()) return false
        val comp = "${context.packageName}/${AlarmAlertActivity::class.java.name}"
        val code = execShellExitCode(
            "am start -n $comp --activity-new-task --activity-single-top --activity-clear-top",
            timeoutMillis = 2_500L
        )
        return code == 0
    }

    suspend fun launchPackageAux(targetPackage: String): Boolean {
        if (!isReady() || targetPackage.isBlank()) return false
        val safePkg = targetPackage.filter { it.isLetterOrDigit() || it == '.' || it == '_' }
        if (safePkg.isBlank()) return false
        val code = execShellExitCode(
            "monkey -p $safePkg -c android.intent.category.LAUNCHER 1",
            timeoutMillis = 2_500L
        )
        return code == 0
    }

    // ===== 5. INJEÇÃO RÁPIDA DE TEXTO (ASCII OU PASTE PARA ACENTOS/EMOJIS) =====

    /**
     * Injeta texto na caixa focada SEM clicar em enviar:
     * - ASCII simples: `input text` escapando espaços com `%s`.
     * - Acentos, caracteres especiais ou emojis: usa `input keyevent 279` (KEYCODE_PASTE)
     *   aproveitando o texto já copiado no Clipboard.
     */
    suspend fun injectReplyText(replyText: String): Boolean = withContext(Dispatchers.IO) {
        if (!isReady() || replyText.isBlank()) return@withContext false
        val isSafeSimpleAscii = SIMPLE_ASCII_REGEX.matches(replyText)
        val cmd = if (isSafeSimpleAscii) {
            val escaped = replyText.replace(" ", "%s")
            "input text $escaped"
        } else {
            // KEYCODE_PASTE (279): preserva acentos, símbolos e emojis do Clipboard integralmente
            "input keyevent 279"
        }
        execShellExitCode(cmd, timeoutMillis = 2_500L) == 0
    }

    // ===== 6. DIAGNÓSTICO E RECUPERAÇÃO DE NOTIFICAÇÕES VIA DUMPSYS =====

    suspend fun diagnoseNotificationListener(): ShizukuListenerDiagnostic = withContext(Dispatchers.IO) {
        if (!isReady()) {
            return@withContext ShizukuListenerDiagnostic(
                executed = false,
                isSystemBound = false,
                summary = "Shizuku inativo — conecte o Shizuku para inspecionar dumpsys notification."
            )
        }

        val pkg = context.packageName
        val serviceName = PlantaoNotificationListenerService::class.java.simpleName
        val outputResult = execShellOutput(
            "dumpsys notification | grep -i -E 'Notification listeners|$pkg|$serviceName' | head -n 30",
            timeoutMillis = 4_500L
        )

        outputResult.fold(
            onSuccess = { raw ->
                val hasPkg = raw.contains(pkg, ignoreCase = true)
                val looksBound = hasPkg && (
                    raw.contains(serviceName, ignoreCase = true) ||
                        raw.contains("ComponentInfo", ignoreCase = true) ||
                        raw.contains("enabled", ignoreCase = true)
                    )
                val summary = if (looksBound) {
                    "Serviço encontrado e registrado no NotificationManagerService do sistema."
                } else {
                    "Serviço NÃO localizado como ativo no dumpsys notification — recomenda-se reconectar."
                }
                ShizukuListenerDiagnostic(
                    executed = true,
                    isSystemBound = looksBound,
                    summary = summary,
                    snippet = raw.take(500).ifBlank { "(nenhuma entrada retornada para $pkg)" }
                )
            },
            onFailure = { err ->
                ShizukuListenerDiagnostic(
                    executed = false,
                    isSystemBound = false,
                    summary = "Falha ao executar dumpsys notification: ${err.message}"
                )
            }
        )
    }

    private suspend fun getOrBindService(): IShellUserService? = serviceBindMutex.withLock {
        val current = shellService
        if (current != null && runCatching { current.asBinder().pingBinder() }.getOrDefault(false)) {
            return@withLock current
        }

        val deferred = CompletableDeferred<IShellUserService?>()
        pendingConnection = deferred
        val bindRequested = runCatching {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
            true
        }.getOrDefault(false)

        if (!bindRequested) {
            pendingConnection = null
            return@withLock null
        }

        val bound = withTimeoutOrNull(2_500L) { deferred.await() }
        pendingConnection = null
        bound
    }

    private fun getScreenDimensions(): Pair<Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        val metrics: DisplayMetrics = context.resources.displayMetrics
        return metrics.widthPixels.coerceAtLeast(720) to metrics.heightPixels.coerceAtLeast(1280)
    }

    private fun isShizukuAppInstalled(): Boolean = isPackageInstalled(SHIZUKU_PACKAGE)

    private fun isPackageInstalled(pkg: String): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(pkg, 0)
            }
            true
        }.getOrDefault(false)
    }

    private fun okTag(exitCode: Int): String = if (exitCode == 0) "OK" else "ERRO($exitCode)"

    companion object {
        private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 7021
        private val SIMPLE_ASCII_REGEX = Regex("^[A-Za-z0-9 .,!?_-]{1,80}$")
    }
}
