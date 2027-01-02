package com.plantaoalerta.ui.soffia

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import com.plantaoalerta.ui.theme.PlantaoAlertaTheme
import com.plantaoalerta.ui.theme.PlantaoColors
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Tela dedicada "Conectar Soffia" com WebView persistente em https://web.soffia.co:
 * - Usa ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT) dentro de Box(Modifier.weight(1f).fillMaxWidth())
 *   para impedir o colapso de altura (~40dp) em layouts SPA pós-login com height: 100% / 100vh.
 * - Mantém cookies persistidos em disco (`CookieManager.flush()` pós-login, Concluir, onPause, onDestroy)
 *   e o mesmo FIXED_USER_AGENT da WebView headless, sem jamais limpar cache/cookies.
 * - Ao tocar em "✓ Concluir", faz flush dos cookies e agenda sincronização automática imediata na aba Soffia.
 */
@AndroidEntryPoint
class SoffiaConnectActivity : ComponentActivity() {

    @Inject
    lateinit var repository: PlantaoRepository

    @Inject
    lateinit var securePrefs: SecurePreferencesManager

    @Inject
    lateinit var soffiaWebMonitor: SoffiaWebMonitor

    @Inject
    lateinit var exactAlarmScheduler: ExactAlarmScheduler

    private var webViewRef: WebView? = null
    private var loadingProgress by mutableIntStateOf(0)
    private var sawLoginPage by mutableStateOf(false)
    private var loginRecorded by mutableStateOf(false)
    private var recreateKey by mutableIntStateOf(0)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            PlantaoAlertaTheme {
                Scaffold(
                    containerColor = PlantaoColors.BackgroundDark,
                    topBar = {
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = PlantaoColors.SurfaceCard),
                            navigationIcon = {
                                IconButton(onClick = { finishAndTriggerSync() }) {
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
                                IconButton(onClick = { webViewRef?.reload() }) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = "Recarregar", tint = Color.White)
                                }
                                TextButton(onClick = { finishAndTriggerSync() }) {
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

                        // Ocupa 100% do espaço restante abaixo da TopAppBar (nunca dentro de verticalScroll)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            key(recreateKey) {
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { ctx -> createConfiguredWebView(ctx).also { webViewRef = it } }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(ctx: android.content.Context): WebView {
        return WebView(ctx).apply {
            // Obrigatório para impedir colapso de altura (~40dp) em SPAs com height: 100% / 100vh
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                useWideViewPort = true
                loadWithOverviewMode = false
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                cacheMode = WebSettings.LOAD_DEFAULT
                userAgentString = SoffiaJsScripts.FIXED_USER_AGENT
            }

            val cookieManager = CookieManager.getInstance()
            cookieManager.setAcceptCookie(true)
            cookieManager.setAcceptThirdPartyCookies(this, true)

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    loadingProgress = newProgress
                }
            }

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    handleNavigationUrl(view, url)
                }

                // Captura transições client-side da SPA (history.pushState) pós-login
                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                    super.doUpdateVisitedHistory(view, url, isReload)
                    handleNavigationUrl(view, url)
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?
                ): Boolean {
                    runCatching {
                        view?.stopLoading()
                        view?.destroy()
                    }
                    webViewRef = null
                    recreateKey += 1
                    Toast.makeText(
                        this@SoffiaConnectActivity,
                        "WebView reiniciada automaticamente após falta de memória.",
                        Toast.LENGTH_SHORT
                    ).show()
                    return true
                }
            }

            loadUrl(SoffiaJsScripts.SOFFIA_BASE_URL)
        }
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
                recordSuccessfulLogin()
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

    private fun recordSuccessfulLogin() {
        val now = System.currentTimeMillis()
        lifecycleScope.launch {
            val updated = repository.updateSettings { current ->
                current.copy(
                    soffiaLastLoginMillis = now,
                    soffiaNeedsInitialSilentSeed = true
                )
            }
            soffiaWebMonitor.markLoginCompletedNow(now)
            if (updated.soffiaEnabled) {
                exactAlarmScheduler.scheduleNextSoffiaSync(updated.soffiaCheckIntervalMinutes)
            }
            Toast.makeText(
                this@SoffiaConnectActivity,
                "Login detectado! Toque em ✓ Concluir para sincronizar agora.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun finishAndTriggerSync() {
        // 1. Garante persistência dos cookies de sessão em disco antes de fechar
        runCatching { CookieManager.getInstance().flush() }

        val currentUrl = webViewRef?.url.orEmpty().lowercase()
        val looksLoggedIn = currentUrl.contains("soffia.co") && !currentUrl.contains("/login")
        if (looksLoggedIn && !loginRecorded) {
            loginRecorded = true
            val now = System.currentTimeMillis()
            soffiaWebMonitor.markLoginCompletedNow(now)
            lifecycleScope.launch {
                repository.updateSettings { current ->
                    current.copy(
                        soffiaLastLoginMillis = now,
                        soffiaNeedsInitialSilentSeed = true
                    )
                }
            }
        }

        // 2. Sinaliza para a aba Soffia (ou Ajustes) disparar "Testar & Sincronizar" automaticamente ao retornar
        soffiaWebMonitor.requestAutoSyncOnReturn()
        setResult(RESULT_OK)
        finish()
    }

    override fun onPause() {
        runCatching { CookieManager.getInstance().flush() }
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { CookieManager.getInstance().flush() }
        runCatching {
            webViewRef?.stopLoading()
            webViewRef?.destroy()
        }
        webViewRef = null
        super.onDestroy()
    }
}
