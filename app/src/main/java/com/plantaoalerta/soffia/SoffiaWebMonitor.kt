package com.plantaoalerta.soffia

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.http.SslError
import android.os.Build
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.NotificationCompat
import com.plantaoalerta.PlantaoAlertaApp
import com.plantaoalerta.R
import com.plantaoalerta.data.local.db.SoffiaSeenHashEntity
import com.plantaoalerta.data.local.db.SoffiaShiftEntity
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.domain.model.ApprovalMethod
import com.plantaoalerta.service.AlarmForegroundService
import com.plantaoalerta.service.ExactAlarmScheduler
import com.plantaoalerta.ui.soffia.SoffiaConnectActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Motor de rastreamento em segundo plano da seção "Disponíveis" / "Available" da Soffia Web:
 * - Toda interação com a WebView headless ocorre estritamente na Main Thread (Dispatchers.Main.immediate).
 * - Protegido por Mutex + AtomicBoolean para impedir leituras simultâneas.
 * - Valida rede (NET_CAPABILITY_INTERNET + NET_CAPABILITY_VALIDATED) antes de carregar a página.
 * - Sobrevive a crash do processo de renderização via `onRenderProcessGone()` retornando `true`.
 * - Detecta quebra de layout/DOM bilíngue (PT/EN) após 3 ciclos consecutivos sem âncoras.
 * - Deduplica com hash normalizado persistente em Room + limpeza automática > 30 dias.
 */
@Singleton
class SoffiaWebMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: PlantaoRepository,
    private val shiftFilter: SoffiaShiftFilter,
    private val exactAlarmScheduler: ExactAlarmScheduler,
    private val json: Json
) {
    private val checkMutex = Mutex()
    private val isChecking = AtomicBoolean(false)
    private val pendingAutoSyncOnReturn = AtomicBoolean(false)

    private var headlessWebView: WebView? = null
    private var activeScrapeDeferred: CompletableDeferred<ScrapeOutcome>? = null
    private var consecutiveDomErrors: Int = 0

    private val _runtimeState = MutableStateFlow(SoffiaRuntimeState())
    val runtimeState: StateFlow<SoffiaRuntimeState> = _runtimeState.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    fun requestAutoSyncOnReturn() {
        pendingAutoSyncOnReturn.set(true)
    }

    fun consumeAutoSyncOnReturn(): Boolean = pendingAutoSyncOnReturn.getAndSet(false)

    private sealed class ScrapeOutcome {
        data class Completed(val payload: SoffiaScrapePayloadDto) : ScrapeOutcome()
        data class NetworkError(val reason: String) : ScrapeOutcome()
        data class RenderCrash(val reason: String) : ScrapeOutcome()
    }

    /**
     * Interface JS protegida no proguard-rules.pro para entrega assíncrona do JSON extraído da SPA.
     */
    inner class SoffiaJsBridge {
        @JavascriptInterface
        fun onScrapeResult(rawJson: String) {
            val parsed = runCatching {
                json.decodeFromString<SoffiaScrapePayloadDto>(rawJson)
            }.getOrElse {
                SoffiaScrapePayloadDto(status = "DOM_MISSING", domSnippet = rawJson.take(1500))
            }
            activeScrapeDeferred?.complete(ScrapeOutcome.Completed(parsed))
        }
    }

    fun isSyncInProgress(): Boolean = isChecking.get()

    /**
     * Executa um ciclo completo de verificação da Soffia Web.
     * Se já houver um ciclo rodando:
     * - Em chamada automática (`isManual = false`): ignora silenciosamente para não empilhar.
     * - Em chamada manual (`isManual = true`): aguarda o término via Mutex.
     */
    suspend fun runSyncCycle(isManual: Boolean): SoffiaSyncResult {
        if (!isManual && !isChecking.compareAndSet(false, true)) {
            return SoffiaSyncResult(
                status = _runtimeState.value.status,
                message = "Verificação já em andamento; ciclo duplicado ignorado."
            )
        }

        return checkMutex.withLock {
            isChecking.set(true)
            _isSyncing.value = true
            try {
                executeLockedSyncCycle(isManual)
            } finally {
                isChecking.set(false)
                _isSyncing.value = false
            }
        }
    }

    private suspend fun executeLockedSyncCycle(isManual: Boolean): SoffiaSyncResult {
        val settings = repository.getSettings()

        // Respeita pausa global e Horário de Silêncio em ciclos automáticos
        if (!isManual) {
            if (!settings.soffiaEnabled) {
                updateRuntimeStatus(SoffiaMonitorStatus.IDLE, "Monitoramento Soffia desativado")
                return SoffiaSyncResult(SoffiaMonitorStatus.IDLE, message = "Monitoramento Soffia desativado")
            }
            if (!settings.isMonitoringEnabled) {
                updateRuntimeStatus(SoffiaMonitorStatus.PAUSED_GLOBAL, "Monitoramento global pausado")
                return SoffiaSyncResult(SoffiaMonitorStatus.PAUSED_GLOBAL, message = "Monitoramento global pausado")
            }
            if (settings.isWithinQuietHours()) {
                updateRuntimeStatus(SoffiaMonitorStatus.PAUSED_QUIET_HOURS, "Dentro do Horário de Silêncio")
                return SoffiaSyncResult(SoffiaMonitorStatus.PAUSED_QUIET_HOURS, message = "Pausado (Horário de Silêncio)")
            }
        }

        // Valida conectividade estável ANTES de tocar na WebView (previne falso logout em deslocamento)
        if (!hasValidatedInternet()) {
            updateRuntimeStatus(
                SoffiaMonitorStatus.WAITING_NETWORK,
                "Sem internet validada (transição Wi-Fi/4G/5G) — cookies preservados"
            )
            return SoffiaSyncResult(
                status = SoffiaMonitorStatus.WAITING_NETWORK,
                message = "Aguardando rede estável (sem recarregar sessão)."
            )
        }

        updateRuntimeStatus(SoffiaMonitorStatus.CHECKING, "Carregando web.soffia.co...")

        val outcome = loadAndScrapeOnMainThread()
        return when (outcome) {
            is ScrapeOutcome.NetworkError -> {
                // Erro de rede transitório: mantém cookies e aguarda próximo ciclo sem loop de reload
                updateRuntimeStatus(SoffiaMonitorStatus.WAITING_NETWORK, outcome.reason)
                SoffiaSyncResult(
                    status = SoffiaMonitorStatus.WAITING_NETWORK,
                    message = "Aguardando rede (${outcome.reason}). Cookies preservados."
                )
            }

            is ScrapeOutcome.RenderCrash -> {
                updateRuntimeStatus(SoffiaMonitorStatus.WAITING_NETWORK, outcome.reason)
                SoffiaSyncResult(
                    status = SoffiaMonitorStatus.WAITING_NETWORK,
                    message = "Renderizador da WebView recuperado com segurança. Tente novamente."
                )
            }

            is ScrapeOutcome.Completed -> handleScrapePayload(outcome.payload, settings)
        }
    }

    private suspend fun handleScrapePayload(
        payload: SoffiaScrapePayloadDto,
        settings: AppSettings
    ): SoffiaSyncResult {
        val now = System.currentTimeMillis()
        val shortUrl = formatShortUrl(payload.url)
        _runtimeState.update {
            it.copy(
                lastUrl = payload.url,
                lastDomSnippet = payload.domSnippet.ifBlank { it.lastDomSnippet }
            )
        }

        // 1. Sessão expirada SÓ é confirmada se URL for /login ou existir <input type="password"> visível
        if (payload.status == "SESSION_EXPIRED") {
            consecutiveDomErrors = 0
            repository.updateSettings { it.copy(soffiaEnabled = false) }
            exactAlarmScheduler.cancelSoffiaSync()
            val detail = "URL: $shortUrl | Redirecionado para tela de login"
            updateRuntimeStatus(SoffiaMonitorStatus.SESSION_EXPIRED, detail)
            postSessionExpiredNotification()
            return SoffiaSyncResult(
                status = SoffiaMonitorStatus.SESSION_EXPIRED,
                sessionExpired = true,
                currentUrl = payload.url,
                message = "Sessão da Soffia expirou ($shortUrl). Faça login novamente."
            )
        }

        // 2. Logado fora de /login, mas âncora PT/EN não encontrada (NÃO marca como "Sessão expirada"!)
        if (payload.status == "DOM_MISSING" || !payload.anchorFound) {
            consecutiveDomErrors += 1
            val reason = buildString {
                append("URL: $shortUrl | Âncora 'Disponíveis/Available' não encontrada")
                if (payload.clickedMobileTab) append(" (aba mobile clicada)")
                if (payload.closedPopups > 0) append(" (${payload.closedPopups} modal fechado)")
            }
            updateRuntimeStatus(SoffiaMonitorStatus.DOM_ERROR, reason)
            if (consecutiveDomErrors >= DOM_ERROR_THRESHOLD) {
                postDomErrorNotification()
            }
            return SoffiaSyncResult(
                status = SoffiaMonitorStatus.DOM_ERROR,
                domError = true,
                currentUrl = payload.url,
                message = "Erro de leitura/DOM — $reason"
            )
        }

        // 3. Leitura bem-sucedida!
        consecutiveDomErrors = 0
        runCatching { CookieManager.getInstance().flush() }

        // Limpeza automática de hashes com mais de 30 dias
        repository.purgeOldSoffiaHashes(maxAgeDays = 30)

        val isSilentInitialSeed = settings.soffiaNeedsInitialSilentSeed && !settings.soffiaAlertOnFirstSync
        val activeEntities = mutableListOf<SoffiaShiftEntity>()
        val hashesToUpsert = mutableListOf<SoffiaSeenHashEntity>()
        val alertsToFire = mutableListOf<Pair<SoffiaExtractedCardDto, SoffiaFilterEvaluation>>()

        for (card in payload.cards) {
            val normalizedModality = shiftFilter.normalizeModality(card.modalidade)
            val normalizedCard = card.copy(
                modalidade = normalizedModality,
                turno = shiftFilter.normalizeShiftCode(card.turno, card.dataHora)
            )
            val hash = shiftFilter.computeNormalizedHash(normalizedCard)
            val eval = shiftFilter.evaluate(normalizedCard, settings)
            val existingHash = repository.findSoffiaSeenHash(hash)

            activeEntities.add(
                SoffiaShiftEntity(
                    normalizedHash = hash,
                    grupo = normalizedCard.grupo.ifBlank { "Soffia Web" },
                    local = normalizedCard.local.ifBlank { normalizedCard.grupo },
                    modalidade = normalizedModality,
                    colega = normalizedCard.colega,
                    dataHora = normalizedCard.dataHora,
                    turno = eval.normalizedShift,
                    rawSummary = formatFullShiftText(normalizedCard, eval.normalizedShift),
                    matchesUserFilter = eval.approved,
                    filterRejectReason = eval.rejectReason,
                    firstSeenMillis = existingHash?.firstSeenMillis ?: now,
                    lastSyncedMillis = now
                )
            )

            hashesToUpsert.add(
                SoffiaSeenHashEntity(
                    normalizedHash = hash,
                    firstSeenMillis = existingHash?.firstSeenMillis ?: now,
                    lastSeenMillis = now
                )
            )

            if (existingHash == null && eval.approved && !isSilentInitialSeed) {
                alertsToFire.add(normalizedCard to eval)
            }
        }

        repository.replaceSoffiaActiveShifts(activeEntities)
        repository.recordSoffiaSeenHashes(hashesToUpsert)

        val updatedSettings = repository.updateSettings { current ->
            current.copy(
                soffiaLastSyncMillis = now,
                soffiaNeedsInitialSilentSeed = false
            )
        }

        for ((card, eval) in alertsToFire) {
            val modalityLabel = if (card.modalidade == "TROCA") "Troca" else "Cessão"
            val fullText = formatFullShiftText(card, eval.normalizedShift)
            val alertPayload = repository.recordApprovedAlert(
                notificationKey = "soffia_${shiftFilter.computeNormalizedHash(card).take(16)}",
                packageName = "co.soffia.web",
                appName = "Soffia Web",
                groupTitle = card.grupo.ifBlank { card.local.ifBlank { "Soffia Web" } },
                senderName = card.colega.ifBlank { "Soffia Web" },
                originalMessage = fullText,
                detectedShift = eval.normalizedShift,
                detectedCategory = "${eval.detectedCategory} • $modalityLabel",
                approvalMethod = ApprovalMethod.SOFFIA_WEB,
                approvalDetail = "Soffia Web ($modalityLabel) • ${card.local} • ${card.dataHora}",
                aiModelUsed = "Soffia Web (Filtro Estruturado)",
                isTest = false,
                isSoffiaOrigin = true,
                soffiaModality = card.modalidade
            )
            AlarmForegroundService.enqueueAlert(context, alertPayload)
        }

        val technicalDetail = if (activeEntities.isEmpty()) {
            "URL: $shortUrl | Âncora encontrada, 0 plantões listados"
        } else {
            "URL: $shortUrl | ${activeEntities.size} plantão(ões) sincronizado(s)"
        }

        val syncSummary = buildString {
            if (activeEntities.isEmpty()) {
                append("Conectado (0 plantões)")
            } else {
                append("${activeEntities.size} plantão(ões) sincronizado(s)")
            }
            if (isSilentInitialSeed) {
                append(" • cache inicial salvo")
            } else if (alertsToFire.isNotEmpty()) {
                append(" • ${alertsToFire.size} novo(s) alerta(s)")
            }
        }

        _runtimeState.update {
            it.copy(
                status = SoffiaMonitorStatus.CONNECTED,
                lastSyncMillis = now,
                lastLoginMillis = updatedSettings.soffiaLastLoginMillis,
                activeShiftsCount = activeEntities.size,
                consecutiveDomErrors = 0,
                lastUrl = payload.url,
                lastStatusDetail = technicalDetail
            )
        }

        return SoffiaSyncResult(
            status = SoffiaMonitorStatus.CONNECTED,
            syncedCount = activeEntities.size,
            newAlertsCount = alertsToFire.size,
            currentUrl = payload.url,
            message = syncSummary
        )
    }

    private fun formatShortUrl(rawUrl: String): String {
        val cleaned = rawUrl
            .removePrefix("https://")
            .removePrefix("http://")
            .trim()
        return cleaned.ifBlank { "web.soffia.co" }.take(64)
    }

    /**
     * Executa carregamento e extração estritamente na Main Thread para respeitar a arquitetura do WebView.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun loadAndScrapeOnMainThread(): ScrapeOutcome =
        withContext(Dispatchers.Main.immediate) {
            val deferred = CompletableDeferred<ScrapeOutcome>()
            activeScrapeDeferred = deferred

            val wv = ensureHeadlessWebViewOnMainThread()
            val scrapeScript = SoffiaJsScripts.buildScrapeAvailableShiftsScript(JS_BRIDGE_NAME)

            wv.webViewClient = object : WebViewClient() {
                private var scriptInjectedForLoad = false

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (deferred.isCompleted || scriptInjectedForLoad) return
                    scriptInjectedForLoad = true
                    view?.evaluateJavascript(scrapeScript, null)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        val desc = error?.description?.toString() ?: "Erro de rede"
                        deferred.complete(ScrapeOutcome.NetworkError(desc))
                    }
                }

                override fun onReceivedHttpError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    errorResponse: WebResourceResponse?
                ) {
                    if (request?.isForMainFrame == true) {
                        val code = errorResponse?.statusCode ?: 0
                        if (code >= 500 || code == 0) {
                            deferred.complete(ScrapeOutcome.NetworkError("HTTP $code na Soffia Web"))
                        }
                    }
                }

                override fun onReceivedSslError(
                    view: WebView?,
                    handler: SslErrorHandler?,
                    error: SslError?
                ) {
                    handler?.cancel()
                    deferred.complete(ScrapeOutcome.NetworkError("Erro SSL transitório"))
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    // Sobrevivência a crash do processo de renderização: descarta instância morta sem fechar o app
                    destroyHeadlessWebViewOnMainThread()
                    deferred.complete(ScrapeOutcome.RenderCrash("Renderizador WebView encerrado pelo sistema"))
                    return true
                }
            }

            wv.loadUrl(SoffiaJsScripts.SOFFIA_BASE_URL)

            val result = withTimeoutOrNull(TOTAL_CYCLE_TIMEOUT_MS) {
                deferred.await()
            } ?: ScrapeOutcome.NetworkError("Timeout ao aguardar resposta da Soffia Web")

            activeScrapeDeferred = null
            // Para carregamento pendente para economizar CPU/bateria entre ciclos
            runCatching { headlessWebView?.stopLoading() }
            result
        }

    @SuppressLint("SetJavaScriptEnabled")
    private fun ensureHeadlessWebViewOnMainThread(): WebView {
        headlessWebView?.let { return it }

        val wv = WebView(context).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                cacheMode = WebSettings.LOAD_DEFAULT
                userAgentString = SoffiaJsScripts.FIXED_USER_AGENT
                blockNetworkImage = true // Economia de dados e RAM na WebView headless
            }

            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)

            addJavascriptInterface(SoffiaJsBridge(), JS_BRIDGE_NAME)

            // Simula viewport desktop/tablet (1280x2000) para renderizar o painel lateral "Disponíveis (N)"
            val widthSpec = View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(2000, View.MeasureSpec.EXACTLY)
            measure(widthSpec, heightSpec)
            layout(0, 0, 1280, 2000)
        }

        headlessWebView = wv
        return wv
    }

    private fun destroyHeadlessWebViewOnMainThread() {
        runCatching {
            headlessWebView?.apply {
                stopLoading()
                removeJavascriptInterface(JS_BRIDGE_NAME)
                destroy()
            }
        }
        headlessWebView = null
    }

    fun markLoginCompletedNow(timestampMillis: Long) {
        consecutiveDomErrors = 0
        _runtimeState.update {
            it.copy(
                status = SoffiaMonitorStatus.CONNECTED,
                lastLoginMillis = timestampMillis,
                consecutiveDomErrors = 0,
                lastStatusDetail = "Login realizado — sincronizando..."
            )
        }
    }

    fun copyLastDomSnippetToClipboard(): Boolean {
        val snippet = _runtimeState.value.lastDomSnippet
        if (snippet.isBlank()) return false
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        clipboard.setPrimaryClip(ClipData.newPlainText("DOM Soffia Web", snippet))
        return true
    }

    private fun hasValidatedInternet(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun postSessionExpiredNotification() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val loginIntent = Intent(context, SoffiaConnectActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_SESSION_EXPIRED,
            loginIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, PlantaoAlertaApp.CHANNEL_SOFFIA_SESSION)
            .setSmallIcon(R.drawable.ic_notification_bell)
            .setContentTitle("Sessão da Soffia expirou — toque para renovar")
            .setContentText("O monitoramento automático da Soffia foi pausado até o novo login.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        runCatching { nm.notify(NOTIFICATION_ID_SESSION_EXPIRED, notification) }
    }

    private fun postDomErrorNotification() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notification = NotificationCompat.Builder(context, PlantaoAlertaApp.CHANNEL_SOFFIA_SESSION)
            .setSmallIcon(R.drawable.ic_notification_bell)
            .setContentTitle("Soffia Web: Erro de leitura/DOM")
            .setContentText("A seção Disponíveis não foi encontrada em 3 ciclos seguidos. Abra Ajustes > Soffia Web para copiar o DOM.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        runCatching { nm.notify(NOTIFICATION_ID_DOM_ERROR, notification) }
    }

    private fun updateRuntimeStatus(status: SoffiaMonitorStatus, detail: String) {
        _runtimeState.update {
            it.copy(
                status = status,
                consecutiveDomErrors = consecutiveDomErrors,
                lastStatusDetail = detail
            )
        }
    }

    private fun formatFullShiftText(card: SoffiaExtractedCardDto, shiftCode: String): String {
        val modalityLabel = if (card.modalidade == "TROCA") "TROCA" else "CESSÃO"
        return buildString {
            append("[$modalityLabel] ${card.grupo}")
            if (card.local.isNotBlank() && !card.local.equals(card.grupo, ignoreCase = true)) {
                append("\nLocal: ${card.local}")
            }
            if (card.colega.isNotBlank()) {
                append("\nColega: ${card.colega}")
            }
            if (card.dataHora.isNotBlank()) {
                append("\nData/Hora: ${card.dataHora}")
            }
            append("\nTurno: $shiftCode")
        }
    }

    companion object {
        private const val JS_BRIDGE_NAME = "SoffiaBridge"
        private const val TOTAL_CYCLE_TIMEOUT_MS = 18_000L
        private const val DOM_ERROR_THRESHOLD = 3
        private const val NOTIFICATION_ID_SESSION_EXPIRED = 9201
        private const val NOTIFICATION_ID_DOM_ERROR = 9202
    }
}
