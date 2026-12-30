package com.plantaoalerta.service

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

/**
 * Serviço de Acessibilidade com 2 funções estritamente controladas por consentimento:
 * 1) Pré-preenchimento sincronizado da mensagem padrão (ex: "Eu") na caixa de texto do chat
 *    SEM clicar em enviar — aguardando TYPE_WINDOW_STATE_CHANGED / TYPE_WINDOW_CONTENT_CHANGED
 *    com retry controlado de até 2,5 segundos.
 * 2) Desbloqueio automático opt-in por PIN no teclado numérico do com.android.systemui,
 *    com fallback silencioso caso o fabricante bloqueie acessibilidade na tela de bloqueio.
 */
@AndroidEntryPoint
class PlantaoAccessibilityService : AccessibilityService() {

    @Inject
    lateinit var bridge: AccessibilityBridge

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var prefillRetryJob: Job? = null
    private val isTypingPin = AtomicBoolean(false)

    override fun onServiceConnected() {
        super.onServiceConnected()
        bridge.setServiceConnected(true)
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        bridge.setServiceConnected(false)
        bridge.clearPinUnlock()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        bridge.setServiceConnected(false)
        bridge.clearPinUnlock()
        serviceScope.cancel()
    }

    override fun onInterrupt() {
        prefillRetryJob?.cancel()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()

        // 1. Fluxo opt-in de desbloqueio automático via PIN na tela de bloqueio (SystemUI)
        if (bridge.hasPendingPinUnlock() &&
            (pkg == "com.android.systemui" || pkg.contains("keyguard", ignoreCase = true))
        ) {
            tryPerformAutoPinUnlock()
            return
        }

        // 2. Fluxo de pré-preenchimento sincronizado no app de mensagens alvo
        val prefillReq = bridge.peekValidPrefill() ?: return
        if (pkg == prefillReq.targetPackage || pkg.isBlank()) {
            attemptPrefillOrScheduleRetry(prefillReq)
        }
    }

    private fun attemptPrefillOrScheduleRetry(request: PendingPrefillRequest) {
        if (tryInjectTextIntoChatInput(request.targetPackage, request.messageText)) {
            prefillRetryJob?.cancel()
            bridge.clearPrefill()
            return
        }

        // Retry controlado até completar os 2,5 segundos enquanto o chat termina de renderizar
        if (prefillRetryJob?.isActive == true) return
        prefillRetryJob = serviceScope.launch {
            while (true) {
                val activeReq = bridge.peekValidPrefill() ?: break
                if (tryInjectTextIntoChatInput(activeReq.targetPackage, activeReq.messageText)) {
                    bridge.clearPrefill()
                    break
                }
                delay(200L)
            }
        }
    }

    /**
     * Localiza a caixa de digitação real do chat (ignorando barras de busca) e injeta o texto
     * usando ACTION_SET_TEXT, sem jamais acionar o botão Enviar.
     */
    private fun tryInjectTextIntoChatInput(targetPackage: String, messageText: String): Boolean {
        val candidateRoots = buildList {
            rootInActiveWindow?.let { add(it) }
            windows?.mapNotNull { it.root }?.forEach { root ->
                if (root.packageName?.toString() == targetPackage) {
                    add(root)
                }
            }
        }

        for (root in candidateRoots) {
            val inputNode = findChatInputNode(root, targetPackage)
            if (inputNode != null) {
                val focused = inputNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                if (!focused) {
                    inputNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }

                val args = Bundle().apply {
                    putCharSequence(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                        messageText
                    )
                }
                val injected = inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (injected) {
                    return true
                }
            }
        }
        return false
    }

    private fun findChatInputNode(
        root: AccessibilityNodeInfo,
        targetPackage: String
    ): AccessibilityNodeInfo? {
        // IDs conhecidos e estáveis dos campos de mensagem do WhatsApp / WhatsApp Business
        val knownViewIds = listOf(
            "$targetPackage:id/entry",
            "com.whatsapp:id/entry",
            "com.whatsapp.w4b:id/entry"
        )
        for (viewId in knownViewIds) {
            val nodes = root.findAccessibilityNodeInfosByViewId(viewId)
            val valid = nodes.firstOrNull { it.isEditable && it.isVisibleToUser && it.isEnabled }
            if (valid != null) return valid
        }

        // Busca genérica segura por EditText editável do chat (Telegram, Signal e outros apps)
        return findEditableNodeRecursive(root)
    }

    private fun findEditableNodeRecursive(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null

        val viewId = node.viewIdResourceName.orEmpty().lowercase()
        val hintOrDesc = "${node.hintText?.toString().orEmpty()} ${node.contentDescription?.toString().orEmpty()}".lowercase()
        val isSearchBox = viewId.contains("search") ||
            hintOrDesc.contains("pesquisar") ||
            hintOrDesc.contains("buscar") ||
            hintOrDesc.contains("search")

        if (node.isEditable && node.isVisibleToUser && node.isEnabled && !isSearchBox) {
            val className = node.className?.toString().orEmpty()
            if (className.contains("EditText", ignoreCase = true) ||
                viewId.contains("entry") ||
                viewId.contains("input") ||
                viewId.contains("message") ||
                viewId.contains("compose")
            ) {
                return node
            }
        }

        for (i in 0 until node.childCount) {
            val found = findEditableNodeRecursive(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    /**
     * Detecta o teclado numérico do Keyguard (com.android.systemui), simula os toques nos dígitos
     * do PIN cadastrado e aciona o botão Confirmar/OK.
     * Caso o fabricante bloqueie acessibilidade na tela de bloqueio, falha silenciosamente para
     * desbloqueio manual sem travar o fluxo.
     */
    private fun tryPerformAutoPinUnlock() {
        if (!isTypingPin.compareAndSet(false, true)) return

        serviceScope.launch {
            try {
                // Pequena pausa para o teclado PIN concluir animação de entrada
                delay(180L)
                val keyguardRoot = findKeyguardRoot()
                if (keyguardRoot == null) {
                    // Fabricante bloqueou acesso ao Keyguard — fallback silencioso para desbloqueio manual
                    return@launch
                }

                // Confirma que pelo menos o dígito '0' existe antes de consumir os dígitos do PIN
                if (findPinDigitNode(keyguardRoot, '0') == null) {
                    return@launch
                }

                val pinDigits = bridge.consumeValidPinDigits() ?: return@launch
                try {
                    for (digit in pinDigits) {
                        val rootNow = findKeyguardRoot() ?: break
                        val digitNode = findPinDigitNode(rootNow, digit) ?: break
                        digitNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        delay(110L)
                    }

                    // Pressiona botão Confirmar / OK / Enter se o aparelho não auto-confirmar o PIN
                    delay(120L)
                    val rootConfirm = findKeyguardRoot()
                    if (rootConfirm != null) {
                        findPinConfirmNode(rootConfirm)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                } finally {
                    // Limpa imediatamente os dígitos da memória RAM
                    pinDigits.fill('\u0000')
                }
            } catch (_: Exception) {
                // Fallback silencioso para desbloqueio manual
            } finally {
                isTypingPin.set(false)
            }
        }
    }

    private fun findKeyguardRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active?.packageName?.toString() == "com.android.systemui") return active
        return windows?.firstOrNull {
            it.root?.packageName?.toString() == "com.android.systemui"
        }?.root
    }

    private fun findPinDigitNode(root: AccessibilityNodeInfo, digit: Char): AccessibilityNodeInfo? {
        val idCandidates = listOf(
            "com.android.systemui:id/key$digit",
            "com.android.systemui:id/pin_key_$digit",
            "com.android.systemui:id/digit_$digit"
        )
        for (id in idCandidates) {
            val found = root.findAccessibilityNodeInfosByViewId(id)
                .firstOrNull { it.isClickable && it.isVisibleToUser }
            if (found != null) return found
        }

        val byText = root.findAccessibilityNodeInfosByText(digit.toString())
            .firstOrNull { node ->
                node.isClickable &&
                    node.isVisibleToUser &&
                    (node.text?.toString()?.trim() == digit.toString() ||
                        node.contentDescription?.toString()?.trim() == digit.toString())
            }
        if (byText != null) return byText

        return findClickableByDescOrTextRecursive(root) { text, desc ->
            text == digit.toString() || desc == digit.toString()
        }
    }

    private fun findPinConfirmNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val idCandidates = listOf(
            "com.android.systemui:id/key_enter",
            "com.android.systemui:id/key_ok",
            "com.android.systemui:id/confirm_button"
        )
        for (id in idCandidates) {
            val found = root.findAccessibilityNodeInfosByViewId(id)
                .firstOrNull { it.isClickable && it.isVisibleToUser }
            if (found != null) return found
        }

        val confirmWords = setOf("ok", "enter", "confirmar", "concluido", "concluído", "avancar", "avançar", "desbloquear")
        return findClickableByDescOrTextRecursive(root) { text, desc ->
            text.lowercase() in confirmWords || desc.lowercase() in confirmWords
        }
    }

    private fun findClickableByDescOrTextRecursive(
        node: AccessibilityNodeInfo?,
        predicate: (text: String, desc: String) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (node.isClickable && node.isVisibleToUser && predicate(text, desc)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val childMatch = findClickableByDescOrTextRecursive(node.getChild(i), predicate)
            if (childMatch != null) return childMatch
        }
        return null
    }
}
