package com.plantaoalerta.soffia

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.plantaoalerta.domain.model.AppSettings
import com.plantaoalerta.domain.model.SoffiaOpenTarget
import com.plantaoalerta.ui.soffia.SoffiaConnectActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class InstalledLaunchableApp(
    val packageName: String,
    val label: String,
    val isAutoDetectedSoffia: Boolean = false
)

/**
 * Gerencia a detecção automática do aplicativo nativo da Soffia, listagem pesquisável
 * dos apps instaláveis (via `<queries>` MAIN/LAUNCHER sem exigir QUERY_ALL_PACKAGES)
 * e abertura com fallback automático para a WebView interna (`SoffiaConnectActivity`).
 */
@Singleton
class SoffiaAppLauncher @Inject constructor(
    @ApplicationContext private val context: Context
) {
    fun listLaunchableApps(): List<InstalledLaunchableApp> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        val myPkg = context.packageName
        return resolveInfos
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == myPkg) return@mapNotNull null
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
                val isSoffia = pkg.contains("soffia", ignoreCase = true) ||
                    label.contains("soffia", ignoreCase = true)
                InstalledLaunchableApp(
                    packageName = pkg,
                    label = label,
                    isAutoDetectedSoffia = isSoffia
                )
            }
            .distinctBy { it.packageName }
            .sortedWith(
                compareByDescending<InstalledLaunchableApp> { it.isAutoDetectedSoffia }
                    .thenBy { it.label.lowercase() }
            )
    }

    /**
     * Resolve qual app nativo da Soffia deve ser aberto:
     * 1) Pacote selecionado manualmente pelo usuário (se ainda instalado).
     * 2) Detecção automática procurando "soffia" no packageName ou no rótulo do app.
     */
    fun resolveNativeSoffiaApp(settings: AppSettings): InstalledLaunchableApp? {
        val apps = listLaunchableApps()
        val manualPkg = settings.soffiaManualAppPackage.trim()
        if (manualPkg.isNotBlank()) {
            apps.firstOrNull { it.packageName == manualPkg }?.let { return it }
        }
        return apps.firstOrNull { it.isAutoDetectedSoffia }
    }

    /**
     * Abre o destino configurado para um plantão da Soffia:
     * - Prioriza o app nativo da Soffia (se `NATIVE_APP_PREFERRED` e encontrado).
     * - Faz fallback automático para a WebView interna (`SoffiaConnectActivity`) caso não esteja instalado
     *   ou caso o usuário prefira abrir sempre na WebView interna.
     */
    fun openSoffia(
        callerContext: Context,
        settings: AppSettings,
        forceInternalWebView: Boolean = false
    ): Boolean {
        if (!forceInternalWebView && settings.soffiaOpenTarget == SoffiaOpenTarget.NATIVE_APP_PREFERRED) {
            val nativeApp = resolveNativeSoffiaApp(settings)
            if (nativeApp != null) {
                val launchIntent = callerContext.packageManager
                    .getLaunchIntentForPackage(nativeApp.packageName)
                    ?.apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                if (launchIntent != null) {
                    val launched = runCatching {
                        callerContext.startActivity(launchIntent)
                        true
                    }.getOrDefault(false)
                    if (launched) return true
                }
            }
        }

        // Fallback automático (ou preferência explícita): abre a WebView interna da Soffia
        val webViewIntent = Intent(callerContext, SoffiaConnectActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return runCatching {
            callerContext.startActivity(webViewIntent)
            true
        }.getOrDefault(false)
    }
}
