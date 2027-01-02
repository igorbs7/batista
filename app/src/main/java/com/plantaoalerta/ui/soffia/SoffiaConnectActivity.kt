package com.plantaoalerta.ui.soffia

import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.plantaoalerta.data.local.prefs.SecurePreferencesManager
import com.plantaoalerta.data.repository.PlantaoRepository
import com.plantaoalerta.service.ExactAlarmScheduler
import com.plantaoalerta.soffia.SoffiaJsScripts
import com.plantaoalerta.soffia.SoffiaWebMonitor
import com.plantaoalerta.soffia.SoffiaWebViewHolder
import com.plantaoalerta.ui.theme.PlantaoAlertaTheme
import com.plantaoalerta.ui.theme.PlantaoColors
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Tela dedicada "Conectar Soffia" que ANEXA a instância ÚNICA persistente de `SoffiaWebViewHolder`:
 * - Atualiza o `MutableContextWrapper.baseContext` para esta Activity ao abrir (teclado, hCaptcha e <select>).
 * - Ativa `blockNetworkImage = false` enquanto visível.
 * - No `onDispose` / `onDestroy` / `✓ Concluir`: NUNCA chama `webView.destroy()`! Apenas desencaixa
 *   (`removeView`), restaura `applicationContext` e ativa `blockNetworkImage = true` + viewport 1280x1920,
 *   mantendo cookies, localStorage, sessionStorage e tokens da SPA 100% vivos para leitura direta!
 */
@AndroidEntryPoint
class SoffiaConnectActivity : ComponentActivity() {

    @Inject
    lateinit var webViewHolder: SoffiaWebViewHolder

    @Inject
    lateinit var repository: PlantaoRepository

    @Inject
    lateinit var securePrefs: SecurePreferencesManager

    @Inject
    lateinit var soffiaWebMonitor: SoffiaWebMonitor

    @Inject
    lateinit var exactAlarmScheduler: ExactAlarmScheduler

    private var loadingProgress by mutableIntStateOf(0)
    private var sawLoginPage by mutableStateOf(false)
    private var loginRecorded by mutableStateOf(false)
    private var recreateKey by mutableIntStateOf(0)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            PlantaoAlertaTheme {
                // Desencaixa sem destruir ao sair da composição (preserva sessão e evita vazamento da Activity)
                DisposableEffect(Unit) {
                    onDispose {
                        webViewHolder.detachFromActivity()
                    }
                }

                Scaffold(
                    containerColor = PlantaoColors.BackgroundDark,
                    topBar = {
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = PlantaoColors.SurfaceCard),
                            navigationIcon = {
                                IconButton(onClick = { finishAndDirectSync() }) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = "Voltar",
                                        tint = Color.White
                                    )
                                }
                            },
                            title = {
                                Column {
                                    Text(
                                        text = "Conectar Soffia",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp
                                    )
                                    Text(
                                        text = "web.soffia.co",
                                        color = PlantaoColors.TextSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                            },
                            actions = {
                                IconButton(onClick = { webViewHolder.peekWebView()?.reload() }) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = "Recarregar", tint = Color.White)
                                }
                                TextButton(onClick = { finishAndDirectSync() }) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, tint = PlantaoColors.GreenBorder)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Concluir", color = PlantaoColors.GreenBorder, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        )
                    }
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    ) {
                        if (loadingProgress in 1..99) {
                            LinearProgressIndicator(
                                progress = { loadingProgress / 100f },
                                modifier = Modifier.fillMaxWidth(),
                                color = PlantaoColors.PurpleAccent,
                                trackColor = PlantaoColors.SurfaceElevated
                            )
                        }

                        // Container 100% altura abaixo da TopAppBar (sem verticalScroll)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            key(recreateKey) {
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { ctx ->
                                        val container = FrameLayout(ctx).apply {
                                            layoutParams = ViewGroup.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT
                                            )
                                        }
                                        val sharedWebView = attachConfiguredSharedWebView()
                                        container.addView(
                                            sharedWebView,
                                            FrameLayout.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT
                                            )
                                        )
                                        container
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun attachConfiguredSharedWebView(): WebView {
        val wv = webViewHolder.attachToActivity(
            activity = this,
            jsBridge = soffiaWebMonitor.jsBridge,
            bridgeName = SoffiaWebMonitor.JS_BRIDGE_NAME
        )

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                loadingProgress = newProgress
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                handleNavigationUrl(view, url)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                handleNavigationUrl(view, url)
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                webViewHolder.handleRenderProcessGone()
                recreateKey += 1
                Toast.makeText(
                    this@SoffiaConnectActivity,
                    "WebView reiniciada automaticamente após falta de memória.",
                    Toast.LENGTH_SHORT
                ).show()
                return true
            }
        }

        // Caso a WebView já estivesse parada em /login, dispara autofill opcional imediatamente
        handleNavigationUrl(wv, wv.url)
        return wv
    }

    private fun handleNavigationUrl(view: WebView?, url: String?) {
        val safeUrl = url.orEmpty().lowercase()
        val isLoginUrl = safeUrl.contains("/login")

        if (isLoginUrl) {
            sawLoginPage = true
            injectOptionalLoginAutofill(view)
        } else if (safeUrl.contains("soffia.co")) {
            runCatching { CookieManager.getInstance().flush() }
            if (sawLoginPage && !loginRecorded) {
                loginRecorded = true
                recordSuccessfulLogin(url.orEmpty())
            }
        }
    }

    private fun injectOptionalLoginAutofill(webView: WebView?) {
        if (webView == null) return
        lifecycleScope.launch {
            val settings = repository.getSettings()
            if (settings.soffiaQuickLoginEnabled && securePrefs.hasSoffiaCredentials()) {
                val script = SoffiaJsScripts.buildLoginAutofillScript(
                    email = securePrefs.getSoffiaEmail(),
                    password = securePrefs.getSoffiaPassword()
                )
                webView.evaluateJavascript(script, null)
            }
        }
    }

    private fun recordSuccessfulLogin(currentUrl: String) {
        val now = System.currentTimeMillis()
        lifecycleScope.launch {
            val updated = repository.updateSettings { current ->
                current.copy(
                    soffiaLastLoginMillis = now,
                    soffiaNeedsInitialSilentSeed = true
                )
            }
            soffiaWebMonitor.markLoginCompletedNow(now, currentUrl)
            if (updated.soffiaEnabled) {
                exactAlarmScheduler.scheduleNextSoffiaSync(updated.soffiaCheckIntervalMinutes)
            }
            Toast.makeText(
                this@SoffiaConnectActivity,
                "Login detectado! Toque em ✓ Concluir para sincronizar agora.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun finishAndDirectSync() {
        val currentUrl = webViewHolder.peekWebView()?.url.orEmpty()
        runCatching { CookieManager.getInstance().flush() }

        val looksLoggedIn = currentUrl.contains("soffia.co", ignoreCase = true) &&
            !currentUrl.contains("/login", ignoreCase = true)
        if (looksLoggedIn && !loginRecorded) {
            loginRecorded = true
            val now = System.currentTimeMillis()
            soffiaWebMonitor.markLoginCompletedNow(now, currentUrl)
            lifecycleScope.launch {
                repository.updateSettings { current ->
                    current.copy(
                        soffiaLastLoginMillis = now,
                        soffiaNeedsInitialSilentSeed = true
                    )
                }
            }
        }

        // Desencaixa SEM destruir a WebView (mantém sessionStorage/localStorage/tokens vivos)
        webViewHolder.detachFromActivity()

        // Dispara leitura direta na mesma instância ao voltar para a aba Soffia / Ajustes
        soffiaWebMonitor.requestDirectSyncOnReturn()
        setResult(RESULT_OK)
        finish()
    }

    override fun onPause() {
        runCatching { CookieManager.getInstance().flush() }
        super.onPause()
    }

    override fun onDestroy() {
        // NUNCA chama webView.destroy() — apenas desencaixa e restaura applicationContext
        webViewHolder.detachFromActivity()
        super.onDestroy()
    }
}
