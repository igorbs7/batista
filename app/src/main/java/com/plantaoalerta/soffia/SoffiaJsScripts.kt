package com.plantaoalerta.soffia

import org.json.JSONObject

/**
 * Centraliza todos os seletores CSS, âncoras bilíngues (PT/EN) e scripts JavaScript
 * usados pela WebView de login e pela WebView headless da Soffia Web (`https://web.soffia.co`).
 *
 * === PONTOS DE MANUTENÇÃO DOS SELETORES (CASO O HTML DA SOFFIA MUDE) ===
 * 1. `LOGIN_EMAIL_SELECTORS` e `LOGIN_PASSWORD_SELECTORS`: inputs da tela `/login`.
 * 2. `MODAL_CONTAINER_SELECTORS` e `MODAL_CLOSE_TEXTS`: fechamento automático de pop-ups.
 * 3. `AVAILABLE_ANCHOR_TEXTS` e `EMPTY_ANCHOR_TEXTS`: âncoras PT/EN do painel "Disponíveis".
 * 4. `CARD_CANDIDATE_SELECTORS` e regexes de `extractShiftCard` no script de leitura.
 */
object SoffiaJsScripts {

    const val SOFFIA_BASE_URL = "https://web.soffia.co"

    /**
     * User-Agent fixo (Desktop/Tablet Chrome moderno) compartilhado entre Login e Headless
     * para evitar invalidação de sessão por troca de UA e renderizar o painel lateral "Disponíveis".
     */
    const val FIXED_USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    // ===== 1. SELETORES CONFIGURÁVEIS (PONTO ÚNICO DE AJUSTE) =====
    const val LOGIN_EMAIL_SELECTORS =
        "input[type='email'], input[name*='email' i], input[name*='user' i], input[id*='email' i], input[autocomplete='username'], input[placeholder*='e-mail' i], input[placeholder*='email' i]"

    const val LOGIN_PASSWORD_SELECTORS =
        "input[type='password'], input[name*='pass' i], input[name*='senha' i], input[id*='pass' i], input[autocomplete='current-password']"

    const val MODAL_CONTAINER_SELECTORS =
        "[role='dialog'], [aria-modal='true'], .modal, .MuiDialog-root, .ant-modal-wrap, .swal2-container, [class*='modal' i], [class*='popup' i], [class*='dialog' i]"

    const val CARD_CANDIDATE_SELECTORS =
        "[data-testid*='shift' i], [data-testid*='available' i], [class*='card' i], [class*='shift' i], [class*='plantao' i], [class*='item' i], article, li"

    /**
     * Gera script seguro de pré-preenchimento de e-mail e senha para SPAs (React/Vue/Angular):
     * - Escapa valores com JSONObject.quote() (à prova de aspas, barras e caracteres especiais).
     * - Aplica valor via setter nativo do HTMLInputElement.prototype e dispara eventos `input` e `change`.
     * - NUNCA toca no hCaptcha nem clica automaticamente no botão "Entrar".
     */
    fun buildLoginAutofillScript(email: String, password: String): String {
        val quotedEmail = JSONObject.quote(email)
        val quotedPassword = JSONObject.quote(password)
        val emailSel = JSONObject.quote(LOGIN_EMAIL_SELECTORS)
        val passSel = JSONObject.quote(LOGIN_PASSWORD_SELECTORS)

        return """
            (function() {
              try {
                var emailVal = $quotedEmail;
                var passVal = $quotedPassword;
                var nativeSetter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;

                function fillReactInput(el, val) {
                  if (!el || !val) return false;
                  if (el.value === val) return true;
                  el.focus();
                  nativeSetter.call(el, val);
                  el.dispatchEvent(new Event('input', { bubbles: true }));
                  el.dispatchEvent(new Event('change', { bubbles: true }));
                  el.dispatchEvent(new Event('blur', { bubbles: true }));
                  return true;
                }

                var attempts = 0;
                function tryFill() {
                  attempts++;
                  var emailInput = document.querySelector($emailSel);
                  var passInput = document.querySelector($passSel);
                  var filledEmail = fillReactInput(emailInput, emailVal);
                  var filledPass = fillReactInput(passInput, passVal);
                  if ((filledEmail && filledPass) || attempts >= 12) {
                    return;
                  }
                  setTimeout(tryFill, 350);
                }
                tryFill();
              } catch (e) {}
            })();
        """.trimIndent()
    }

    /**
     * Refresh suave via navegação interna da SPA (sem chamar webView.reload()),
     * preservando tokens em memória e disparando atualização da lista "Escalas" / "Schedules".
     */
    fun buildSoftRefreshScript(): String {
        return """
            (function() {
              try {
                function norm(s) {
                  return (s || '').normalize('NFD').replace(/[\u0300-\u036f]/g, '').replace(/\s+/g, ' ').trim().toLowerCase();
                }
                var clickables = Array.prototype.slice.call(document.querySelectorAll('a, button, [role="tab"], [role="menuitem"], nav li'));
                for (var i = 0; i < clickables.length; i++) {
                  var el = clickables[i];
                  var rect = el.getBoundingClientRect();
                  if (rect.width <= 4 || rect.height <= 4) continue;
                  var t = norm(el.innerText || el.getAttribute('aria-label') || el.getAttribute('title') || '');
                  if (t === 'escalas' || t === 'schedules' || t === 'atualizar' || t === 'refresh') {
                    el.click();
                    return 'SOFT_CLICKED:' + t;
                  }
                }
                return 'DOM_LIVE';
              } catch (e) {
                return 'ERR';
              }
            })();
        """.trimIndent()
    }

    /**
     * Script assíncrono completo para a WebView compartilhada:
     * 1. Detecta sessão expirada (`/login` ou `<input type="password">` visível).
     * 2. Fecha automaticamente pop-ups/modais promocionais (role="dialog", botões Fechar/Close/Entendi/Pular/Ok/×, tecla Escape).
     * 3. Em layout compacto mobile, clica na aba/botão "Disponíveis" / "Available" se o painel ainda não estiver aberto.
     * 4. Usa MutationObserver + polling a cada 500ms (timeout ~8s) aguardando âncoras PT/EN e renderização da SPA.
     * 5. Extrai os cards estruturados (grupo, local, modalidade TROCA/CESSAO, colega, dataHora, turno) e recorta trecho do DOM para diagnóstico.
     */
    fun buildScrapeAvailableShiftsScript(bridgeName: String = "SoffiaBridge"): String {
        val passSel = JSONObject.quote(LOGIN_PASSWORD_SELECTORS)
        val modalSel = JSONObject.quote(MODAL_CONTAINER_SELECTORS)
        val cardSel = JSONObject.quote(CARD_CANDIDATE_SELECTORS)

        return """
            (function() {
              // Limpa eventual execução pendente anterior para permitir nova leitura limpa na mesma instância
              if (window.__plantaoSoffiaCancelPrev) {
                try { window.__plantaoSoffiaCancelPrev(); } catch (e) {}
              }
              window.__plantaoSoffiaRunning = true;

              var POLL_MS = 500;
              var TIMEOUT_MS = 8000;
              var startTime = Date.now();
              var closedPopupsTotal = 0;
              var clickedMobileTab = false;
              var finished = false;
              var observer = null;
              var timerId = null;

              window.__plantaoSoffiaCancelPrev = function() {
                finished = true;
                window.__plantaoSoffiaRunning = false;
                try { if (observer) observer.disconnect(); } catch (e) {}
                try { if (timerId) clearTimeout(timerId); } catch (e) {}
              };

              function norm(str) {
                return (str || '')
                  .normalize('NFD')
                  .replace(/[\u0300-\u036f]/g, '')
                  .replace(/\s+/g, ' ')
                  .trim()
                  .toLowerCase();
              }

              function isVisible(el) {
                if (!el) return false;
                var style = window.getComputedStyle(el);
                if (!style || style.display === 'none' || style.visibility === 'hidden' || parseFloat(style.opacity || '1') === 0) {
                  return false;
                }
                var rect = el.getBoundingClientRect();
                return rect.width > 4 && rect.height > 4;
              }

              function finish(payload) {
                if (finished) return;
                finished = true;
                window.__plantaoSoffiaRunning = false;
                try { if (observer) observer.disconnect(); } catch (e) {}
                try { if (timerId) clearTimeout(timerId); } catch (e) {}
                try {
                  if (window.$bridgeName && window.$bridgeName.onScrapeResult) {
                    window.$bridgeName.onScrapeResult(JSON.stringify(payload));
                  }
                } catch (e) {}
              }

              function isLoginPage() {
                var href = (window.location.href || '').toLowerCase();
                var pathname = '';
                try { pathname = (window.location.pathname || '').toLowerCase(); } catch (e) {}
                // Só considera sessão expirada se URL for explicitamente /login OU houver <input type="password"> no DOM
                if (pathname.indexOf('/login') !== -1 || href.indexOf('/login') !== -1) {
                  return true;
                }
                var passEl = document.querySelector('input[type="password"]');
                if (passEl && isVisible(passEl)) {
                  return true;
                }
                return false;
              }

              function dismissPopups() {
                var closedNow = 0;
                var closeKeywords = ['fechar', 'close', 'entendi', 'pular', 'ok', 'agora nao', 'dispensar', 'skip', 'got it'];
                var modals = Array.prototype.slice.call(document.querySelectorAll($modalSel));
                modals.forEach(function(modal) {
                  if (!isVisible(modal)) return;
                  // Evita fechar o painel principal de plantões caso use classe genérica
                  var mText = norm(modal.innerText || '');
                  if (mText.indexOf('disponiveis') !== -1 && mText.length > 500) return;

                  var btns = Array.prototype.slice.call(modal.querySelectorAll('button, [role="button"], a'));
                  for (var i = 0; i < btns.length; i++) {
                    var btn = btns[i];
                    if (!isVisible(btn)) continue;
                    var label = norm(btn.innerText || btn.getAttribute('aria-label') || btn.getAttribute('title') || '');
                    var rawTxt = (btn.innerText || '').trim();
                    var isCloseSymbol = rawTxt === '×' || rawTxt === '✕' || rawTxt === 'X' || rawTxt === 'x';
                    var matchesWord = closeKeywords.some(function(k) { return label === k || label.indexOf(k) !== -1; });
                    if (isCloseSymbol || matchesWord) {
                      try { btn.click(); closedNow++; break; } catch (e) {}
                    }
                  }
                });

                if (modals.some(isVisible) && closedNow === 0) {
                  try {
                    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', keyCode: 27, bubbles: true }));
                  } catch (e) {}
                }
                closedPopupsTotal += closedNow;
              }

              function findAvailableAnchorElement() {
                var candidates = Array.prototype.slice.call(document.querySelectorAll('h1, h2, h3, h4, h5, span, div, p, button, a, [role="tab"]'));
                for (var i = 0; i < candidates.length; i++) {
                  var el = candidates[i];
                  if (!isVisible(el)) continue;
                  var txt = (el.innerText || '').trim();
                  if (txt.length === 0 || txt.length > 60) continue;
                  var n = norm(txt);
                  if (/^(disponiveis|available)(\s*\(\d+\))?$/.test(n) ||
                      n.indexOf('disponiveis (') === 0 ||
                      n.indexOf('available (') === 0) {
                    return el;
                  }
                }
                return null;
              }

              function hasEmptyIndicator() {
                var bodyNorm = norm(document.body ? document.body.innerText : '');
                return bodyNorm.indexOf('nao existem mais itens') !== -1 ||
                       bodyNorm.indexOf('there are no more items') !== -1 ||
                       bodyNorm.indexOf('nenhum plantao disponivel') !== -1 ||
                       bodyNorm.indexOf('no available shifts') !== -1;
              }

              function tryOpenMobileAvailableTab() {
                if (clickedMobileTab) return;
                var clickables = Array.prototype.slice.call(document.querySelectorAll('button, a, [role="tab"], [role="menuitem"]'));
                for (var i = 0; i < clickables.length; i++) {
                  var el = clickables[i];
                  if (!isVisible(el)) continue;
                  var n = norm(el.innerText || el.getAttribute('aria-label') || '');
                  if (/^(disponiveis|available)(\s*\(\d+\))?$/.test(n)) {
                    var selected = el.getAttribute('aria-selected') === 'true';
                    if (!selected) {
                      try { el.click(); clickedMobileTab = true; } catch (e) {}
                    }
                    break;
                  }
                }
              }

              function findAvailableContainer(anchorEl) {
                if (!anchorEl) return document.body;
                var cur = anchorEl.parentElement;
                for (var depth = 0; depth < 6 && cur; depth++) {
                  var textLen = (cur.innerText || '').trim().length;
                  var childCount = cur.querySelectorAll('div, article, li').length;
                  if (childCount >= 3 && textLen >= 25) {
                    // Evita subir até o <body> inteiro se houver um container de coluna/painel específico
                    if (cur.tagName !== 'BODY' && cur.tagName !== 'HTML') {
                      if (cur.getBoundingClientRect().height >= 160) {
                        return cur;
                      }
                    }
                  }
                  cur = cur.parentElement;
                }
                return document.body;
              }

              function extractTurnoCode(text) {
                var parenMatch = text.match(/\((TSN|SN|MT|REFOR[CÇ]O|24H|12H|6H|M|T|N)\)/i);
                if (parenMatch) return parenMatch[1].toUpperCase().replace('REFORCO', 'REFORÇO');
                var timeAndShift = text.match(/\d{1,2}h\d{2}\s*[-–]\s*\d{1,2}h\d{2}\s*\(?([A-Za-z0-9Çç]+)\)?/i);
                if (timeAndShift) return timeAndShift[1].toUpperCase();
                var wordMatch = text.match(/\b(TSN|SN|MT|REFOR[CÇ]O|24H|12H|6H)\b/i);
                if (wordMatch) return wordMatch[1].toUpperCase().replace('REFORCO', 'REFORÇO');
                return 'Plantão';
              }

              function detectModalidade(el, rawText) {
                var n = norm(rawText);
                if (/\b(troca|swap|trade)\b/.test(n) || rawText.indexOf('⇄') !== -1 || rawText.indexOf('⇆') !== -1) {
                  return 'TROCA';
                }
                // Checa atributos aria-label / title / classes de badges dentro do card
                var badges = el.querySelectorAll('[class*="badge" i], [class*="chip" i], [class*="tag" i], svg, span');
                for (var i = 0; i < badges.length; i++) {
                  var b = badges[i];
                  var meta = norm((b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('title') || '') + ' ' + (b.className || ''));
                  if (meta.indexOf('swap') !== -1 || meta.indexOf('troca') !== -1 || meta.indexOf('trade') !== -1) {
                    return 'TROCA';
                  }
                }
                return 'CESSAO';
              }

              function parseCardElement(el) {
                var raw = (el.innerText || '').trim();
                if (!raw || raw.length < 18 || raw.length > 900) return null;

                // Um card real de plantão na Soffia contém data/hora (YYYY-MM-DD, DD/MM ou faixa 19h00 - 07h00)
                var dateIsoMatch = raw.match(/\d{4}-\d{2}-\d{2}(?:\s+\d{2}:\d{2}(?::\d{2})?)?/);
                var dateBrMatch = raw.match(/\d{2}\/\d{2}(?:\/\d{2,4})?(?:\s+\d{2}:\d{2})?/);
                var timeRangeMatch = raw.match(/\d{1,2}h\d{2}\s*[-–]\s*\d{1,2}h\d{2}(?:\s*\([^)]+\))?/i);

                if (!dateIsoMatch && !dateBrMatch && !timeRangeMatch) return null;

                var lines = raw.split(/\n+/).map(function(l) { return l.trim(); }).filter(function(l) {
                  if (!l) return false;
                  var nl = norm(l);
                  return nl !== 'troca' && nl !== 'swap' && nl !== 'trade' && nl !== 'cessao' &&
                         nl !== 'disponivel' && nl !== 'available' && nl !== 'aceitar' && nl !== 'ver detalhes';
                });

                if (lines.length < 2) return null;

                var dataHora = (dateIsoMatch ? dateIsoMatch[0] : (dateBrMatch ? dateBrMatch[0] : (timeRangeMatch ? timeRangeMatch[0] : '')));
                var turno = extractTurnoCode(timeRangeMatch ? timeRangeMatch[0] : raw);
                var modalidade = detectModalidade(el, raw);

                // Heurística estruturada para os campos típicos do card da Soffia:
                // Linha 1: Grupo/Escala (ex: "CLINICOS - HORIZONTE IGC", "FLEX - HORIZONTE IGC")
                // Linha 2: Local/Unidade (ex: "UPA HORIZONTE")
                // Nome do colega: linha com nome próprio (sem dígitos de data/horário)
                var nonDateLines = lines.filter(function(l) {
                  return !/\d{4}-\d{2}-\d{2}/.test(l) && !/\d{1,2}h\d{2}\s*[-–]\s*\d{1,2}h\d{2}/i.test(l);
                });

                var grupo = nonDateLines[0] || lines[0] || 'Soffia Web';
                var local = nonDateLines.length >= 2 ? nonDateLines[1] : '';
                var colega = '';

                if (nonDateLines.length >= 3) {
                  colega = nonDateLines[2];
                } else if (nonDateLines.length === 2) {
                  // Se a 2ª linha parece nome de pessoa (contém minúsculas e espaços) em vez de UPA/Hospital
                  var second = nonDateLines[1];
                  if (/[a-z]/.test(second) && !/\b(upa|hospital|hosp|ps|ubs|clinica|unidade)\b/i.test(second)) {
                    colega = second;
                    local = grupo;
                  }
                }

                // Se timeRange existir e não estiver em dataHora, anexa para exibição completa
                var fullDataHora = dataHora;
                if (timeRangeMatch && fullDataHora.indexOf(timeRangeMatch[0]) === -1) {
                  fullDataHora = (fullDataHora ? fullDataHora + ' • ' : '') + timeRangeMatch[0];
                }

                return {
                  grupo: grupo.substring(0, 140),
                  local: (local || grupo).substring(0, 120),
                  modalidade: modalidade,
                  colega: colega.substring(0, 120),
                  dataHora: fullDataHora.substring(0, 100),
                  turno: turno,
                  rawText: raw.substring(0, 500)
                };
              }

              function extractCards(container) {
                var nodes = Array.prototype.slice.call(container.querySelectorAll($cardSel));
                // Filtra para pegar os nós mais internos (folhas de card) evitando wrappers pais duplicados
                var matchedNodes = [];
                for (var i = 0; i < nodes.length; i++) {
                  var n = nodes[i];
                  if (!isVisible(n)) continue;
                  var parsed = parseCardElement(n);
                  if (parsed) {
                    matchedNodes.push({ el: n, card: parsed });
                  }
                }

                var leafItems = matchedNodes.filter(function(item) {
                  return !matchedNodes.some(function(other) {
                    return other.el !== item.el && item.el.contains(other.el);
                  });
                });

                var seenKeys = {};
                var uniqueCards = [];
                leafItems.forEach(function(item) {
                  var c = item.card;
                  var key = norm(c.grupo) + '|' + norm(c.dataHora) + '|' + norm(c.colega) + '|' + c.modalidade;
                  if (!seenKeys[key]) {
                    seenKeys[key] = true;
                    uniqueCards.push(c);
                  }
                });
                return uniqueCards;
              }

              function buildDomSnippet(container) {
                try {
                  var html = (container && container.outerHTML) ? container.outerHTML : (document.body ? document.body.innerHTML : '');
                  return html.replace(/\s+/g, ' ').substring(0, 6000);
                } catch (e) {
                  return '';
                }
              }

              function evaluateTick() {
                if (finished) return;

                if (isLoginPage()) {
                  finish({
                    status: 'SESSION_EXPIRED',
                    url: window.location.href || '',
                    anchorFound: false,
                    clickedMobileTab: clickedMobileTab,
                    closedPopups: closedPopupsTotal,
                    cards: [],
                    domSnippet: buildDomSnippet(document.body)
                  });
                  return;
                }

                dismissPopups();

                var anchorEl = findAvailableAnchorElement();
                if (!anchorEl) {
                  tryOpenMobileAvailableTab();
                }

                var emptyFound = hasEmptyIndicator();
                var anchorFound = !!anchorEl || emptyFound;
                var container = findAvailableContainer(anchorEl);
                var cards = anchorFound ? extractCards(container) : [];
                var elapsed = Date.now() - startTime;

                // Conclui assim que temos âncora + (cards renderizados OU indicador de lista vazia OU >= 2.5s após âncora)
                if (anchorFound && (cards.length > 0 || emptyFound || elapsed >= 3500)) {
                  finish({
                    status: 'OK',
                    url: window.location.href || '',
                    anchorFound: true,
                    clickedMobileTab: clickedMobileTab,
                    closedPopups: closedPopupsTotal,
                    cards: cards,
                    domSnippet: buildDomSnippet(container)
                  });
                  return;
                }

                if (elapsed >= TIMEOUT_MS) {
                  finish({
                    status: anchorFound ? 'OK' : 'DOM_MISSING',
                    url: window.location.href || '',
                    anchorFound: anchorFound,
                    clickedMobileTab: clickedMobileTab,
                    closedPopups: closedPopupsTotal,
                    cards: cards,
                    domSnippet: buildDomSnippet(anchorFound ? container : document.body)
                  });
                  return;
                }

                timerId = setTimeout(evaluateTick, POLL_MS);
              }

              try {
                observer = new MutationObserver(function() {
                  if (!finished && (Date.now() - startTime) >= 400) {
                    dismissPopups();
                  }
                });
                if (document.body) {
                  observer.observe(document.body, { childList: true, subtree: true });
                }
              } catch (e) {}

              evaluateTick();
            })();
        """.trimIndent()
    }
}
