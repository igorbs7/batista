package com.plantaoalerta.ui.soffia

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Tela dedicada "Conectar Soffia" com WebView persistente em https://web.soffia.co:
 * - Mantém cookies persistidos em disco (`CookieManager.flush()` pós-login, `onPause`, `onDestroy`).
 * - Usa o mesmo `FIXED_USER_AGENT` da WebView headless para evitar invalidação de sessão.
 * - Quando o preenchimento rápido (opt-in) está ativado, preenche apenas e-mail/senha via
 *   `JSONObject.quote()` + setter nativo + eventos `input`/`change`, deixando o hCaptcha e o
 *   clique em "Entrar" integralmente para o usuário.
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
                                IconButton(onClick = { finishAndSyncIfLoggedIn() }) {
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
                                TextButton(onClick = { finishAndSyncIfLoggedIn() }) {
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

                        // key(recreateKey) força a criação de uma nova WebView limpa caso onRenderProcessGone ocorra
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

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(ctx: android.content.Context): WebView {
        return WebView(ctx).apply {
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
                    val safeUrl = url.orEmpty().lowercase()
                    val isLoginUrl = safeUrl.contains("/login") || safeUrl.contains("/signin") || safeUrl.contains("/auth")

                    if (isLoginUrl) {
                        sawLoginPage = true
                        injectOptionalLoginAutofill(view)
                    } else if (safeUrl.contains("soffia.co")) {
                        // Cookies persistidos imediatamente ao sair de /login para área autenticada
                        runCatching { CookieManager.getInstance().flush() }
                        if (sawLoginPage && !loginRecorded) {
                            loginRecorded = true
                            recordSuccessfulLogin()
                        }
                    }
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
                "Sessão da Soffia salva! Toque em Concluir para sincronizar os plantões.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun finishAndSyncIfLoggedIn() {
        runCatching { CookieManager.getInstance().flush() }
        // Dispara sincronização em segundo plano logo após sair da tela de login
        CoroutineScope(Dispatchers.IO).launch {
            val settings = repository.getSettings()
            if (settings.soffiaEnabled || loginRecorded) {
                soffiaWebMonitor.runSyncCycle(isManual = true)
            }
        }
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
