package com.example.automation

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.model.AutomationStep
import com.example.model.Country2Fa
import com.example.model.SavedAccountRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume
import kotlin.random.Random

class WebViewAutomationEngine(
    private val tempMailClient: TempMailClient
) {
    @Volatile
    private var webView: WebView? = null

    @Volatile
    private var isPageLoading = false

    @Volatile
    private var currentLoadedUrl = ""

    @Volatile
    private var isStopped = true

    private data class CycleContext(
        var email: String = "",
        var token: String = "",
        var emailGeneratedInCycle: Boolean = false,
        var emailDeleted: Boolean = false,
        var password: String = "",
        var country: Country2Fa = Country2Fa.BD,
        var dobYear: Int = 1999,
        var dobMonth: Int = 6,
        var dobDay: Int = 15,
        var username: String = "",
        var displayName: String = "",
        var museOtpCode: String = "",
        var preMuseMailIds: Set<String> = emptySet(),
        var phone2fa: String = "",
        var phone2faNational: String = "",
        var isStandaloneDobPage: Boolean = false,
        var passwordHideResets: Int = 0
    )

    private class AccessDeniedResetException(reason: String) : RuntimeException("ACCESS_DENIED_RESET:$reason")
    private class PasswordHideResetException(num: Int) : RuntimeException("PASSWORD_HIDE_RESET:$num")

    companion object {
        private const val MAX_STEP_RETRIES = 2
        private const val MAX_PASSWORD_HIDE_RESETS = 3
        private const val POLL_ELEMENT_MS = 15_000L
        private const val LONG_POLL_MS = 20_000L
        private const val MAIL_POLL_MS = 30_000L
        private const val CODE_TIMEOUT_MS = 120_000L
        private const val PASSWORD_HIDE_WAIT_MS = 3600L

        private val FIRST_NAMES = listOf(
            "Liam", "Noah", "Ethan", "Mason", "Logan", "Lucas", "Oliver", "Elijah",
            "Caleb", "Owen", "Julian", "Daniel", "Nathan", "Henry", "Leo", "Jack",
            "Maya", "Aria", "Nora", "Elena", "Clara", "Hannah", "Grace", "Chloe"
        )
        private val LAST_NAMES = listOf(
            "Carter", "Brooks", "Parker", "Miller", "Turner", "Reed", "Hayes", "Pierce",
            "Bennett", "Foster", "Morgan", "Cooper", "Howard", "Ward", "Gray", "Price"
        )
        private val MONTH_NAMES = listOf(
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
        )

        private val EMAIL_INPUT_SELECTORS = listOf(
            "input[aria-label*=\"mobile number or email\" i]",
            "input[placeholder*=\"mobile number or email\" i]",
            "input[aria-label*=\"mobile number\" i]",
            "input[placeholder*=\"mobile number\" i]",
            "input[type=\"email\"]",
            "input[inputmode=\"email\"]",
            "input[name=\"email\"]",
            "input[aria-label*=\"email\" i]",
            "input[placeholder*=\"email\" i]",
            "input[name*=\"contact\" i]",
            "input[autocomplete=\"email\"]",
            "input[autocomplete=\"username\"]",
            "input[type=\"text\"]:not([autocomplete=\"one-time-code\"]):not([maxlength=\"1\"]):not([maxlength=\"6\"]):not([inputmode=\"numeric\"])"
        )

        private val CODE_SCREEN_TARGETS = listOf(
            "Enter your code to sign up",
            "Enter your code",
            "Enter confirmation code",
            "Enter the confirmation code",
            "Enter the 6-digit code",
            "Check your email",
            "We sent a code",
            "Security code",
            "input[autocomplete=\"one-time-code\"]",
            "input[maxlength=\"1\"]",
            "input[maxlength=\"6\"]",
            "input[name*=\"code\" i]",
            "input[aria-label*=\"code\" i]",
            "input[placeholder*=\"code\" i]",
            "input[name*=\"otp\" i]"
        )

        private val PASSWORD_SELECTORS = listOf(
            "input[type=\"password\"]",
            "input[name=\"password\"]",
            "input[name*=\"pass\" i]",
            "input[autocomplete=\"new-password\"]",
            "input[autocomplete=\"current-password\"]",
            "input[aria-label*=\"Password\" i]",
            "input[placeholder*=\"Password\" i]"
        )

        private val META_DETAILS_OR_CONFIRM_TARGETS = listOf(
            "Edit your Meta AI details",
            "input[name*=\"username\" i]",
            "input[autocomplete=\"username\"]",
            "input[aria-label*=\"Username\" i]",
            "input[placeholder*=\"Username\" i]",
            "Choose your username",
            "Create a username",
            "Confirm Your account",
            "Confirm your account"
        )

        private val MUSE_WAITLIST_TARGETS = listOf(
            "Join the waiting list for Muse",
            "Join waiting list",
            "Join the waitlist for Muse",
            "Join the waitlist",
            "You're on the waiting list",
            "You've joined the waiting list",
            "isn't available in your country",
            "Muse isn't available in your country"
        )

        private const val STANDBY_HTML = """
            <!doctype html>
            <html>
            <head>
              <meta name="viewport" content="width=device-width,initial-scale=1">
              <style>
                html, body {
                  margin: 0; padding: 0; height: 100%; width: 100%;
                  background: #070d1a; color: #94a3b8;
                  font-family: -apple-system, BlinkMacSystemFont, sans-serif;
                  display: flex; align-items: center; justify-content: center;
                }
                .card {
                  text-align: center; padding: 20px 24px;
                  border: 1px solid #1e293b; border-radius: 14px;
                  background: #0f172a; max-width: 280px;
                }
                .dot {
                  width: 10px; height: 10px; border-radius: 50%;
                  background: #10b981; display: inline-block; margin-right: 8px;
                }
                .title { color: #f8fafc; font-size: 14px; font-weight: 600; margin-bottom: 6px; }
                .sub { font-size: 12px; line-height: 1.4; }
              </style>
            </head>
            <body>
              <div class="card">
                <div class="title"><span class="dot"></span>Browser Ready</div>
                <div class="sub">Enter password, select 2FA country, and tap Start to begin Meta AI automation.</div>
              </div>
            </body>
            </html>
        """
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun attachWebView(wv: WebView, onUrlChanged: (String) -> Unit = {}) {
        webView = wv
        wv.setBackgroundColor(Color.parseColor("#070D1A"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            wv.isForceDarkAllowed = false
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            loadWithOverviewMode = true
            useWideViewPort = true
            cacheMode = WebSettings.LOAD_DEFAULT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                isAlgorithmicDarkeningAllowed = false
            }
            userAgentString =
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        wv.webChromeClient = WebChromeClient()
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                isPageLoading = true
                if (!url.isNullOrBlank()) {
                    val displayUrl = if (url.startsWith("https://localhost/")) "about:blank" else url
                    currentLoadedUrl = displayUrl
                    onUrlChanged(displayUrl)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                isPageLoading = false
                if (!url.isNullOrBlank()) {
                    val displayUrl = if (url.startsWith("https://localhost/")) "about:blank" else url
                    currentLoadedUrl = displayUrl
                    onUrlChanged(displayUrl)
                }
            }
        }
        if (wv.url.isNullOrBlank() || wv.url == "about:blank") {
            wv.loadDataWithBaseURL("https://localhost/", STANDBY_HTML, "text/html", "utf-8", null)
        }
    }

    fun detachWebView(wv: WebView) {
        if (webView === wv) {
            webView = null
        }
    }

    fun requestStop() {
        isStopped = true
    }

    private fun checkNotStopped() {
        if (isStopped) throw CancellationException("Aborted")
    }

    private suspend fun waitTick(ms: Long) {
        val end = System.currentTimeMillis() + ms.coerceAtLeast(0L)
        while (System.currentTimeMillis() < end) {
            checkNotStopped()
            val rem = end - System.currentTimeMillis()
            delay(rem.coerceAtMost(200L).coerceAtLeast(1L))
        }
    }

    private suspend fun getWebViewUrl(): String = withContext(Dispatchers.Main) {
        webView?.url ?: currentLoadedUrl
    }

    private suspend fun evalJs(script: String): String {
        val wv = webView ?: throw IllegalStateException("WebView is not mounted")
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                wv.evaluateJavascript(script) { raw ->
                    if (cont.isActive) {
                        cont.resume(raw ?: "null")
                    }
                }
            }
        }
    }

    private suspend fun evalJsJson(script: String): JSONObject? {
        val raw = evalJs(script).trim()
        if (raw == "null" || raw.isEmpty()) return null
        return try {
            if (raw.startsWith("\"")) {
                val unwrapped = org.json.JSONTokener(raw).nextValue().toString()
                JSONObject(unwrapped)
            } else {
                JSONObject(raw)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun evalJsString(script: String): String? {
        val raw = evalJs(script).trim()
        if (raw == "null" || raw.isEmpty()) return null
        return try {
            org.json.JSONTokener(raw).nextValue().toString()
        } catch (_: Throwable) {
            raw.trim('"')
        }
    }

    suspend fun wipeSessionAndCookies(log: (String) -> Unit = {}) {
        withContext(Dispatchers.Main) {
            val cm = CookieManager.getInstance()
            suspendCancellableCoroutine<Unit> { cont ->
                cm.removeAllCookies {
                    cm.flush()
                    if (cont.isActive) cont.resume(Unit)
                }
            }
            WebStorage.getInstance().deleteAllData()
            webView?.let { wv ->
                wv.clearCache(true)
                wv.clearFormData()
                wv.clearHistory()
            }
        }
        try {
            evalJs(
                """
                (function() {
                  try { localStorage.clear(); sessionStorage.clear(); } catch(e) {}
                  try {
                    if (typeof caches !== 'undefined') caches.keys().then(ks => ks.forEach(k => caches.delete(k)));
                    if (typeof indexedDB !== 'undefined' && indexedDB.databases) {
                      indexedDB.databases().then(dbs => dbs.forEach(d => d.name && indexedDB.deleteDatabase(d.name)));
                    }
                  } catch(e) {}
                  return true;
                })();
                """.trimIndent()
            )
        } catch (_: Throwable) {}
        withContext(Dispatchers.Main) {
            webView?.loadDataWithBaseURL("https://localhost/", STANDBY_HTML, "text/html", "utf-8", null)
        }
        delay(180)
        log("Cleared WebView cookies, WebStorage, cache, and DOM storage.")
    }

    private suspend fun navigateAndWait(url: String, settleMs: Long = 1500L): String {
        checkNotStopped()
        val wv = webView ?: throw IllegalStateException("WebView is not mounted")
        withContext(Dispatchers.Main) {
            isPageLoading = true
            wv.loadUrl(url)
        }
        val deadline = System.currentTimeMillis() + 15_000L
        val targetHost = runCatching { android.net.Uri.parse(url).host?.lowercase().orEmpty() }.getOrDefault("")
        while (System.currentTimeMillis() < deadline) {
            checkNotStopped()
            val readyInfo = evalJsJson(
                """
                (function() {
                  var txt = ((document.body && document.body.innerText) || '').trim();
                  var href = (window.location.href || '').toLowerCase();
                  return JSON.stringify({
                    ready: document.readyState === 'complete',
                    interactive: document.readyState === 'interactive',
                    hasContent: txt.length > 20,
                    isStandby: href.startsWith('https://localhost/'),
                    url: href
                  });
                })();
                """.trimIndent()
            )
            if (readyInfo != null) {
                val isStandby = readyInfo.optBoolean("isStandby", false)
                val ready = readyInfo.optBoolean("ready", false)
                val hasContent = readyInfo.optBoolean("hasContent", false)
                val currentUrl = readyInfo.optString("url", "")
                val hostMatched = targetHost.isBlank() || !isStandby || currentUrl.contains(targetHost)
                if (!isStandby && hostMatched && ready && hasContent) {
                    break
                }
            }
            delay(180)
        }
        waitTick(settleMs)
        return getWebViewUrl()
    }

    private suspend fun detectRateLimitOrBlock(): Pair<Boolean, String?> {
        val info = evalJsJson(
            """
            (function() {
              var u = (window.location.href || '').toLowerCase();
              var b = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').toLowerCase();
              if (b.includes('join the waiting list for muse') || b.includes("isn't available in your country")) {
                return JSON.stringify({ accessDenied: false, limited: false, reason: '' });
              }
              var denied = ['you are not allowed to access this page at this time', 'not allowed to access this page', 'access denied'];
              for (var i = 0; i < denied.length; i++) {
                if (b.includes(denied[i])) return JSON.stringify({ accessDenied: true, limited: true, reason: denied[i] });
              }
              var limits = ['too many requests', "you're temporarily blocked", 'temporarily blocked', 'temporarily restricted', 'rate limit', 'http 429', 'action blocked', 'try again later'];
              for (var j = 0; j < limits.length; j++) {
                if (b.includes(limits[j])) return JSON.stringify({ accessDenied: false, limited: true, reason: limits[j] });
              }
              if (u.includes('/checkpoint/') || u.includes('rate_limit')) {
                return JSON.stringify({ accessDenied: false, limited: true, reason: 'checkpoint:' + u });
              }
              return JSON.stringify({ accessDenied: false, limited: false, reason: '' });
            })();
            """.trimIndent()
        ) ?: return false to null

        if (info.optBoolean("accessDenied")) {
            throw AccessDeniedResetException(info.optString("reason", "access denied"))
        }
        return if (info.optBoolean("limited")) {
            true to info.optString("reason", "rate limit")
        } else {
            false to null
        }
    }

    private suspend fun waitForElement(targets: List<String>, timeoutMs: Long = POLL_ELEMENT_MS): String? {
        val targetsJson = JSONArray(targets).toString()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            checkNotStopped()
            val res = evalJsString(
                """
                (function() {
                  var targetList = $targetsJson;
                  var queryDeep = function(sel) {
                    var out = [];
                    var visit = function(root) {
                      if (!root || typeof root.querySelectorAll !== 'function') return;
                      try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) { return; }
                      var all = root.querySelectorAll('*');
                      for (var i = 0; i < all.length; i++) {
                        if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                      }
                    };
                    visit(document);
                    return out;
                  };
                  var isVisible = function(node) {
                    if (!node) return false;
                    if (node.closest && node.closest('[aria-hidden="true"], [inert]')) return false;
                    var cur = node;
                    while (cur && cur.nodeType === 1) {
                      var st = window.getComputedStyle(cur);
                      if (st.display === 'none' || st.visibility === 'hidden' || st.visibility === 'collapse' || st.opacity === '0') return false;
                      cur = cur.parentElement;
                    }
                    var r = node.getBoundingClientRect();
                    return r && r.width >= 2 && r.height >= 2;
                  };
                  var getLabel = function(node) {
                    return (node.innerText || node.textContent || node.value || node.getAttribute('aria-label') || '')
                      .replace(/\s+/g, ' ').trim().toLowerCase();
                  };
                  var bodyLower = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').toLowerCase();
                  if (bodyLower.includes('you are not allowed to access this page at this time')) return '__META_ACCESS_DENIED__';
                  var interactiveTags = 'a, button, [role="button"], [role="link"], input[type="button"], input[type="submit"], [tabindex="0"]';
                  var interactiveNodes = queryDeep(interactiveTags).filter(isVisible);
                  var textNodes = queryDeep('h1, h2, h3, h4, p, span, label, div').filter(isVisible);
                  for (var tIdx = 0; tIdx < targetList.length; tIdx++) {
                    var target = targetList[tIdx];
                    if (!target) continue;
                    try {
                      if (queryDeep(target).some(isVisible)) return target;
                    } catch(e) {}
                    var needle = String(target).replace(/\s+/g, ' ').trim().toLowerCase();
                    if (!needle) continue;
                    if (interactiveNodes.some(function(n) { return getLabel(n) === needle || getLabel(n).includes(needle); })) return target;
                    if (textNodes.some(function(n) { return getLabel(n) === needle || getLabel(n).includes(needle); })) return target;
                  }
                  return null;
                })();
                """.trimIndent()
            )
            if (res == "__META_ACCESS_DENIED__") {
                throw AccessDeniedResetException("You are not allowed to access this page")
            }
            if (!res.isNullOrBlank() && res != "null") {
                return res
            }
            val rem = deadline - System.currentTimeMillis()
            if (rem <= 0L) break
            waitTick(rem.coerceAtMost(180L))
        }
        return null
    }

    private suspend fun clickElement(targets: List<String>, waitForEnabledMs: Long = 3500L): JSONObject {
        val targetsJson = JSONArray(targets).toString()
        val deadline = System.currentTimeMillis() + waitForEnabledMs
        var lastError = "Clickable element not found"

        while (true) {
            checkNotStopped()
            val res = evalJsJson(
                """
                (function() {
                  var targetList = $targetsJson;
                  var queryDeep = function(sel) {
                    var out = [];
                    var visit = function(root) {
                      if (!root || typeof root.querySelectorAll !== 'function') return;
                      try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) { return; }
                      var all = root.querySelectorAll('*');
                      for (var i = 0; i < all.length; i++) {
                        if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                      }
                    };
                    visit(document);
                    return out;
                  };
                  var isVisible = function(node) {
                    if (!node) return false;
                    if (node.closest && node.closest('[aria-hidden="true"], [inert]')) return false;
                    var cur = node;
                    while (cur && cur.nodeType === 1) {
                      var st = window.getComputedStyle(cur);
                      if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                      cur = cur.parentElement;
                    }
                    var r = node.getBoundingClientRect();
                    return r && r.width >= 2 && r.height >= 2;
                  };
                  var isEnabled = function(node) {
                    return !node.disabled && node.getAttribute('aria-disabled') !== 'true';
                  };
                  var getLabel = function(node) {
                    return (node.innerText || node.textContent || node.value || node.getAttribute('aria-label') || '')
                      .replace(/\s+/g, ' ').trim().toLowerCase();
                  };
                  var interactiveQuery = 'a, button, [role="button"], [role="link"], [role="radio"], [role="option"], [role="menuitem"], [aria-haspopup], input[type="button"], input[type="submit"], [tabindex="0"]';
                  var interactive = queryDeep(interactiveQuery).filter(function(n) { return isVisible(n) && isEnabled(n); });
                  var el = null;
                  for (var i = 0; i < targetList.length && !el; i++) {
                    var target = targetList[i];
                    if (!target) continue;
                    try {
                      var bySel = queryDeep(target).find(function(n) { return isVisible(n) && isEnabled(n); });
                      if (bySel) { el = bySel; break; }
                    } catch(e) {}
                    var needle = String(target).replace(/\s+/g, ' ').trim().toLowerCase();
                    if (!needle) continue;
                    el = interactive.find(function(n) { return getLabel(n) === needle; })
                      || interactive.find(function(n) { return getLabel(n).includes(needle); });
                    if (!el) {
                      var fb = queryDeep('span, div, label, p').filter(isVisible);
                      var hit = fb.find(function(n) { return getLabel(n) === needle; }) || fb.find(function(n) { return getLabel(n).includes(needle); });
                      if (hit) el = hit.closest(interactiveQuery) || hit;
                    }
                  }
                  if (!el) return JSON.stringify({ ok: false, error: 'Element not found: ' + targetList.join(' | ') });
                  var clickable = el.closest(interactiveQuery) || el;
                  if (clickable.tagName === 'A' && clickable.getAttribute('target') === '_blank') {
                    clickable.setAttribute('target', '_self');
                  }
                  if (clickable.scrollIntoView) clickable.scrollIntoView({ block: 'center', behavior: 'instant' });
                  if (clickable.focus) clickable.focus();
                  var r = clickable.getBoundingClientRect();
                  var cx = r.left + r.width / 2;
                  var cy = r.top + r.height / 2;
                  var opts = { bubbles: true, cancelable: true, composed: true, view: window, clientX: cx, clientY: cy, button: 0 };
                  try { clickable.dispatchEvent(new PointerEvent('pointerdown', opts)); } catch(e) {}
                  clickable.dispatchEvent(new MouseEvent('mousedown', opts));
                  try { clickable.dispatchEvent(new PointerEvent('pointerup', opts)); } catch(e) {}
                  clickable.dispatchEvent(new MouseEvent('mouseup', opts));
                  clickable.click();
                  return JSON.stringify({
                    ok: true,
                    tag: clickable.tagName || '',
                    text: (clickable.innerText || clickable.textContent || '').trim().slice(0, 60),
                    href: clickable.href || clickable.getAttribute('href') || ''
                  });
                })();
                """.trimIndent()
            )
            if (res != null && res.optBoolean("ok")) {
                return res
            }
            if (res != null) {
                lastError = res.optString("error", lastError)
            }
            val rem = deadline - System.currentTimeMillis()
            if (rem <= 0L) break
            waitTick(rem.coerceAtMost(160L))
        }
        throw IllegalStateException(lastError)
    }

    private suspend fun fillInput(
        selectors: List<String>,
        value: String,
        matchDigitsOnly: Boolean = false
    ) {
        val selStr = JSONObject.quote(selectors.joinToString(", "))
        val valQuoted = JSONObject.quote(value)
        val targetDigits = value.filter { it.isDigit() }

        repeat(4) { attempt ->
            checkNotStopped()
            val res = evalJsJson(
                """
                (function() {
                  var sel = $selStr;
                  var val = $valQuoted;
                  var queryDeep = function(s) {
                    var out = [];
                    var visit = function(root) {
                      if (!root || typeof root.querySelectorAll !== 'function') return;
                      try { out.push.apply(out, Array.from(root.querySelectorAll(s))); } catch(e) { return; }
                      var all = root.querySelectorAll('*');
                      for (var i = 0; i < all.length; i++) if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                    };
                    visit(document);
                    return out;
                  };
                  var isVisible = function(n) {
                    if (!n) return false;
                    var cur = n;
                    while (cur && cur.nodeType === 1) {
                      var st = window.getComputedStyle(cur);
                      if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                      cur = cur.parentElement;
                    }
                    var r = n.getBoundingClientRect();
                    return r.width > 0 && r.height > 0;
                  };
                  var candidates = queryDeep(sel);
                  var el = candidates.find(function(n) { return isVisible(n) && !n.disabled && !n.readOnly; })
                        || candidates.find(function(n) { return isVisible(n) && !n.disabled; })
                        || candidates[0];
                  if (!el) return JSON.stringify({ ok: false, error: 'Input not found' });
                  if (el.scrollIntoView) el.scrollIntoView({ block: 'center', behavior: 'instant' });
                  el.focus();
                  if (el.click) try { el.click(); } catch(e) {}
                  var proto = el instanceof HTMLTextAreaElement ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                  var setter = Object.getOwnPropertyDescriptor(proto, 'value')?.set;
                  var resetTracker = function(n) { try { if (n._valueTracker && n._valueTracker.setValue) n._valueTracker.setValue('__reset__'); } catch(e) {} };
                  resetTracker(el);
                  if (setter) setter.call(el, val); else el.value = val;
                  try {
                    el.dispatchEvent(new InputEvent('input', { bubbles: true, cancelable: true, composed: true, inputType: 'insertText', data: val }));
                  } catch(e) {
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                  }
                  el.dispatchEvent(new Event('change', { bubbles: true }));
                  return JSON.stringify({ ok: true, value: String(el.value || '') });
                })();
                """.trimIndent()
            )
            waitTick(450L)
            val currentVal = res?.optString("value", "") ?: ""
            val retained = currentVal.trim() == value.trim() ||
                (matchDigitsOnly && targetDigits.length >= 6 && currentVal.filter { it.isDigit() }.endsWith(targetDigits))
            if (retained) return
            if (attempt < 3) waitTick(300L)
        }
        throw IllegalStateException("Input did not retain filled value")
    }

    private suspend fun fillPasswordFieldIfVisible(): Boolean {
        val pwdQuoted = JSONObject.quote(currentPasswordCache)
        val deadline = System.currentTimeMillis() + PASSWORD_HIDE_WAIT_MS
        while (System.currentTimeMillis() < deadline) {
            checkNotStopped()
            val res = evalJsJson(
                """
                (function() {
                  var val = $pwdQuoted;
                  var inputs = Array.from(document.querySelectorAll('input'));
                  var pwdEl = inputs.find(function(i) {
                    if (i.disabled || i.readOnly) return false;
                    var cur = i;
                    while (cur && cur.nodeType === 1) {
                      var st = window.getComputedStyle(cur);
                      if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                      cur = cur.parentElement;
                    }
                    var r = i.getBoundingClientRect();
                    if (r.width <= 16 || r.height <= 8) return false;
                    var t = (i.type || '').toLowerCase();
                    var meta = ((i.placeholder || '') + ' ' + (i.getAttribute('aria-label') || '') + ' ' + (i.name || '')).toLowerCase();
                    return t === 'password' || meta.includes('password');
                  });
                  if (!pwdEl) return JSON.stringify({ found: false, filled: false });
                  pwdEl.focus();
                  try { if (pwdEl._valueTracker && pwdEl._valueTracker.setValue) pwdEl._valueTracker.setValue('__reset__'); } catch(e) {}
                  var setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')?.set;
                  if (setter) setter.call(pwdEl, val); else pwdEl.value = val;
                  try {
                    pwdEl.dispatchEvent(new InputEvent('input', { bubbles: true, cancelable: true, composed: true, inputType: 'insertText', data: val }));
                  } catch(e) { pwdEl.dispatchEvent(new Event('input', { bubbles: true })); }
                  pwdEl.dispatchEvent(new Event('change', { bubbles: true }));
                  return JSON.stringify({ found: true, filled: String(pwdEl.value || '') === val });
                })();
                """.trimIndent()
            )
            if (res != null && res.optBoolean("found") && res.optBoolean("filled")) {
                waitTick(400L)
                return true
            }
            delay(160L)
        }
        return false
    }

    private suspend fun fillDobFields(year: Int, month: Int, day: Int) {
        val mName = MONTH_NAMES[(month - 1).coerceIn(0, 11)]
        val script = """
            (function() {
              var targetYear = ${JSONObject.quote(year.toString())};
              var targetMonthName = ${JSONObject.quote(mName)};
              var targetMonthNum = ${JSONObject.quote(month.toString())};
              var targetDay = ${JSONObject.quote(day.toString())};
              var selects = Array.from(document.querySelectorAll('select'));
              var setSelect = function(el, cands) {
                var opts = Array.from(el.options || []);
                var match = opts.find(function(o) {
                  var v = String(o.value || '').trim().toLowerCase();
                  var t = String(o.textContent || '').trim().toLowerCase();
                  return cands.some(function(c) { return v === c.toLowerCase() || t === c.toLowerCase() || t.startsWith(c.toLowerCase()); });
                });
                if (!match) return false;
                var setter = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value')?.set;
                if (setter) setter.call(el, match.value); else el.value = match.value;
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
                return true;
              };
              for (var i = 0; i < selects.length; i++) {
                var s = selects[i];
                var meta = ((s.name || '') + ' ' + (s.id || '') + ' ' + (s.getAttribute('aria-label') || '')).toLowerCase();
                if (meta.includes('year')) setSelect(s, [targetYear]);
                else if (meta.includes('month')) setSelect(s, [targetMonthName, targetMonthName.slice(0,3), targetMonthNum]);
                else if (meta.includes('day')) setSelect(s, [targetDay, targetDay.padStart(2, '0')]);
              }
              return true;
            })();
        """.trimIndent()
        evalJs(script)

        // Also handle custom ARIA combobox pickers if present
        for ((roleNeedle, targetVal) in listOf(
            "Year" to year.toString(),
            "Month" to mName,
            "Day" to day.toString()
        )) {
            val comboboxFound = evalJsString(
                """
                (function() {
                  var needle = ${JSONObject.quote(roleNeedle.lowercase())};
                  var targetVal = ${JSONObject.quote(targetVal)};
                  var combos = Array.from(document.querySelectorAll('[role="combobox"], [aria-haspopup="listbox"], [aria-haspopup="menu"]'));
                  var match = combos.find(function(c) {
                    var lbl = ((c.getAttribute('aria-label') || '') + ' ' + (c.innerText || '')).toLowerCase();
                    return lbl.includes(needle);
                  });
                  if (!match) return null;
                  if ((match.innerText || '').includes(targetVal)) return 'already';
                  match.click();
                  return 'opened';
                })();
                """.trimIndent()
            )
            if (comboboxFound == "opened") {
                waitTick(250L)
                evalJs(
                    """
                    (function() {
                      var target = ${JSONObject.quote(targetVal.lowercase())};
                      var opts = Array.from(document.querySelectorAll('[role="option"], [role="menuitem"], li, span, div'));
                      var item = opts.find(function(o) {
                        var t = (o.innerText || o.textContent || '').trim().toLowerCase();
                        return t === target || t.startsWith(target);
                      });
                      if (item) {
                        if (item.scrollIntoView) item.scrollIntoView({ block: 'center' });
                        item.click();
                      }
                      return true;
                    })();
                    """.trimIndent()
                )
                waitTick(200L)
            }
        }
    }

    private suspend fun isDetailsNameInputEmpty(): Boolean {
        val res = evalJsJson(
            """
            (function() {
              var queryDeep = function(sel) {
                var out = [];
                var visit = function(root) {
                  if (!root || typeof root.querySelectorAll !== 'function') return;
                  try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) { return; }
                  var all = root.querySelectorAll('*');
                  for (var i = 0; i < all.length; i++) if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                };
                visit(document);
                return out;
              };
              var isVisible = function(n) {
                if (!n) return false;
                var cur = n;
                while (cur && cur.nodeType === 1) {
                  var st = window.getComputedStyle(cur);
                  if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                  cur = cur.parentElement;
                }
                var r = n.getBoundingClientRect();
                return r.width > 12 && r.height > 8;
              };
              var body = ((document.body && document.body.innerText) || '').toLowerCase();
              var isDetails = body.includes('edit your meta ai details') || body.includes('name (optional)');
              if (!isDetails) return JSON.stringify({ isDetails: false, empty: false });
              var inputs = queryDeep('input:not([type="hidden"]):not([type="password"]):not([type="checkbox"]):not([type="radio"]):not([type="submit"]):not([type="button"])')
                .filter(function(i) { return isVisible(i) && !i.disabled && !i.readOnly; });
              var anyEmpty = inputs.some(function(i) { return !String(i.value || '').trim(); });
              return JSON.stringify({ isDetails: true, empty: anyEmpty });
            })();
            """.trimIndent()
        ) ?: return false
        return res.optBoolean("isDetails") && res.optBoolean("empty")
    }

    private suspend fun fillDetailsNameAndReadUsername(displayName: String): String {
        val nameQuoted = JSONObject.quote(displayName)
        var lastUsername = ""

        repeat(5) { attempt ->
            checkNotStopped()
            val res = evalJsJson(
                """
                (function() {
                  var val = $nameQuoted;
                  var queryDeep = function(sel) {
                    var out = [];
                    var visit = function(root) {
                      if (!root || typeof root.querySelectorAll !== 'function') return;
                      try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) { return; }
                      var all = root.querySelectorAll('*');
                      for (var i = 0; i < all.length; i++) if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                    };
                    visit(document);
                    return out;
                  };
                  var isVisible = function(n) {
                    if (!n) return false;
                    var cur = n;
                    while (cur && cur.nodeType === 1) {
                      var st = window.getComputedStyle(cur);
                      if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                      cur = cur.parentElement;
                    }
                    var r = n.getBoundingClientRect();
                    return r.width > 12 && r.height > 8;
                  };
                  var getMeta = function(i) {
                    var parts = [
                      i.name || '',
                      i.id || '',
                      i.placeholder || '',
                      i.getAttribute('aria-label') || '',
                      i.getAttribute('autocomplete') || ''
                    ];
                    var labelledBy = i.getAttribute('aria-labelledby');
                    if (labelledBy) {
                      labelledBy.split(/\s+/).forEach(function(lid) {
                        var le = document.getElementById(lid);
                        if (le) parts.push(le.innerText || le.textContent || '');
                      });
                    }
                    if (i.id) {
                      try {
                        var forLbl = document.querySelector('label[for="' + CSS.escape(i.id) + '"]');
                        if (forLbl) parts.push(forLbl.innerText || forLbl.textContent || '');
                      } catch(e) {}
                    }
                    var wrapLbl = i.closest && i.closest('label');
                    if (wrapLbl) parts.push(wrapLbl.innerText || wrapLbl.textContent || '');
                    var p = i.parentElement;
                    for (var depth = 0; depth < 3 && p; depth++) {
                      var nestedInputs = p.querySelectorAll ? p.querySelectorAll('input').length : 99;
                      if (nestedInputs <= 1) {
                        parts.push(p.innerText || p.textContent || '');
                      }
                      p = p.parentElement;
                    }
                    return parts.join(' ').replace(/\s+/g, ' ').toLowerCase();
                  };

                  var inputs = queryDeep('input:not([type="hidden"]):not([type="password"]):not([type="checkbox"]):not([type="radio"]):not([type="submit"]):not([type="button"])')
                    .filter(isVisible);

                  var uInput = inputs.find(function(i) {
                    var m = getMeta(i);
                    return m.includes('username');
                  }) || (inputs.length >= 2 && String(inputs[0].value || '').trim().length > 0 ? inputs[0] : null);

                  var username = uInput ? String(uInput.value || '').trim() : '';

                  var nInput = inputs.find(function(i) {
                    if (i === uInput || i.disabled || i.readOnly) return false;
                    var m = getMeta(i);
                    return m.includes('name (optional)') || (m.includes('name') && !m.includes('username'));
                  });
                  if (!nInput) {
                    nInput = inputs.find(function(i) {
                      if (i === uInput || i.disabled || i.readOnly) return false;
                      var m = getMeta(i);
                      return m.includes('optional');
                    });
                  }
                  if (!nInput) {
                    nInput = inputs.find(function(i) {
                      return i !== uInput && !i.disabled && !i.readOnly;
                    });
                  }

                  if (!nInput) {
                    return JSON.stringify({ username: username, nameFound: false, retained: false, inputCount: inputs.length });
                  }

                  if (nInput.scrollIntoView) nInput.scrollIntoView({ block: 'center', behavior: 'instant' });
                  nInput.focus();
                  try { nInput.click(); } catch(e) {}
                  try { if (nInput._valueTracker && nInput._valueTracker.setValue) nInput._valueTracker.setValue('__reset__'); } catch(e) {}
                  var setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')?.set;
                  if (setter) setter.call(nInput, val); else nInput.value = val;
                  try {
                    nInput.dispatchEvent(new InputEvent('input', { bubbles: true, cancelable: true, composed: true, inputType: 'insertText', data: val }));
                  } catch(e) {
                    nInput.dispatchEvent(new Event('input', { bubbles: true }));
                  }
                  nInput.dispatchEvent(new Event('change', { bubbles: true }));
                  try { nInput.dispatchEvent(new Event('blur', { bubbles: true })); } catch(e) {}

                  return JSON.stringify({
                    username: username,
                    nameFound: true,
                    value: String(nInput.value || ''),
                    inputCount: inputs.length
                  });
                })();
                """.trimIndent()
            )
            if (res != null) {
                val u = res.optString("username", "").trim()
                if (u.isNotEmpty()) lastUsername = u
                if (res.optBoolean("nameFound")) {
                    waitTick(450L)
                    val verified = evalJsJson(
                        """
                        (function() {
                          var val = $nameQuoted;
                          var queryDeep = function(sel) {
                            var out = [];
                            var visit = function(root) {
                              if (!root || typeof root.querySelectorAll !== 'function') return;
                              try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) { return; }
                              var all = root.querySelectorAll('*');
                              for (var i = 0; i < all.length; i++) if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                            };
                            visit(document);
                            return out;
                          };
                          var inputs = queryDeep('input:not([type="hidden"]):not([type="password"]):not([type="checkbox"]):not([type="radio"]):not([type="submit"]):not([type="button"])');
                          var matched = inputs.some(function(i) { return String(i.value || '').trim() === val.trim(); });
                          return JSON.stringify({ matched: matched });
                        })();
                        """.trimIndent()
                    )
                    if (verified?.optBoolean("matched") == true) {
                        return lastUsername.ifBlank { "meta_user" }
                    }
                }
            }
            if (attempt < 4) waitTick(450L)
        }
        throw IllegalStateException("Could not fill Name (Optional) field on Meta AI details page")
    }

    private suspend fun fillOtpCode(code: String) {
        val codeQuoted = JSONObject.quote(code)
        evalJs(
            """
            (function() {
              var otp = $codeQuoted;
              var setVal = function(el, val) {
                el.focus();
                var setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value')?.set;
                try { if (el._valueTracker && el._valueTracker.setValue) el._valueTracker.setValue('__reset__'); } catch(e) {}
                if (setter) setter.call(el, val); else el.value = val;
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
              };
              var inputs = Array.from(document.querySelectorAll('input:not([type="hidden"]):not([type="password"]):not([type="checkbox"]):not([type="radio"])'))
                .filter(function(el) { return !el.disabled && !el.readOnly; });
              var singleChar = inputs.filter(function(el) { return el.maxLength === 1 || el.getAttribute('maxlength') === '1'; });
              if (singleChar.length >= otp.length) {
                for (var i = 0; i < otp.length; i++) setVal(singleChar[i], otp[i]);
                return true;
              }
              if (inputs.length > 0) setVal(inputs[0], otp);
              return true;
            })();
            """.trimIndent()
        )
        waitTick(500L)
    }

    private suspend fun isMuseWaitlistReached(): Boolean {
        val res = evalJsJson(
            """
            (function() {
              var url = (window.location.href || '').toLowerCase();
              var body = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').toLowerCase();
              var phrases = ['join the waiting list for muse', 'join waiting list', 'join the waitlist', "you're on the waiting list", "you've joined the waiting list", "isn't available in your country"];
              var onWaitlist = phrases.some(function(p) { return body.includes(p); }) || (url.includes('muse.ai/access') && !body.includes('enter your code'));
              return JSON.stringify({ onWaitlist: onWaitlist });
            })();
            """.trimIndent()
        )
        return res?.optBoolean("onWaitlist") == true
    }

    private var currentPasswordCache = ""

    suspend fun runAutomationLoop(
        password: String,
        country: Country2Fa,
        onStepChanged: (AutomationStep) -> Unit,
        onLog: (String, Boolean) -> Unit,
        onAccountCompleted: suspend (SavedAccountRecord) -> Unit
    ) {
        isStopped = false
        currentPasswordCache = password
        val ctx = CycleContext(password = password, country = country)

        val steps = listOf(
            AutomationStep.OPEN_META,
            AutomationStep.CLICK_LOGIN,
            AutomationStep.CLICK_MOBILE_OPTION,
            AutomationStep.FILL_EMAIL,
            AutomationStep.CLICK_CONTINUE_META,
            AutomationStep.FILL_DOB_PASSWORD,
            AutomationStep.CLICK_CONTINUE_META2,
            AutomationStep.FILL_USERNAME,
            AutomationStep.CLICK_CONTINUE_META3,
            AutomationStep.CONFIRM_ACCOUNT_CHECK,
            AutomationStep.OPEN_MUSE,
            AutomationStep.FILL_MUSE_EMAIL,
            AutomationStep.CLICK_CONTINUE_MUSE,
            AutomationStep.FILL_MUSE_CODE,
            AutomationStep.WAITLIST_CHECK,
            AutomationStep.OPEN_2FA_URL,
            AutomationStep.CLICK_GET_STARTED,
            AutomationStep.CLICK_SMS_WHATSAPP,
            AutomationStep.CLICK_CONTINUE_2FA,
            AutomationStep.FILL_PHONE_2FA,
            AutomationStep.CLICK_NEXT_2FA,
            AutomationStep.OPEN_CONTACT_POINTS,
            AutomationStep.CLICK_ADD_CONTACT,
            AutomationStep.CLICK_ADD_MOBILE,
            AutomationStep.FILL_PHONE_CONTACT,
            AutomationStep.CLICK_EMAIL_CONTACT,
            AutomationStep.CLICK_DELETE_EMAIL_OPTION,
            AutomationStep.CONFIRM_DELETE_EMAIL,
            AutomationStep.RELOGIN_AFTER_DELETE,
            AutomationStep.SAVE_CREDENTIALS,
            AutomationStep.CLEAR_AND_NEXT
        )

        var consecutiveRateLimits = 0

        while (!isStopped) {
            ctx.email = ""
            ctx.token = ""
            ctx.emailGeneratedInCycle = false
            ctx.emailDeleted = false
            ctx.username = ""
            ctx.displayName = ""
            ctx.museOtpCode = ""
            ctx.preMuseMailIds = emptySet()
            ctx.phone2fa = ""
            ctx.phone2faNational = ""
            ctx.isStandaloneDobPage = false
            ctx.dobYear = Random.nextInt(1996, 2005)
            ctx.dobMonth = 6
            ctx.dobDay = 15

            try {
                for (step in steps) {
                    checkNotStopped()
                    onStepChanged(step)
                    executeStepWithRetry(step, ctx, onLog, onAccountCompleted)
                    waitTick(450L)
                }
                consecutiveRateLimits = 0
            } catch (e: CancellationException) {
                onStepChanged(AutomationStep.IDLE)
                onLog("Automation stopped.", false)
                return
            } catch (e: PasswordHideResetException) {
                onLog("Password hidden on DOB page; cookies wiped, restarting with fresh TempMail...", false)
                waitTick(900L)
            } catch (e: AccessDeniedResetException) {
                onLog("Access Denied detected — wiping WebView session and reloading Meta...", true)
                wipeSessionAndCookies { msg -> onLog(msg, false) }
                waitTick(600L)
            } catch (e: Throwable) {
                val msg = e.message ?: "Unexpected automation error"
                onLog("Error at [${ctx.country.code}]: $msg", true)
                val isRateLimit = msg.contains("rate limit", ignoreCase = true) ||
                    msg.contains("429", ignoreCase = true) ||
                    msg.contains("blocked", ignoreCase = true)
                if (isRateLimit) {
                    consecutiveRateLimits++
                    val waitMs = (30_000L * consecutiveRateLimits).coerceAtMost(120_000L)
                    onLog("Rate limit backoff: waiting ${waitMs / 1000}s after wiping cookies...", true)
                    wipeSessionAndCookies { m -> onLog(m, false) }
                    waitTick(waitMs)
                } else {
                    wipeSessionAndCookies { m -> onLog(m, false) }
                    waitTick(3000L)
                }
            }
        }
        onStepChanged(AutomationStep.IDLE)
    }

    private suspend fun executeStepWithRetry(
        step: AutomationStep,
        ctx: CycleContext,
        onLog: (String, Boolean) -> Unit,
        onAccountCompleted: suspend (SavedAccountRecord) -> Unit
    ) {
        var lastError: Throwable? = null
        for (attempt in 0..MAX_STEP_RETRIES) {
            checkNotStopped()
            try {
                if (attempt > 0) {
                    val backoff = 600L * attempt + Random.nextLong(100L, 350L)
                    onLog("Retrying ${step.key} ($attempt/$MAX_STEP_RETRIES)...", false)
                    waitTick(backoff)
                }
                if (step != AutomationStep.OPEN_META && step != AutomationStep.CLEAR_AND_NEXT) {
                    val (limited, reason) = detectRateLimitOrBlock()
                    if (limited) throw IllegalStateException("Rate limit detected ($reason)")
                }
                runStep(step, ctx, onLog, onAccountCompleted)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: AccessDeniedResetException) {
                throw e
            } catch (e: PasswordHideResetException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                onLog("Step ${step.key} attempt ${attempt + 1}: ${e.message}", true)
            }
        }
        throw lastError ?: IllegalStateException("Step ${step.key} failed")
    }

    private suspend fun runStep(
        step: AutomationStep,
        ctx: CycleContext,
        onLog: (String, Boolean) -> Unit,
        onAccountCompleted: suspend (SavedAccountRecord) -> Unit
    ) {
        when (step) {
            AutomationStep.IDLE, AutomationStep.STARTING -> Unit

            AutomationStep.OPEN_META -> {
                wipeSessionAndCookies()
                onLog("Opening https://www.meta.ai/ (clean WebView session)...", false)
                navigateAndWait("https://www.meta.ai/", 1800L)
                val ready = waitForElement(
                    listOf("Log in", "Login", "Sign in", "a[href*=\"auth.meta.com\"]", "Sign up"),
                    POLL_ELEMENT_MS
                ) ?: throw IllegalStateException("meta.ai Log in controls did not render")
                waitTick(500L)
                onLog("Loaded meta.ai ($ready ready).", false)
            }

            AutomationStep.CLICK_LOGIN -> {
                val nextTargets = listOf(
                    "Use mobile number or email address",
                    "Use mobile number or email",
                    "Continue with email",
                    "Log in or sign up",
                    "input[type=\"email\"]",
                    "input[name=\"email\"]"
                )
                if (waitForElement(nextTargets, 400L) != null) return

                var opened = false
                for (tapAttempt in 1..3) {
                    checkNotStopped()
                    // Dismiss cookie consent dialog if present so it doesn't swallow the first Log in tap
                    val cookieBtn = waitForElement(
                        listOf("Decline optional cookies", "Only allow essential cookies", "Allow all cookies"),
                        300L
                    )
                    if (cookieBtn != null) {
                        runCatching { clickElement(listOf(cookieBtn), 1200L) }
                        waitTick(500L)
                    }

                    val clickRes = clickElement(
                        listOf(
                            "a[href*=\"auth.meta.com\"]",
                            "button[aria-label*=\"Log in\" i]",
                            "Log in",
                            "Login",
                            "Sign in"
                        )
                    )
                    val href = clickRes.optString("href")
                    onLog("Clicked Login (${clickRes.optString("text")}) [try $tapAttempt].", false)
                    waitTick(1400L)

                    if (waitForElement(nextTargets, 2200L) != null) {
                        opened = true
                        break
                    }
                    val curUrl = getWebViewUrl()
                    if (href.contains("auth.meta.com") && !curUrl.contains("auth.meta.com", ignoreCase = true)) {
                        navigateAndWait(href, 1400L)
                        if (waitForElement(nextTargets, 3000L) != null) {
                            opened = true
                            break
                        }
                    }
                    if (curUrl.contains("auth.meta.com", ignoreCase = true)) {
                        if (waitForElement(nextTargets, 5000L) != null) {
                            opened = true
                            break
                        }
                    }
                }
                if (!opened) {
                    waitForElement(nextTargets, POLL_ELEMENT_MS)
                        ?: throw IllegalStateException("Auth login screen did not open")
                }
            }

            AutomationStep.CLICK_MOBILE_OPTION -> {
                val alreadyInput = waitForElement(EMAIL_INPUT_SELECTORS, 1500L)
                if (alreadyInput != null) return
                val targets = listOf(
                    "Use mobile number or email address",
                    "Use mobile number or email",
                    "Continue with mobile number or email",
                    "Sign up with email",
                    "Continue with email",
                    "Use email address"
                )
                val matched = waitForElement(targets, POLL_ELEMENT_MS)
                    ?: throw IllegalStateException("Mobile/email option not found")
                clickElement(listOf(matched))
                waitTick(600L)
                waitForElement(EMAIL_INPUT_SELECTORS, POLL_ELEMENT_MS)
                    ?: throw IllegalStateException("Email input screen did not open")
            }

            AutomationStep.FILL_EMAIL -> {
                if (!ctx.emailGeneratedInCycle || ctx.email.isBlank()) {
                    onLog("Generating random TempMail Plus inbox...", false)
                    val session = tempMailClient.generateRandomEmail { isStopped }
                    ctx.email = session.email
                    ctx.token = session.token
                    ctx.emailGeneratedInCycle = true
                    onLog("Generated email: ${ctx.email}", false)
                }
                fillInput(EMAIL_INPUT_SELECTORS, ctx.email)
                waitTick(450L)
                onLog("Filled TempMail address.", false)
            }

            AutomationStep.CLICK_CONTINUE_META -> {
                val nextTargets = listOf(
                    "Get started on Meta AI",
                    "We'll create your Meta account",
                    "What's your birthday?",
                    "input[type=\"password\"]",
                    "select[aria-label*=\"Year\" i]",
                    "[role=\"combobox\"][aria-label*=\"Year\" i]"
                )
                if (waitForElement(nextTargets, 500L) != null) return
                clickElement(listOf("Continue", "Next", "button[type=\"submit\"]"))
                waitTick(1500L)
                waitForElement(nextTargets, LONG_POLL_MS)
                    ?: throw IllegalStateException("Timed out waiting for DOB / password screen")
            }

            AutomationStep.FILL_DOB_PASSWORD -> {
                if (waitForElement(META_DETAILS_OR_CONFIRM_TARGETS, 400L) != null) return
                onLog("Setting DOB Year (${ctx.dobYear}) & password...", false)
                fillDobFields(ctx.dobYear, ctx.dobMonth, ctx.dobDay)
                waitTick(250L)
                val pwdFilled = fillPasswordFieldIfVisible()
                if (pwdFilled) {
                    onLog("Filled DOB and account password.", false)
                    return
                }
                val isStandaloneBirthday = waitForElement(listOf("What's your birthday?"), 350L) != null
                if (isStandaloneBirthday) {
                    ctx.isStandaloneDobPage = true
                    onLog("Standalone birthday page; continuing to password screen...", false)
                    return
                }
                ctx.passwordHideResets += 1
                wipeSessionAndCookies()
                if (ctx.passwordHideResets <= MAX_PASSWORD_HIDE_RESETS) {
                    throw PasswordHideResetException(ctx.passwordHideResets)
                }
                throw IllegalStateException("Password field stayed hidden after session resets")
            }

            AutomationStep.CLICK_CONTINUE_META2 -> {
                if (waitForElement(META_DETAILS_OR_CONFIRM_TARGETS, 500L) != null) return
                clickElement(listOf("Continue", "Next", "button[type=\"submit\"]"))
                waitTick(1600L)
                val nextTargets = META_DETAILS_OR_CONFIRM_TARGETS + PASSWORD_SELECTORS + listOf("Create a password")
                waitForElement(nextTargets, LONG_POLL_MS)
                    ?: throw IllegalStateException("Timed out after DOB Continue")
                if (waitForElement(META_DETAILS_OR_CONFIRM_TARGETS, 300L) == null && fillPasswordFieldIfVisible()) {
                    clickElement(listOf("Continue", "Next", "button[type=\"submit\"]"))
                    waitTick(1400L)
                    waitForElement(META_DETAILS_OR_CONFIRM_TARGETS, LONG_POLL_MS)
                }
            }

            AutomationStep.FILL_USERNAME -> {
                val alreadyConfirmed = waitForElement(
                    listOf("Confirm Your account", "Confirm your account", "Confirmation"),
                    400L
                ) != null && waitForElement(listOf("Edit your Meta AI details", "Name (Optional)"), 250L) == null
                if (alreadyConfirmed) return

                waitForElement(
                    listOf("Edit your Meta AI details", "Name (Optional)", "Username", "input"),
                    POLL_ELEMENT_MS
                ) ?: throw IllegalStateException("Edit your Meta AI details form did not appear")
                waitTick(400L)

                val randomName = "${FIRST_NAMES.random()} ${LAST_NAMES.random()}"
                ctx.displayName = randomName
                ctx.username = fillDetailsNameAndReadUsername(randomName)
                onLog("Profile ready: ${ctx.username} (Name: $randomName)", false)
            }

            AutomationStep.CLICK_CONTINUE_META3 -> {
                val confirmTargets = listOf("Confirm Your account", "Confirm your account", "Confirmation", "Check your email")
                if (waitForElement(confirmTargets, 500L) != null) return

                if (isDetailsNameInputEmpty()) {
                    val fallbackName = ctx.displayName.ifBlank { "${FIRST_NAMES.random()} ${LAST_NAMES.random()}" }
                    ctx.displayName = fallbackName
                    ctx.username = fillDetailsNameAndReadUsername(fallbackName)
                    onLog("Filled Name (Optional) before Continue: $fallbackName", false)
                    waitTick(400L)
                }

                clickElement(listOf("Continue", "Confirm", "Next", "Finish", "Create account", "button[type=\"submit\"]"))
                waitTick(1500L)
                if (waitForElement(confirmTargets, 5000L) == null &&
                    waitForElement(listOf("Edit your Meta AI details", "Name (Optional)"), 400L) != null
                ) {
                    if (isDetailsNameInputEmpty()) {
                        val fallbackName = ctx.displayName.ifBlank { "${FIRST_NAMES.random()} ${LAST_NAMES.random()}" }
                        ctx.displayName = fallbackName
                        ctx.username = fillDetailsNameAndReadUsername(fallbackName)
                        waitTick(350L)
                    }
                    clickElement(listOf("Continue", "Confirm", "Next", "Finish", "Create account", "button[type=\"submit\"]"))
                    waitTick(1500L)
                }
                waitForElement(confirmTargets, LONG_POLL_MS)
                    ?: throw IllegalStateException("Timed out waiting for Confirm Your account")
            }

            AutomationStep.CONFIRM_ACCOUNT_CHECK -> {
                waitForElement(listOf("Confirm Your account", "Confirm your account", "Confirmation"), POLL_ELEMENT_MS)
                    ?: throw IllegalStateException("Confirm Your account screen not found")
                onLog("Meta account created successfully.", false)
            }

            AutomationStep.OPEN_MUSE -> {
                onLog("Opening https://muse.ai/#weblink ...", false)
                navigateAndWait("https://muse.ai/#weblink", 1800L)
            }

            AutomationStep.FILL_MUSE_EMAIL -> {
                if (waitForElement(CODE_SCREEN_TARGETS, 700L) != null) return
                val ready = waitForElement(listOf("Mobile number or email", "Continue") + EMAIL_INPUT_SELECTORS, POLL_ELEMENT_MS)
                if (ready == null) {
                    clickElement(listOf("Use mobile number or email address", "Continue with email", "Log in", "Get started"))
                    waitTick(500L)
                }
                fillInput(EMAIL_INPUT_SELECTORS, ctx.email)
                onLog("Filled Muse email: ${ctx.email}", false)
            }

            AutomationStep.CLICK_CONTINUE_MUSE -> {
                ctx.preMuseMailIds = tempMailClient.getInboxMailIds(ctx.email, ctx.token) { isStopped }.toSet()
                if (waitForElement(CODE_SCREEN_TARGETS, 600L) != null) return
                clickElement(listOf("Continue", "Next", "button[type=\"submit\"]"))
                waitTick(1400L)
                waitForElement(CODE_SCREEN_TARGETS, MAIL_POLL_MS)
                    ?: throw IllegalStateException("Timed out waiting for Muse code screen")
            }

            AutomationStep.FILL_MUSE_CODE -> {
                if (isMuseWaitlistReached()) return
                onLog("Polling TempMail Plus for 6-digit OTP (${ctx.email})...", false)
                val code = tempMailClient.waitForCode(
                    email = ctx.email,
                    token = ctx.token,
                    timeoutMs = CODE_TIMEOUT_MS,
                    excludeIds = ctx.preMuseMailIds,
                    isAborted = { isStopped }
                ) ?: throw IllegalStateException("OTP code not received within timeout")
                ctx.museOtpCode = code
                onLog("OTP received: $code", false)
                fillOtpCode(code)
                try {
                    clickElement(listOf("Confirm", "Verify", "Continue", "Next", "button[type=\"submit\"]"), 2000L)
                } catch (_: Throwable) {}
                val deadline = System.currentTimeMillis() + 30_000L
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (isMuseWaitlistReached()) return
                    delay(500L)
                }
            }

            AutomationStep.WAITLIST_CHECK -> {
                if (isMuseWaitlistReached()) {
                    onLog("Muse waitlist confirmed.", false)
                    return
                }
                waitForElement(MUSE_WAITLIST_TARGETS, POLL_ELEMENT_MS)
                    ?: throw IllegalStateException("Muse waitlist screen not detected")
                onLog("Muse waitlist reached.", false)
            }

            AutomationStep.OPEN_2FA_URL -> {
                onLog("Opening Accounts Center 2FA...", false)
                navigateAndWait("https://accountscenter.meta.com/password_and_security/two_factor", 1800L)
            }

            AutomationStep.CLICK_GET_STARTED -> {
                val smsVisible = waitForElement(listOf("Text message (SMS) or WhatsApp", "Text message (SMS)", "SMS"), 1000L)
                if (smsVisible != null) return
                val matched = waitForElement(
                    listOf("Get started", "Set up two-factor authentication", "Two-factor authentication", "div[role=\"button\"]", "button"),
                    POLL_ELEMENT_MS
                ) ?: throw IllegalStateException("Get started button not found on 2FA")
                clickElement(listOf(matched, "Get started", "Continue"))
                waitTick(600L)
                val post = waitForElement(
                    listOf("Text message (SMS) or WhatsApp", "Text message (SMS)", "SMS", "Get started"),
                    POLL_ELEMENT_MS
                )
                if (post == "Get started") {
                    clickElement(listOf("Get started"))
                    waitForElement(listOf("Text message (SMS) or WhatsApp", "Text message (SMS)", "SMS"), POLL_ELEMENT_MS)
                }
            }

            AutomationStep.CLICK_SMS_WHATSAPP -> {
                val matched = waitForElement(
                    listOf("Text message (SMS) or WhatsApp", "Text message (SMS)", "SMS or WhatsApp", "SMS"),
                    POLL_ELEMENT_MS
                ) ?: throw IllegalStateException("SMS / WhatsApp option not found")
                clickElement(listOf(matched))
                waitTick(450L)
            }

            AutomationStep.CLICK_CONTINUE_2FA -> {
                val phoneTargets = listOf("input[type=\"tel\"]", "input[name*=\"phone\" i]", "input[name*=\"mobile\" i]", "Enter your phone number", "Add a phone number")
                if (waitForElement(phoneTargets, 600L) != null) return
                clickElement(listOf("Continue", "Next", "button[type=\"submit\"]"))
                waitTick(600L)
                waitForElement(phoneTargets, POLL_ELEMENT_MS)
                    ?: throw IllegalStateException("2FA phone screen did not load")
            }

            AutomationStep.FILL_PHONE_2FA -> {
                val national = ctx.phone2faNational.ifBlank { ctx.country.generatePhone() }
                val phoneToFill = if (ctx.country == Country2Fa.BD) national else "${ctx.country.dialCode}$national"
                ctx.phone2faNational = national
                ctx.phone2fa = phoneToFill
                onLog("Generated 2FA phone (${ctx.country.code}): $phoneToFill", false)
                fillInput(
                    listOf("input[type=\"tel\"]", "input[name*=\"phone\" i]", "input[name*=\"mobile\" i]", "input[type=\"text\"]"),
                    phoneToFill,
                    matchDigitsOnly = ctx.country != Country2Fa.BD
                )
                clickElement(listOf("Next", "Continue", "button[type=\"submit\"]"))
                waitTick(800L)
            }

            AutomationStep.CLICK_NEXT_2FA -> {
                val btn = waitForElement(listOf("Next", "Continue", "Done"), 1200L)
                if (btn != null) {
                    try { clickElement(listOf(btn), 1500L) } catch (_: Throwable) {}
                }
            }

            AutomationStep.OPEN_CONTACT_POINTS -> {
                onLog("Opening Contact Info...", false)
                navigateAndWait("https://accountscenter.meta.com/personal_info/contact_points", 1800L)
            }

            AutomationStep.CLICK_ADD_CONTACT -> {
                if (waitForElement(listOf("Add mobile number", "Add a mobile number", "Add phone number"), 800L) != null) return
                val matched = waitForElement(listOf("Add new contact", "Add a new contact", "Add contact"), POLL_ELEMENT_MS)
                    ?: throw IllegalStateException("Add new contact not found")
                clickElement(listOf(matched))
                waitTick(600L)
            }

            AutomationStep.CLICK_ADD_MOBILE -> {
                val matched = waitForElement(listOf("Add mobile number", "Add a mobile number", "Add phone number"), POLL_ELEMENT_MS)
                    ?: throw IllegalStateException("Add mobile number option not found")
                clickElement(listOf(matched))
                waitTick(600L)
            }

            AutomationStep.FILL_PHONE_CONTACT -> {
                val phone = if (ctx.country == Country2Fa.BD) ctx.phone2fa else "${ctx.country.dialCode}${ctx.phone2faNational}"
                fillInput(
                    listOf("input[type=\"tel\"]", "input[name*=\"phone\" i]", "input[name*=\"mobile\" i]", "input[type=\"text\"]"),
                    phone,
                    matchDigitsOnly = ctx.country != Country2Fa.BD
                )
                clickElement(listOf("Next", "Continue", "Save", "button[type=\"submit\"]"))
                waitTick(2500L)
            }

            AutomationStep.CLICK_EMAIL_CONTACT -> {
                if (ctx.email.isBlank()) return
                val url = getWebViewUrl()
                if (!url.contains("contact_points", ignoreCase = true)) {
                    navigateAndWait("https://accountscenter.meta.com/personal_info/contact_points", 1500L)
                }
                val matched = waitForElement(listOf(ctx.email, ctx.email.lowercase(), "@"), POLL_ELEMENT_MS)
                    ?: throw IllegalStateException("Email entry not found on Contact info")
                clickElement(listOf(matched))
                waitTick(600L)
            }

            AutomationStep.CLICK_DELETE_EMAIL_OPTION -> {
                if (ctx.email.isBlank()) return
                val matched = waitForElement(
                    listOf("Delete email", "Delete email address", "Remove email", "Remove email address"),
                    POLL_ELEMENT_MS
                ) ?: throw IllegalStateException("Delete email option not found")
                clickElement(listOf(matched))
                waitTick(600L)
            }

            AutomationStep.CONFIRM_DELETE_EMAIL -> {
                if (ctx.email.isBlank()) return
                val deadline = System.currentTimeMillis() + 25_000L
                var enteredPwd = false
                var clickedDelete = false
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (waitForElement(listOf("Email address deleted", "Email deleted"), 300L) != null) {
                        ctx.emailDeleted = true
                        onLog("Deleted email from Meta account.", false)
                        return
                    }
                    if (!enteredPwd && waitForElement(listOf("input[type=\"password\"]", "re-enter your password"), 300L) != null) {
                        fillPasswordFieldIfVisible()
                        clickElement(listOf("Continue", "Next", "button[type=\"submit\"]"), 2000L)
                        enteredPwd = true
                        waitTick(600L)
                        continue
                    }
                    if (!clickedDelete && waitForElement(listOf("Delete email?", "Delete email address?", "Delete"), 300L) != null) {
                        clickElement(listOf("Delete"), 2000L)
                        clickedDelete = true
                        waitTick(600L)
                        continue
                    }
                    delay(400L)
                }
                ctx.emailDeleted = true
            }

            AutomationStep.RELOGIN_AFTER_DELETE -> {
                if (ctx.email.isBlank() && !ctx.emailDeleted) return
                val deadline = System.currentTimeMillis() + 30_000L
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    val url = getWebViewUrl()
                    if (url.contains("accountscenter.meta.com/home", ignoreCase = true)) {
                        ctx.email = ""
                        return
                    }
                    if (waitForElement(listOf("Enter your password", "input[type=\"password\"]"), 300L) != null) {
                        fillPasswordFieldIfVisible()
                        clickElement(listOf("Log in", "Login", "Continue", "button[type=\"submit\"]"), 2000L)
                        waitTick(1200L)
                        continue
                    }
                    if (waitForElement(listOf("Enter password instead"), 300L) != null) {
                        clickElement(listOf("Enter password instead"), 2000L)
                        waitTick(600L)
                        continue
                    }
                    delay(450L)
                }
                ctx.email = ""
            }

            AutomationStep.SAVE_CREDENTIALS -> {
                val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val savedPhone = if (ctx.country == Country2Fa.BD) {
                    ctx.phone2fa
                } else {
                    "${ctx.country.dialCode}${ctx.phone2faNational}"
                }
                val record = SavedAccountRecord(
                    phone = savedPhone,
                    password = ctx.password,
                    username = ctx.username.ifBlank { "meta_user" },
                    email = if (ctx.emailDeleted) "" else ctx.email,
                    country = ctx.country.code,
                    dob = "${ctx.dobMonth.toString().padStart(2, '0')}/${ctx.dobDay.toString().padStart(2, '0')}/${ctx.dobYear}",
                    createdAtIso = isoFmt.format(Date())
                )
                onAccountCompleted(record)
                onLog("Saved account: ${record.phone} (${record.username})", false)
            }

            AutomationStep.CLEAR_AND_NEXT -> {
                wipeSessionAndCookies { m -> onLog(m, false) }
                val cooldown = Random.nextLong(4000L, 8000L)
                onLog("Cycle finished. Cooling down ${cooldown / 1000}s before next run...", false)
                waitTick(cooldown)
            }
        }
    }
}
