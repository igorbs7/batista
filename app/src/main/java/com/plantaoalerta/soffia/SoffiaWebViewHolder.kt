package com.plantaoalerta.soffia

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Mantém UMA ÚNICA instância persistente de WebView para toda a integração da Soffia Web
 * (tanto para a tela visível "Conectar Soffia" quanto para o monitoramento em segundo plano).
 *
 * Por que isso resolve a perda imediata de sessão:
 * - Usa MutableContextWrapper(applicationContext): ao abrir "Conectar Soffia", troca o
 *   baseContext para a Activity atual (teclado, hCaptcha, diálogos e <select> funcionam 100%).
 * - Ao fechar "Conectar Soffia", NUNCA chama destroy() — apenas removeView() e restaura o
 *   baseContext para applicationContext, mantendo cookies, localStorage, sessionStorage e
 *   tokens em memória da SPA completamente vivos!
 * - Alterna `blockNetworkImage` dinamicamente: `false` na tela visível (obrigatório para hCaptcha)
 *   e `true` em segundo plano (economia de dados e bateria).
 * - Força viewport 1280x1920 em background para evitar colapso 0x0 e manter o painel "Disponíveis".
 */
@Singleton
class SoffiaWebViewHolder @Inject constructor(
    @ApplicationContext private val appContext: Context
) {
    private val contextWrapper = MutableContextWrapper(appContext)
    private var webView: WebView? = null
    private var bridgeRegistered = false
    private val attachedToUi = AtomicBoolean(false)

    fun isAttachedToUi(): Boolean = attachedToUi.get()

    fun peekWebView(): WebView? = webView

    /**
     * Deve ser chamado estritamente na Main Thread.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun getOrCreateWebView(jsBridge: Any? = null, bridgeName: String? = null): WebView {
        val existing = webView
        if (existing != null) {
            if (jsBridge != null && bridgeName != null && !bridgeRegistered) {
                existing.addJavascriptInterface(jsBridge, bridgeName)
                bridgeRegistered = true
            }
            return existing
        }

        val created = WebView(contextWrapper).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                cacheMode = WebSettings.LOAD_DEFAULT
                userAgentString = SoffiaJsScripts.FIXED_USER_AGENT
                // Começa com imagens liberadas; detachFromActivity ativa blockNetworkImage = true em background
                blockNetworkImage = false
            }

            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)

            if (jsBridge != null && bridgeName != null) {
                addJavascriptInterface(jsBridge, bridgeName)
                bridgeRegistered = true
            }
        }

        webView = created
        return created
    }

    /**
     * Anexa a WebView única à tela visível "Conectar Soffia" (Main Thread).
     */
    fun attachToActivity(
        activity: Activity,
        jsBridge: Any? = null,
        bridgeName: String? = null
    ): WebView {
        contextWrapper.baseContext = activity
        val wv = getOrCreateWebView(jsBridge, bridgeName)

        // Remove de qualquer container anterior antes de reanexar
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        // Obrigatório na tela visível para que hCaptcha e interface renderizem imagens normalmente
        wv.settings.blockNetworkImage = false
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = true
        wv.settings.setSupportZoom(true)
        wv.settings.builtInZoomControls = true
        wv.settings.displayZoomControls = false

        wv.onResume()
        attachedToUi.set(true)

        if (wv.url.isNullOrBlank() || wv.url == "about:blank") {
            wv.loadUrl(SoffiaJsScripts.SOFFIA_BASE_URL)
        }
        return wv
    }

    /**
     * Desencaixa a WebView da UI sem destruí-la, restaura applicationContext (zero memory leak)
     * e ativa modo econômico em segundo plano (blockNetworkImage = true + viewport 1280x1920).
     */
    fun detachFromActivity() {
        runCatching { CookieManager.getInstance().flush() }
        val wv = webView
        if (wv != null) {
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.settings.blockNetworkImage = true
            ensureBackgroundViewportLocked(wv)
        }
        contextWrapper.baseContext = appContext
        attachedToUi.set(false)
    }

    /**
     * Força viewport desktop/tablet (1280x1920) quando desencaixada da UI, evitando que o Chromium
     * colapse para 0x0, esconda a barra lateral "Disponíveis" ou suspenda a execução JS.
     */
    fun ensureBackgroundViewport(): WebView? {
        val wv = webView ?: return null
        if (!attachedToUi.get()) {
            wv.settings.blockNetworkImage = true
            ensureBackgroundViewportLocked(wv)
        }
        return wv
    }

    private fun ensureBackgroundViewportLocked(wv: WebView) {
        val widthSpec = View.MeasureSpec.makeMeasureSpec(BG_VIEWPORT_WIDTH, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(BG_VIEWPORT_HEIGHT, View.MeasureSpec.EXACTLY)
        wv.measure(widthSpec, heightSpec)
        wv.layout(0, 0, BG_VIEWPORT_WIDTH, BG_VIEWPORT_HEIGHT)
        wv.onResume()
    }

    /**
     * Recuperação segura em `onRenderProcessGone`: descarta a instância morta sem encerrar o app.
     */
    fun handleRenderProcessGone() {
        val dead = webView
        webView = null
        bridgeRegistered = false
        attachedToUi.set(false)
        contextWrapper.baseContext = appContext
        runCatching {
            (dead?.parent as? ViewGroup)?.removeView(dead)
            dead?.stopLoading()
            dead?.destroy()
        }
    }

    /**
     * Reset completo de sessão acionado manualmente em Configurações ("Desconectar / Resetar Sessão"):
     * limpa cookies, WebStorage, sessionStorage/localStorage via JS e recarrega web.soffia.co do zero.
     */
    fun resetSessionOnMainThread(jsBridge: Any? = null, bridgeName: String? = null) {
        val wv = getOrCreateWebView(jsBridge, bridgeName)
        runCatching {
            wv.evaluateJavascript(
                "(function(){try{sessionStorage.clear();localStorage.clear();}catch(e){}})();",
                null
            )
        }
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching {
            wv.clearCache(true)
            wv.clearHistory()
        }
        wv.loadUrl(SoffiaJsScripts.SOFFIA_BASE_URL)
    }

    companion object {
        private const val BG_VIEWPORT_WIDTH = 1280
        private const val BG_VIEWPORT_HEIGHT = 1920
    }
}
