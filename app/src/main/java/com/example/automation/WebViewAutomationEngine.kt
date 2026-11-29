package com.example.automation

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.Window
import android.webkit.CookieManager
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebViewDatabase
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.ScriptHandler
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.model.AutomationStep
import com.example.model.Country2Fa
import com.example.model.SavedAccountRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.coroutines.resume
import kotlin.random.Random

class WebViewAutomationEngine(
    private val tempMailClient: TempMailClient,
    private val profileName: String? = null,
    private val allowSharedCookieWipe: () -> Boolean = { true },
    private val onRequestWebViewRebuild: (() -> Unit)? = null
) {
    @Volatile
    private var webView: WebView? = null

    @Volatile
    private var tabProfile: Profile? = null

    @Volatile
    private var multiProfileActive = false

    @Volatile
    private var isPageLoading = false

    @Volatile
    private var currentLoadedUrl = ""

    @Volatile
    private var isStopped = true

    @Volatile
    private var rendererGone = false

    @Volatile
    private var lastTargetUrl = ""

    @Volatile
    private var isGridCompact = true

    @Volatile
    private var lastLoadProgress = 0

    @Volatile
    private var lastMainFrameError: String? = null

    @Volatile
    private var lastFileChooserTriggeredAt: Long = 0L

    @Volatile
    private var captchaSolverEngine: CaptchaSolverEngine? = null

    @Volatile
    private var cachedSelfieFile: File? = null

    @Volatile
    private var stealthRegisteredWebView: WebView? = null

    @Volatile
    private var stealthScriptHandler: ScriptHandler? = null

    @Volatile
    private var consecutiveAccessDenied = 0

    @Volatile
    private var cycleAlreadyWiped = false

    private val tabNumber: Int = profileName?.lastOrNull()?.digitToIntOrNull()?.coerceIn(1, 4) ?: 1

    @Volatile
    private var deviceRotationCount = 0

    @Volatile
    private var activeDeviceProfile: SimulatedDeviceProfile = DeviceProfileCatalog.profileFor(tabNumber - 1, 0)

    @Volatile
    private var sessionSeed: Int = Random.nextInt(1, 30_000)

    @Volatile
    private var profileGeneration = 0

    @Volatile
    private var activeProfileName: String? = null

    @Volatile
    private var pendingDeleteProfileName: String? = null

    @Volatile
    private var intentionalRebuildInProgress = false

    @Volatile
    private var cachedChromeVersions: Pair<String, String>? = null

    private var onRendererGoneCallback: (() -> Unit)? = null

    fun currentDeviceLabel(): String =
        "${activeDeviceProfile.id} (${activeDeviceProfile.model}, A${activeDeviceProfile.androidVersion})"

    private fun getChromeVersions(context: Context): Pair<String, String> {
        cachedChromeVersions?.let { return it }
        return DeviceProfileCatalog.extractChromeVersion(context).also {
            cachedChromeVersions = it
        }
    }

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
        var twoFactorKey: String = "",
        var twoFactorEnabled: Boolean = false,
        var isStandaloneDobPage: Boolean = false,
        var passwordHideResets: Int = 0
    )

    private class AccessDeniedResetException(reason: String) : RuntimeException("ACCESS_DENIED_RESET:$reason")
    private class PasswordHideResetException(num: Int) : RuntimeException("PASSWORD_HIDE_RESET:$num")
    private class RendererRecoveredException(reason: String) : RuntimeException("RENDERER_RECOVERED:$reason")

    companion object {
        private val sharedCookieWipeMutex = Mutex()
        private const val MAX_STEP_RETRIES = 4
        private const val MAX_PASSWORD_HIDE_RESETS = 3
        private const val POLL_ELEMENT_MS = 22_000L
        private const val LONG_POLL_MS = 28_000L
        private const val MAIL_POLL_MS = 35_000L
        private const val CODE_TIMEOUT_MS = 120_000L
        private const val PASSWORD_HIDE_WAIT_MS = 4000L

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
            "input[type=\"text\"]:not([autocomplete=\"one-time-code\"]):not([maxlength=\"1\"]):not([maxlength=\"6\"]):not([inputmode=\"numeric\"])",
            "input:not([type]):not([autocomplete=\"one-time-code\"]):not([maxlength=\"1\"]):not([maxlength=\"6\"]):not([inputmode=\"numeric\"])"
        )

        private val MUSE_OTP_ONLY_TARGETS = listOf(
            "Enter your code to sign up",
            "Enter your code",
            "Enter confirmation code",
            "Enter the confirmation code",
            "Enter the 6-digit code",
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

        private val CODE_SCREEN_TARGETS = MUSE_OTP_ONLY_TARGETS + listOf(
            "Check your email"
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

    private fun activeCookieManager(): CookieManager =
        runCatching { tabProfile?.cookieManager }.getOrNull() ?: CookieManager.getInstance()

    private fun activeWebStorage(): WebStorage =
        runCatching { tabProfile?.webStorage }.getOrNull() ?: WebStorage.getInstance()

    fun isProfileIsolated(): Boolean = multiProfileActive

    fun setGridCompactMode(compact: Boolean) {
        isGridCompact = compact
        val wv = webView ?: return
        wv.post {
            runCatching {
                wv.settings.textZoom = if (compact) 68 else 100
                wv.requestLayout()
                wv.invalidate()
            }
        }
    }

    private fun applyRendererPriority(wv: WebView, important: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                val prio = if (important) WebView.RENDERER_PRIORITY_IMPORTANT else WebView.RENDERER_PRIORITY_BOUND
                wv.setRendererPriorityPolicy(prio, false)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    fun attachWebView(
        wv: WebView,
        onUrlChanged: (String) -> Unit = {},
        onRendererGone: () -> Unit = {}
    ) {
        val wasRecovering = rendererGone || intentionalRebuildInProgress || (!isStopped && lastTargetUrl.isNotBlank())
        webView = wv
        rendererGone = false
        lastMainFrameError = null
        onRendererGoneCallback = onRendererGone
        ensureBundledSelfieFile(wv.context)

        val baseProfile = profileName?.trim()?.takeIf { it.isNotEmpty() }
        val targetProfile = baseProfile?.let { "${it}_g$profileGeneration" }
        if (targetProfile != null &&
            runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)
        ) {
            runCatching {
                val prevProfile = activeProfileName
                WebViewCompat.setProfile(wv, targetProfile)
                tabProfile = runCatching { WebViewCompat.getProfile(wv) }.getOrNull()
                    ?: ProfileStore.getInstance().getOrCreateProfile(targetProfile)
                activeProfileName = targetProfile
                multiProfileActive = true
                val toDelete = pendingDeleteProfileName ?: prevProfile?.takeIf { it != targetProfile }
                pendingDeleteProfileName = null
                if (!toDelete.isNullOrBlank() && toDelete != targetProfile) {
                    wv.postDelayed({
                        runCatching { ProfileStore.getInstance().deleteProfile(toDelete) }
                    }, 900L)
                }
            }.onFailure {
                tabProfile = null
                multiProfileActive = false
            }
        } else {
            tabProfile = null
            multiProfileActive = false
        }

        wv.setBackgroundColor(Color.parseColor("#070D1A"))
        wv.isNestedScrollingEnabled = true
        wv.isFocusable = true
        wv.isFocusableInTouchMode = true
        wv.onResume()
        wv.resumeTimers()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            wv.isForceDarkAllowed = false
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            loadWithOverviewMode = true
            useWideViewPort = true
            textZoom = if (isGridCompact) 68 else 100
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                isAlgorithmicDarkeningAllowed = false
            }
            userAgentString = buildCleanMobileUserAgent(wv.context)
        }
        if (runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST) }.getOrDefault(false)) {
            runCatching {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(wv.settings, emptySet())
            }
        }
        if (stealthRegisteredWebView !== wv &&
            runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) }.getOrDefault(false)
        ) {
            runCatching {
                stealthScriptHandler?.remove()
                val (chromeFull, chromeMajor) = getChromeVersions(wv.context)
                val stealthJs = activeDeviceProfile.buildDocumentStartStealthJs(
                    chromeFullVersion = chromeFull,
                    chromeMajorVersion = chromeMajor,
                    sessionSeed = sessionSeed
                )
                stealthScriptHandler = WebViewCompat.addDocumentStartJavaScript(wv, stealthJs, setOf("*"))
                stealthRegisteredWebView = wv
            }
        }
        applyRendererPriority(wv, important = !isStopped)
        activeCookieManager().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onJsBeforeUnload(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                result?.confirm()
                return true
            }

            override fun onJsConfirm(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                result?.confirm()
                return true
            }

            override fun onJsAlert(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                result?.confirm()
                return true
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                lastLoadProgress = newProgress
                if (newProgress >= 95) {
                    isPageLoading = false
                } else if (newProgress in 1..85) {
                    isPageLoading = true
                }
            }

            override fun onShowFileChooser(
                view: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                val callback = filePathCallback ?: return false
                if (isStopped) {
                    return false
                }
                val ctx = view?.context ?: webView?.context
                if (ctx == null) {
                    runCatching { callback.onReceiveValue(null) }
                    return true
                }
                val selfieFile = ensureBundledSelfieFile(ctx)
                if (selfieFile != null && selfieFile.exists() && selfieFile.length() > 0L) {
                    lastFileChooserTriggeredAt = System.currentTimeMillis()
                    runCatching {
                        callback.onReceiveValue(arrayOf(Uri.fromFile(selfieFile)))
                    }.onFailure {
                        runCatching { callback.onReceiveValue(null) }
                    }
                    return true
                }
                runCatching { callback.onReceiveValue(null) }
                return true
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: android.os.Message?
            ): Boolean {
                val mainWv = view ?: return false
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val tempWv = WebView(mainWv.context).apply {
                    val activeProfName = activeProfileName ?: tabProfile?.name ?: profileName?.trim()?.takeIf { it.isNotEmpty() }
                    if (multiProfileActive && activeProfName != null) {
                        runCatching { WebViewCompat.setProfile(this, activeProfName) }
                    }
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = buildCleanMobileUserAgent(mainWv.context)
                    if (runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST) }.getOrDefault(false)) {
                        runCatching {
                            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
                        }
                    }
                    activeCookieManager().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        private var redirected = false
                        private fun forward(u: String?) {
                            if (!redirected && !u.isNullOrBlank() && (u.startsWith("http://") || u.startsWith("https://"))) {
                                redirected = true
                                mainWv.post {
                                    mainWv.loadUrl(u)
                                }
                                post {
                                    stopLoading()
                                    destroy()
                                }
                            }
                        }

                        override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                            val u = req?.url?.toString()
                            forward(u)
                            return true
                        }

                        override fun onPageStarted(v: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                            forward(url)
                        }
                    }
                }
                mainWv.postDelayed({
                    runCatching {
                        tempWv.stopLoading()
                        tempWv.destroy()
                    }
                }, 10_000L)
                transport.webView = tempWv
                resultMsg.sendToTarget()
                return true
            }
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val scheme = request?.url?.scheme?.lowercase() ?: return false
                return scheme != "http" && scheme != "https"
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                isPageLoading = true
                lastLoadProgress = 10
                lastMainFrameError = null
                view?.evaluateJavascript(
                    "try{Object.defineProperty(navigator,'webdriver',{get:function(){return undefined;},configurable:true});}catch(e){}",
                    null
                )
                if (!url.isNullOrBlank()) {
                    val displayUrl = if (url.startsWith("https://localhost/")) "about:blank" else url
                    currentLoadedUrl = displayUrl
                    onUrlChanged(displayUrl)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                isPageLoading = false
                lastLoadProgress = 100
                view?.evaluateJavascript(
                    "try{Object.defineProperty(navigator,'webdriver',{get:function(){return undefined;},configurable:true});}catch(e){}",
                    null
                )
                if (!url.isNullOrBlank()) {
                    val displayUrl = if (url.startsWith("https://localhost/")) "about:blank" else url
                    currentLoadedUrl = displayUrl
                    onUrlChanged(displayUrl)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    lastMainFrameError = error?.description?.toString() ?: "Page load error"
                    isPageLoading = false
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                isPageLoading = false
                rendererGone = true
                if (webView === view) {
                    webView = null
                }
                if (stealthRegisteredWebView === view) {
                    stealthRegisteredWebView = null
                    stealthScriptHandler = null
                }
                onRendererGoneCallback?.invoke()
                return true
            }
        }
        if (!wasRecovering && (wv.url.isNullOrBlank() || wv.url == "about:blank")) {
            val tabOffsetMs = ((profileName?.lastOrNull()?.digitToIntOrNull() ?: 1) - 1).coerceIn(0, 3) * 140L
            wv.postDelayed({
                if (webView === wv && isStopped && (wv.url.isNullOrBlank() || wv.url == "about:blank")) {
                    runCatching {
                        wv.loadDataWithBaseURL("https://localhost/", STANDBY_HTML, "text/html", "utf-8", null)
                    }
                }
            }, tabOffsetMs)
        }
    }

    fun detachWebView(wv: WebView) {
        if (webView === wv) {
            webView = null
        }
        if (stealthRegisteredWebView === wv) {
            runCatching { stealthScriptHandler?.remove() }
            stealthScriptHandler = null
            stealthRegisteredWebView = null
        }
    }

    fun requestStop() {
        isStopped = true
        webView?.let { wv ->
            wv.post { applyRendererPriority(wv, important = false) }
        }
    }

    fun dispose() {
        requestStop()
        captchaSolverEngine?.close()
        captchaSolverEngine = null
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

    private suspend fun awaitMountedWebView(timeoutMs: Long = 7_500L): WebView {
        val deadline = System.currentTimeMillis() + timeoutMs
        var waitedForRecovery = false
        while (System.currentTimeMillis() < deadline) {
            checkNotStopped()
            val wv = webView
            if (!intentionalRebuildInProgress && wv != null && !rendererGone) {
                if (waitedForRecovery) {
                    throw RendererRecoveredException("WebView reattached cleanly")
                }
                return wv
            }
            if (!intentionalRebuildInProgress) {
                waitedForRecovery = true
            }
            delay(80L)
        }
        throw IllegalStateException("WebView is not mounted")
    }

    private suspend fun getWebViewUrl(): String {
        val wv = runCatching { awaitMountedWebView(4_000L) }.getOrNull() ?: webView
        return withContext(Dispatchers.Main) {
            wv?.url ?: currentLoadedUrl
        }
    }

    private suspend fun evalJs(script: String): String {
        for (attempt in 0..1) {
            val wv = awaitMountedWebView(7_500L)
            val result = withContext(Dispatchers.Main) {
                if (rendererGone || webView !== wv) return@withContext null
                withTimeoutOrNull(6_000L) {
                    suspendCancellableCoroutine<String> { cont ->
                        runCatching {
                            wv.evaluateJavascript(script) { raw ->
                                if (cont.isActive) {
                                    cont.resume(raw ?: "null")
                                }
                            }
                        }.onFailure {
                            if (cont.isActive) cont.resume("null")
                        }
                    }
                }
            }
            if (result != null) return result
            if (attempt == 0 && (rendererGone || webView !== wv)) {
                delay(150L)
                continue
            }
        }
        return "null"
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

    private fun buildCleanMobileUserAgent(context: Context): String {
        val (chromeFull, _) = getChromeVersions(context)
        return activeDeviceProfile.buildUserAgent(chromeFull)
    }

    private suspend fun rotateDeviceAndRebuildWebView(onLog: (String, Boolean) -> Unit) {
        checkNotStopped()
        deviceRotationCount++
        activeDeviceProfile = DeviceProfileCatalog.profileFor(tabNumber - 1, deviceRotationCount)
        sessionSeed = Random.nextInt(1, 30_000)
        if (!activeProfileName.isNullOrBlank()) {
            pendingDeleteProfileName = activeProfileName
        }
        profileGeneration++
        val label = currentDeviceLabel()
        val rebuildCb = onRequestWebViewRebuild
        if (rebuildCb != null) {
            val oldWv = webView
            intentionalRebuildInProgress = true
            try {
                withContext(Dispatchers.Main) {
                    rebuildCb.invoke()
                }
                val deadline = System.currentTimeMillis() + 5_000L
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    val cur = webView
                    if (cur != null && cur !== oldWv && !rendererGone) {
                        break
                    }
                    delay(50L)
                }
            } finally {
                intentionalRebuildInProgress = false
            }
        } else {
            val curWv = webView
            if (curWv != null) {
                withContext(Dispatchers.Main) {
                    runCatching {
                        curWv.settings.userAgentString = buildCleanMobileUserAgent(curWv.context)
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                            stealthScriptHandler?.remove()
                            val (chromeFull, chromeMajor) = getChromeVersions(curWv.context)
                            val stealthJs = activeDeviceProfile.buildDocumentStartStealthJs(chromeFull, chromeMajor, sessionSeed)
                            stealthScriptHandler = WebViewCompat.addDocumentStartJavaScript(curWv, stealthJs, setOf("*"))
                            stealthRegisteredWebView = curWv
                        }
                    }
                }
            }
        }
        onLog("Device rotated to $label with fresh browser profile.", false)
    }

    suspend fun wipeSessionAndCookies(
        loadStandbyAfterWipe: Boolean = true,
        forceCookieWipe: Boolean = false,
        log: (String) -> Unit = {}
    ) {
        withTimeoutOrNull(650L) {
            runCatching {
                evalJs(
                    """
                    (function() {
                      try { window.onbeforeunload = null; } catch(e) {}
                      try { localStorage.clear(); sessionStorage.clear(); } catch(e) {}
                      try {
                        if (typeof caches !== 'undefined') caches.keys().then(function(ks) { ks.forEach(function(k) { caches.delete(k); }); });
                        if (typeof indexedDB !== 'undefined' && indexedDB.databases) {
                          indexedDB.databases().then(function(dbs) { dbs.forEach(function(d) { if (d && d.name) indexedDB.deleteDatabase(d.name); }); });
                        }
                        if (navigator && navigator.serviceWorker && navigator.serviceWorker.getRegistrations) {
                          navigator.serviceWorker.getRegistrations().then(function(regs) { regs.forEach(function(r) { r.unregister(); }); });
                        }
                        if (navigator && navigator.credentials && navigator.credentials.preventSilentAccess) {
                          navigator.credentials.preventSilentAccess();
                        }
                      } catch(e) {}
                      return true;
                    })();
                    """.trimIndent()
                )
            }
        }
        // Unload active origin onto about:blank BEFORE clearing cookies so Meta/auth scripts cannot re-write flagged cookies
        withContext(Dispatchers.Main) {
            webView?.let { wv ->
                runCatching { wv.stopLoading() }
                runCatching { wv.loadUrl("about:blank") }
            }
            isPageLoading = false
            lastMainFrameError = null
        }
        delay(65)

        val canWipeCookies = multiProfileActive || forceCookieWipe || allowSharedCookieWipe()
        var clearedSharedOrIsolatedCookies = false

        val doCookieClear: suspend () -> Unit = {
            withContext(Dispatchers.Main) {
                val cm = activeCookieManager()
                if (canWipeCookies) {
                    clearedSharedOrIsolatedCookies = true
                    runCatching { cm.removeSessionCookies(null) }
                    withTimeoutOrNull(2_200L) {
                        suspendCancellableCoroutine<Unit> { cont ->
                            runCatching {
                                cm.removeAllCookies {
                                    runCatching { cm.flush() }
                                    if (cont.isActive) cont.resume(Unit)
                                }
                            }.onFailure {
                                if (cont.isActive) cont.resume(Unit)
                            }
                        }
                    }
                    // Fallback & thorough domain-cookie expiration across Meta/Facebook/Muse/Instagram origins
                    val metaDomains = listOf(
                        "https://www.meta.ai",
                        "https://meta.ai",
                        "https://m.meta.ai",
                        "https://auth.meta.com",
                        "https://www.meta.com",
                        "https://meta.com",
                        "https://login.meta.com",
                        "https://accountscenter.meta.com",
                        "https://muse.ai",
                        "https://www.muse.ai",
                        "https://www.facebook.com",
                        "https://m.facebook.com",
                        "https://facebook.com",
                        "https://graph.facebook.com",
                        "https://www.instagram.com"
                    )
                    val rootDomainAttrs = listOf(
                        "Path=/",
                        "Domain=.meta.com; Path=/",
                        "Domain=.meta.ai; Path=/",
                        "Domain=.facebook.com; Path=/",
                        "Domain=.muse.ai; Path=/"
                    )
                    for (domainUrl in metaDomains) {
                        val cookieHeader = runCatching { cm.getCookie(domainUrl) }.getOrNull().orEmpty()
                        if (cookieHeader.isNotBlank()) {
                            cookieHeader.split(";").forEach { pair ->
                                val name = pair.substringBefore("=").trim()
                                if (name.isNotEmpty()) {
                                    for (attr in rootDomainAttrs) {
                                        runCatching {
                                            cm.setCookie(domainUrl, "$name=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; $attr")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    runCatching { activeWebStorage().deleteAllData() }
                }
                runCatching {
                    cm.setAcceptCookie(true)
                    webView?.let { cm.setAcceptThirdPartyCookies(it, true) }
                    cm.flush()
                }
                webView?.let { wv ->
                    runCatching { WebViewDatabase.getInstance(wv.context).clearHttpAuthUsernamePassword() }
                    runCatching { wv.clearCache(true) }
                    runCatching { wv.clearFormData() }
                    runCatching { wv.clearHistory() }
                    if (loadStandbyAfterWipe) {
                        wv.loadDataWithBaseURL("https://localhost/", STANDBY_HTML, "text/html", "utf-8", null)
                    }
                }
            }
        }

        if (multiProfileActive) {
            doCookieClear()
        } else {
            sharedCookieWipeMutex.withLock {
                doCookieClear()
            }
        }

        delay(100)
        if (clearedSharedOrIsolatedCookies) {
            log("Cleared this tab's cookies, WebStorage, cache, and DOM storage.")
        } else {
            log("Cleared this tab's DOM storage, cache, and history (shared cookie jar preserved while other tab runs).")
        }
    }

    private suspend fun waitForLoadingToFinish(maxWaitMs: Long = 3_800L) {
        val deadline = System.currentTimeMillis() + maxWaitMs
        var readyCompleteStreak = 0
        while (System.currentTimeMillis() < deadline) {
            checkNotStopped()
            val state = evalJsJson(
                """
                (function() {
                  var rs = document.readyState || '';
                  var pb = document.querySelectorAll('[role="progressbar"], [aria-busy="true"], [data-visualcompletion="loading-state"], svg[aria-label*="Loading" i]');
                  var activeSpinner = false;
                  for (var i = 0; i < pb.length; i++) {
                    var r = pb[i].getBoundingClientRect();
                    if (r && r.width >= 8 && r.height >= 8) { activeSpinner = true; break; }
                  }
                  var hasControls = !!document.querySelector('a[href], button:not([disabled]), input:not([disabled]), [role="button"]:not([aria-disabled="true"])');
                  return JSON.stringify({
                    readyComplete: rs === 'complete',
                    loading: rs === 'loading',
                    spinner: activeSpinner,
                    hasControls: hasControls
                  });
                })();
                """.trimIndent()
            )
            val readyComplete = state?.optBoolean("readyComplete") == true
            val loadingDom = state?.optBoolean("loading") == true
            val spinner = state?.optBoolean("spinner") == true
            val hasControls = state?.optBoolean("hasControls") == true
            if (readyComplete && !spinner && (hasControls || lastLoadProgress >= 85)) {
                readyCompleteStreak++
                if (readyCompleteStreak >= 2) {
                    isPageLoading = false
                    return
                }
            } else {
                readyCompleteStreak = 0
            }
            if (!isPageLoading && !loadingDom && (!spinner || hasControls)) {
                return
            }
            delay(75L)
        }
    }

    private suspend fun navigateAndWait(url: String, settleMs: Long = 130L): String {
        checkNotStopped()
        lastTargetUrl = url
        val wv = awaitMountedWebView(7_500L)
        val parsed = runCatching { android.net.Uri.parse(url) }.getOrNull()
        val targetHost = parsed?.host?.lowercase().orEmpty().removePrefix("www.")
        val targetPathSeg = parsed?.path?.trim('/')?.substringAfterLast('/')?.lowercase().orEmpty()
        val isMetaFamilyTarget = targetHost.contains("meta.") || targetHost.contains("facebook.") || targetHost.contains("muse.ai")
        var startMs = System.currentTimeMillis()
        var retriedLoad = false
        withContext(Dispatchers.Main) {
            isPageLoading = true
            lastLoadProgress = 5
            lastMainFrameError = null
            wv.onResume()
            wv.evaluateJavascript("try{window.onbeforeunload=null;}catch(e){}", null)
            wv.loadUrl(url)
        }
        delay(60)
        val deadline = System.currentTimeMillis() + 22_000L
        while (System.currentTimeMillis() < deadline) {
            checkNotStopped()
            val curWv = webView
            if (curWv == null || rendererGone) {
                val recovered = awaitMountedWebView(7_500L)
                withContext(Dispatchers.Main) {
                    isPageLoading = true
                    lastMainFrameError = null
                    recovered.onResume()
                    recovered.loadUrl(url)
                }
                startMs = System.currentTimeMillis()
                delay(90)
                continue
            }
            val elapsed = System.currentTimeMillis() - startMs
            if (!retriedLoad && (lastMainFrameError != null || (elapsed > 8_500L && !isPageLoading && lastLoadProgress < 30))) {
                retriedLoad = true
                withContext(Dispatchers.Main) {
                    isPageLoading = true
                    lastMainFrameError = null
                    curWv.loadUrl(url)
                }
                startMs = System.currentTimeMillis()
                delay(140)
                continue
            }
            val readyInfo = evalJsJson(
                """
                (function() {
                  var txt = ((document.body && document.body.innerText) || '').trim();
                  var lower = txt.replace(/\s+/g, ' ').toLowerCase();
                  var href = (window.location.href || '').toLowerCase();
                  var hasInteractive = !!document.querySelector('a[href], button, input, [role="button"]');
                  var hasSpinner = !!document.querySelector('[role="progressbar"], [aria-busy="true"]');
                  var hasAccessDenied = lower.includes('you are not allowed to access this page at this time') || lower.includes('not allowed to access this page') || (lower.includes('access denied') && txt.length < 320);
                  var hasRateLimit = lower.includes('too many requests') || lower.includes("you're temporarily blocked") || lower.includes('temporarily blocked');
                  return JSON.stringify({
                    ready: document.readyState === 'complete',
                    interactive: document.readyState === 'interactive',
                    hasContent: txt.length > 16,
                    hasInteractive: hasInteractive,
                    hasSpinner: hasSpinner,
                    hasAccessDenied: hasAccessDenied,
                    hasRateLimit: hasRateLimit,
                    isStandby: href.startsWith('https://localhost/') || href === 'about:blank',
                    url: href
                  });
                })();
                """.trimIndent()
            )
            if (readyInfo != null) {
                if (readyInfo.optBoolean("hasAccessDenied", false)) {
                    isPageLoading = false
                    throw AccessDeniedResetException("You are not allowed to access this page at this time")
                }
                if (readyInfo.optBoolean("hasRateLimit", false)) {
                    isPageLoading = false
                    throw IllegalStateException("Rate limit detected during navigation")
                }
                val isStandby = readyInfo.optBoolean("isStandby", false)
                val ready = readyInfo.optBoolean("ready", false)
                val interactive = readyInfo.optBoolean("interactive", false)
                val hasContent = readyInfo.optBoolean("hasContent", false)
                val hasInteractive = readyInfo.optBoolean("hasInteractive", false)
                val hasSpinner = readyInfo.optBoolean("hasSpinner", false)
                val currentUrl = readyInfo.optString("url", "")
                val hostMatched = targetHost.isBlank() ||
                    currentUrl.contains(targetHost) ||
                    (isMetaFamilyTarget && elapsed > 450L && (currentUrl.contains("meta.com") || currentUrl.contains("meta.ai") || currentUrl.contains("facebook.com")))
                val pathMatched = targetPathSeg.isBlank() ||
                    currentUrl.contains(targetPathSeg) ||
                    (elapsed > 750L && !isPageLoading) ||
                    elapsed > 2200L
                val domReadyEnough = ready ||
                    (interactive && (hasInteractive || !hasSpinner) && elapsed > 550L) ||
                    (hasInteractive && elapsed > 650L) ||
                    (!isPageLoading && elapsed > 850L) ||
                    elapsed > 3000L
                if (!isStandby && hostMatched && pathMatched && (hasContent || hasInteractive) && domReadyEnough) {
                    isPageLoading = false
                    break
                }
            }
            delay(60)
        }
        waitTick(settleMs)
        return getWebViewUrl()
    }

    private suspend fun detectRateLimitOrBlock(): Pair<Boolean, String?> {
        val info = evalJsJson(
            """
            (function() {
              var u = (window.location.href || '').toLowerCase();
              var b = ((document.body && document.body.innerText) || '').replace(/[\u2018\u2019]/g, "'").replace(/\s+/g, ' ').toLowerCase();
              if (b.includes('join the waiting list for muse') || b.includes("isn't available in your country")) {
                return JSON.stringify({ accessDenied: false, limited: false, reason: '' });
              }
              var isHumanCheckpoint = u.includes('auth.meta.com/checkpoints') ||
                b.includes("confirm that you're human") ||
                b.includes('upload a verification selfie') ||
                b.includes('upload image') ||
                b.includes("i'm not a robot") ||
                b.includes('recaptcha') ||
                !!document.querySelector('iframe[src*="recaptcha" i], iframe[title*="reCAPTCHA" i], iframe[src*="bframe" i], input[type="file"]');
              if (isHumanCheckpoint) {
                var hardBlock = ['temporarily blocked', 'temporarily restricted', 'rate limit', 'http 429', 'try again later', 'account suspended', 'account disabled'];
                for (var hb = 0; hb < hardBlock.length; hb++) {
                  if (b.includes(hardBlock[hb])) return JSON.stringify({ accessDenied: false, limited: true, reason: hardBlock[hb] });
                }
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
                  var bodyLower = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').toLowerCase();
                  if (bodyLower.includes('you are not allowed to access this page at this time') || bodyLower.includes('not allowed to access this page') || (bodyLower.includes('access denied') && bodyLower.length < 320)) return '__META_ACCESS_DENIED__';
                  var roots = [document];
                  try {
                    var maybeHost = document.querySelectorAll('*');
                    var cap = Math.min(maybeHost.length, 450);
                    for (var hi = 0; hi < cap; hi++) {
                      if (maybeHost[hi].shadowRoot) roots.push(maybeHost[hi].shadowRoot);
                    }
                  } catch(e) {}
                  var queryDeep = function(sel) {
                    var out = [];
                    for (var r = 0; r < roots.length; r++) {
                      try {
                        var nl = roots[r].querySelectorAll(sel);
                        for (var j = 0; j < nl.length; j++) out.push(nl[j]);
                      } catch(e) {}
                    }
                    return out;
                  };
                  var vv = window.visualViewport;
                  var vw = (vv && vv.width > 0) ? vv.width : (window.innerWidth || 1080);
                  var isVisible = function(node) {
                    if (!node || !node.isConnected) return false;
                    if (node.getClientRects && node.getClientRects().length === 0) return false;
                    var r = node.getBoundingClientRect();
                    if (!r || r.width < 2 || r.height < 2) return false;
                    if (r.right <= 2 || r.left >= vw - 2) return false;
                    if (node.closest && node.closest('[aria-hidden="true"], [inert]')) return false;
                    var cur = node;
                    for (var depth = 0; depth < 6 && cur && cur.nodeType === 1 && cur.tagName !== 'BODY'; depth++) {
                      try {
                        var st = window.getComputedStyle(cur);
                        if (st.display === 'none' || st.visibility === 'hidden' || st.visibility === 'collapse' || st.opacity === '0') return false;
                      } catch(e) {}
                      cur = cur.parentElement;
                    }
                    return true;
                  };
                  var getLabel = function(node) {
                    return (node.innerText || node.textContent || node.value || node.getAttribute('aria-label') || '')
                      .replace(/[\u200B-\u200D\uFEFF]/g, '').replace(/\s+/g, ' ').trim().toLowerCase();
                  };
                  var interactiveNodes = null;
                  var allTextCandidates = null;
                  var getInteractive = function() {
                    if (!interactiveNodes) {
                      interactiveNodes = queryDeep('a, button, [role="button"], [role="link"], input[type="button"], input[type="submit"], [tabindex="0"]').filter(isVisible);
                    }
                    return interactiveNodes;
                  };
                  var getTextCandidates = function() {
                    if (!allTextCandidates) {
                      allTextCandidates = queryDeep('h1, h2, h3, h4, p, span, label, div');
                    }
                    return allTextCandidates;
                  };
                  for (var tIdx = 0; tIdx < targetList.length; tIdx++) {
                    var target = targetList[tIdx];
                    if (!target) continue;
                    var looksLikeCss = target.indexOf('[') >= 0 || target.indexOf('.') >= 0 || target.indexOf('#') >= 0 || target.indexOf('>') >= 0 || target.startsWith('input') || target.startsWith('button') || target.startsWith('select') || target.startsWith('a[');
                    if (looksLikeCss) {
                      try {
                        if (queryDeep(target).some(isVisible)) return target;
                      } catch(e) {}
                    }
                    var needle = String(target).replace(/\s+/g, ' ').trim().toLowerCase();
                    if (!needle) continue;
                    if (getInteractive().some(function(n) { var l = getLabel(n); return l === needle || l.includes(needle); })) return target;
                    if (bodyLower.includes(needle)) {
                      var tc = getTextCandidates();
                      for (var ti = 0; ti < tc.length; ti++) {
                        var l = getLabel(tc[ti]);
                        if ((l === needle || l.includes(needle)) && isVisible(tc[ti])) return target;
                      }
                    }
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
            val pollGap = if (isPageLoading) 160L else 110L
            waitTick(rem.coerceAtMost(pollGap))
        }
        return null
    }

    private suspend fun clickElement(targets: List<String>, waitForEnabledMs: Long = 4000L): JSONObject {
        val targetsJson = JSONArray(targets).toString()
        val deadline = System.currentTimeMillis() + waitForEnabledMs
        var lastError = "Clickable element not found"

        while (true) {
            checkNotStopped()
            val res = evalJsJson(
                """
                (function() {
                  var targetList = $targetsJson;
                  var roots = [document];
                  try {
                    var maybeHost = document.querySelectorAll('*');
                    var cap = Math.min(maybeHost.length, 450);
                    for (var hi = 0; hi < cap; hi++) {
                      if (maybeHost[hi].shadowRoot) roots.push(maybeHost[hi].shadowRoot);
                    }
                  } catch(e) {}
                  var queryDeep = function(sel) {
                    var out = [];
                    for (var r = 0; r < roots.length; r++) {
                      try {
                        var nl = roots[r].querySelectorAll(sel);
                        for (var j = 0; j < nl.length; j++) out.push(nl[j]);
                      } catch(e) {}
                    }
                    return out;
                  };
                  var vv0 = window.visualViewport;
                  var vw0 = (vv0 && vv0.width > 0) ? vv0.width : (window.innerWidth || 1080);
                  var isVisible = function(node) {
                    if (!node || !node.isConnected) return false;
                    if (node.getClientRects && node.getClientRects().length === 0) return false;
                    var r = node.getBoundingClientRect();
                    if (!r || r.width < 2 || r.height < 2) return false;
                    if (r.right <= 2 || r.left >= vw0 - 2) return false;
                    if (node.closest && node.closest('[aria-hidden="true"], [inert]')) return false;
                    var cur = node;
                    for (var depth = 0; depth < 6 && cur && cur.nodeType === 1 && cur.tagName !== 'BODY'; depth++) {
                      try {
                        var st = window.getComputedStyle(cur);
                        if (st.display === 'none' || st.visibility === 'hidden' || st.visibility === 'collapse' || st.opacity === '0') return false;
                      } catch(e) {}
                      cur = cur.parentElement;
                    }
                    return true;
                  };
                  var isEnabled = function(node) {
                    return !node.disabled && node.getAttribute('aria-disabled') !== 'true' && !(node.closest && node.closest('[aria-disabled="true"]'));
                  };
                  var isOnTop = function(n) {
                    var r = n.getBoundingClientRect();
                    var vv = window.visualViewport;
                    var iw = (vv && vv.width > 0) ? vv.width : window.innerWidth;
                    var ih = (vv && vv.height > 0) ? vv.height : window.innerHeight;
                    var cx = r.left + r.width / 2;
                    var cy = r.top + r.height / 2;
                    if (cx <= 0 || cy <= 0 || cx >= iw || cy >= ih) return false;
                    var doc = n.ownerDocument || document;
                    var topEl = doc.elementFromPoint(cx, cy);
                    if (!topEl) return true;
                    return n === topEl || n.contains(topEl) || topEl.contains(n);
                  };
                  var getLabel = function(node) {
                    return (node.innerText || node.textContent || node.value || node.getAttribute('aria-label') || '')
                      .replace(/[\u200B-\u200D\uFEFF]/g, '').replace(/\s+/g, ' ').trim().toLowerCase();
                  };
                  var pickSmallest = function(list) {
                    if (!list || list.length === 0) return null;
                    return list.slice().sort(function(a, b) {
                      var aTop = isOnTop(a) ? 0 : 1;
                      var bTop = isOnTop(b) ? 0 : 1;
                      if (aTop !== bTop) return aTop - bTop;
                      var la = getLabel(a).length;
                      var lb = getLabel(b).length;
                      if (la !== lb) return la - lb;
                      var ra = a.getBoundingClientRect();
                      var rb = b.getBoundingClientRect();
                      return (ra.width * ra.height) - (rb.width * rb.height);
                    })[0];
                  };
                  var interactiveQuery = 'a, button, label, [role="button"], [role="link"], [role="radio"], [role="option"], [role="menuitem"], [role="listitem"], [aria-haspopup], input[type="button"], input[type="submit"], input[type="radio"], input[type="checkbox"], [tabindex="0"]';
                  var clickableClosest = 'a, button, label, [role="button"], [role="link"], [role="radio"], [role="option"], [role="menuitem"], [role="listitem"], [tabindex="0"], input[type="button"], input[type="submit"], input[type="radio"]';
                  var interactive = queryDeep(interactiveQuery).filter(function(n) { return isVisible(n) && isEnabled(n); });
                  var el = null;
                  for (var i = 0; i < targetList.length && !el; i++) {
                    var target = targetList[i];
                    if (!target) continue;
                    var looksLikeCss = target.indexOf('[') >= 0 || target.indexOf('.') >= 0 || target.indexOf('#') >= 0 || target.indexOf('>') >= 0 || target.startsWith('input') || target.startsWith('button') || target.startsWith('a[');
                    if (looksLikeCss) {
                      try {
                        var bySel = queryDeep(target).filter(function(n) { return isVisible(n) && isEnabled(n); });
                        if (bySel.length > 0) { el = pickSmallest(bySel); break; }
                      } catch(e) {}
                    }
                    var needle = String(target).replace(/\s+/g, ' ').trim().toLowerCase();
                    if (!needle) continue;
                    var exactHits = interactive.filter(function(n) { return getLabel(n) === needle; });
                    if (exactHits.length > 0) { el = pickSmallest(exactHits); break; }
                  }
                  for (var j = 0; j < targetList.length && !el; j++) {
                    var t2 = targetList[j];
                    if (!t2) continue;
                    var n2 = String(t2).replace(/\s+/g, ' ').trim().toLowerCase();
                    if (!n2) continue;
                    var incHits = interactive.filter(function(n) { return getLabel(n).includes(n2); });
                    if (incHits.length > 0) { el = pickSmallest(incHits); break; }
                  }
                  var fbRaw = null;
                  for (var k = 0; k < targetList.length && !el; k++) {
                    var t3 = targetList[k];
                    if (!t3) continue;
                    var n3 = String(t3).replace(/\s+/g, ' ').trim().toLowerCase();
                    if (!n3) continue;
                    if (!fbRaw) fbRaw = queryDeep('span, div, label, p');
                    var fbExact = [];
                    var fbInc = [];
                    for (var fi = 0; fi < fbRaw.length; fi++) {
                      var fn = fbRaw[fi];
                      var fl = getLabel(fn);
                      if (fl === n3) { if (isVisible(fn)) fbExact.push(fn); }
                      else if (fl.includes(n3)) { if (isVisible(fn)) fbInc.push(fn); }
                    }
                    var hit = pickSmallest(fbExact) || pickSmallest(fbInc);
                    if (hit) {
                      var ancestor = hit.closest(clickableClosest);
                      if (ancestor && isVisible(ancestor) && isEnabled(ancestor)) {
                        el = ancestor;
                        break;
                      }
                      var p = hit;
                      for (var d = 0; d < 4 && p && p !== document.body; d++) {
                        try {
                          var pst = window.getComputedStyle(p);
                          var pr = p.getBoundingClientRect();
                          if ((pst.cursor === 'pointer' || d === 0) && isVisible(p) && isEnabled(p) && pr.width >= 20 && pr.height >= 16 && pr.width <= window.innerWidth * 0.99 && pr.height <= Math.max(window.innerHeight * 0.58, 160)) {
                            el = p;
                            break;
                          }
                        } catch(e) {}
                        p = p.parentElement;
                      }
                      if (el) break;
                    }
                  }
                  if (!el) return JSON.stringify({ ok: false, error: 'Element not found: ' + targetList.join(' | ') });
                  var clickable = el.closest(clickableClosest) || el;
                  if (clickable.tagName === 'A' && clickable.getAttribute('target') === '_blank') {
                    clickable.setAttribute('target', '_self');
                  }
                  if (clickable.scrollIntoView) clickable.scrollIntoView({ block: 'center', inline: 'center', behavior: 'auto' });
                  if (clickable.focus) { try { clickable.focus({ preventScroll: true }); } catch(e) { clickable.focus(); } }
                  var r = clickable.getBoundingClientRect();
                  var vv = window.visualViewport;
                  var ox = vv ? (vv.offsetLeft || 0) : 0;
                  var oy = vv ? (vv.offsetTop || 0) : 0;
                  var iw = (vv && vv.width > 0) ? vv.width : window.innerWidth;
                  var ih = (vv && vv.height > 0) ? vv.height : window.innerHeight;
                  var cx = r.left + r.width / 2 - ox;
                  var cy = r.top + r.height / 2 - oy;
                  var onTop = isOnTop(clickable);
                  var opts = { bubbles: true, cancelable: true, composed: true, view: window, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2, button: 0 };
                  try {
                    if (typeof Touch !== 'undefined' && typeof TouchEvent !== 'undefined') {
                      var tObj = new Touch({ identifier: 1, target: clickable, clientX: opts.clientX, clientY: opts.clientY, pageX: opts.clientX + window.scrollX, pageY: opts.clientY + window.scrollY });
                      clickable.dispatchEvent(new TouchEvent('touchstart', { bubbles: true, cancelable: true, composed: true, touches: [tObj], targetTouches: [tObj], changedTouches: [tObj] }));
                      clickable.dispatchEvent(new TouchEvent('touchend', { bubbles: true, cancelable: true, composed: true, touches: [], targetTouches: [], changedTouches: [tObj] }));
                    }
                  } catch(e) {}
                  try { clickable.dispatchEvent(new PointerEvent('pointerdown', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
                  clickable.dispatchEvent(new MouseEvent('mousedown', opts));
                  try { clickable.dispatchEvent(new PointerEvent('pointerup', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
                  clickable.dispatchEvent(new MouseEvent('mouseup', opts));
                  clickable.click();
                  var linkEl = clickable.tagName === 'A' ? clickable : (clickable.querySelector('a[href]') || (clickable.closest && clickable.closest('a[href]')));
                  var resolvedHref = (linkEl && (linkEl.href || linkEl.getAttribute('href'))) || clickable.href || clickable.getAttribute('href') || '';
                  return JSON.stringify({
                    ok: true,
                    onTop: onTop,
                    tag: clickable.tagName || '',
                    text: (clickable.innerText || clickable.textContent || '').trim().slice(0, 60),
                    href: resolvedHref,
                    cx: cx,
                    cy: cy,
                    iw: iw,
                    ih: ih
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
            waitTick(rem.coerceAtMost(110L))
        }
        throw IllegalStateException(lastError)
    }

    private suspend fun measureElementCenter(targets: List<String>): JSONObject? {
        val targetsJson = JSONArray(targets).toString()
        val firstPass = evalJsJson(
            """
            (function() {
              var targetList = $targetsJson;
              var roots = [document];
              try {
                var maybeHost = document.querySelectorAll('*');
                var cap = Math.min(maybeHost.length, 450);
                for (var hi = 0; hi < cap; hi++) {
                  if (maybeHost[hi].shadowRoot) roots.push(maybeHost[hi].shadowRoot);
                }
              } catch(e) {}
              var queryDeep = function(sel) {
                var out = [];
                for (var r = 0; r < roots.length; r++) {
                  try {
                    var nl = roots[r].querySelectorAll(sel);
                    for (var j = 0; j < nl.length; j++) out.push(nl[j]);
                  } catch(e) {}
                }
                return out;
              };
              var vv0 = window.visualViewport;
              var vw0 = (vv0 && vv0.width > 0) ? vv0.width : (window.innerWidth || 1080);
              var isVisible = function(node) {
                if (!node || !node.isConnected) return false;
                if (node.getClientRects && node.getClientRects().length === 0) return false;
                var r = node.getBoundingClientRect();
                if (!r || r.width < 2 || r.height < 2) return false;
                if (r.right <= 2 || r.left >= vw0 - 2) return false;
                if (node.closest && node.closest('[aria-hidden="true"], [inert]')) return false;
                var cur = node;
                for (var depth = 0; depth < 6 && cur && cur.nodeType === 1 && cur.tagName !== 'BODY'; depth++) {
                  try {
                    var st = window.getComputedStyle(cur);
                    if (st.display === 'none' || st.visibility === 'hidden' || st.visibility === 'collapse' || st.opacity === '0') return false;
                  } catch(e) {}
                  cur = cur.parentElement;
                }
                return true;
              };
              var isEnabled = function(node) {
                return !node.disabled && node.getAttribute('aria-disabled') !== 'true' && !(node.closest && node.closest('[aria-disabled="true"]'));
              };
              var getLabel = function(node) {
                return (node.innerText || node.textContent || node.value || node.getAttribute('aria-label') || '')
                  .replace(/[\u200B-\u200D\uFEFF]/g, '').replace(/\s+/g, ' ').trim().toLowerCase();
              };
              var interactiveQuery = 'a, button, label, [role="button"], [role="link"], [role="radio"], [role="option"], [role="menuitem"], [role="listitem"], [aria-haspopup], input[type="button"], input[type="submit"], [tabindex="0"]';
              var clickableClosest = 'a, button, label, [role="button"], [role="link"], [role="radio"], [role="option"], [role="menuitem"], [role="listitem"], [tabindex="0"], input[type="button"], input[type="submit"]';
              var interactive = queryDeep(interactiveQuery).filter(function(n) { return isVisible(n) && isEnabled(n); });
              var el = null;
              for (var i = 0; i < targetList.length && !el; i++) {
                var target = targetList[i];
                if (!target) continue;
                var looksLikeCss = target.indexOf('[') >= 0 || target.indexOf('.') >= 0 || target.indexOf('#') >= 0 || target.indexOf('>') >= 0 || target.startsWith('input') || target.startsWith('button') || target.startsWith('a[');
                if (looksLikeCss) {
                  try {
                    var bySel = queryDeep(target).filter(function(n) { return isVisible(n) && isEnabled(n); });
                    if (bySel.length > 0) { el = bySel[0]; break; }
                  } catch(e) {}
                }
                var needle = String(target).replace(/\s+/g, ' ').trim().toLowerCase();
                if (!needle) continue;
                var exactHits = interactive.filter(function(n) { return getLabel(n) === needle; });
                if (exactHits.length > 0) { el = exactHits[0]; break; }
              }
              for (var j = 0; j < targetList.length && !el; j++) {
                var n2 = String(targetList[j] || '').replace(/\s+/g, ' ').trim().toLowerCase();
                if (!n2) continue;
                var incHits = interactive.filter(function(n) { return getLabel(n).includes(n2); });
                if (incHits.length > 0) { el = incHits[0]; break; }
              }
              if (!el) return JSON.stringify({ ok: false });
              var clickable = el.closest(clickableClosest) || el;
              var r = clickable.getBoundingClientRect();
              var vv = window.visualViewport;
              var ox = vv ? (vv.offsetLeft || 0) : 0;
              var oy = vv ? (vv.offsetTop || 0) : 0;
              var iw = (vv && vv.width > 0) ? vv.width : window.innerWidth;
              var ih = (vv && vv.height > 0) ? vv.height : window.innerHeight;
              var cy0 = r.top + r.height / 2 - oy;
              var scrolled = false;
              if (cy0 < 8 || cy0 > ih - 8) {
                if (clickable.scrollIntoView) clickable.scrollIntoView({ block: 'center', behavior: 'auto' });
                scrolled = true;
                r = clickable.getBoundingClientRect();
                vv = window.visualViewport;
                ox = vv ? (vv.offsetLeft || 0) : 0;
                oy = vv ? (vv.offsetTop || 0) : 0;
                iw = (vv && vv.width > 0) ? vv.width : window.innerWidth;
                ih = (vv && vv.height > 0) ? vv.height : window.innerHeight;
              }
              var linkEl = clickable.tagName === 'A' ? clickable : (clickable.querySelector('a[href]') || (clickable.closest && clickable.closest('a[href]')));
              var resolvedHref = (linkEl && (linkEl.href || linkEl.getAttribute('href'))) || clickable.href || clickable.getAttribute('href') || '';
              return JSON.stringify({
                ok: true,
                scrolled: scrolled,
                text: (clickable.innerText || clickable.textContent || '').trim().slice(0, 60),
                href: resolvedHref,
                cx: r.left + r.width / 2 - ox,
                cy: r.top + r.height / 2 - oy,
                iw: iw,
                ih: ih
              });
            })();
            """.trimIndent()
        )
        if (firstPass != null && firstPass.optBoolean("ok") && firstPass.optBoolean("scrolled")) {
            delay(70)
            return measureElementCenterNoScroll(targets) ?: firstPass
        }
        return firstPass
    }

    private suspend fun measureElementCenterNoScroll(targets: List<String>): JSONObject? {
        val targetsJson = JSONArray(targets).toString()
        return evalJsJson(
            """
            (function() {
              var targetList = $targetsJson;
              var interactiveQuery = 'a, button, label, [role="button"], [role="link"], [role="radio"], [role="option"], [role="menuitem"], [role="listitem"], [aria-haspopup], input[type="button"], input[type="submit"], [tabindex="0"]';
              var clickableClosest = 'a, button, label, [role="button"], [role="link"], [role="radio"], [role="option"], [role="menuitem"], [role="listitem"], [tabindex="0"], input[type="button"], input[type="submit"]';
              var isVis = function(node) {
                if (!node || !node.isConnected) return false;
                var r = node.getBoundingClientRect();
                return r && r.width >= 2 && r.height >= 2;
              };
              var getLabel = function(node) {
                return (node.innerText || node.textContent || node.value || node.getAttribute('aria-label') || '')
                  .replace(/[\u200B-\u200D\uFEFF]/g, '').replace(/\s+/g, ' ').trim().toLowerCase();
              };
              var interactive = Array.from(document.querySelectorAll(interactiveQuery)).filter(isVis);
              var el = null;
              for (var i = 0; i < targetList.length && !el; i++) {
                var t = targetList[i];
                if (!t) continue;
                var looksLikeCss = t.indexOf('[') >= 0 || t.indexOf('.') >= 0 || t.indexOf('#') >= 0 || t.indexOf('>') >= 0 || t.startsWith('input') || t.startsWith('button') || t.startsWith('a[');
                if (looksLikeCss) {
                  try {
                    var bySel = Array.from(document.querySelectorAll(t)).filter(isVis);
                    if (bySel.length > 0) { el = bySel[0]; break; }
                  } catch(e) {}
                }
                var needle = String(t).replace(/\s+/g, ' ').trim().toLowerCase();
                el = interactive.find(function(n) { return getLabel(n) === needle; }) || null;
              }
              for (var j = 0; j < targetList.length && !el; j++) {
                var n2 = String(targetList[j] || '').replace(/\s+/g, ' ').trim().toLowerCase();
                if (!n2) continue;
                el = interactive.find(function(n) { return getLabel(n).includes(n2); }) || null;
              }
              if (!el) return JSON.stringify({ ok: false });
              var clickable = el.closest(clickableClosest) || el;
              var r = clickable.getBoundingClientRect();
              var vv = window.visualViewport;
              var ox = vv ? (vv.offsetLeft || 0) : 0;
              var oy = vv ? (vv.offsetTop || 0) : 0;
              var iw = (vv && vv.width > 0) ? vv.width : window.innerWidth;
              var ih = (vv && vv.height > 0) ? vv.height : window.innerHeight;
              var linkEl = clickable.tagName === 'A' ? clickable : (clickable.querySelector('a[href]') || (clickable.closest && clickable.closest('a[href]')));
              var resolvedHref = (linkEl && (linkEl.href || linkEl.getAttribute('href'))) || clickable.href || clickable.getAttribute('href') || '';
              return JSON.stringify({
                ok: true,
                text: (clickable.innerText || clickable.textContent || '').trim().slice(0, 60),
                href: resolvedHref,
                cx: r.left + r.width / 2 - ox,
                cy: r.top + r.height / 2 - oy,
                iw: iw,
                ih: ih
              });
            })();
            """.trimIndent()
        )
    }

    private suspend fun getDomFingerprint(): String {
        return evalJsString(
            """
            (function() {
              var u = (window.location.href || '');
              var t = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').trim();
              return u + '|' + t.length + '|' + t.slice(0, 120);
            })();
            """.trimIndent()
        ).orEmpty()
    }

    private suspend fun clickUntilNextScreen(
        clickTargets: List<String>,
        nextTargets: List<String>,
        maxClicks: Int = 5,
        perClickWaitMs: Long = 1800L,
        finalPollMs: Long = LONG_POLL_MS
    ) {
        if (waitForElement(nextTargets, 80L) != null) return
        val dismissOverlays = listOf(
            "Decline optional cookies",
            "Only allow essential cookies",
            "Allow all cookies",
            "Not now",
            "Continue on web",
            "Stay on web"
        )
        for (clickTry in 1..maxClicks) {
            checkNotStopped()
            if (isPageLoading) {
                waitForLoadingToFinish(1_800L)
            }
            if (waitForElement(nextTargets, 80L) != null) return

            val urlBefore = getWebViewUrl()
            val fpBefore = getDomFingerprint()
            val blockingBanner = waitForElement(dismissOverlays, 75L)
            if (blockingBanner != null &&
                clickTargets.none { it.equals(blockingBanner, ignoreCase = true) } &&
                nextTargets.none { it.equals(blockingBanner, ignoreCase = true) }
            ) {
                runCatching { clickElement(listOf(blockingBanner), 800L) }
                waitTick(160L)
                if (waitForElement(nextTargets, 160L) != null) return
            }

            val clicked = runCatching { clickElement(clickTargets, 1600L) }.getOrNull()
            // Fast change detection: poll up to 280ms for immediate transition before native fallback tap
            val reactDeadline = System.currentTimeMillis() + 280L
            while (System.currentTimeMillis() < reactDeadline) {
                if (waitForElement(nextTargets, 60L) != null) return
                if (isPageLoading || getWebViewUrl() != urlBefore || getDomFingerprint() != fpBefore) break
                delay(55L)
            }

            val urlAfterDom = getWebViewUrl()
            val fpAfterDom = getDomFingerprint()
            val shouldFallbackTap = !isPageLoading && urlAfterDom == urlBefore && fpAfterDom == fpBefore &&
                (clicked == null || !clicked.optBoolean("onTop", true) || clickTry >= 1)
            if (shouldFallbackTap) {
                val fresh = measureElementCenter(clickTargets)?.takeIf { it.optBoolean("ok") } ?: clicked
                if (fresh != null) {
                    val cx = fresh.optDouble("cx", -1.0)
                    val cy = fresh.optDouble("cy", -1.0)
                    val iw = fresh.optDouble("iw", 0.0)
                    val ih = fresh.optDouble("ih", 0.0)
                    if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                        tapWebViewAtCssPoint(cx, cy, iw, ih)
                        waitTick(220L)
                        if (waitForElement(nextTargets, 320L) != null) return
                    }
                }
                if (clickTry >= 2 && !isPageLoading && getWebViewUrl() == urlBefore && getDomFingerprint() == fpBefore) {
                    pressEnterOnWebView()
                    waitTick(220L)
                }
            }
            if (isPageLoading) {
                waitForLoadingToFinish(perClickWaitMs)
            }
            if (waitForElement(nextTargets, perClickWaitMs) != null) return
        }
        waitForElement(nextTargets, finalPollMs)
            ?: throw IllegalStateException("Timed out waiting for next screen after $maxClicks click attempts")
    }

    private suspend fun getInputValueBySelectors(selectors: List<String>): String? {
        val selArray = JSONArray(selectors).toString()
        return evalJsString(
            """
            (function() {
              var selList = $selArray;
              var queryDeep = function(s) {
                var out = [];
                var visit = function(root) {
                  if (!root || typeof root.querySelectorAll !== 'function') return;
                  try { out.push.apply(out, Array.from(root.querySelectorAll(s))); } catch(e) {}
                  var all = root.querySelectorAll('*');
                  for (var i = 0; i < all.length; i++) {
                    if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                    if (all[i] && all[i].tagName === 'IFRAME') {
                      try { if (all[i].contentDocument) visit(all[i].contentDocument); } catch(e) {}
                    }
                  }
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
              for (var i = 0; i < selList.length; i++) {
                var hits = queryDeep(selList[i]).filter(function(n) { return isVisible(n) && !n.disabled; });
                if (hits.length > 0) return String(hits[0].value || '');
              }
              return null;
            })();
            """.trimIndent()
        )
    }

    private suspend fun fillInput(
        selectors: List<String>,
        value: String,
        matchDigitsOnly: Boolean = false
    ) {
        val selArray = JSONArray(selectors).toString()
        val valQuoted = JSONObject.quote(value)
        val targetDigits = value.filter { it.isDigit() }

        repeat(5) { attempt ->
            checkNotStopped()
            val res = evalJsJson(
                """
                (function() {
                  var selList = $selArray;
                  var val = $valQuoted;
                  var queryDeep = function(s) {
                    var out = [];
                    var visit = function(root) {
                      if (!root || typeof root.querySelectorAll !== 'function') return;
                      try { out.push.apply(out, Array.from(root.querySelectorAll(s))); } catch(e) {}
                      var all = root.querySelectorAll('*');
                      for (var i = 0; i < all.length; i++) {
                        if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                        if (all[i] && all[i].tagName === 'IFRAME') {
                          try { if (all[i].contentDocument) visit(all[i].contentDocument); } catch(e) {}
                        }
                      }
                    };
                    visit(document);
                    return out;
                  };
                  var isVisible = function(n) {
                    if (!n) return false;
                    if (n.closest && n.closest('[aria-hidden="true"], [inert]')) return false;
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
                      i.name || '', i.id || '', i.placeholder || '',
                      i.getAttribute('aria-label') || '', i.getAttribute('autocomplete') || ''
                    ];
                    var labelledBy = i.getAttribute('aria-labelledby');
                    if (labelledBy) {
                      labelledBy.split(/\s+/).forEach(function(lid) {
                        var le = document.getElementById(lid);
                        if (le) parts.push(le.innerText || le.textContent || '');
                      });
                    }
                    var p = i.parentElement;
                    for (var depth = 0; depth < 3 && p; depth++) {
                      var nested = p.querySelectorAll ? p.querySelectorAll('input').length : 99;
                      if (nested <= 1) parts.push(p.innerText || p.textContent || '');
                      p = p.parentElement;
                    }
                    return parts.join(' ').replace(/\s+/g, ' ').toLowerCase();
                  };

                  var el = null;
                  for (var sIdx = 0; sIdx < selList.length && !el; sIdx++) {
                    var candidates = queryDeep(selList[sIdx]);
                    el = candidates.find(function(n) { return isVisible(n) && !n.disabled && !n.readOnly; })
                      || candidates.find(function(n) { return isVisible(n) && !n.disabled; });
                  }
                  if (!el) {
                    var allEditable = queryDeep('input:not([type="hidden"]):not([type="password"]):not([type="checkbox"]):not([type="radio"]):not([type="submit"]):not([type="button"])')
                      .filter(function(n) { return isVisible(n) && !n.disabled && !n.readOnly; });
                    el = allEditable.find(function(n) {
                      var m = getMeta(n);
                      return m.includes('email') || m.includes('mobile') || m.includes('phone') || m.includes('number') || m.includes('contact');
                    }) || (allEditable.length === 1 ? allEditable[0] : null);
                  }
                  if (!el) return JSON.stringify({ ok: false, error: 'Input not found' });

                  if (el.scrollIntoView) el.scrollIntoView({ block: 'center', behavior: 'auto' });
                  el.focus();
                  if (el.click) try { el.click(); } catch(e) {}
                  var win = (el.ownerDocument && el.ownerDocument.defaultView) || window;
                  var proto = el instanceof win.HTMLTextAreaElement ? win.HTMLTextAreaElement.prototype : win.HTMLInputElement.prototype;
                  var setter = (Object.getOwnPropertyDescriptor(proto, 'value') || {}).set;
                  var resetTracker = function(n) { try { if (n._valueTracker && n._valueTracker.setValue) n._valueTracker.setValue('__reset__'); } catch(e) {} };
                  resetTracker(el);
                  if (setter) setter.call(el, val); else el.value = val;
                  try {
                    el.dispatchEvent(new win.InputEvent('input', { bubbles: true, cancelable: true, composed: true, inputType: 'insertText', data: val }));
                  } catch(e) {
                    el.dispatchEvent(new win.Event('input', { bubbles: true }));
                  }
                  el.dispatchEvent(new win.Event('change', { bubbles: true }));
                  return JSON.stringify({ ok: true, value: String(el.value || '') });
                })();
                """.trimIndent()
            )
            waitTick(80L)
            val liveVal = getInputValueBySelectors(selectors) ?: res?.optString("value", "").orEmpty()
            val retained = liveVal.trim() == value.trim() ||
                (matchDigitsOnly && targetDigits.length >= 6 && liveVal.filter { it.isDigit() }.endsWith(targetDigits))
            if (retained) return
            if (attempt < 4) waitTick(90L)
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
                  var setter = (Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value') || {}).set;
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
                waitTick(160L)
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
                var setter = (Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value') || {}).set;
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
                waitTick(140L)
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
                        if (item.scrollIntoView) item.scrollIntoView({ block: 'center', behavior: 'auto' });
                        item.click();
                      }
                      return true;
                    })();
                    """.trimIndent()
                )
                waitTick(100L)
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

                  if (nInput.scrollIntoView) nInput.scrollIntoView({ block: 'center', behavior: 'auto' });
                  nInput.focus();
                  try { nInput.click(); } catch(e) {}
                  try { if (nInput._valueTracker && nInput._valueTracker.setValue) nInput._valueTracker.setValue('__reset__'); } catch(e) {}
                  var setter = (Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value') || {}).set;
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
                    waitTick(180L)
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
            if (attempt < 4) waitTick(180L)
        }
        throw IllegalStateException("Could not fill Name (Optional) field on Meta AI details page")
    }

    private suspend fun tapWebViewAtCssPoint(cx: Double, cy: Double, innerW: Double, innerH: Double) {
        var wv = webView ?: runCatching { awaitMountedWebView(2_000L) }.getOrNull() ?: return
        if (innerW <= 0.0 || innerH <= 0.0) return
        var coords = withContext(Dispatchers.Main) {
            if (wv.width < 10 || wv.height < 10) return@withContext null
            wv.isFocusable = true
            wv.isFocusableInTouchMode = true
            if (!wv.hasFocus()) wv.requestFocus()
            val x = (cx * (wv.width.toDouble() / innerW)).toFloat().coerceIn(2f, (wv.width - 2).toFloat())
            val y = (cy * (wv.height.toDouble() / innerH)).toFloat().coerceIn(2f, (wv.height - 2).toFloat())
            x to y
        }
        if (coords == null) {
            delay(70)
            wv = webView ?: return
            coords = withContext(Dispatchers.Main) {
                if (wv.width < 10 || wv.height < 10) return@withContext null
                if (!wv.hasFocus()) wv.requestFocus()
                val x = (cx * (wv.width.toDouble() / innerW)).toFloat().coerceIn(2f, (wv.width - 2).toFloat())
                val y = (cy * (wv.height.toDouble() / innerH)).toFloat().coerceIn(2f, (wv.height - 2).toFloat())
                x to y
            } ?: return
        }
        val downTime = SystemClock.uptimeMillis()
        withContext(Dispatchers.Main) {
            val props = arrayOf(
                MotionEvent.PointerProperties().apply {
                    id = 0
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            )
            val pCoords = arrayOf(
                MotionEvent.PointerCoords().apply {
                    x = coords.first
                    y = coords.second
                    pressure = 1.0f
                    size = 1.0f
                    touchMajor = 12f
                    touchMinor = 12f
                }
            )
            val down = MotionEvent.obtain(
                downTime,
                downTime,
                MotionEvent.ACTION_DOWN,
                1,
                props,
                pCoords,
                0,
                0,
                1.0f,
                1.0f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0
            )
            wv.dispatchTouchEvent(down)
            down.recycle()
        }
        delay(26)
        withContext(Dispatchers.Main) {
            val upTime = SystemClock.uptimeMillis()
            val props = arrayOf(
                MotionEvent.PointerProperties().apply {
                    id = 0
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            )
            val pCoords = arrayOf(
                MotionEvent.PointerCoords().apply {
                    x = coords.first
                    y = coords.second
                    pressure = 1.0f
                    size = 1.0f
                    touchMajor = 12f
                    touchMinor = 12f
                }
            )
            val up = MotionEvent.obtain(
                downTime,
                upTime,
                MotionEvent.ACTION_UP,
                1,
                props,
                pCoords,
                0,
                0,
                1.0f,
                1.0f,
                0,
                0,
                InputDevice.SOURCE_TOUCHSCREEN,
                0
            )
            wv.dispatchTouchEvent(up)
            up.recycle()
        }
    }

    private suspend fun pressEnterOnWebView() {
        val wv = webView ?: return
        withContext(Dispatchers.Main) {
            wv.isFocusable = true
            wv.isFocusableInTouchMode = true
            wv.requestFocus()
            wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
    }

    private suspend fun typeDigitsViaKeyEvents(digits: String) {
        val wv = webView ?: return
        withContext(Dispatchers.Main) {
            wv.isFocusable = true
            wv.isFocusableInTouchMode = true
            wv.requestFocus()
        }
        delay(60)
        for (ch in digits) {
            checkNotStopped()
            val keyCode = when (ch) {
                '0' -> KeyEvent.KEYCODE_0
                '1' -> KeyEvent.KEYCODE_1
                '2' -> KeyEvent.KEYCODE_2
                '3' -> KeyEvent.KEYCODE_3
                '4' -> KeyEvent.KEYCODE_4
                '5' -> KeyEvent.KEYCODE_5
                '6' -> KeyEvent.KEYCODE_6
                '7' -> KeyEvent.KEYCODE_7
                '8' -> KeyEvent.KEYCODE_8
                '9' -> KeyEvent.KEYCODE_9
                else -> continue
            }
            withContext(Dispatchers.Main) {
                wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                wv.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            }
            delay(40)
        }
    }

    private suspend fun fillOtpCode(code: String) {
        val codeQuoted = JSONObject.quote(code)
        repeat(3) { attempt ->
            checkNotStopped()
            val res = evalJsJson(
                """
                (function() {
                  var otp = $codeQuoted;
                  var queryDeep = function(sel) {
                    var out = [];
                    var visit = function(root) {
                      if (!root || typeof root.querySelectorAll !== 'function') return;
                      try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                      var all = root.querySelectorAll('*');
                      for (var i = 0; i < all.length; i++) {
                        if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                        if (all[i] && all[i].tagName === 'IFRAME') {
                          try { if (all[i].contentDocument) visit(all[i].contentDocument); } catch(e) {}
                        }
                      }
                    };
                    visit(document);
                    return out;
                  };
                  var isRendered = function(n) {
                    if (!n) return false;
                    var cur = n;
                    while (cur && cur.nodeType === 1) {
                      var st = window.getComputedStyle(cur);
                      if (st.display === 'none' || st.visibility === 'hidden') return false;
                      cur = cur.parentElement;
                    }
                    return true;
                  };
                  var setVal = function(el, val) {
                    if (el.scrollIntoView) el.scrollIntoView({ block: 'center', behavior: 'auto' });
                    el.focus();
                    try { el.click(); } catch(e) {}
                    var win = (el.ownerDocument && el.ownerDocument.defaultView) || window;
                    var setter = (Object.getOwnPropertyDescriptor(win.HTMLInputElement.prototype, 'value') || {}).set;
                    try { if (el._valueTracker && el._valueTracker.setValue) el._valueTracker.setValue('__reset__'); } catch(e) {}
                    try {
                      el.dispatchEvent(new win.InputEvent('beforeinput', { bubbles: true, cancelable: true, composed: true, inputType: 'insertText', data: val }));
                    } catch(e) {}
                    if (setter) setter.call(el, val); else el.value = val;
                    try {
                      el.dispatchEvent(new win.InputEvent('input', { bubbles: true, cancelable: true, composed: true, inputType: 'insertText', data: val }));
                    } catch(e) {
                      el.dispatchEvent(new win.Event('input', { bubbles: true }));
                    }
                    el.dispatchEvent(new win.Event('change', { bubbles: true }));
                  };

                  var allInputs = queryDeep('input:not([type="hidden"]):not([type="password"]):not([type="checkbox"]):not([type="radio"]):not([type="submit"]):not([type="button"]):not([type="search"])')
                    .filter(function(el) { return isRendered(el) && !el.disabled && !el.readOnly; });

                  var singleChar = allInputs.filter(function(el) { return el.maxLength === 1 || el.getAttribute('maxlength') === '1'; });
                  var otpNamed = allInputs.filter(function(el) {
                    var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
                    var im = (el.getAttribute('inputmode') || '').toLowerCase();
                    var meta = ((el.name || '') + ' ' + (el.getAttribute('aria-label') || '') + ' ' + (el.placeholder || '')).toLowerCase();
                    return ac === 'one-time-code' || im === 'numeric' || el.maxLength === 6 || meta.includes('code') || meta.includes('otp');
                  });

                  var targetBoxes = singleChar.length >= otp.length
                    ? singleChar
                    : (allInputs.length >= otp.length ? allInputs : null);

                  if (targetBoxes && targetBoxes.length >= otp.length) {
                    for (var i = 0; i < otp.length; i++) setVal(targetBoxes[i], otp[i]);
                    var joined = targetBoxes.slice(0, otp.length).map(function(e) { return e.value || ''; }).join('');
                    return JSON.stringify({ ok: joined === otp, count: targetBoxes.length, mode: 'multi' });
                  }

                  var single = otpNamed[0] || allInputs[0];
                  if (single) {
                    single.focus();
                    try { single.click(); } catch(e) {}
                    try {
                      var dt = new DataTransfer();
                      dt.setData('text/plain', otp);
                      single.dispatchEvent(new ClipboardEvent('paste', { bubbles: true, cancelable: true, clipboardData: dt }));
                    } catch(e) {}
                    if (String(single.value || '').trim() !== otp) {
                      setVal(single, otp);
                    }
                    return JSON.stringify({ ok: String(single.value || '').trim() === otp, count: allInputs.length, mode: 'single' });
                  }
                  return JSON.stringify({ ok: false, count: 0, mode: 'none' });
                })();
                """.trimIndent()
            )
            waitTick(180L)
            val confirmEnabled = evalJsJson(
                """
                (function() {
                  var queryDeep = function(sel) {
                    var out = [];
                    var visit = function(root) {
                      if (!root || typeof root.querySelectorAll !== 'function') return;
                      try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                      var all = root.querySelectorAll('*');
                      for (var i = 0; i < all.length; i++) {
                        if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                        if (all[i] && all[i].tagName === 'IFRAME') {
                          try { if (all[i].contentDocument) visit(all[i].contentDocument); } catch(e) {}
                        }
                      }
                    };
                    visit(document);
                    return out;
                  };
                  var btns = queryDeep('button, [role="button"], input[type="submit"]');
                  var c = btns.find(function(b) {
                    var t = (b.innerText || b.textContent || b.value || '').trim().toLowerCase();
                    return t === 'confirm' || t === 'verify' || t === 'continue' || t === 'next' || t === 'done' || t === 'submit';
                  });
                  var inputs = queryDeep('input:not([type="hidden"]):not([type="password"]):not([type="checkbox"]):not([type="radio"]):not([type="submit"]):not([type="button"]):not([type="search"])');
                  var digits = inputs.map(function(i) { return (i.value || '').trim(); }).join('');
                  var enabled = c ? (!c.disabled && c.getAttribute('aria-disabled') !== 'true') : false;
                  return JSON.stringify({ digitsOk: digits.includes($codeQuoted), enabled: enabled });
                })();
                """.trimIndent()
            )
            if (res?.optBoolean("ok") == true &&
                confirmEnabled?.optBoolean("digitsOk") == true &&
                confirmEnabled.optBoolean("enabled")
            ) {
                return
            }

            // Native Android KeyEvent typing fallback: focus the first OTP box/input and send real key events
            evalJs(
                """
                (function() {
                  var queryDeep = function(sel) {
                    var out = [];
                    var visit = function(root) {
                      if (!root || typeof root.querySelectorAll !== 'function') return;
                      try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                      var all = root.querySelectorAll('*');
                      for (var i = 0; i < all.length; i++) {
                        if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                        if (all[i] && all[i].tagName === 'IFRAME') {
                          try { if (all[i].contentDocument) visit(all[i].contentDocument); } catch(e) {}
                        }
                      }
                    };
                    visit(document);
                    return out;
                  };
                  var isRendered = function(n) {
                    if (!n) return false;
                    var cur = n;
                    while (cur && cur.nodeType === 1) {
                      var st = window.getComputedStyle(cur);
                      if (st.display === 'none' || st.visibility === 'hidden') return false;
                      cur = cur.parentElement;
                    }
                    return true;
                  };
                  var inputs = queryDeep('input:not([type="hidden"]):not([type="password"]):not([type="checkbox"]):not([type="radio"]):not([type="submit"]):not([type="button"]):not([type="search"])')
                    .filter(function(el) { return isRendered(el) && !el.disabled && !el.readOnly; });
                  for (var i = 0; i < inputs.length; i++) {
                    try {
                      var win = (inputs[i].ownerDocument && inputs[i].ownerDocument.defaultView) || window;
                      var setter = (Object.getOwnPropertyDescriptor(win.HTMLInputElement.prototype, 'value') || {}).set;
                      if (setter) setter.call(inputs[i], ''); else inputs[i].value = '';
                      inputs[i].dispatchEvent(new win.Event('input', { bubbles: true }));
                    } catch(e) {}
                  }
                  var target = inputs.find(function(el) {
                    var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
                    var im = (el.getAttribute('inputmode') || '').toLowerCase();
                    return ac === 'one-time-code' || im === 'numeric' || el.maxLength === 1 || el.maxLength === 6;
                  }) || inputs[0];
                  if (target) {
                    if (target.scrollIntoView) target.scrollIntoView({ block: 'center', behavior: 'auto' });
                    target.focus();
                    try { target.click(); } catch(e) {}
                  }
                  return true;
                })();
                """.trimIndent()
            )
            typeDigitsViaKeyEvents(code)
            waitTick(200L)

            val afterKeys = evalJsJson(
                """
                (function() {
                  var queryDeep = function(sel) {
                    var out = [];
                    var visit = function(root) {
                      if (!root || typeof root.querySelectorAll !== 'function') return;
                      try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                      var all = root.querySelectorAll('*');
                      for (var i = 0; i < all.length; i++) {
                        if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                        if (all[i] && all[i].tagName === 'IFRAME') {
                          try { if (all[i].contentDocument) visit(all[i].contentDocument); } catch(e) {}
                        }
                      }
                    };
                    visit(document);
                    return out;
                  };
                  var inputs = queryDeep('input:not([type="hidden"]):not([type="password"]):not([type="checkbox"]):not([type="radio"]):not([type="submit"]):not([type="button"]):not([type="search"])');
                  var digits = inputs.map(function(i) { return (i.value || '').trim(); }).join('');
                  var btns = queryDeep('button, [role="button"], input[type="submit"]');
                  var c = btns.find(function(b) {
                    var t = (b.innerText || b.textContent || b.value || '').trim().toLowerCase();
                    return t === 'confirm' || t === 'verify' || t === 'continue' || t === 'next' || t === 'done' || t === 'submit';
                  });
                  var enabled = c ? (!c.disabled && c.getAttribute('aria-disabled') !== 'true') : false;
                  return JSON.stringify({ digitsOk: digits.includes($codeQuoted), enabled: enabled });
                })();
                """.trimIndent()
            )
            if (afterKeys?.optBoolean("digitsOk") == true || afterKeys?.optBoolean("enabled") == true) {
                return
            }
            if (attempt < 2) waitTick(180L)
        }
    }

    private suspend fun isSms2FaSelected(): Boolean {
        val res = evalJsJson(
            """
            (function() {
              var queryDeep = function(sel) {
                var out = [];
                var visit = function(root) {
                  if (!root || typeof root.querySelectorAll !== 'function') return;
                  try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                  var all = root.querySelectorAll('*');
                  for (var i = 0; i < all.length; i++) if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                };
                visit(document);
                return out;
              };
              var getText = function(n) {
                return ((n && (n.innerText || n.textContent)) || '').replace(/\s+/g, ' ').trim().toLowerCase();
              };
              var hasBothMethods = function(t) {
                return t.includes('authentication app') && (t.includes('text message') || t.includes('sms') || t.includes('whatsapp'));
              };
              var isRowVisible = function(n) {
                if (!n || !n.isConnected) return false;
                if (n.closest && n.closest('[aria-hidden="true"], [inert]')) return false;
                var cur = n;
                while (cur && cur.nodeType === 1) {
                  var st = window.getComputedStyle(cur);
                  if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                  cur = cur.parentElement;
                }
                var r = n.getBoundingClientRect();
                return r && r.width > 12 && r.height > 8;
              };
              var getOptionRow = function(radio) {
                var cur = radio;
                var best = radio;
                for (var d = 0; d < 7 && cur && cur.parentElement && cur.parentElement.tagName !== 'BODY'; d++) {
                  var p = cur.parentElement;
                  var pt = getText(p);
                  if (hasBothMethods(pt) || pt.length > 420) break;
                  best = p;
                  cur = p;
                }
                return best;
              };
              var isRadioChecked = function(r, row) {
                if (!r) return false;
                if (r.checked === true || r.getAttribute('aria-checked') === 'true' || r.getAttribute('aria-selected') === 'true') return true;
                if (row && (row.getAttribute('aria-checked') === 'true' || row.getAttribute('aria-selected') === 'true')) return true;
                if (row && row.querySelector('input[type="radio"]:checked, [aria-checked="true"]')) return true;
                return false;
              };
              var radios = queryDeep('input[type="radio"], [role="radio"]');
              for (var i = 0; i < radios.length; i++) {
                var r = radios[i];
                var row = getOptionRow(r);
                if (!isRowVisible(row)) continue;
                var t = (getText(row) + ' ' + (r.getAttribute('aria-label') || '')).replace(/\s+/g, ' ').trim().toLowerCase();
                if ((t.includes('text message') || t.includes('sms') || t.includes('whatsapp')) && !t.includes('authentication app')) {
                  if (isRadioChecked(r, row)) return JSON.stringify({ selected: true });
                }
              }
              return JSON.stringify({ selected: false });
            })();
            """.trimIndent()
        )
        return res?.optBoolean("selected") == true
    }

    private suspend fun selectSms2FaOption(): JSONObject? {
        return evalJsJson(
            """
            (function() {
              var queryDeep = function(sel) {
                var out = [];
                var visit = function(root) {
                  if (!root || typeof root.querySelectorAll !== 'function') return;
                  try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                  var all = root.querySelectorAll('*');
                  for (var i = 0; i < all.length; i++) if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                };
                visit(document);
                return out;
              };
              var getText = function(n) {
                return ((n && (n.innerText || n.textContent)) || '').replace(/\s+/g, ' ').trim().toLowerCase();
              };
              var hasBothMethods = function(t) {
                return t.includes('authentication app') && (t.includes('text message') || t.includes('sms') || t.includes('whatsapp'));
              };
              var isVisibleBox = function(n) {
                if (!n || !n.isConnected) return false;
                if (n.closest && n.closest('[aria-hidden="true"], [inert]')) return false;
                var cur = n;
                while (cur && cur.nodeType === 1) {
                  var st = window.getComputedStyle(cur);
                  if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                  cur = cur.parentElement;
                }
                var r = n.getBoundingClientRect();
                return r && r.width > 12 && r.height > 8;
              };
              var getOptionRow = function(el) {
                var cur = el;
                var best = el;
                for (var d = 0; d < 7 && cur && cur.parentElement && cur.parentElement.tagName !== 'BODY'; d++) {
                  var p = cur.parentElement;
                  var pt = getText(p);
                  if (hasBothMethods(pt) || pt.length > 420) break;
                  best = p;
                  cur = p;
                }
                return best;
              };
              var getCenter = function(el) {
                if (!el) return { cx: -1, cy: -1 };
                var r = el.getBoundingClientRect();
                if (!r || r.width < 2 || r.height < 2) return { cx: -1, cy: -1 };
                var vv = window.visualViewport;
                var ox = vv ? (vv.offsetLeft || 0) : 0;
                var oy = vv ? (vv.offsetTop || 0) : 0;
                return { cx: r.left + r.width / 2 - ox, cy: r.top + r.height / 2 - oy };
              };
              var fireClick = function(el) {
                if (!el) return { cx: -1, cy: -1 };
                if (el.scrollIntoView) el.scrollIntoView({ block: 'center', behavior: 'auto' });
                var r = el.getBoundingClientRect();
                var vv = window.visualViewport;
                var ox = vv ? (vv.offsetLeft || 0) : 0;
                var oy = vv ? (vv.offsetTop || 0) : 0;
                var clientX = r.left + r.width / 2;
                var clientY = r.top + r.height / 2;
                var opts = { bubbles: true, cancelable: true, composed: true, view: window, clientX: clientX, clientY: clientY, button: 0 };
                try { el.dispatchEvent(new PointerEvent('pointerdown', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
                el.dispatchEvent(new MouseEvent('mousedown', opts));
                try { el.dispatchEvent(new PointerEvent('pointerup', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
                el.dispatchEvent(new MouseEvent('mouseup', opts));
                try { el.click(); } catch(e) {}
                return { cx: clientX - ox, cy: clientY - oy };
              };

              var vvRoot = window.visualViewport;
              var vpW = (vvRoot && vvRoot.width > 0) ? vvRoot.width : window.innerWidth;
              var vpH = (vvRoot && vvRoot.height > 0) ? vvRoot.height : window.innerHeight;
              var vpOx = vvRoot ? (vvRoot.offsetLeft || 0) : 0;
              var vpOy = vvRoot ? (vvRoot.offsetTop || 0) : 0;

              var allRadios = queryDeep('input[type="radio"], [role="radio"]');
              var visibleRadios = allRadios.filter(function(r) { return isVisibleBox(getOptionRow(r)); });
              var anyRadioOnPage = visibleRadios.length > 0;

              var smsRadios = visibleRadios.filter(function(r) {
                var row = getOptionRow(r);
                var t = (getText(row) + ' ' + (r.getAttribute('aria-label') || '')).replace(/\s+/g, ' ').trim().toLowerCase();
                return (t.includes('text message') || t.includes('sms') || t.includes('whatsapp')) && !t.includes('authentication app');
              });

              if (smsRadios.length > 0) {
                var targetRadio = smsRadios.find(function(r) { return r.tagName === 'INPUT'; }) || smsRadios[0];
                var row = getOptionRow(targetRadio);
                var lbl = targetRadio.closest && targetRadio.closest('label');
                var rowPt = fireClick(row);
                if (lbl && lbl !== row) fireClick(lbl);
                var radioPt = { cx: -1, cy: -1 };
                for (var idx = 0; idx < smsRadios.length; idx++) {
                  var sr = smsRadios[idx];
                  var p = getCenter(sr);
                  if (p.cx > 0 && p.cy > 0) {
                    radioPt = p;
                    fireClick(sr);
                  } else {
                    try { sr.click(); } catch(e) {}
                  }
                }
                if (rowPt.cx <= 0 || rowPt.cy <= 0) {
                  var rr = row.getBoundingClientRect();
                  rowPt = { cx: rr.left + rr.width / 2 - vpOx, cy: rr.top + rr.height / 2 - vpOy };
                }
                var isChecked = smsRadios.some(function(r) {
                  return r.checked === true || r.getAttribute('aria-checked') === 'true' || r.getAttribute('aria-selected') === 'true';
                }) || row.getAttribute('aria-checked') === 'true' || !!row.querySelector('input[type="radio"]:checked, [aria-checked="true"]');
                return JSON.stringify({
                  clicked: true,
                  hasRadio: true,
                  anyRadioOnPage: true,
                  selected: isChecked,
                  cx: rowPt.cx,
                  cy: rowPt.cy,
                  rcx: radioPt.cx,
                  rcy: radioPt.cy,
                  iw: vpW,
                  ih: vpH
                });
              }

              var nodes = queryDeep('label, [role="button"], [role="listitem"], [role="radio"], [tabindex="0"], a, span, div').filter(isVisibleBox);
              var matches = nodes.filter(function(n) {
                var t = getText(n);
                return (t.includes('text message (sms)') || t.includes('sms or whatsapp') || t.includes('text message')) && !t.includes('authentication app');
              }).sort(function(a, b) {
                return getText(a).length - getText(b).length;
              });
              if (matches.length > 0) {
                var target = matches[0].closest('label, [role="radio"], [role="button"], [role="listitem"], [tabindex="0"], a') || getOptionRow(matches[0]);
                var pt2 = fireClick(target);
                return JSON.stringify({
                  clicked: true,
                  hasRadio: false,
                  anyRadioOnPage: anyRadioOnPage,
                  selected: false,
                  cx: pt2.cx,
                  cy: pt2.cy,
                  rcx: pt2.cx,
                  rcy: pt2.cy,
                  iw: vpW,
                  ih: vpH
                });
              }
              return JSON.stringify({ clicked: false, hasRadio: false, anyRadioOnPage: anyRadioOnPage, selected: false });
            })();
            """.trimIndent()
        )
    }

    private suspend fun isAuthApp2FaSelected(): Boolean {
        val res = evalJsJson(
            """
            (function() {
              var queryDeep = function(sel) {
                var out = [];
                var visit = function(root) {
                  if (!root || typeof root.querySelectorAll !== 'function') return;
                  try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                  var all = root.querySelectorAll('*');
                  for (var i = 0; i < all.length; i++) if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                };
                visit(document);
                return out;
              };
              var getText = function(n) {
                return ((n && (n.innerText || n.textContent)) || '').replace(/\s+/g, ' ').trim().toLowerCase();
              };
              var hasBothMethods = function(t) {
                return t.includes('authentication app') && (t.includes('text message') || t.includes('sms') || t.includes('whatsapp'));
              };
              var isRowVisible = function(n) {
                if (!n || !n.isConnected) return false;
                if (n.closest && n.closest('[aria-hidden="true"], [inert]')) return false;
                var cur = n;
                while (cur && cur.nodeType === 1) {
                  var st = window.getComputedStyle(cur);
                  if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                  cur = cur.parentElement;
                }
                var r = n.getBoundingClientRect();
                return r && r.width > 12 && r.height > 8;
              };
              var getOptionRow = function(radio) {
                var cur = radio;
                var best = radio;
                for (var d = 0; d < 7 && cur && cur.parentElement && cur.parentElement.tagName !== 'BODY'; d++) {
                  var p = cur.parentElement;
                  var pt = getText(p);
                  if (hasBothMethods(pt) || pt.length > 420) break;
                  best = p;
                  cur = p;
                }
                return best;
              };
              var radios = queryDeep('input[type="radio"], [role="radio"]');
              for (var i = 0; i < radios.length; i++) {
                var r = radios[i];
                var row = getOptionRow(r);
                if (!isRowVisible(row)) continue;
                var t = (getText(row) + ' ' + (r.getAttribute('aria-label') || '')).replace(/\s+/g, ' ').trim().toLowerCase();
                if (t.includes('authentication app') && !t.includes('text message') && !t.includes('sms') && !t.includes('whatsapp')) {
                  if (r.checked === true || r.getAttribute('aria-checked') === 'true' || r.getAttribute('aria-selected') === 'true' ||
                      row.getAttribute('aria-checked') === 'true' || !!row.querySelector('input[type="radio"]:checked, [aria-checked="true"]')) {
                    return JSON.stringify({ selected: true });
                  }
                }
              }
              return JSON.stringify({ selected: false });
            })();
            """.trimIndent()
        )
        return res?.optBoolean("selected") == true
    }

    private suspend fun selectAuthApp2FaOption(): Boolean {
        val res = evalJsJson(
            """
            (function() {
              var queryDeep = function(sel) {
                var out = [];
                var visit = function(root) {
                  if (!root || typeof root.querySelectorAll !== 'function') return;
                  try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                  var all = root.querySelectorAll('*');
                  for (var i = 0; i < all.length; i++) if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                };
                visit(document);
                return out;
              };
              var getText = function(n) {
                return ((n && (n.innerText || n.textContent)) || '').replace(/\s+/g, ' ').trim().toLowerCase();
              };
              var hasBothMethods = function(t) {
                return t.includes('authentication app') && (t.includes('text message') || t.includes('sms') || t.includes('whatsapp'));
              };
              var isVisibleBox = function(n) {
                if (!n || !n.isConnected) return false;
                if (n.closest && n.closest('[aria-hidden="true"], [inert]')) return false;
                var cur = n;
                while (cur && cur.nodeType === 1) {
                  var st = window.getComputedStyle(cur);
                  if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                  cur = cur.parentElement;
                }
                var r = n.getBoundingClientRect();
                return r && r.width > 12 && r.height > 8;
              };
              var getOptionRow = function(el) {
                var cur = el;
                var best = el;
                for (var d = 0; d < 7 && cur && cur.parentElement && cur.parentElement.tagName !== 'BODY'; d++) {
                  var p = cur.parentElement;
                  var pt = getText(p);
                  if (hasBothMethods(pt) || pt.length > 420) break;
                  best = p;
                  cur = p;
                }
                return best;
              };
              var fireClick = function(el) {
                if (!el) return { cx: -1, cy: -1 };
                if (el.scrollIntoView) el.scrollIntoView({ block: 'center', behavior: 'auto' });
                var r = el.getBoundingClientRect();
                var vv = window.visualViewport;
                var ox = vv ? (vv.offsetLeft || 0) : 0;
                var oy = vv ? (vv.offsetTop || 0) : 0;
                var clientX = r.left + r.width / 2;
                var clientY = r.top + r.height / 2;
                var opts = { bubbles: true, cancelable: true, composed: true, view: window, clientX: clientX, clientY: clientY, button: 0 };
                try { el.dispatchEvent(new PointerEvent('pointerdown', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
                el.dispatchEvent(new MouseEvent('mousedown', opts));
                try { el.dispatchEvent(new PointerEvent('pointerup', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
                el.dispatchEvent(new MouseEvent('mouseup', opts));
                try { el.click(); } catch(e) {}
                return { cx: clientX - ox, cy: clientY - oy };
              };

              var vvRoot = window.visualViewport;
              var vpW = (vvRoot && vvRoot.width > 0) ? vvRoot.width : window.innerWidth;
              var vpH = (vvRoot && vvRoot.height > 0) ? vvRoot.height : window.innerHeight;

              var radios = queryDeep('input[type="radio"], [role="radio"]').filter(function(r) { return isVisibleBox(getOptionRow(r)); });
              var authRadios = radios.filter(function(r) {
                var row = getOptionRow(r);
                var t = (getText(row) + ' ' + (r.getAttribute('aria-label') || '')).replace(/\s+/g, ' ').trim().toLowerCase();
                return t.includes('authentication app') && !t.includes('text message') && !t.includes('sms') && !t.includes('whatsapp');
              });

              if (authRadios.length > 0) {
                var targetRadio = authRadios.find(function(r) { return r.tagName === 'INPUT'; }) || authRadios[0];
                var row = getOptionRow(targetRadio);
                var pt = fireClick(row);
                for (var idx = 0; idx < authRadios.length; idx++) {
                  fireClick(authRadios[idx]);
                }
                var selected = authRadios.some(function(r) {
                  return r.checked === true || r.getAttribute('aria-checked') === 'true' || r.getAttribute('aria-selected') === 'true';
                }) || row.getAttribute('aria-checked') === 'true';
                return JSON.stringify({ clicked: true, selected: selected, cx: pt.cx, cy: pt.cy, iw: vpW, ih: vpH });
              }

              var nodes = queryDeep('label, [role="button"], [role="listitem"], [tabindex="0"], a, span, div').filter(isVisibleBox);
              var matches = nodes.filter(function(n) {
                var t = getText(n);
                return t.includes('authentication app') && !t.includes('text message') && !t.includes('sms') && !t.includes('whatsapp');
              }).sort(function(a, b) {
                return getText(a).length - getText(b).length;
              });
              if (matches.length > 0) {
                var target = matches[0].closest('label, [role="radio"], [role="button"], [role="listitem"], [tabindex="0"], a') || getOptionRow(matches[0]);
                var pt2 = fireClick(target);
                return JSON.stringify({ clicked: true, selected: true, cx: pt2.cx, cy: pt2.cy, iw: vpW, ih: vpH });
              }
              return JSON.stringify({ clicked: false, selected: false });
            })();
            """.trimIndent()
        )
        if (res?.optBoolean("clicked") == true) {
            val cx = res.optDouble("cx", -1.0)
            val cy = res.optDouble("cy", -1.0)
            val iw = res.optDouble("iw", 0.0)
            val ih = res.optDouble("ih", 0.0)
            waitTick(200L)
            if (!isAuthApp2FaSelected() && cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                tapWebViewAtCssPoint(cx, cy, iw, ih)
                waitTick(220L)
            }
            return true
        }
        return false
    }

    private suspend fun goBackFromAuthAppQrScreen(onLog: (String, Boolean) -> Unit): Boolean {
        val qrTargets = listOf(
            "Scan this barcode/QR code",
            "barcode/QR code",
            "Scan this QR code",
            "Copy key",
            "We recommend downloading Duo Mobile",
            "Set up via third-party app",
            "Instructions for setup",
            "Connect device",
            "Get your code from your authentication app"
        )
        val methodOrNextTargets = listOf(
            "Text message (SMS) or WhatsApp",
            "Text message (SMS)",
            "SMS or WhatsApp",
            "Choose how you want to receive your notification",
            "Get started",
            "input[type=\"tel\"]"
        )

        suspend fun leftQrScreen(): Boolean {
            if (waitForElement(methodOrNextTargets, 180L) != null) return true
            return waitForElement(qrTargets, 160L) == null
        }

        // Stage 1: Labeled Back button (JS click + native tap if still on QR screen)
        val labeledBack = runCatching {
            clickElement(
                listOf(
                    "[aria-label*=\"Back\" i]",
                    "[aria-label*=\"Previous\" i]",
                    "[title*=\"Back\" i]",
                    "Back"
                ),
                900L
            )
        }.getOrNull()
        if (labeledBack != null) {
            waitTick(450L)
            if (leftQrScreen()) return true
            val cx = labeledBack.optDouble("cx", -1.0)
            val cy = labeledBack.optDouble("cy", -1.0)
            val iw = labeledBack.optDouble("iw", 0.0)
            val ih = labeledBack.optDouble("ih", 0.0)
            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                tapWebViewAtCssPoint(cx, cy, iw, ih)
                waitTick(550L)
                if (leftQrScreen()) return true
            }
        }

        // Stage 2: Unlabeled top-left '<' icon inside modal dialog or page header
        val topLeftBtn = evalJsJson(
            """
            (function() {
              var queryDeep = function(sel) {
                var out = [];
                var visit = function(root) {
                  if (!root || typeof root.querySelectorAll !== 'function') return;
                  try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                  var all = root.querySelectorAll('*');
                  for (var i = 0; i < all.length; i++) if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                };
                visit(document);
                return out;
              };
              var isVisible = function(n) {
                if (!n || !n.isConnected) return false;
                if (n.closest && n.closest('[aria-hidden="true"], [inert]')) return false;
                var cur = n;
                while (cur && cur.nodeType === 1) {
                  var st = window.getComputedStyle(cur);
                  if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                  cur = cur.parentElement;
                }
                var r = n.getBoundingClientRect();
                return r && r.width >= 14 && r.width <= 96 && r.height >= 14 && r.height <= 96;
              };
              var dialogs = queryDeep('[role="dialog"]').filter(function(d) {
                var r = d.getBoundingClientRect();
                return r && r.width > 120 && r.height > 120;
              });
              var dlgRect = dialogs.length > 0 ? dialogs[dialogs.length - 1].getBoundingClientRect() : null;
              var btns = queryDeep('button, [role="button"], a, [tabindex="0"]').filter(isVisible);
              var cands = btns.filter(function(b) {
                if (b.disabled || b.getAttribute('aria-disabled') === 'true') return false;
                var lbl = ((b.getAttribute('aria-label') || '') + ' ' + (b.innerText || b.textContent || '')).trim().toLowerCase();
                if (lbl.includes('close') || lbl.includes('dismiss') || lbl === 'x' || lbl === '×' || lbl === '✕') return false;
                if (lbl.includes('copy') || lbl.includes('enter code')) return false;
                var r = b.getBoundingClientRect();
                if (dlgRect) {
                  return r.left >= dlgRect.left - 8 &&
                         r.left <= dlgRect.left + dlgRect.width * 0.30 &&
                         r.top >= dlgRect.top - 8 &&
                         r.top <= dlgRect.top + 120;
                }
                return r.left >= 0 && r.left <= window.innerWidth * 0.30 && r.top >= 0 && r.top <= 240;
              }).sort(function(a, b) {
                var ra = a.getBoundingClientRect();
                var rb = b.getBoundingClientRect();
                return (ra.top + ra.left) - (rb.top + rb.left);
              });
              if (cands.length === 0) return JSON.stringify({ found: false });
              var target = cands[0];
              var r = target.getBoundingClientRect();
              var vv = window.visualViewport;
              var ox = vv ? (vv.offsetLeft || 0) : 0;
              var oy = vv ? (vv.offsetTop || 0) : 0;
              var iw = (vv && vv.width > 0) ? vv.width : window.innerWidth;
              var ih = (vv && vv.height > 0) ? vv.height : window.innerHeight;
              var clientX = r.left + r.width / 2;
              var clientY = r.top + r.height / 2;
              var opts = { bubbles: true, cancelable: true, composed: true, view: window, clientX: clientX, clientY: clientY, button: 0 };
              try { target.dispatchEvent(new PointerEvent('pointerdown', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
              target.dispatchEvent(new MouseEvent('mousedown', opts));
              try { target.dispatchEvent(new PointerEvent('pointerup', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
              target.dispatchEvent(new MouseEvent('mouseup', opts));
              try { target.click(); } catch(e) {}
              return JSON.stringify({ found: true, cx: clientX - ox, cy: clientY - oy, iw: iw, ih: ih });
            })();
            """.trimIndent()
        )
        if (topLeftBtn?.optBoolean("found") == true) {
            val cx = topLeftBtn.optDouble("cx", -1.0)
            val cy = topLeftBtn.optDouble("cy", -1.0)
            val iw = topLeftBtn.optDouble("iw", 0.0)
            val ih = topLeftBtn.optDouble("ih", 0.0)
            waitTick(350L)
            if (leftQrScreen()) return true
            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                tapWebViewAtCssPoint(cx, cy, iw, ih)
                waitTick(600L)
                if (leftQrScreen()) return true
            }
        }

        // Stage 3: WebView / browser history back
        var didWebBack = false
        withContext(Dispatchers.Main) {
            val wv = webView
            if (wv != null && wv.canGoBack()) {
                wv.goBack()
                didWebBack = true
            }
        }
        if (!didWebBack) {
            evalJs("(function(){ try { window.history.back(); } catch(e) {} return true; })();")
        }
        waitTick(750L)
        if (leftQrScreen()) return true

        // Stage 4: Direct reload of 2FA Accounts Center page
        onLog("Reloading 2FA page to exit Authenticator QR screen...", false)
        navigateAndWait("https://accountscenter.meta.com/password_and_security/two_factor", 650L)
        return leftQrScreen()
    }

    private suspend fun extract2FaSecretKeyFromDom(): String? {
        val rawCandidate = evalJsString(
            """
            (function() {
              var queryDeep = function(sel) {
                var out = [];
                var visit = function(root) {
                  if (!root || typeof root.querySelectorAll !== 'function') return;
                  try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                  var all = root.querySelectorAll('*');
                  for (var i = 0; i < all.length; i++) {
                    if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                    if (all[i] && all[i].tagName === 'IFRAME') {
                      try { if (all[i].contentDocument) visit(all[i].contentDocument); } catch(e) {}
                    }
                  }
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
                return true;
              };
              var isButtonLike = function(n) {
                return !!(n && n.closest && n.closest('button, a, [role="button"]'));
              };
              var extractFromStr = function(str, strictToken) {
                if (!str) return null;
                var otpMatch = str.match(/[?&]secret=([A-Za-z2-7=]{16,128})/i);
                if (otpMatch && otpMatch[1]) return otpMatch[1];
                var lines = String(str).split(/\r?\n/);
                for (var li = 0; li < lines.length; li++) {
                  var line = lines[li].trim();
                  if (!line) continue;
                  var low = line.toLowerCase();
                  if (low === 'copy' || low === 'copy key' || low.includes('copy key')) {
                    line = line.replace(/copy\s*key/gi, '').trim();
                  }
                  if (!line) continue;
                  var grouped = line.match(/\b([A-Z2-7]{4}(?:[ \t-]+[A-Z2-7]{4}){3,15})\b/);
                  if (grouped && grouped[1]) return grouped[1];
                  var compact = line.match(/\b([A-Z2-7]{16,64})\b/);
                  if (compact && compact[1]) {
                    if (!strictToken || /[2-7]/.test(compact[1]) || compact[1].length >= 24) {
                      return compact[1];
                    }
                  }
                }
                return null;
              };

              // 1) otpauth links or attributes
              var otpNodes = queryDeep('a[href*="otpauth://"], [data-otpauth]');
              for (var i = 0; i < otpNodes.length; i++) {
                var raw = otpNodes[i].getAttribute('href') || otpNodes[i].getAttribute('data-otpauth') || '';
                var hit = extractFromStr(raw, false);
                if (hit) return hit;
              }

              // 2) Read-only inputs or leaf nodes inside container near "Copy key" button (excluding button text itself)
              var btns = queryDeep('button, [role="button"], a').filter(function(b) {
                if (!isVisible(b)) return false;
                var t = (b.innerText || b.textContent || b.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim().toLowerCase();
                return t === 'copy key' || t.includes('copy key') || t === 'copy';
              });
              for (var b = 0; b < btns.length; b++) {
                var p = btns[b].parentElement;
                for (var d = 0; d < 4 && p; d++) {
                  var ins = p.querySelectorAll ? Array.from(p.querySelectorAll('input, textarea')) : [];
                  for (var k = 0; k < ins.length; k++) {
                    var ihit = extractFromStr(ins[k].value || '', false);
                    if (ihit) return ihit;
                  }
                  var leaves = p.querySelectorAll ? Array.from(p.querySelectorAll('code, pre, strong, b, span, div, p')) : [];
                  for (var l = 0; l < leaves.length; l++) {
                    if (isButtonLike(leaves[l])) continue;
                    var ltxt = (leaves[l].textContent || '').trim();
                    if (!ltxt || ltxt.length > 120) continue;
                    var lhit = extractFromStr(ltxt, true);
                    if (lhit) return lhit;
                  }
                  p = p.parentElement;
                }
              }

              // 3) All inputs, code/pre, and leaf text nodes (using raw textContent & skipping buttons)
              var fields = queryDeep('input, textarea, code, pre, strong, b, span, div, p').filter(function(n) {
                return isVisible(n) && !isButtonLike(n);
              });
              for (var f = 0; f < fields.length; f++) {
                var el = fields[f];
                if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA') {
                  var vhit = extractFromStr(el.value || '', true);
                  if (vhit) return vhit;
                  continue;
                }
                if (el.children && el.children.length > 3) continue;
                var txt = (el.textContent || '').trim();
                if (!txt || txt.length > 160) continue;
                var mhit = extractFromStr(txt, true);
                if (mhit) return mhit;
              }

              // 4) Full body text fallback line-by-line
              var bodyTxt = (document.body && document.body.innerText) || '';
              var bhit = extractFromStr(bodyTxt, true);
              if (bhit) return bhit;
              return null;
            })();
            """.trimIndent()
        )?.takeIf { it.isNotBlank() && it != "null" } ?: return null

        val sanitized = TotpGenerator.sanitizeSecret(rawCandidate)
        return sanitized.takeIf { TotpGenerator.isValidBase32Secret(it) }
    }

    private suspend fun isConnectDeviceScreen(): Boolean {
        val res = evalJsJson(
            """
            (function() {
              var body = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').trim().toLowerCase();
              var isConnect = body.includes('connect device') || body.includes('name this device') || body.includes('identify each device');
              var isOtp = body.includes('get your code') || body.includes('6-digit code generated');
              return JSON.stringify({ isConnect: isConnect && !isOtp });
            })();
            """.trimIndent()
        )
        return res?.optBoolean("isConnect") == true
    }

    private suspend fun handleConnectDeviceIfPresent(onLog: (String, Boolean) -> Unit): Boolean {
        if (!isConnectDeviceScreen()) return false
        val nameSelectors = listOf(
            "input[aria-label*=\"Name\" i]",
            "input[placeholder*=\"Name\" i]",
            "input[name*=\"name\" i]",
            "input[type=\"text\"]",
            "input:not([type])"
        )
        fillInput(nameSelectors, "Rs marketing")
        onLog("Entered Connect device name: Rs marketing", false)
        runCatching {
            clickElement(listOf("Next", "Continue", "Save", "button[type=\"submit\"]"), 1800L)
        }
        waitTick(450L)
        return true
    }

    private suspend fun ensureCountryCodeSelectedIfPresent(country: Country2Fa): Boolean {
        val dial = country.dialCode
        val searchTerm = country.searchTerm
        val code = country.code
        val state = evalJsJson(
            """
            (function() {
              var dial = ${JSONObject.quote(dial.lowercase())};
              var code = ${JSONObject.quote(code.lowercase())};
              var searchTerm = ${JSONObject.quote(searchTerm.lowercase())};
              var btns = Array.from(document.querySelectorAll('button, [role="button"], [role="combobox"], select, [aria-haspopup]'));
              var picker = btns.find(function(b) {
                var r = b.getBoundingClientRect();
                if (r.width <= 12 || r.height <= 8) return false;
                var txt = ((b.innerText || b.textContent || '') + ' ' + (b.getAttribute('aria-label') || '')).replace(/\s+/g, ' ').trim();
                return /\+\d{1,3}/.test(txt) || txt.toLowerCase().includes('country');
              });
              if (!picker) return JSON.stringify({ hasPicker: false, alreadyMatched: false });
              var pTxt = ((picker.innerText || picker.textContent || '') + ' ' + (picker.getAttribute('aria-label') || '')).toLowerCase();
              var matched = pTxt.includes(searchTerm) || (pTxt.includes(dial) && (dial !== '+1' && dial !== '+7' && dial !== '+44' && dial !== '+61' || pTxt.includes(code) || pTxt.includes(searchTerm)));
              if (!matched) {
                if (picker.scrollIntoView) picker.scrollIntoView({ block: 'center', behavior: 'auto' });
                picker.click();
              }
              return JSON.stringify({ hasPicker: true, alreadyMatched: matched });
            })();
            """.trimIndent()
        ) ?: return false

        if (!state.optBoolean("hasPicker")) return false
        if (state.optBoolean("alreadyMatched")) return true

        waitTick(250L)
        // Type in country search box if present
        runCatching {
            val searchExists = waitForElement(listOf("input[type=\"search\"]", "input[placeholder*=\"Search\" i]", "input[aria-label*=\"Search\" i]"), 500L)
            if (searchExists != null) {
                fillInput(listOf("input[type=\"search\"]", "input[placeholder*=\"Search\" i]", "input[aria-label*=\"Search\" i]"), searchTerm)
                waitTick(200L)
            }
        }
        val picked = evalJsJson(
            """
            (function() {
              var term = ${JSONObject.quote(searchTerm.lowercase())};
              var dial = ${JSONObject.quote(dial.lowercase())};
              var items = Array.from(document.querySelectorAll('[role="option"], [role="menuitem"], [role="radio"], [role="button"], li, div, span'));
              var candidates = items.filter(function(el) {
                var r = el.getBoundingClientRect();
                if (r.width <= 16 || r.height <= 10 || r.height > 120) return false;
                var t = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
                return t.includes(term) && (t.includes(dial) || t.length < 48);
              }).sort(function(a, b) {
                var ta = (a.innerText || a.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
                var tb = (b.innerText || b.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
                var aExact = ta.startsWith(term) || ta.includes(term + ' (' + dial) ? 0 : 1;
                var bExact = tb.startsWith(term) || tb.includes(term + ' (' + dial) ? 0 : 1;
                if (aExact !== bExact) return aExact - bExact;
                return ta.length - tb.length;
              });
              var hit = candidates[0];
              if (!hit) return JSON.stringify({ ok: false });
              var target = hit.closest('[role="option"], [role="menuitem"], [role="radio"], [role="button"], li') || hit;
              if (target.scrollIntoView) target.scrollIntoView({ block: 'center', behavior: 'auto' });
              target.click();
              return JSON.stringify({ ok: true });
            })();
            """.trimIndent()
        )
        waitTick(200L)
        return picked?.optBoolean("ok") == true
    }

    private fun getOrCreateCaptchaSolver(context: Context): CaptchaSolverEngine {
        captchaSolverEngine?.let { return it }
        return synchronized(this) {
            captchaSolverEngine ?: CaptchaSolverEngine(context.applicationContext).also {
                captchaSolverEngine = it
            }
        }
    }

    private fun ensureBundledSelfieFile(context: Context): File? {
        cachedSelfieFile?.let { existing ->
            if (existing.exists() && existing.length() > 0L && existing.canRead()) return existing
        }
        return runCatching {
            val userSelfieCandidates = listOfNotNull(
                File("/sdcard/selfie.jpg"),
                context.getExternalFilesDir(null)?.let { File(it, "selfie.jpg") }
            )
            for (cand in userSelfieCandidates) {
                if (runCatching { cand.exists() && cand.isFile && cand.canRead() && cand.length() > 0L }.getOrDefault(false)) {
                    cachedSelfieFile = cand
                    return cand
                }
            }
            val outFile = File(context.applicationContext.cacheDir, "verification_selfie.jpg")
            if (!outFile.exists() || outFile.length() == 0L) {
                context.applicationContext.assets.open("verification_selfie.jpg").use { input ->
                    outFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            if (outFile.exists() && outFile.length() > 0L) {
                cachedSelfieFile = outFile
                outFile
            } else {
                null
            }
        }.getOrNull()
    }

    private suspend fun injectSelfieViaDataTransfer(
        selfieFile: File,
        onLog: (String, Boolean) -> Unit
    ): Boolean {
        val bytes = withContext(Dispatchers.IO) {
            runCatching { selfieFile.readBytes() }.getOrNull()
        } ?: return false
        if (bytes.isEmpty()) return false
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val b64Json = JSONObject.quote(b64)
        val res = evalJsJson(
            """
            (function() {
              try {
                var findFileInput = function(root) {
                  if (!root) return null;
                  var byId = root.querySelector ? (root.querySelector('#file-upload') || root.querySelector('input[type="file"]')) : null;
                  if (byId) return byId;
                  var all = root.querySelectorAll ? root.querySelectorAll('*') : [];
                  var cap = Math.min(all.length, 350);
                  for (var i = 0; i < cap; i++) {
                    if (all[i].shadowRoot) {
                      var nested = findFileInput(all[i].shadowRoot);
                      if (nested) return nested;
                    }
                  }
                  return null;
                };
                var inp = findFileInput(document);
                if (!inp) return JSON.stringify({ ok: false, reason: 'no_file_input' });
                var binStr = atob($b64Json);
                var len = binStr.length;
                var arr = new Uint8Array(len);
                for (var idx = 0; idx < len; idx++) {
                  arr[idx] = binStr.charCodeAt(idx);
                }
                var blob = new Blob([arr], { type: 'image/jpeg' });
                var file = new File([blob], 'verification_selfie.jpg', { type: 'image/jpeg', lastModified: Date.now() });
                var dt = new DataTransfer();
                dt.items.add(file);
                try {
                  var desc = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'files');
                  if (desc && desc.set) {
                    desc.set.call(inp, dt.files);
                  } else {
                    inp.files = dt.files;
                  }
                } catch(e1) {
                  try { inp.files = dt.files; } catch(e2) {}
                }
                try {
                  if (inp._valueTracker && inp._valueTracker.setValue) {
                    inp._valueTracker.setValue('');
                  }
                } catch(e3) {}
                inp.dispatchEvent(new Event('input', { bubbles: true, cancelable: true }));
                inp.dispatchEvent(new Event('change', { bubbles: true, cancelable: true }));
                return JSON.stringify({ ok: !!(inp.files && inp.files.length > 0), count: inp.files ? inp.files.length : 0 });
              } catch(err) {
                return JSON.stringify({ ok: false, reason: String(err) });
              }
            })();
            """.trimIndent()
        )
        val ok = res?.optBoolean("ok") == true
        if (ok) {
            onLog("Injected verification selfie via DataTransfer (${bytes.size / 1024} KB).", false)
        }
        return ok
    }

    private tailrec fun findActivityWindow(context: Context?): Window? = when (context) {
        is Activity -> context.window
        is ContextWrapper -> findActivityWindow(context.baseContext)
        else -> null
    }

    private suspend fun captureWebViewRectBitmap(
        rectLeftCss: Double,
        rectTopCss: Double,
        rectWidthCss: Double,
        rectHeightCss: Double,
        innerW: Double,
        innerH: Double
    ): Bitmap? {
        val wv = webView ?: return null
        if (innerW <= 0.0 || innerH <= 0.0 || rectWidthCss <= 8.0 || rectHeightCss <= 8.0) return null

        val params = withContext(Dispatchers.Main) {
            if (wv.width < 20 || wv.height < 20 || !wv.isAttachedToWindow) return@withContext null
            val scaleX = wv.width.toDouble() / innerW
            val scaleY = wv.height.toDouble() / innerH
            val pxLeft = (rectLeftCss * scaleX).toInt().coerceIn(0, wv.width - 8)
            val pxTop = (rectTopCss * scaleY).toInt().coerceIn(0, wv.height - 8)
            val pxRight = ((rectLeftCss + rectWidthCss) * scaleX).toInt().coerceIn(pxLeft + 8, wv.width)
            val pxBottom = ((rectTopCss + rectHeightCss) * scaleY).toInt().coerceIn(pxTop + 8, wv.height)
            val cropW = pxRight - pxLeft
            val cropH = pxBottom - pxTop
            if (cropW < 24 || cropH < 24) return@withContext null
            Triple(Rect(pxLeft, pxTop, pxRight, pxBottom), wv.width, wv.height)
        } ?: return null

        val (cropRect, viewW, viewH) = params

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val pixelCopyBmp = withContext(Dispatchers.Main) {
                val win = findActivityWindow(wv.context)
                val decor = win?.decorView
                if (win == null || decor == null || !wv.isAttachedToWindow || wv.visibility != View.VISIBLE) {
                    return@withContext null
                }
                val loc = IntArray(2)
                wv.getLocationInWindow(loc)
                val winRect = Rect(
                    (loc[0] + cropRect.left).coerceIn(0, (decor.width - 1).coerceAtLeast(1)),
                    (loc[1] + cropRect.top).coerceIn(0, (decor.height - 1).coerceAtLeast(1)),
                    (loc[0] + cropRect.right).coerceIn(1, decor.width.coerceAtLeast(1)),
                    (loc[1] + cropRect.bottom).coerceIn(1, decor.height.coerceAtLeast(1))
                )
                if (winRect.width() < 24 || winRect.height() < 24) return@withContext null
                val dest = Bitmap.createBitmap(winRect.width(), winRect.height(), Bitmap.Config.ARGB_8888)
                val copiedOk = suspendCancellableCoroutine<Boolean> { cont ->
                    runCatching {
                        PixelCopy.request(
                            win,
                            winRect,
                            dest,
                            { copyResult ->
                                if (cont.isActive) cont.resume(copyResult == PixelCopy.SUCCESS)
                            },
                            Handler(Looper.getMainLooper())
                        )
                    }.onFailure {
                        if (cont.isActive) cont.resume(false)
                    }
                }
                if (copiedOk) {
                    dest
                } else {
                    dest.recycle()
                    null
                }
            }
            if (pixelCopyBmp != null) return pixelCopyBmp
        }

        return withContext(Dispatchers.Main) {
            val fullBmp = runCatching {
                Bitmap.createBitmap(viewW, viewH, Bitmap.Config.ARGB_8888)
            }.getOrNull() ?: return@withContext null
            try {
                val canvas = Canvas(fullBmp)
                wv.draw(canvas)
                Bitmap.createBitmap(
                    fullBmp,
                    cropRect.left,
                    cropRect.top,
                    cropRect.width(),
                    cropRect.height()
                )
            } catch (_: Throwable) {
                null
            } finally {
                fullBmp.recycle()
            }
        }
    }

    private suspend fun isMuseWaitlistReached(): Boolean {
        val res = evalJsJson(
            """
            (function() {
              var url = (window.location.href || '').toLowerCase();
              var body = ((document.body && document.body.innerText) || '').replace(/[\u2018\u2019]/g, "'").replace(/\s+/g, ' ').toLowerCase();
              var phrases = ['join the waiting list for muse', 'join waiting list', 'join the waitlist', "you're on the waiting list", "you've joined the waiting list", "isn't available in your country"];
              var onWaitlist = phrases.some(function(p) { return body.includes(p); }) || (url.includes('muse.ai/access') && !body.includes('enter your code'));
              return JSON.stringify({ onWaitlist: onWaitlist });
            })();
            """.trimIndent()
        )
        return res?.optBoolean("onWaitlist") == true
    }

    private suspend fun isMuseCheckpointScreenReached(): Boolean {
        val res = evalJsJson(
            """
            (function() {
              var url = (window.location.href || '').toLowerCase();
              var body = ((document.body && document.body.innerText) || '').replace(/[\u2018\u2019]/g, "'").replace(/\s+/g, ' ').toLowerCase();
              var hit = url.includes('auth.meta.com/checkpoints') ||
                body.includes("confirm that you're human") ||
                body.includes('upload a verification selfie') ||
                body.includes('upload image') ||
                body.includes("i'm not a robot") ||
                !!document.querySelector('iframe[src*="recaptcha" i], iframe[title*="reCAPTCHA" i], input[type="file"]');
              return JSON.stringify({ hit: hit });
            })();
            """.trimIndent()
        )
        return res?.optBoolean("hit") == true
    }

    private suspend fun isPostCheckpointReady(): Boolean {
        val res = evalJsJson(
            """
            (function() {
              var url = (window.location.href || '').toLowerCase();
              var body = ((document.body && document.body.innerText) || '').replace(/[\u2018\u2019]/g, "'").replace(/\s+/g, ' ').toLowerCase();
              var waitlistPhrases = ['join the waiting list for muse', 'join waiting list', 'join the waitlist', "you're on the waiting list", "you've joined the waiting list", "isn't available in your country"];
              if (waitlistPhrases.some(function(p) { return body.includes(p); }) || (url.includes('muse.ai/access') && !body.includes('enter your code'))) {
                return JSON.stringify({ ready: true, kind: 'waitlist' });
              }
              var stillCheckpoint = url.includes('auth.meta.com/checkpoints') ||
                body.includes("confirm that you're human") ||
                body.includes('upload a verification selfie') ||
                body.includes('upload image') ||
                body.includes("i'm not a robot") ||
                body.includes('enter your code') ||
                !!document.querySelector('iframe[src*="recaptcha" i], iframe[title*="reCAPTCHA" i], input[type="file"]');
              if (stillCheckpoint) {
                return JSON.stringify({ ready: false, kind: 'checkpoint' });
              }
              var hasSpinner = !!document.querySelector('[role="progressbar"], [aria-busy="true"]');
              if (hasSpinner && body.length < 40) {
                return JSON.stringify({ ready: false, kind: 'loading' });
              }
              var onAuthHost = url.includes('auth.meta.com');
              var dashboardHosts = url.includes('accountscenter.meta.com') ||
                url.includes('meta.com/quest') ||
                url.includes('www.meta.com') ||
                url.includes('horizon.meta.com') ||
                url.includes('oculus.com') ||
                url.includes('www.meta.ai');
              var dashboardPhrases = ['two-factor authentication', 'meta quest', 'meta horizon', 'set up two-factor', 'protect your account', 'add phone number', 'welcome to meta'];
              var ready = (!onAuthHost && !url.includes('muse.ai') && dashboardHosts && body.length > 24) ||
                (!url.includes('muse.ai') && dashboardPhrases.some(function(p) { return body.includes(p); }));
              return JSON.stringify({ ready: ready, kind: ready ? 'dashboard' : 'other' });
            })();
            """.trimIndent()
        )
        return res?.optBoolean("ready") == true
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
        webView?.let { wv ->
            withContext(Dispatchers.Main) {
                applyRendererPriority(wv, important = true)
            }
        }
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
            AutomationStep.MUSE_HUMAN_CHECKPOINT,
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
            AutomationStep.SETUP_AUTH_APP_2FA,
            AutomationStep.VERIFY_AUTH_APP_2FA,
            AutomationStep.CLICK_EMAIL_CONTACT,
            AutomationStep.CLICK_DELETE_EMAIL_OPTION,
            AutomationStep.CONFIRM_DELETE_EMAIL,
            AutomationStep.RELOGIN_AFTER_DELETE,
            AutomationStep.SAVE_CREDENTIALS,
            AutomationStep.CLEAR_AND_NEXT
        )

        var consecutiveRateLimits = 0

        try {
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
                ctx.twoFactorKey = ""
                ctx.twoFactorEnabled = false
                ctx.isStandaloneDobPage = false
                ctx.dobYear = Random.nextInt(1996, 2005)
                ctx.dobMonth = 6
                ctx.dobDay = 15

                try {
                    for (step in steps) {
                        checkNotStopped()
                        onStepChanged(step)
                        executeStepWithRetry(step, ctx, onLog, onAccountCompleted)
                        waitTick(25L)
                    }
                    consecutiveRateLimits = 0
                    consecutiveAccessDenied = 0
                    cycleAlreadyWiped = false
                } catch (e: CancellationException) {
                    onStepChanged(AutomationStep.IDLE)
                    onLog("Automation stopped.", false)
                    return
                } catch (e: RendererRecoveredException) {
                    onLog("WebView renderer recovered; restarting clean cycle...", false)
                    wipeSessionAndCookies(loadStandbyAfterWipe = false, forceCookieWipe = false) { msg -> onLog(msg, false) }
                    cycleAlreadyWiped = true
                    waitTick(220L)
                } catch (e: PasswordHideResetException) {
                    onLog("Password hidden on DOB page; cookies wiped, restarting with fresh TempMail...", false)
                    cycleAlreadyWiped = true
                    waitTick(250L)
                } catch (e: AccessDeniedResetException) {
                    consecutiveAccessDenied++
                    runCatching { clickElement(listOf("OK", "Ok"), 400L) }
                    val forceWipe = allowSharedCookieWipe() || consecutiveAccessDenied >= 2
                    val cooldownMs = (1400L * consecutiveAccessDenied).coerceAtMost(8500L) +
                        (tabNumber - 1) * 750L +
                        Random.nextLong(250L, 750L)
                    onLog(
                        "Access Denied (#$consecutiveAccessDenied on ${activeDeviceProfile.id}) — wiping session, rotating device & cooling ${cooldownMs / 1000.0}s...",
                        true
                    )
                    wipeSessionAndCookies(loadStandbyAfterWipe = false, forceCookieWipe = forceWipe) { msg -> onLog(msg, false) }
                    rotateDeviceAndRebuildWebView(onLog)
                    cycleAlreadyWiped = true
                    waitTick(cooldownMs)
                } catch (e: Throwable) {
                    val msg = e.message ?: "Unexpected automation error"
                    onLog("Failed after 5 attempts [${ctx.country.code}]: $msg — wiping cookies & restarting...", true)
                    val isRateLimit = msg.contains("rate limit", ignoreCase = true) ||
                        msg.contains("429", ignoreCase = true) ||
                        msg.contains("blocked", ignoreCase = true)
                    if (isRateLimit) {
                        consecutiveRateLimits++
                        val waitMs = (20_000L * consecutiveRateLimits).coerceAtMost(90_000L)
                        onLog("Rate limit backoff: waiting ${waitMs / 1000}s after wiping cookies...", true)
                        wipeSessionAndCookies(loadStandbyAfterWipe = false, forceCookieWipe = allowSharedCookieWipe()) { m -> onLog(m, false) }
                        cycleAlreadyWiped = true
                        waitTick(waitMs)
                    } else {
                        wipeSessionAndCookies(loadStandbyAfterWipe = false, forceCookieWipe = false) { m -> onLog(m, false) }
                        cycleAlreadyWiped = true
                        waitTick(1100L)
                    }
                }
            }
        } finally {
            webView?.let { wv ->
                wv.post { applyRendererPriority(wv, important = false) }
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
        val totalAttempts = MAX_STEP_RETRIES + 1
        for (attempt in 0..MAX_STEP_RETRIES) {
            checkNotStopped()
            try {
                if (attempt > 0) {
                    val backoff = 400L * attempt + Random.nextLong(100L, 300L)
                    onLog("Retrying ${step.key} (${attempt + 1}/$totalAttempts)...", false)
                    waitTick(backoff)
                    if (isPageLoading) {
                        waitForLoadingToFinish(2_500L)
                    }
                    if (attempt >= 2 && lastMainFrameError != null && lastTargetUrl.startsWith("http")) {
                        onLog("Reloading page after load error...", false)
                        navigateAndWait(lastTargetUrl, 250L)
                    }
                }
                if (step != AutomationStep.OPEN_META && step != AutomationStep.CLEAR_AND_NEXT) {
                    val (limited, reason) = detectRateLimitOrBlock()
                    if (limited) throw IllegalStateException("Rate limit detected ($reason)")
                }
                runStep(step, ctx, onLog, onAccountCompleted)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: RendererRecoveredException) {
                throw e
            } catch (e: AccessDeniedResetException) {
                throw e
            } catch (e: PasswordHideResetException) {
                throw e
            } catch (e: Throwable) {
                lastError = e
                onLog("Step ${step.key} attempt ${attempt + 1}/$totalAttempts failed: ${e.message}", true)
            }
        }
        throw lastError ?: IllegalStateException("Step ${step.key} failed after $totalAttempts attempts")
    }

    private suspend fun runStep(
        step: AutomationStep,
        ctx: CycleContext,
        onLog: (String, Boolean) -> Unit,
        onAccountCompleted: suspend (SavedAccountRecord) -> Unit
    ) {
        when (step) {
            AutomationStep.IDLE, AutomationStep.STARTING -> Unit

            AutomationStep.OPEN_META,
            AutomationStep.CLICK_LOGIN,
            AutomationStep.CLICK_MOBILE_OPTION,
            AutomationStep.FILL_EMAIL,
            AutomationStep.CLICK_CONTINUE_META,
            AutomationStep.FILL_DOB_PASSWORD,
            AutomationStep.CLICK_CONTINUE_META2,
            AutomationStep.FILL_USERNAME,
            AutomationStep.CLICK_CONTINUE_META3,
            AutomationStep.CONFIRM_ACCOUNT_CHECK -> runMetaSignupStep(step, ctx, onLog)

            AutomationStep.OPEN_MUSE,
            AutomationStep.FILL_MUSE_EMAIL,
            AutomationStep.CLICK_CONTINUE_MUSE,
            AutomationStep.FILL_MUSE_CODE,
            AutomationStep.MUSE_HUMAN_CHECKPOINT,
            AutomationStep.WAITLIST_CHECK -> runMuseStep(step, ctx, onLog)

            AutomationStep.OPEN_2FA_URL,
            AutomationStep.CLICK_GET_STARTED,
            AutomationStep.CLICK_SMS_WHATSAPP,
            AutomationStep.CLICK_CONTINUE_2FA,
            AutomationStep.FILL_PHONE_2FA,
            AutomationStep.CLICK_NEXT_2FA -> runSms2FaStep(step, ctx, onLog)

            AutomationStep.OPEN_CONTACT_POINTS,
            AutomationStep.CLICK_ADD_CONTACT,
            AutomationStep.CLICK_ADD_MOBILE,
            AutomationStep.FILL_PHONE_CONTACT -> runContactMobileStep(step, ctx, onLog)

            AutomationStep.SETUP_AUTH_APP_2FA,
            AutomationStep.VERIFY_AUTH_APP_2FA -> runAuthApp2FaStep(step, ctx, onLog)

            AutomationStep.CLICK_EMAIL_CONTACT,
            AutomationStep.CLICK_DELETE_EMAIL_OPTION,
            AutomationStep.CONFIRM_DELETE_EMAIL,
            AutomationStep.RELOGIN_AFTER_DELETE,
            AutomationStep.SAVE_CREDENTIALS,
            AutomationStep.CLEAR_AND_NEXT -> runEmailDeleteAndSaveStep(step, ctx, onLog, onAccountCompleted)
        }
    }

    private suspend fun runMetaSignupStep(
        step: AutomationStep,
        ctx: CycleContext,
        onLog: (String, Boolean) -> Unit
    ) {
        when (step) {
            AutomationStep.OPEN_META -> {
                if (!cycleAlreadyWiped) {
                    wipeSessionAndCookies(loadStandbyAfterWipe = false)
                }
                cycleAlreadyWiped = false
                if (consecutiveAccessDenied >= 1) {
                    onLog("[${activeDeviceProfile.id}] Warming Meta session before meta.ai...", false)
                    navigateAndWait("https://www.meta.com/", 220L)
                    waitTick(350L)
                }
                val entryUrl = if (consecutiveAccessDenied % 2 == 1) "https://meta.ai/" else "https://www.meta.ai/"
                onLog("[${activeDeviceProfile.id}] Opening $entryUrl...", false)
                navigateAndWait(entryUrl, 160L)
                val (limited, reason) = detectRateLimitOrBlock()
                if (limited) throw IllegalStateException("Rate limit detected ($reason)")
                val ready = waitForElement(
                    listOf(
                        "Log in", "Login", "Sign in", "লগ ইন", "সাইন ইন",
                        "a[href*=\"auth.meta.com\"]", "a[href*=\"/login\"]",
                        "[aria-label*=\"Log in\" i]", "[aria-label*=\"Sign in\" i]",
                        "[data-testid*=\"login\" i]",
                        "Sign up",
                        "button[aria-label*=\"Menu\" i]", "[role=\"button\"][aria-label*=\"Menu\" i]",
                        "button[aria-label*=\"sidebar\" i]", "[role=\"button\"][aria-label*=\"sidebar\" i]",
                        "Decline optional cookies", "Only allow essential cookies", "Allow all cookies",
                        "Use mobile number or email address", "Use mobile number or email",
                        "Log in or sign up"
                    ),
                    LONG_POLL_MS
                ) ?: throw IllegalStateException("meta.ai Log in controls did not render")
                consecutiveAccessDenied = 0
                waitTick(50L)
                onLog("Loaded meta.ai ($ready ready).", false)
            }

            AutomationStep.CLICK_LOGIN -> {
                val strictAuthEmailInputs = listOf(
                    "input[aria-label*=\"mobile number or email\" i]",
                    "input[placeholder*=\"mobile number or email\" i]",
                    "input[type=\"email\"]",
                    "input[inputmode=\"email\"]",
                    "input[name=\"email\"]",
                    "input[aria-label*=\"email\" i]",
                    "input[placeholder*=\"email\" i]",
                    "input[autocomplete=\"email\"]"
                )
                val nextTargets = listOf(
                    "Use mobile number or email address",
                    "Use mobile number or email",
                    "Use phone number or email",
                    "Use phone or email",
                    "Continue with mobile number or email",
                    "Continue with phone or email",
                    "Continue with email or phone",
                    "Continue with email",
                    "Log in or sign up",
                    "Sign up with email",
                    "Use email address",
                    "Continue with Facebook",
                    "Continue with Instagram",
                    "Create a Meta account",
                    "Create Meta account",
                    "Log in to Meta",
                    "Sign up for Meta",
                    "মোবাইল নম্বর বা ইমেল",
                    "লগ ইন বা সাইন আপ"
                ) + strictAuthEmailInputs
                if (waitForElement(nextTargets, 250L) != null) return

                val overlayDismissTargets = listOf(
                    "Decline optional cookies",
                    "Only allow essential cookies",
                    "Allow all cookies",
                    "Not now",
                    "Continue on web",
                    "Stay on web",
                    "Dismiss"
                )
                val loginTargets = listOf(
                    "a[href*=\"auth.meta.com\"]",
                    "a[href*=\"/login\"]",
                    "[data-testid*=\"login\" i]",
                    "[aria-label*=\"Log in\" i]",
                    "[aria-label*=\"Sign in\" i]",
                    "Log in or sign up",
                    "Log in",
                    "Login",
                    "Sign in",
                    "Sign up",
                    "লগ ইন",
                    "সাইন ইন"
                )
                val menuTargets = listOf(
                    "button[aria-label*=\"menu\" i]",
                    "[role=\"button\"][aria-label*=\"menu\" i]",
                    "button[aria-label*=\"sidebar\" i]",
                    "[role=\"button\"][aria-label*=\"sidebar\" i]",
                    "[aria-label*=\"open navigation\" i]",
                    "button[aria-label*=\"navigation\" i]",
                    "button[aria-label*=\"account\" i]"
                )

                var opened = false
                for (tapAttempt in 1..6) {
                    checkNotStopped()
                    if (waitForElement(nextTargets, 220L) != null) {
                        opened = true
                        break
                    }

                    val curUrlBefore = getWebViewUrl()
                    if (curUrlBefore.contains("auth.meta.com", ignoreCase = true) ||
                        curUrlBefore.contains("accountscenter.meta.com", ignoreCase = true)
                    ) {
                        val overlayOnAuth = waitForElement(overlayDismissTargets, 140L)
                        if (overlayOnAuth != null) {
                            runCatching { clickElement(listOf(overlayOnAuth), 900L) }
                            waitTick(250L)
                        }
                        if (waitForElement(nextTargets, 4500L) != null) {
                            opened = true
                            break
                        }
                    }

                    // Dismiss cookie / app banners that swallow taps or shift layout on different phones
                    val overlayBtn = waitForElement(overlayDismissTargets, 160L)
                    if (overlayBtn != null) {
                        runCatching { clickElement(listOf(overlayBtn), 900L) }
                        waitTick(240L)
                        if (waitForElement(nextTargets, 200L) != null) {
                            opened = true
                            break
                        }
                    }

                    if (tapAttempt >= 2) {
                        runCatching {
                            evalJs(
                                """
                                (function() {
                                  var btns = Array.from(document.querySelectorAll('button, [role="button"], a'));
                                  for (var i = 0; i < btns.length; i++) {
                                    var b = btns[i];
                                    var r = b.getBoundingClientRect();
                                    if (!r || r.top < 0 || r.top > 180 || r.width > 64 || r.height > 64) continue;
                                    var aria = (b.getAttribute('aria-label') || '').toLowerCase();
                                    var txt = (b.innerText || b.textContent || '').trim();
                                    var looksClose = aria.includes('close') || aria.includes('dismiss') || txt === '×' || txt === '✕' || txt === 'X';
                                    if (!looksClose) continue;
                                    var box = b.parentElement;
                                    for (var d = 0; d < 4 && box; d++) {
                                      var bt = (box.innerText || '').toLowerCase();
                                      if (bt.includes('meta ai') && bt.includes('get')) {
                                        b.click();
                                        return true;
                                      }
                                      box = box.parentElement;
                                    }
                                  }
                                  return false;
                                })();
                                """.trimIndent()
                            )
                        }
                        waitTick(140L)
                    }

                    var resolvedHref = ""
                    var usedText = "Log in"

                    if (tapAttempt % 2 == 0) {
                        // Even attempts: pure native finger touch FIRST (triggers trusted user activation without synthetic click debounce)
                        var targetBox = measureElementCenter(loginTargets)
                        if (targetBox == null || !targetBox.optBoolean("ok")) {
                            val menuBtn = runCatching { clickElement(menuTargets, 900L) }.getOrNull()
                            if (menuBtn != null) {
                                val freshMenu = measureElementCenter(menuTargets)?.takeIf { it.optBoolean("ok") } ?: menuBtn
                                val mcx = freshMenu.optDouble("cx", -1.0)
                                val mcy = freshMenu.optDouble("cy", -1.0)
                                val miw = freshMenu.optDouble("iw", 0.0)
                                val mih = freshMenu.optDouble("ih", 0.0)
                                if (mcx > 0 && mcy > 0 && miw > 0 && mih > 0 && waitForElement(loginTargets, 200L) == null) {
                                    tapWebViewAtCssPoint(mcx, mcy, miw, mih)
                                }
                                waitTick(350L)
                                targetBox = measureElementCenter(loginTargets)
                            }
                        }
                        if (targetBox != null && targetBox.optBoolean("ok")) {
                            resolvedHref = targetBox.optString("href")
                            usedText = targetBox.optString("text").ifBlank { "Log in" }
                            val cx = targetBox.optDouble("cx", -1.0)
                            val cy = targetBox.optDouble("cy", -1.0)
                            val iw = targetBox.optDouble("iw", 0.0)
                            val ih = targetBox.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                                onLog("Tapped Login ($usedText) [try $tapAttempt/6].", false)
                                waitTick(420L)
                                if (waitForElement(nextTargets, 850L) != null) {
                                    opened = true
                                    break
                                }
                            }
                            if (!getWebViewUrl().contains("auth.meta.com", ignoreCase = true) &&
                                waitForElement(loginTargets, 140L) != null
                            ) {
                                runCatching { clickElement(loginTargets, 1400L) }
                                waitTick(350L)
                                if (waitForElement(nextTargets, 750L) != null) {
                                    opened = true
                                    break
                                }
                                pressEnterOnWebView()
                                waitTick(450L)
                            }
                        } else {
                            waitTick(350L)
                        }
                    } else {
                        // Odd attempts: DOM/React clickElement first, then fresh-coordinate finger tap + Enter if still on meta.ai
                        var clickRes = runCatching { clickElement(loginTargets, 1800L) }.getOrNull()
                        if (clickRes == null) {
                            val menuBtn = runCatching { clickElement(menuTargets, 900L) }.getOrNull()
                            if (menuBtn != null) {
                                val freshMenu = measureElementCenter(menuTargets)?.takeIf { it.optBoolean("ok") } ?: menuBtn
                                val mcx = freshMenu.optDouble("cx", -1.0)
                                val mcy = freshMenu.optDouble("cy", -1.0)
                                val miw = freshMenu.optDouble("iw", 0.0)
                                val mih = freshMenu.optDouble("ih", 0.0)
                                if (mcx > 0 && mcy > 0 && miw > 0 && mih > 0 && waitForElement(loginTargets, 200L) == null) {
                                    tapWebViewAtCssPoint(mcx, mcy, miw, mih)
                                }
                                waitTick(350L)
                                clickRes = runCatching { clickElement(loginTargets, 1600L) }.getOrNull()
                            }
                        }
                        if (clickRes != null) {
                            resolvedHref = clickRes.optString("href")
                            usedText = clickRes.optString("text").ifBlank { "Log in" }
                            onLog("Clicked Login ($usedText) [try $tapAttempt/6].", false)
                            waitTick(280L)
                            if (waitForElement(nextTargets, 750L) != null) {
                                opened = true
                                break
                            }
                            val midUrl = getWebViewUrl()
                            if (!midUrl.contains("auth.meta.com", ignoreCase = true) &&
                                waitForElement(loginTargets, 140L) != null
                            ) {
                                val freshBox = measureElementCenter(loginTargets)?.takeIf { it.optBoolean("ok") } ?: clickRes
                                if (resolvedHref.isBlank()) resolvedHref = freshBox.optString("href")
                                val cx = freshBox.optDouble("cx", -1.0)
                                val cy = freshBox.optDouble("cy", -1.0)
                                val iw = freshBox.optDouble("iw", 0.0)
                                val ih = freshBox.optDouble("ih", 0.0)
                                if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                    tapWebViewAtCssPoint(cx, cy, iw, ih)
                                    waitTick(600L)
                                }
                                if (waitForElement(nextTargets, 900L) != null) {
                                    opened = true
                                    break
                                }
                                if (!getWebViewUrl().contains("auth.meta.com", ignoreCase = true)) {
                                    pressEnterOnWebView()
                                    waitTick(450L)
                                }
                            }
                        } else {
                            waitTick(400L)
                        }
                    }

                    if (waitForElement(nextTargets, 950L) != null) {
                        opened = true
                        break
                    }
                    val curUrlAfter = getWebViewUrl()
                    if ((resolvedHref.contains("auth.meta.com") || resolvedHref.contains("/login")) &&
                        !curUrlAfter.contains("auth.meta.com", ignoreCase = true)
                    ) {
                        val targetNav = if (resolvedHref.startsWith("/")) "https://www.meta.ai$resolvedHref" else resolvedHref
                        navigateAndWait(targetNav, 500L)
                        if (waitForElement(nextTargets, 3200L) != null) {
                            opened = true
                            break
                        }
                    }
                    if (curUrlAfter.contains("auth.meta.com", ignoreCase = true) ||
                        curUrlAfter.contains("accountscenter.meta.com", ignoreCase = true)
                    ) {
                        if (waitForElement(nextTargets, 4500L) != null) {
                            opened = true
                            break
                        }
                    }
                }
                if (!opened) {
                    waitForElement(nextTargets, LONG_POLL_MS)
                        ?: throw IllegalStateException("Auth login screen did not open")
                }
            }

            AutomationStep.CLICK_MOBILE_OPTION -> {
                val strictEmailInputs = listOf(
                    "input[aria-label*=\"mobile number or email\" i]",
                    "input[placeholder*=\"mobile number or email\" i]",
                    "input[type=\"email\"]",
                    "input[inputmode=\"email\"]",
                    "input[name=\"email\"]",
                    "input[aria-label*=\"email\" i]",
                    "input[placeholder*=\"email\" i]",
                    "input[autocomplete=\"email\"]"
                )
                val switchToEmailTargets = listOf(
                    "Use email instead",
                    "Sign up with email",
                    "Continue with email",
                    "Use email address",
                    "Use email",
                    "ইমেল ব্যবহার করুন"
                )
                val optionTargets = listOf(
                    "Use mobile number or email address",
                    "Use mobile number or email",
                    "Use phone number or email",
                    "Use phone or email",
                    "Continue with mobile number or email address",
                    "Continue with mobile number or email",
                    "Continue with phone number or email",
                    "Continue with phone or email",
                    "Continue with email or phone",
                    "Sign up with email or mobile number",
                    "Sign up with mobile number or email",
                    "Log in or sign up with email",
                    "Sign up with email",
                    "Continue with email",
                    "Use email address",
                    "Use email instead",
                    "Use email",
                    "Log in with mobile number or email",
                    "Create new account",
                    "Create an account",
                    "মোবাইল নম্বর বা ইমেল",
                    "ইমেল ব্যবহার করুন"
                )
                val cookieDismissTargets = listOf(
                    "Decline optional cookies",
                    "Only allow essential cookies",
                    "Allow all cookies"
                )

                val deadline = System.currentTimeMillis() + LONG_POLL_MS
                var structuralTries = 0
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    val curUrl = getWebViewUrl()
                    val onAuthHost = curUrl.contains("auth.meta.com", ignoreCase = true) ||
                        curUrl.contains("accountscenter.meta.com", ignoreCase = true) ||
                        waitForElement(listOf("Log in or sign up", "Continue with Facebook", "Continue with Instagram"), 80L) != null

                    if (waitForElement(strictEmailInputs, 120L) != null) return
                    val switchBtn = waitForElement(switchToEmailTargets, 90L)
                    if (onAuthHost && switchBtn == null && waitForElement(EMAIL_INPUT_SELECTORS, 90L) != null) return

                    val cookieBtn = waitForElement(cookieDismissTargets, 90L)
                    if (cookieBtn != null) {
                        runCatching { clickElement(listOf(cookieBtn), 900L) }
                        waitTick(250L)
                        continue
                    }

                    val matched = waitForElement(optionTargets, 140L)
                    if (matched != null) {
                        val ordered = listOf(matched) + optionTargets.filter { it != matched }
                        val clicked = runCatching { clickElement(ordered, 1800L) }.getOrNull()
                        waitTick(250L)
                        if (waitForElement(strictEmailInputs, 900L) != null) return
                        val nowAuth = getWebViewUrl().contains("auth.meta.com", ignoreCase = true)
                        if (nowAuth && waitForElement(EMAIL_INPUT_SELECTORS, 120L) != null && waitForElement(switchToEmailTargets, 90L) == null) return
                        if (clicked != null && waitForElement(listOf(matched), 100L) != null) {
                            val freshOpt = measureElementCenter(listOf(matched))?.takeIf { it.optBoolean("ok") } ?: clicked
                            val cx = freshOpt.optDouble("cx", -1.0)
                            val cy = freshOpt.optDouble("cy", -1.0)
                            val iw = freshOpt.optDouble("iw", 0.0)
                            val ih = freshOpt.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                                waitTick(350L)
                                if (waitForElement(strictEmailInputs, 1800L) != null) return
                                if (getWebViewUrl().contains("auth.meta.com", ignoreCase = true) &&
                                    waitForElement(EMAIL_INPUT_SELECTORS, 120L) != null &&
                                    waitForElement(switchToEmailTargets, 90L) == null
                                ) return
                            }
                        }
                    } else if (onAuthHost && structuralTries < 4) {
                        structuralTries++
                        // Universal language-independent fallback for auth.meta.com option button (non-Facebook/Instagram)
                        val fbHit = evalJsJson(
                            """
                            (function() {
                              var vv0 = window.visualViewport;
                              var vw0 = (vv0 && vv0.width > 0) ? vv0.width : (window.innerWidth || 1080);
                              var isVis = function(el) {
                                if (!el || !el.isConnected) return false;
                                if (el.closest && el.closest('[aria-hidden="true"], [inert]')) return false;
                                var cur = el;
                                while (cur && cur.nodeType === 1) {
                                  try {
                                    var st = window.getComputedStyle(cur);
                                    if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                                  } catch(e) {}
                                  cur = cur.parentElement;
                                }
                                var br = el.getBoundingClientRect();
                                var minOptionW = Math.min(120, Math.max(60, vw0 * 0.45));
                                return br && br.width >= minOptionW && br.height >= 24 && br.height <= 120 && br.right > 2 && br.left < vw0 - 2;
                              };
                              var btns = Array.from(document.querySelectorAll('button, a, [role="button"], [tabindex="0"]')).filter(isVis);
                              var cands = btns.filter(function(b) {
                                if (b.disabled || b.getAttribute('aria-disabled') === 'true') return false;
                                var t = (b.innerText || b.textContent || b.getAttribute('aria-label') || '').replace(/[\u200B-\u200D\uFEFF]/g, '').replace(/\s+/g, ' ').trim().toLowerCase();
                                if (!t || t.length > 80) return false;
                                if (t.includes('facebook') || t.includes('instagram') || t.includes('google') || t.includes('apple') ||
                                    t.includes('privacy') || t.includes('terms') || t.includes('learn more') || t.includes('help') ||
                                    t.includes('cookie') || t === 'back' || t === 'close') return false;
                                return t.includes('email') || t.includes('mobile') || t.includes('phone') || t.includes('ইমেল') || t.includes('মোবাইল') || btns.some(function(o) {
                                  var ot = (o.innerText || o.textContent || '').toLowerCase();
                                  return ot.includes('facebook') || ot.includes('instagram');
                                });
                              }).sort(function(a, b) {
                                var ta = (a.innerText || a.textContent || '').toLowerCase();
                                var tb = (b.innerText || b.textContent || '').toLowerCase();
                                var aScore = (ta.includes('email') || ta.includes('mobile') || ta.includes('phone')) ? 0 : 1;
                                var bScore = (tb.includes('email') || tb.includes('mobile') || tb.includes('phone')) ? 0 : 1;
                                return aScore - bScore;
                              });
                              var hit = cands[0];
                              if (!hit) return JSON.stringify({ ok: false });
                              if (hit.scrollIntoView) hit.scrollIntoView({ block: 'center', behavior: 'auto' });
                              var r = hit.getBoundingClientRect();
                              var vv = window.visualViewport;
                              var ox = vv ? (vv.offsetLeft || 0) : 0;
                              var oy = vv ? (vv.offsetTop || 0) : 0;
                              var iw = (vv && vv.width > 0) ? vv.width : window.innerWidth;
                              var ih = (vv && vv.height > 0) ? vv.height : window.innerHeight;
                              try { hit.click(); } catch(e) {}
                              return JSON.stringify({ ok: true, cx: r.left + r.width / 2 - ox, cy: r.top + r.height / 2 - oy, iw: iw, ih: ih });
                            })();
                            """.trimIndent()
                        )
                        if (fbHit?.optBoolean("ok") == true) {
                            waitTick(300L)
                            if (waitForElement(strictEmailInputs, 900L) != null) return
                            val cx = fbHit.optDouble("cx", -1.0)
                            val cy = fbHit.optDouble("cy", -1.0)
                            val iw = fbHit.optDouble("iw", 0.0)
                            val ih = fbHit.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                                waitTick(400L)
                                if (waitForElement(strictEmailInputs, 1200L) != null) return
                            }
                        } else {
                            waitTick(180L)
                        }
                    } else {
                        waitTick(140L)
                    }
                }
                if (waitForElement(strictEmailInputs, 400L) != null) return
                if (getWebViewUrl().contains("auth.meta.com", ignoreCase = true) &&
                    waitForElement(EMAIL_INPUT_SELECTORS, 400L) != null &&
                    waitForElement(switchToEmailTargets, 100L) == null
                ) return
                throw IllegalStateException("Mobile/email option not found")
            }

            AutomationStep.FILL_EMAIL -> {
                val strictAuthEmailInputs = listOf(
                    "input[aria-label*=\"mobile number or email\" i]",
                    "input[placeholder*=\"mobile number or email\" i]",
                    "input[type=\"email\"]",
                    "input[inputmode=\"email\"]",
                    "input[name=\"email\"]",
                    "input[aria-label*=\"email\" i]",
                    "input[placeholder*=\"email\" i]",
                    "input[autocomplete=\"email\"]"
                )
                val switchToEmailTargets = listOf(
                    "Use email instead",
                    "Sign up with email",
                    "Continue with email",
                    "Use email address",
                    "Use email"
                )
                val authChooserSignals = listOf(
                    "Use mobile number or email address",
                    "Use mobile number or email",
                    "Use phone or email",
                    "Log in or sign up",
                    "Continue with Facebook",
                    "Continue with Instagram"
                )

                fun hasReachedAuthEmailInput(url: String, hasStrict: Boolean, hasChooser: Boolean, hasSwitch: Boolean): Boolean {
                    val onAuthDomain = url.contains("auth.meta.com", ignoreCase = true) ||
                        url.contains("accountscenter.meta.com", ignoreCase = true)
                    return hasStrict || (onAuthDomain && !hasChooser && !hasSwitch)
                }

                var curUrl = getWebViewUrl()
                var hasStrict = waitForElement(strictAuthEmailInputs, 250L) != null
                var hasChooser = waitForElement(authChooserSignals, 100L) != null
                var hasSwitch = waitForElement(switchToEmailTargets, 90L) != null

                if (!hasReachedAuthEmailInput(curUrl, hasStrict, hasChooser, hasSwitch)) {
                    // Self-recover cleanly instead of failing or generating TempMail on meta.ai homepage
                    if (!curUrl.contains("auth.meta.com", ignoreCase = true) && !hasChooser) {
                        onLog("Auth screen not open yet; clicking Log in first...", false)
                        runMetaSignupStep(AutomationStep.CLICK_LOGIN, ctx, onLog)
                    }
                    onLog("Selecting mobile number or email option...", false)
                    runMetaSignupStep(AutomationStep.CLICK_MOBILE_OPTION, ctx, onLog)

                    curUrl = getWebViewUrl()
                    hasStrict = waitForElement(strictAuthEmailInputs, 3000L) != null
                    hasChooser = waitForElement(authChooserSignals, 120L) != null
                    hasSwitch = waitForElement(switchToEmailTargets, 100L) != null
                    if (!hasReachedAuthEmailInput(curUrl, hasStrict, hasChooser, hasSwitch)) {
                        throw IllegalStateException("Auth email input did not appear after Login & Mobile/Email step")
                    }
                }

                if (!ctx.emailGeneratedInCycle || ctx.email.isBlank()) {
                    onLog("Generating random TempMail Plus inbox...", false)
                    val session = tempMailClient.generateRandomEmail { isStopped }
                    ctx.email = session.email
                    ctx.token = session.token
                    ctx.emailGeneratedInCycle = true
                    onLog("Generated email: ${ctx.email}", false)
                }
                fillInput(EMAIL_INPUT_SELECTORS, ctx.email)
                waitTick(160L)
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
                clickUntilNextScreen(
                    clickTargets = listOf("Continue", "Next", "button[type=\"submit\"]"),
                    nextTargets = nextTargets,
                    maxClicks = 5,
                    perClickWaitMs = 3000L,
                    finalPollMs = LONG_POLL_MS
                )
            }

            AutomationStep.FILL_DOB_PASSWORD -> {
                if (waitForElement(META_DETAILS_OR_CONFIRM_TARGETS, 220L) != null) return
                onLog("Setting DOB Year (${ctx.dobYear}) & password...", false)
                fillDobFields(ctx.dobYear, ctx.dobMonth, ctx.dobDay)
                waitTick(120L)
                val pwdFilled = fillPasswordFieldIfVisible()
                if (pwdFilled) {
                    onLog("Filled DOB and account password.", false)
                    return
                }
                val isStandaloneBirthday = waitForElement(listOf("What's your birthday?"), 220L) != null
                if (isStandaloneBirthday) {
                    ctx.isStandaloneDobPage = true
                    onLog("Standalone birthday page; continuing to password screen...", false)
                    return
                }
                ctx.passwordHideResets += 1
                wipeSessionAndCookies(loadStandbyAfterWipe = false)
                if (ctx.passwordHideResets <= MAX_PASSWORD_HIDE_RESETS) {
                    throw PasswordHideResetException(ctx.passwordHideResets)
                }
                throw IllegalStateException("Password field stayed hidden after session resets")
            }

            AutomationStep.CLICK_CONTINUE_META2 -> {
                if (waitForElement(META_DETAILS_OR_CONFIRM_TARGETS, 250L) != null) return
                val nextTargets = META_DETAILS_OR_CONFIRM_TARGETS + PASSWORD_SELECTORS + listOf("Create a password")
                clickUntilNextScreen(
                    clickTargets = listOf("Continue", "Next", "button[type=\"submit\"]"),
                    nextTargets = nextTargets,
                    maxClicks = 5,
                    perClickWaitMs = 3000L,
                    finalPollMs = LONG_POLL_MS
                )
                if (waitForElement(META_DETAILS_OR_CONFIRM_TARGETS, 180L) == null && fillPasswordFieldIfVisible()) {
                    clickUntilNextScreen(
                        clickTargets = listOf("Continue", "Next", "button[type=\"submit\"]"),
                        nextTargets = META_DETAILS_OR_CONFIRM_TARGETS,
                        maxClicks = 5,
                        perClickWaitMs = 3000L,
                        finalPollMs = LONG_POLL_MS
                    )
                }
            }

            AutomationStep.FILL_USERNAME -> {
                val alreadyConfirmed = waitForElement(
                    listOf("Confirm Your account", "Confirm your account", "Confirmation"),
                    220L
                ) != null && waitForElement(listOf("Edit your Meta AI details", "Name (Optional)"), 150L) == null
                if (alreadyConfirmed) return

                waitForElement(
                    listOf("Edit your Meta AI details", "Name (Optional)", "Username", "input"),
                    POLL_ELEMENT_MS
                ) ?: throw IllegalStateException("Edit your Meta AI details form did not appear")
                waitTick(160L)

                val randomName = "${FIRST_NAMES.random()} ${LAST_NAMES.random()}"
                ctx.displayName = randomName
                ctx.username = fillDetailsNameAndReadUsername(randomName)
                onLog("Profile ready: ${ctx.username} (Name: $randomName)", false)
            }

            AutomationStep.CLICK_CONTINUE_META3 -> {
                val confirmTargets = listOf("Confirm Your account", "Confirm your account", "Confirmation", "Check your email")
                if (waitForElement(confirmTargets, 250L) != null) return

                if (isDetailsNameInputEmpty()) {
                    val fallbackName = ctx.displayName.ifBlank { "${FIRST_NAMES.random()} ${LAST_NAMES.random()}" }
                    ctx.displayName = fallbackName
                    ctx.username = fillDetailsNameAndReadUsername(fallbackName)
                    onLog("Filled Name (Optional) before Continue: $fallbackName", false)
                    waitTick(160L)
                }

                for (clickTry in 1..5) {
                    checkNotStopped()
                    if (waitForElement(confirmTargets, 250L) != null) return
                    if (waitForElement(listOf("Edit your Meta AI details", "Name (Optional)"), 160L) != null &&
                        isDetailsNameInputEmpty()
                    ) {
                        val fallbackName = ctx.displayName.ifBlank { "${FIRST_NAMES.random()} ${LAST_NAMES.random()}" }
                        ctx.displayName = fallbackName
                        ctx.username = fillDetailsNameAndReadUsername(fallbackName)
                        waitTick(150L)
                    }
                    val clickRes = runCatching {
                        clickElement(listOf("Continue", "Confirm", "Next", "Finish", "Create account", "button[type=\"submit\"]"), 2200L)
                    }.getOrNull()
                    if (waitForElement(confirmTargets, 900L) != null) return
                    if (clickRes != null) {
                        val fresh = measureElementCenter(listOf("Continue", "Confirm", "Next", "Finish", "Create account"))?.takeIf { it.optBoolean("ok") } ?: clickRes
                        val cx = fresh.optDouble("cx", -1.0)
                        val cy = fresh.optDouble("cy", -1.0)
                        val iw = fresh.optDouble("iw", 0.0)
                        val ih = fresh.optDouble("ih", 0.0)
                        if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                            tapWebViewAtCssPoint(cx, cy, iw, ih)
                        }
                        if (clickTry >= 2) pressEnterOnWebView()
                    }
                    if (waitForElement(confirmTargets, 2600L) != null) return
                }
                waitForElement(confirmTargets, LONG_POLL_MS)
                    ?: throw IllegalStateException("Timed out waiting for Confirm Your account")
            }

            AutomationStep.CONFIRM_ACCOUNT_CHECK -> {
                waitForElement(listOf("Confirm Your account", "Confirm your account", "Confirmation"), POLL_ELEMENT_MS)
                    ?: throw IllegalStateException("Confirm Your account screen not found")
                onLog("Meta account created successfully.", false)
            }

            else -> Unit
        }
    }

    private suspend fun runMuseStep(
        step: AutomationStep,
        ctx: CycleContext,
        onLog: (String, Boolean) -> Unit
    ) {
        when (step) {
            AutomationStep.OPEN_MUSE -> {
                onLog("Opening https://muse.ai/#weblink ...", false)
                navigateAndWait("https://muse.ai/#weblink", 260L)
                waitForElement(
                    listOf("Mobile number or email", "Log in or create an account", "Continue", "Log in", "Get started") +
                        EMAIL_INPUT_SELECTORS + MUSE_OTP_ONLY_TARGETS + MUSE_WAITLIST_TARGETS,
                    POLL_ELEMENT_MS
                )
            }

            AutomationStep.FILL_MUSE_EMAIL -> {
                if (!getWebViewUrl().contains("muse.ai", ignoreCase = true)) {
                    navigateAndWait("https://muse.ai/#weblink", 550L)
                }
                if (isMuseWaitlistReached()) return

                val deadline = System.currentTimeMillis() + POLL_ELEMENT_MS
                var filled = false
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (isMuseWaitlistReached()) return

                    val existingInputVal = getInputValueBySelectors(EMAIL_INPUT_SELECTORS)
                    if (existingInputVal != null) {
                        if (existingInputVal.trim() != ctx.email.trim()) {
                            fillInput(EMAIL_INPUT_SELECTORS, ctx.email)
                        }
                        onLog("Filled Muse email: ${ctx.email}", false)
                        filled = true
                        break
                    }
                    if (waitForElement(MUSE_OTP_ONLY_TARGETS, 150L) != null) {
                        return
                    }
                    val openBtn = waitForElement(
                        listOf("Use mobile number or email address", "Continue with email", "Log in", "Get started"),
                        150L
                    )
                    if (openBtn != null) {
                        val openClick = runCatching { clickElement(listOf(openBtn), 1200L) }.getOrNull()
                        waitTick(250L)
                        if (getInputValueBySelectors(EMAIL_INPUT_SELECTORS) == null && openClick != null) {
                            val cx = openClick.optDouble("cx", -1.0)
                            val cy = openClick.optDouble("cy", -1.0)
                            val iw = openClick.optDouble("iw", 0.0)
                            val ih = openClick.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                                waitTick(250L)
                            }
                        }
                        continue
                    }
                    waitTick(140L)
                }
                if (!filled) {
                    throw IllegalStateException("Muse email input not found on muse.ai")
                }
            }

            AutomationStep.CLICK_CONTINUE_MUSE -> {
                ctx.preMuseMailIds = tempMailClient.getInboxMailIds(ctx.email, ctx.token) { isStopped }.toSet()
                if (isMuseWaitlistReached()) return

                val deadline = System.currentTimeMillis() + MAIL_POLL_MS
                var lastSubmitAt = 0L
                var submitTries = 0
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (isMuseWaitlistReached()) return

                    val emailBoxVal = getInputValueBySelectors(EMAIL_INPUT_SELECTORS)
                    if (emailBoxVal == null && waitForElement(CODE_SCREEN_TARGETS, 150L) != null) {
                        return
                    }
                    if (emailBoxVal != null && emailBoxVal.trim() != ctx.email.trim()) {
                        fillInput(EMAIL_INPUT_SELECTORS, ctx.email)
                        waitTick(160L)
                    }

                    val now = System.currentTimeMillis()
                    if (now - lastSubmitAt >= 1800L) {
                        val clickTargets = listOf("Continue", "Next", "button[type=\"submit\"]")
                        val clickRes = runCatching { clickElement(clickTargets, 1800L) }.getOrNull()
                        submitTries++
                        waitTick(300L)
                        if (waitForElement(CODE_SCREEN_TARGETS, 220L) == null && !isMuseWaitlistReached()) {
                            val fresh = measureElementCenter(clickTargets)?.takeIf { it.optBoolean("ok") } ?: clickRes
                            if (fresh != null) {
                                val cx = fresh.optDouble("cx", -1.0)
                                val cy = fresh.optDouble("cy", -1.0)
                                val iw = fresh.optDouble("iw", 0.0)
                                val ih = fresh.optDouble("ih", 0.0)
                                if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                    tapWebViewAtCssPoint(cx, cy, iw, ih)
                                }
                            }
                            if (submitTries >= 2) pressEnterOnWebView()
                        }
                        lastSubmitAt = System.currentTimeMillis()
                        waitTick(320L)
                        continue
                    }
                    waitTick(160L)
                }
                throw IllegalStateException("Timed out waiting for Muse code screen")
            }

            AutomationStep.FILL_MUSE_CODE -> {
                if (isMuseWaitlistReached() || isMuseCheckpointScreenReached()) return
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
                val submitTargets = listOf("Confirm", "Verify", "Continue", "Next", "button[type=\"submit\"]")
                val firstClick = runCatching { clickElement(submitTargets, 1800L) }.getOrNull()
                if (firstClick != null) {
                    waitTick(250L)
                    if (!isMuseWaitlistReached() && !isMuseCheckpointScreenReached() && waitForElement(MUSE_OTP_ONLY_TARGETS, 150L) != null) {
                        val cx = firstClick.optDouble("cx", -1.0)
                        val cy = firstClick.optDouble("cy", -1.0)
                        val iw = firstClick.optDouble("iw", 0.0)
                        val ih = firstClick.optDouble("ih", 0.0)
                        if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                            tapWebViewAtCssPoint(cx, cy, iw, ih)
                        }
                    }
                }
                val deadline = System.currentTimeMillis() + 30_000L
                var lastOtpRefillAt = System.currentTimeMillis()
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (isMuseWaitlistReached() || isMuseCheckpointScreenReached()) return
                    if (waitForElement(MUSE_OTP_ONLY_TARGETS, 150L) != null) {
                        val clickRes = runCatching { clickElement(submitTargets, 800L) }.getOrNull()
                        if (clickRes != null) {
                            waitTick(200L)
                            if (waitForElement(MUSE_OTP_ONLY_TARGETS, 120L) != null && !isMuseWaitlistReached() && !isMuseCheckpointScreenReached()) {
                                val cx = clickRes.optDouble("cx", -1.0)
                                val cy = clickRes.optDouble("cy", -1.0)
                                val iw = clickRes.optDouble("iw", 0.0)
                                val ih = clickRes.optDouble("ih", 0.0)
                                if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                    tapWebViewAtCssPoint(cx, cy, iw, ih)
                                }
                            }
                        } else if (System.currentTimeMillis() - lastOtpRefillAt > 4000L) {
                            fillOtpCode(code)
                            lastOtpRefillAt = System.currentTimeMillis()
                            runCatching { clickElement(submitTargets, 1200L) }
                        }
                    } else if (waitForElement(listOf("Continue as"), 150L) != null) {
                        val contAs = runCatching { clickElement(listOf("Continue as", "Continue"), 1200L) }.getOrNull()
                        if (contAs != null) {
                            waitTick(200L)
                            if (!isMuseWaitlistReached() && !isMuseCheckpointScreenReached() && waitForElement(listOf("Continue as"), 120L) != null) {
                                val cx = contAs.optDouble("cx", -1.0)
                                val cy = contAs.optDouble("cy", -1.0)
                                val iw = contAs.optDouble("iw", 0.0)
                                val ih = contAs.optDouble("ih", 0.0)
                                if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                    tapWebViewAtCssPoint(cx, cy, iw, ih)
                                }
                            }
                        }
                    }
                    delay(200L)
                }
            }

            AutomationStep.MUSE_HUMAN_CHECKPOINT -> {
                runMuseHumanCheckpoint(onLog)
            }

            AutomationStep.WAITLIST_CHECK -> {
                if (isMuseWaitlistReached()) {
                    onLog("Muse waitlist confirmed.", false)
                    return
                }
                if (isMuseCheckpointScreenReached()) {
                    runMuseHumanCheckpoint(onLog)
                }
                val checkDeadline = System.currentTimeMillis() + POLL_ELEMENT_MS
                while (System.currentTimeMillis() < checkDeadline) {
                    checkNotStopped()
                    if (isMuseWaitlistReached()) {
                        onLog("Muse waitlist reached.", false)
                        return
                    }
                    if (isPostCheckpointReady()) {
                        onLog("Meta Quest / account dashboard ready. Proceeding to 2FA setup...", false)
                        return
                    }
                    if (isMuseCheckpointScreenReached()) {
                        runMuseHumanCheckpoint(onLog)
                        continue
                    }
                    waitTick(250L)
                }
                throw IllegalStateException("Muse waitlist or Meta Quest dashboard not detected after checkpoint")
            }

            else -> Unit
        }
    }

    private suspend fun inspectMuseCheckpointDom(): JSONObject? {
        return evalJsJson(
            """
            (function() {
              var u = (window.location.href || '').toLowerCase();
              var body = ((document.body && document.body.innerText) || '').replace(/[\u2018\u2019]/g, "'").replace(/\s+/g, ' ').toLowerCase();
              var vv = window.visualViewport;
              var iw = (vv && vv.width > 0) ? vv.width : (window.innerWidth || 1080);
              var ih = (vv && vv.height > 0) ? vv.height : (window.innerHeight || 1920);
              var isVis = function(el) {
                if (!el || !el.isConnected) return false;
                var r = el.getBoundingClientRect();
                if (!r || r.width < 4 || r.height < 4) return false;
                if (r.right <= 2 || r.left >= iw - 2) return false;
                var cur = el;
                for (var d = 0; d < 7 && cur && cur.nodeType === 1 && cur.tagName !== 'BODY'; d++) {
                  try {
                    var st = window.getComputedStyle(cur);
                    if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                  } catch(e) {}
                  cur = cur.parentElement;
                }
                return true;
              };
              var isEnabledBtn = function(el) {
                if (!el) return false;
                if (el.disabled || el.getAttribute('aria-disabled') === 'true' || el.getAttribute('tabindex') === '-1') return false;
                if (el.closest && el.closest('[aria-disabled="true"]')) return false;
                try {
                  var st = window.getComputedStyle(el);
                  if (st.pointerEvents === 'none') return false;
                  var op = parseFloat(st.opacity || '1');
                  if (!isNaN(op) && op < 0.75) return false;
                  if (st.cursor === 'not-allowed') return false;
                } catch(e) {}
                return true;
              };
              var iframes = Array.from(document.querySelectorAll('iframe'));
              var anchorRect = null;
              var bframeRect = null;
              for (var i = 0; i < iframes.length; i++) {
                var fr = iframes[i];
                var src = (fr.getAttribute('src') || '').toLowerCase();
                var title = (fr.getAttribute('title') || '').toLowerCase();
                var r = fr.getBoundingClientRect();
                var vis = isVis(fr);
                if (!vis) continue;
                if ((src.includes('bframe') || title.includes('challenge')) && r.width >= 120 && r.height >= 150 && r.bottom > 20 && r.top < ih - 10) {
                  bframeRect = { left: r.left, top: r.top, width: r.width, height: r.height };
                } else if ((src.includes('recaptcha') || title.includes('recaptcha')) && !src.includes('bframe') && !title.includes('challenge') && r.width >= 80 && r.height >= 28) {
                  anchorRect = { left: r.left, top: r.top, width: r.width, height: r.height };
                }
              }
              var btns = Array.from(document.querySelectorAll('button, [role="button"], input[type="submit"], input[type="button"], a'));
              var continueBtn = null;
              var uploadBtn = null;
              for (var j = 0; j < btns.length; j++) {
                var bEl = btns[j];
                if (!isVis(bEl)) continue;
                var txt = (bEl.innerText || bEl.textContent || bEl.value || bEl.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim().toLowerCase();
                if ((txt === 'continue' || txt === 'next' || txt === 'confirm') && !continueBtn) {
                  continueBtn = bEl;
                } else if ((txt.includes('upload image') || txt.includes('upload photo') || txt.includes('choose image') || txt.includes('choose file')) && !uploadBtn) {
                  uploadBtn = bEl;
                }
              }
              if (!uploadBtn) {
                var divs = Array.from(document.querySelectorAll('div, span, label'));
                for (var di = 0; di < divs.length; di++) {
                  var dv = divs[di];
                  if (!isVis(dv)) continue;
                  var dt = (dv.innerText || dv.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
                  if (dt === 'upload image' || dt === 'upload photo') {
                    var dr = dv.getBoundingClientRect();
                    if (dr.width >= 40 && dr.height >= 16) {
                      uploadBtn = dv;
                      break;
                    }
                  }
                }
              }
              var fileInput = document.querySelector('#file-upload') || document.querySelector('input[type="file"]');
              var previewImg = document.querySelector('img[src^="blob:"], img[src^="data:"], img[alt*="selfie" i], img[alt*="preview" i]');
              var hasPreview = !!(previewImg && isVis(previewImg));
              var spinner = !!document.querySelector('[role="progressbar"], [aria-busy="true"], [data-visualcompletion="loading-state"]');
              var recaptchaResp = document.querySelector('textarea[name="g-recaptcha-response"], #g-recaptcha-response');
              var hasRecaptchaToken = !!(recaptchaResp && (recaptchaResp.value || '').trim().length > 20);
              var contRect = continueBtn ? continueBtn.getBoundingClientRect() : null;
              var upRect = uploadBtn ? uploadBtn.getBoundingClientRect() : null;
              var hasHumanAccount = body.includes("confirm that you're human to use your account") ||
                (body.includes("confirm that you're human") && !anchorRect && !bframeRect && !body.includes("i'm not a robot") && !body.includes("recaptcha") && !!continueBtn && isEnabledBtn(continueBtn));
              var hasSelfie = body.includes('upload a verification selfie') || body.includes('upload image') || !!fileInput;
              var hasRecaptcha = (body.includes("confirm that you're human") && !hasHumanAccount) || !!anchorRect || !!bframeRect || body.includes("i'm not a robot");
              return JSON.stringify({
                url: u,
                iw: iw,
                ih: ih,
                hasHumanAccount: hasHumanAccount,
                hasRecaptcha: hasRecaptcha,
                hasRecaptchaToken: hasRecaptchaToken,
                hasSelfie: hasSelfie,
                hasContinue: !!continueBtn,
                continueEnabled: isEnabledBtn(continueBtn),
                contCx: contRect ? (contRect.left + contRect.width / 2) : -1,
                contCy: contRect ? (contRect.top + contRect.height / 2) : -1,
                anchor: anchorRect,
                bframe: bframeRect,
                hasUpload: !!uploadBtn,
                upCx: upRect ? (upRect.left + upRect.width / 2) : -1,
                upCy: upRect ? (upRect.top + upRect.height / 2) : -1,
                hasFileInput: !!fileInput,
                hasPreview: hasPreview,
                spinner: spinner,
                isCheckpointUrl: u.includes('/checkpoints')
              });
            })();
            """.trimIndent()
        )
    }

    private suspend fun scrollRecaptchaFrameIntoView(selector: String, alignTop: Boolean) {
        evalJs(
            """
            (function() {
              var fr = document.querySelector('$selector');
              if (fr && fr.scrollIntoView) {
                fr.scrollIntoView({ block: '${if (alignTop) "start" else "center"}', behavior: 'auto' });
              }
            })();
            """.trimIndent()
        )
        waitTick(160L)
    }

    private suspend fun runMuseHumanCheckpoint(onLog: (String, Boolean) -> Unit) {
        if (isPostCheckpointReady()) return

        onLog("Waiting up to 15s for 'Confirm that you're human' or next screen...", false)
        val waitForAnyCheckpointOrWaitlist = System.currentTimeMillis() + 15_000L
        while (System.currentTimeMillis() < waitForAnyCheckpointOrWaitlist) {
            checkNotStopped()
            if (isPostCheckpointReady()) return
            if (isMuseCheckpointScreenReached()) break
            waitTick(180L)
        }
        if (isPostCheckpointReady()) return
        if (!isMuseCheckpointScreenReached()) return

        val appCtx = webView?.context?.applicationContext
            ?: runCatching { awaitMountedWebView(4_000L).context.applicationContext }.getOrNull()
        val solver = appCtx?.let { getOrCreateCaptchaSolver(it) }
        val selfieFile = appCtx?.let { ensureBundledSelfieFile(it) }
        val extensionSolverJs = solver?.loadBundledExtensionScript()

        val deadline = System.currentTimeMillis() + 135_000L
        var lastAnchorTapAt = 0L
        var anchorTapCount = 0
        var lastUploadTriggerAt = 0L
        var lastHumanContinueAt = 0L
        var lastCaptchContinueAt = 0L
        var lastSelfieContinueAt = 0L
        var gridSolveRounds = 0
        val tappedCellsInRound = mutableSetOf<Int>()
        var injectedExtForUrl: String? = null
        var loggedHuman = false
        var loggedRecaptcha = false
        var loggedSelfie = false

        while (System.currentTimeMillis() < deadline) {
            checkNotStopped()
            if (isPostCheckpointReady()) {
                onLog("Checkpoint completed; ready for Meta Quest / 2FA setup.", false)
                return
            }

            if (isPageLoading) {
                waitForLoadingToFinish(2_500L)
                if (isPostCheckpointReady()) return
            }

            val dom = inspectMuseCheckpointDom()
            if (dom == null) {
                waitTick(220L)
                continue
            }

            val curUrl = dom.optString("url", "")
            val iw = dom.optDouble("iw", 0.0)
            val ih = dom.optDouble("ih", 0.0)
            val hasHumanAccount = dom.optBoolean("hasHumanAccount")
            val hasRecaptcha = dom.optBoolean("hasRecaptcha")
            val hasRecaptchaToken = dom.optBoolean("hasRecaptchaToken")
            val hasSelfie = dom.optBoolean("hasSelfie")
            val hasFileInput = dom.optBoolean("hasFileInput")
            val hasContinue = dom.optBoolean("hasContinue")
            val continueEnabled = dom.optBoolean("continueEnabled")
            val contCx = dom.optDouble("contCx", -1.0)
            val contCy = dom.optDouble("contCy", -1.0)
            val anchor = dom.optJSONObject("anchor")
            val bframe = dom.optJSONObject("bframe")
            val hasSpinner = dom.optBoolean("spinner")
            val isCheckpointUrl = dom.optBoolean("isCheckpointUrl")
            val now = System.currentTimeMillis()

            // 1. Screen 1: "Confirm that you're human to use your account" -> click Continue -> wait for Captcha
            if (hasHumanAccount) {
                if (!loggedHuman) {
                    onLog("'Confirm that you're human' screen detected. Clicking Continue...", false)
                    loggedHuman = true
                }
                if (now - lastHumanContinueAt > 1400L) {
                    val clickRes = runCatching { clickElement(listOf("Continue", "Next", "button[type=\"submit\"]"), 1400L) }.getOrNull()
                    waitTick(260L)
                    if (isPostCheckpointReady()) return
                    val after = inspectMuseCheckpointDom()
                    if (after?.optBoolean("hasHumanAccount") == true) {
                        val tapX = clickRes?.optDouble("cx", contCx)?.takeIf { it > 0 } ?: contCx
                        val tapY = clickRes?.optDouble("cy", contCy)?.takeIf { it > 0 } ?: contCy
                        if (tapX > 0 && tapY > 0 && iw > 0 && ih > 0) {
                            tapWebViewAtCssPoint(tapX, tapY, iw, ih)
                            waitTick(260L)
                        }
                        if (now - lastHumanContinueAt > 3000L) {
                            pressEnterOnWebView()
                        }
                    }
                    lastHumanContinueAt = System.currentTimeMillis()
                }
                waitTick(300L)
                continue
            }

            // 2. Screen 2/3/4: Captcha page (autocaptcha.zip script if bundled + ONNX/MLKit solver)
            if (hasRecaptcha) {
                if (!loggedRecaptcha) {
                    onLog("Captcha checkpoint detected. Solving reCAPTCHA...", false)
                    loggedRecaptcha = true
                }
                if (!extensionSolverJs.isNullOrBlank() && injectedExtForUrl != curUrl) {
                    injectedExtForUrl = curUrl
                    onLog("Injecting autocaptcha JS solver script...", false)
                    runCatching { evalJs(extensionSolverJs) }
                }

                // 2a. Captcha solved (Continue enabled or g-recaptcha-response token present)
                if (hasContinue && (continueEnabled || hasRecaptchaToken)) {
                    if (now - lastCaptchContinueAt > 1500L) {
                        onLog("Captcha solved! Clicking Continue...", false)
                        val clickRes = runCatching { clickElement(listOf("Continue", "Next", "button[type=\"submit\"]"), 1500L) }.getOrNull()
                        waitTick(320L)
                        if (isPostCheckpointReady()) return
                        val after = inspectMuseCheckpointDom()
                        if (after?.optBoolean("hasRecaptcha") == true && (after.optBoolean("continueEnabled") || after.optBoolean("hasRecaptchaToken"))) {
                            val tapX = clickRes?.optDouble("cx", contCx)?.takeIf { it > 0 } ?: contCx
                            val tapY = clickRes?.optDouble("cy", contCy)?.takeIf { it > 0 } ?: contCy
                            if (tapX > 0 && tapY > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(tapX, tapY, iw, ih)
                                waitTick(300L)
                            }
                        }
                        lastCaptchContinueAt = System.currentTimeMillis()
                        // Wait up to 20s for selfie screen or Meta Quest loading/dashboard
                        val postCaptchaWait = System.currentTimeMillis() + 20_000L
                        while (System.currentTimeMillis() < postCaptchaWait) {
                            checkNotStopped()
                            if (isPostCheckpointReady()) return
                            val nxt = inspectMuseCheckpointDom()
                            if (nxt != null && (nxt.optBoolean("hasSelfie") || nxt.optBoolean("hasHumanAccount") || (!nxt.optBoolean("hasRecaptcha") && !nxt.optBoolean("spinner") && !isPageLoading))) {
                                break
                            }
                            waitTick(250L)
                        }
                    }
                    waitTick(300L)
                    continue
                }

                // 2b. Visual grid challenge popup (bframe) is open
                if (bframe != null && solver != null && iw > 0 && ih > 0) {
                    scrollRecaptchaFrameIntoView("iframe[src*=\"bframe\" i], iframe[title*=\"challenge\" i]", alignTop = true)
                    val refreshed = inspectMuseCheckpointDom()
                    val freshBframe = refreshed?.optJSONObject("bframe") ?: bframe
                    val fIw = refreshed?.optDouble("iw", iw) ?: iw
                    val fIh = refreshed?.optDouble("ih", ih) ?: ih

                    val bLeft = freshBframe.optDouble("left", 0.0)
                    val bTop = freshBframe.optDouble("top", 0.0)
                    val bW = freshBframe.optDouble("width", 0.0)
                    val bH = freshBframe.optDouble("height", 0.0)

                    val bframeBmp = captureWebViewRectBitmap(bLeft, bTop, bW, bH, fIw, fIh)
                    if (bframeBmp != null) {
                        val plan = withContext(Dispatchers.Default) {
                            solver.solveChallengeFromBitmap(bframeBmp, tappedCellsInRound)
                        }
                        val bmpW = bframeBmp.width.toDouble().coerceAtLeast(1.0)
                        val bmpH = bframeBmp.height.toDouble().coerceAtLeast(1.0)
                        bframeBmp.recycle()

                        if (plan != null) {
                            gridSolveRounds++
                            if (plan.selectedCells.isNotEmpty()) {
                                val engineLabel = if (plan.usedOnnxModel) "ONNX" else "MLKit"
                                onLog(
                                    "Captcha ($engineLabel) [${plan.targetLabel} ${plan.rows}x${plan.cols}]: tapping cells ${plan.selectedCells}",
                                    false
                                )
                                for ((idxPos, pt) in plan.cellCenterPointsInBFrame.withIndex()) {
                                    checkNotStopped()
                                    val cellIdx = plan.selectedCells.getOrNull(idxPos)
                                    if (cellIdx != null) tappedCellsInRound.add(cellIdx)
                                    val cssX = bLeft + (pt.first / bmpW) * bW
                                    val cssY = bTop + (pt.second / bmpH) * bH
                                    if (cssY > fIh - 8.0) {
                                        evalJs("window.scrollBy(0, ${(cssY - fIh + 80.0).toInt()});")
                                        waitTick(140L)
                                    }
                                    val latest = inspectMuseCheckpointDom()?.optJSONObject("bframe")
                                    val curLeft = latest?.optDouble("left", bLeft) ?: bLeft
                                    val curTop = latest?.optDouble("top", bTop) ?: bTop
                                    val curW = latest?.optDouble("width", bW) ?: bW
                                    val curH = latest?.optDouble("height", bH) ?: bH
                                    tapWebViewAtCssPoint(
                                        curLeft + (pt.first / bmpW) * curW,
                                        curTop + (pt.second / bmpH) * curH,
                                        fIw,
                                        fIh
                                    )
                                    waitTick(Random.nextLong(210L, 320L))
                                }

                                if (plan.isDynamicNoneLeft) {
                                    waitTick(1350L)
                                }
                            } else {
                                onLog(
                                    "Captcha [${plan.targetLabel}]: no remaining matching tiles; tapping ${plan.footerActionWord}...",
                                    false
                                )
                            }

                            val shouldClickVerify = !plan.isDynamicNoneLeft || plan.selectedCells.isEmpty() || gridSolveRounds >= 3
                            if (shouldClickVerify) {
                                val preVerify = inspectMuseCheckpointDom()
                                val vFrame = preVerify?.optJSONObject("bframe")
                                val vIh = preVerify?.optDouble("ih", fIh) ?: fIh
                                val vIw = preVerify?.optDouble("iw", fIw) ?: fIw
                                if (vFrame != null) {
                                    val vTop = vFrame.optDouble("top", bTop)
                                    val vH = vFrame.optDouble("height", bH)
                                    if (vTop + vH > vIh - 6.0) {
                                        val delta = (vTop + vH - vIh + 24.0).toInt()
                                        evalJs("window.scrollBy(0, $delta);")
                                        waitTick(160L)
                                    }
                                    val finalFrame = inspectMuseCheckpointDom()?.optJSONObject("bframe") ?: vFrame
                                    val fLeft2 = finalFrame.optDouble("left", bLeft)
                                    val fTop2 = finalFrame.optDouble("top", bTop)
                                    val fW2 = finalFrame.optDouble("width", bW)
                                    val fH2 = finalFrame.optDouble("height", bH)
                                    val vCssX = fLeft2 + (plan.verifyButtonInBFrame.first / bmpW) * fW2
                                    val vCssY = fTop2 + (plan.verifyButtonInBFrame.second / bmpH) * fH2
                                    tapWebViewAtCssPoint(vCssX, vCssY, vIw, vIh)
                                    tappedCellsInRound.clear()
                                    waitTick(1300L)
                                    continue
                                }
                            }
                        }
                    }
                    waitTick(500L)
                    continue
                }

                // 2c. Tap "I'm not a robot" checkbox inside anchor iframe
                if (anchor != null && iw > 0 && ih > 0 && now - lastAnchorTapAt >= 2600L) {
                    scrollRecaptchaFrameIntoView("iframe[src*=\"recaptcha\" i]:not([src*=\"bframe\" i])", alignTop = false)
                    val refreshed = inspectMuseCheckpointDom()
                    val freshAnchor = refreshed?.optJSONObject("anchor") ?: anchor
                    val aIw = refreshed?.optDouble("iw", iw) ?: iw
                    val aIh = refreshed?.optDouble("ih", ih) ?: ih
                    val aLeft = freshAnchor.optDouble("left", 0.0)
                    val aTop = freshAnchor.optDouble("top", 0.0)
                    val aW = freshAnchor.optDouble("width", 0.0)
                    val aH = freshAnchor.optDouble("height", 0.0)
                    if (aW >= 80.0 && aH >= 28.0) {
                        val ratio = if (anchorTapCount % 2 == 0) 0.105 else 0.135
                        val cbX = aLeft + (aW * ratio).coerceIn(18.0, 42.0)
                        val cbY = aTop + aH * 0.50
                        anchorTapCount++
                        onLog("Tapping reCAPTCHA 'I'm not a robot' checkbox...", false)
                        tapWebViewAtCssPoint(cbX, cbY, aIw, aIh)
                        lastAnchorTapAt = System.currentTimeMillis()
                        waitTick(1500L)
                        continue
                    }
                }

                waitTick(300L)
                continue
            }

            // 3. Screen 5: "Upload a verification selfie" (20s timeout / JS DataTransfer + Continue polling)
            if (hasSelfie) {
                if (!loggedSelfie) {
                    onLog("'Upload a verification selfie' detected. Attaching selfie photo...", false)
                    loggedSelfie = true
                }

                // 3a. Selfie uploaded & Continue is active
                if (hasContinue && continueEnabled) {
                    if (now - lastSelfieContinueAt > 1600L) {
                        onLog("Selfie verified & Continue enabled! Clicking Continue...", false)
                        val clickRes = runCatching { clickElement(listOf("Continue", "Next", "Submit", "button[type=\"submit\"]"), 1500L) }.getOrNull()
                        waitTick(350L)
                        if (isPostCheckpointReady()) return
                        val after = inspectMuseCheckpointDom()
                        if (after?.optBoolean("hasSelfie") == true && after.optBoolean("continueEnabled")) {
                            val tapX = clickRes?.optDouble("cx", contCx)?.takeIf { it > 0 } ?: contCx
                            val tapY = clickRes?.optDouble("cy", contCy)?.takeIf { it > 0 } ?: contCy
                            if (tapX > 0 && tapY > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(tapX, tapY, iw, ih)
                                waitTick(320L)
                            }
                        }
                        lastSelfieContinueAt = System.currentTimeMillis()
                        // Wait for Meta Quest loading screen / redirect to complete (up to 20s)
                        val postSelfieWait = System.currentTimeMillis() + 20_000L
                        while (System.currentTimeMillis() < postSelfieWait) {
                            checkNotStopped()
                            if (isPostCheckpointReady()) return
                            val nxt = inspectMuseCheckpointDom()
                            if (nxt != null && !nxt.optBoolean("spinner") && !isPageLoading && !nxt.optBoolean("hasSelfie")) {
                                break
                            }
                            waitTick(300L)
                        }
                    }
                    waitTick(300L)
                    continue
                }

                // 3b. Upload via JS DataTransfer first; fallback to Upload Image tap + WebView file chooser
                if (now - lastUploadTriggerAt >= 2600L) {
                    val resolvedSelfie = selfieFile ?: appCtx?.let { ensureBundledSelfieFile(it) }
                    var uploadedViaJs = false
                    if (hasFileInput && resolvedSelfie != null) {
                        uploadedViaJs = injectSelfieViaDataTransfer(resolvedSelfie, onLog)
                    }

                    if (!uploadedViaJs) {
                        val beforeChooser = lastFileChooserTriggeredAt
                        val upCx = dom.optDouble("upCx", -1.0)
                        val upCy = dom.optDouble("upCy", -1.0)

                        val clickedUp = runCatching {
                            clickElement(listOf("Upload Image", "Upload photo", "Choose file", "Select image", "input[type=\"file\"]"), 1200L)
                        }.getOrNull()
                        waitTick(350L)

                        if (lastFileChooserTriggeredAt == beforeChooser && iw > 0 && ih > 0) {
                            val tx = clickedUp?.optDouble("cx", upCx)?.takeIf { it > 0 } ?: upCx
                            val ty = clickedUp?.optDouble("cy", upCy)?.takeIf { it > 0 } ?: upCy
                            if (tx > 0 && ty > 0) {
                                onLog("Tapping 'Upload Image' for selfie upload...", false)
                                tapWebViewAtCssPoint(tx, ty, iw, ih)
                                waitTick(450L)
                            }
                        }

                        if (lastFileChooserTriggeredAt == beforeChooser && resolvedSelfie != null) {
                            uploadedViaJs = injectSelfieViaDataTransfer(resolvedSelfie, onLog)
                        }
                    }

                    lastUploadTriggerAt = System.currentTimeMillis()
                    // Poll DOM up to 20s for Continue button to become clickable & enabled
                    onLog("Waiting for selfie upload processing & Continue button...", false)
                    val waitEnableUntil = System.currentTimeMillis() + 20_000L
                    while (System.currentTimeMillis() < waitEnableUntil) {
                        checkNotStopped()
                        if (isPostCheckpointReady()) return
                        val pollDom = inspectMuseCheckpointDom()
                        if (pollDom?.optBoolean("continueEnabled") == true) break
                        waitTick(250L)
                    }
                    continue
                }

                waitTick(300L)
                continue
            }

            // 4. Intermediate Meta Quest loading / submitting / reviewing page
            if (hasSpinner || isPageLoading || isCheckpointUrl) {
                waitForLoadingToFinish(2_500L)
                waitTick(250L)
                continue
            }

            // Check if a generic enabled Continue button is on an intermediate screen
            if (hasContinue && continueEnabled && contCx > 0 && contCy > 0 && iw > 0 && ih > 0 && now - lastHumanContinueAt > 1800L) {
                runCatching { clickElement(listOf("Continue", "Next"), 1200L) }
                waitTick(250L)
                if (!isPostCheckpointReady() && !hasSpinner) {
                    tapWebViewAtCssPoint(contCx, contCy, iw, ih)
                }
                lastHumanContinueAt = System.currentTimeMillis()
            }

            waitTick(260L)
        }

        if (!isPostCheckpointReady()) {
            throw IllegalStateException("Timed out in Meta human/selfie checkpoint before reaching dashboard or waitlist")
        }
    }

    private suspend fun runSms2FaStep(
        step: AutomationStep,
        ctx: CycleContext,
        onLog: (String, Boolean) -> Unit
    ) {
        when (step) {
            AutomationStep.OPEN_2FA_URL -> {
                onLog("Opening Accounts Center 2FA...", false)
                navigateAndWait("https://accountscenter.meta.com/password_and_security/two_factor", 240L)
            }

            AutomationStep.CLICK_GET_STARTED -> {
                val smsMethodTargets = listOf(
                    "Text message (SMS) or WhatsApp",
                    "Text message (SMS)",
                    "SMS or WhatsApp"
                )
                val qrScreenTargets = listOf(
                    "Scan this barcode/QR code",
                    "barcode/QR code",
                    "Scan this QR code",
                    "Copy key",
                    "We recommend downloading Duo Mobile",
                    "Set up via third-party app",
                    "Instructions for setup",
                    "Connect device",
                    "Get your code from your authentication app"
                )
                val phoneTargets = listOf(
                    "input[type=\"tel\"]",
                    "input[name*=\"phone\" i]",
                    "input[name*=\"mobile\" i]",
                    "Enter your phone number",
                    "Add a phone number"
                )
                val deadline = System.currentTimeMillis() + LONG_POLL_MS
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (waitForElement(smsMethodTargets + phoneTargets, 110L) != null) {
                        return
                    }
                    if (waitForElement(qrScreenTargets, 95L) != null) {
                        onLog("Detected Authenticator QR screen during Get Started; returning to 2FA methods...", false)
                        goBackFromAuthAppQrScreen(onLog)
                        waitTick(180L)
                        continue
                    }
                    if (waitForElement(listOf("input[type=\"password\"]", "Enter your password", "Re-enter your password"), 95L) != null) {
                        if (fillPasswordFieldIfVisible()) {
                            runCatching { clickElement(listOf("Continue", "Next", "Submit", "button[type=\"submit\"]"), 1400L) }
                            waitTick(250L)
                            continue
                        }
                    }
                    val startBtn = waitForElement(listOf("Get started"), 100L)
                    if (startBtn != null) {
                        val startClick = runCatching { clickElement(listOf("Get started"), 1400L) }.getOrNull()
                        waitTick(250L)
                        if (waitForElement(smsMethodTargets + phoneTargets, 140L) == null && startClick != null) {
                            val cx = startClick.optDouble("cx", -1.0)
                            val cy = startClick.optDouble("cy", -1.0)
                            val iw = startClick.optDouble("iw", 0.0)
                            val ih = startClick.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                                waitTick(250L)
                            }
                        }
                        continue
                    }
                    val accountCardTargets = listOfNotNull(
                        ctx.username.takeIf { it.isNotBlank() },
                        ctx.displayName.takeIf { it.isNotBlank() },
                        "Meta account"
                    )
                    val card = if (accountCardTargets.isNotEmpty()) waitForElement(accountCardTargets, 100L) else null
                    if (card != null) {
                        val cardClick = runCatching { clickElement(listOf(card), 1200L) }.getOrNull()
                        waitTick(250L)
                        if (waitForElement(smsMethodTargets + phoneTargets + listOf("Get started"), 140L) == null && cardClick != null) {
                            val cx = cardClick.optDouble("cx", -1.0)
                            val cy = cardClick.optDouble("cy", -1.0)
                            val iw = cardClick.optDouble("iw", 0.0)
                            val ih = cardClick.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                                waitTick(250L)
                            }
                        }
                        continue
                    }
                    waitTick(110L)
                }
                throw IllegalStateException("Get started button not found on 2FA")
            }

            AutomationStep.CLICK_SMS_WHATSAPP -> {
                val phoneTargets = listOf(
                    "input[type=\"tel\"]",
                    "input[name*=\"phone\" i]",
                    "input[name*=\"mobile\" i]",
                    "Enter your phone number",
                    "Add a phone number"
                )
                val smsMethodTargets = listOf(
                    "Text message (SMS) or WhatsApp",
                    "Text message (SMS)",
                    "SMS or WhatsApp"
                )
                val qrScreenTargets = listOf(
                    "Scan this barcode/QR code",
                    "barcode/QR code",
                    "Scan this QR code",
                    "Copy key",
                    "We recommend downloading Duo Mobile",
                    "Set up via third-party app",
                    "Instructions for setup",
                    "Connect device",
                    "Get your code from your authentication app"
                )
                val deadline = System.currentTimeMillis() + LONG_POLL_MS
                var selected = false
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (waitForElement(phoneTargets, 100L) != null) {
                        selected = true
                        break
                    }
                    val onMethodPicker = waitForElement(smsMethodTargets, 95L) != null
                    if (!onMethodPicker && waitForElement(qrScreenTargets, 95L) != null) {
                        onLog("Detected Authenticator App screen; going back to select SMS / WhatsApp...", false)
                        goBackFromAuthAppQrScreen(onLog)
                        waitTick(180L)
                        continue
                    }
                    if (!onMethodPicker && waitForElement(listOf("Get started"), 95L) != null) {
                        runCatching { clickElement(listOf("Get started"), 1200L) }
                        waitTick(220L)
                        continue
                    }
                    if (isSms2FaSelected() && !isAuthApp2FaSelected()) {
                        selected = true
                        break
                    }
                    val res = selectSms2FaOption()
                    if (res?.optBoolean("clicked") == true) {
                        waitTick(120L)
                        if (waitForElement(phoneTargets, 95L) != null || (isSms2FaSelected() && !isAuthApp2FaSelected())) {
                            selected = true
                            break
                        }
                        val cx = res.optDouble("cx", -1.0)
                        val cy = res.optDouble("cy", -1.0)
                        val rcx = res.optDouble("rcx", -1.0)
                        val rcy = res.optDouble("rcy", -1.0)
                        val iw = res.optDouble("iw", 0.0)
                        val ih = res.optDouble("ih", 0.0)
                        if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                            tapWebViewAtCssPoint(cx, cy, iw, ih)
                            waitTick(150L)
                            if (waitForElement(phoneTargets, 95L) != null || (isSms2FaSelected() && !isAuthApp2FaSelected())) {
                                selected = true
                                break
                            }
                        }
                        if (rcx > 0 && rcy > 0 && iw > 0 && ih > 0 && (rcx != cx || rcy != cy)) {
                            tapWebViewAtCssPoint(rcx, rcy, iw, ih)
                            waitTick(150L)
                            if (waitForElement(phoneTargets, 95L) != null || (isSms2FaSelected() && !isAuthApp2FaSelected())) {
                                selected = true
                                break
                            }
                        }
                        if (!res.optBoolean("hasRadio") && !res.optBoolean("anyRadioOnPage") && !isAuthApp2FaSelected()) {
                            selected = true
                            break
                        }
                    }
                    waitTick(100L)
                }
                if (!selected) {
                    throw IllegalStateException("Could not select Text message (SMS) or WhatsApp option")
                }
                onLog("Selected 2FA method: Text message (SMS) / WhatsApp.", false)
            }

            AutomationStep.CLICK_CONTINUE_2FA -> {
                val phoneTargets = listOf("input[type=\"tel\"]", "input[name*=\"phone\" i]", "input[name*=\"mobile\" i]", "Enter your phone number", "Add a phone number")
                val smsMethodTargets = listOf(
                    "Text message (SMS) or WhatsApp",
                    "Text message (SMS)",
                    "SMS or WhatsApp"
                )
                val authAppTargets = listOf(
                    "Scan this barcode/QR code",
                    "barcode/QR code",
                    "Scan this QR code",
                    "Copy key",
                    "We recommend downloading Duo Mobile",
                    "Set up via third-party app",
                    "Instructions for setup",
                    "Connect device",
                    "Get your code from your authentication app"
                )
                val deadline = System.currentTimeMillis() + LONG_POLL_MS
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (waitForElement(phoneTargets, 110L) != null) return
                    val onMethodPicker = waitForElement(smsMethodTargets, 95L) != null
                    if (!onMethodPicker && waitForElement(authAppTargets, 95L) != null) {
                        onLog("Detected Authenticator App screen; going back to select SMS/WhatsApp...", false)
                        goBackFromAuthAppQrScreen(onLog)
                        waitTick(180L)
                        continue
                    }
                    if (waitForElement(listOf("input[type=\"password\"]"), 95L) != null && fillPasswordFieldIfVisible()) {
                        runCatching { clickElement(listOf("Continue", "Next", "button[type=\"submit\"]"), 1400L) }
                        waitTick(240L)
                        continue
                    }
                    if (onMethodPicker) {
                        if (!isSms2FaSelected() || isAuthApp2FaSelected()) {
                            val selRes = selectSms2FaOption()
                            waitTick(120L)
                            if ((!isSms2FaSelected() || isAuthApp2FaSelected()) && selRes != null) {
                                val cx = selRes.optDouble("cx", -1.0)
                                val cy = selRes.optDouble("cy", -1.0)
                                val rcx = selRes.optDouble("rcx", -1.0)
                                val rcy = selRes.optDouble("rcy", -1.0)
                                val iw = selRes.optDouble("iw", 0.0)
                                val ih = selRes.optDouble("ih", 0.0)
                                if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                    tapWebViewAtCssPoint(cx, cy, iw, ih)
                                    waitTick(130L)
                                }
                                if ((!isSms2FaSelected() || isAuthApp2FaSelected()) && rcx > 0 && rcy > 0 && iw > 0 && ih > 0) {
                                    tapWebViewAtCssPoint(rcx, rcy, iw, ih)
                                    waitTick(130L)
                                }
                            }
                            if (waitForElement(phoneTargets, 95L) != null) return
                            if (isAuthApp2FaSelected() || (selRes?.optBoolean("anyRadioOnPage") == true && !isSms2FaSelected())) {
                                continue
                            }
                        }
                    }
                    val nextBtn = runCatching { clickElement(listOf("Next", "Continue", "button[type=\"submit\"]"), 1400L) }.getOrNull()
                    waitTick(180L)
                    if (waitForElement(phoneTargets, 110L) != null) return
                    if (nextBtn != null) {
                        val cx = nextBtn.optDouble("cx", -1.0)
                        val cy = nextBtn.optDouble("cy", -1.0)
                        val iw = nextBtn.optDouble("iw", 0.0)
                        val ih = nextBtn.optDouble("ih", 0.0)
                        if (cx > 0 && cy > 0 && iw > 0 && ih > 0 && waitForElement(authAppTargets, 80L) == null) {
                            tapWebViewAtCssPoint(cx, cy, iw, ih)
                        }
                    }
                    waitTick(160L)
                }
                throw IllegalStateException("2FA phone screen did not load")
            }

            AutomationStep.FILL_PHONE_2FA -> {
                val national = ctx.phone2faNational.ifBlank { ctx.country.generatePhone() }
                val countryPicked = ensureCountryCodeSelectedIfPresent(ctx.country)
                val phoneToFill = if (ctx.country == Country2Fa.BD || countryPicked) {
                    national
                } else {
                    "${ctx.country.dialCode}$national"
                }
                ctx.phone2faNational = national
                ctx.phone2fa = if (ctx.country == Country2Fa.BD) national else "${ctx.country.dialCode}$national"
                onLog("Generated 2FA phone (${ctx.country.code}): ${ctx.phone2fa}", false)
                fillInput(
                    listOf("input[type=\"tel\"]", "input[name*=\"phone\" i]", "input[name*=\"mobile\" i]", "input[type=\"text\"]", "input:not([type])"),
                    phoneToFill,
                    matchDigitsOnly = true
                )
                runCatching { clickElement(listOf("Next", "Continue", "button[type=\"submit\"]"), 1600L) }
                waitTick(220L)
            }

            AutomationStep.CLICK_NEXT_2FA -> {
                val smsSentTargets = listOf(
                    "Enter confirmation code",
                    "Enter code",
                    "Enter the 6-digit code",
                    "Check your messages",
                    "We sent a code",
                    "Resend code",
                    "input[autocomplete=\"one-time-code\"]",
                    "input[maxlength=\"6\"]"
                )
                if (waitForElement(smsSentTargets, 150L) != null) return
                for (tapTry in 1..5) {
                    checkNotStopped()
                    if (waitForElement(smsSentTargets, 120L) != null) return
                    val telStillPresent = getInputValueBySelectors(
                        listOf("input[type=\"tel\"]", "input[name*=\"phone\" i]", "input[name*=\"mobile\" i]")
                    ) != null
                    val btn = waitForElement(listOf("Next", "Continue", "Done", "button[type=\"submit\"]"), 250L)
                    if (btn != null && telStillPresent) {
                        val nextClick = runCatching { clickElement(listOf(btn, "Next", "Continue", "Done"), 1400L) }.getOrNull()
                        waitTick(300L)
                        if (waitForElement(smsSentTargets, 450L) != null) return
                        if (nextClick != null) {
                            val cx = nextClick.optDouble("cx", -1.0)
                            val cy = nextClick.optDouble("cy", -1.0)
                            val iw = nextClick.optDouble("iw", 0.0)
                            val ih = nextClick.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                                waitTick(320L)
                            }
                            if (tapTry >= 2 && waitForElement(smsSentTargets, 250L) == null) {
                                pressEnterOnWebView()
                                waitTick(250L)
                            }
                        }
                        if (waitForElement(smsSentTargets, 900L) != null) return
                    } else if (!telStillPresent) {
                        return
                    } else {
                        waitTick(220L)
                    }
                }
            }

            else -> Unit
        }
    }

    private suspend fun runContactMobileStep(
        step: AutomationStep,
        ctx: CycleContext,
        onLog: (String, Boolean) -> Unit
    ) {
        when (step) {
            AutomationStep.OPEN_CONTACT_POINTS -> {
                onLog("Opening Contact Info...", false)
                navigateAndWait("https://accountscenter.meta.com/personal_info/contact_points", 220L)
            }

            AutomationStep.CLICK_ADD_CONTACT -> {
                val addMobileTargets = listOf("Add mobile number", "Add a mobile number", "Add phone number", "Add a phone number")
                val addContactTargets = listOf("Add new contact info", "Add new contact", "Add a new contact", "Add contact info", "Add contact")
                val deadline = System.currentTimeMillis() + LONG_POLL_MS
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (waitForElement(addMobileTargets, 95L) != null) return
                    val matched = waitForElement(addContactTargets, 110L)
                    if (matched != null) {
                        val res = runCatching { clickElement(listOf(matched), 1400L) }.getOrNull()
                        if (waitForElement(addMobileTargets, 320L) != null) return
                        val pt = res?.takeIf { it.optDouble("cx", -1.0) > 0 } ?: evalJsJson(
                            """
                            (function() {
                              var nodes = Array.from(document.querySelectorAll('a, button, [role="button"], [tabindex="0"], span, div'));
                              var hits = nodes.filter(function(n) {
                                var r = n.getBoundingClientRect();
                                if (!r || r.width < 20 || r.height < 14) return false;
                                var t = (n.innerText || n.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
                                return t === 'add new contact info' || t === 'add new contact' || t === 'add a new contact';
                              }).sort(function(a, b) {
                                var ra = a.getBoundingClientRect();
                                var rb = b.getBoundingClientRect();
                                return (ra.width * ra.height) - (rb.width * rb.height);
                              });
                              var el = hits[0];
                              if (!el) return JSON.stringify({ ok: false });
                              if (el.scrollIntoView) el.scrollIntoView({ block: 'center', behavior: 'auto' });
                              var r = el.getBoundingClientRect();
                              var vv = window.visualViewport;
                              var ox = vv ? (vv.offsetLeft || 0) : 0;
                              var oy = vv ? (vv.offsetTop || 0) : 0;
                              var iw = (vv && vv.width > 0) ? vv.width : window.innerWidth;
                              var ih = (vv && vv.height > 0) ? vv.height : window.innerHeight;
                              return JSON.stringify({ ok: true, cx: r.left + r.width / 2 - ox, cy: r.top + r.height / 2 - oy, iw: iw, ih: ih });
                            })();
                            """.trimIndent()
                        )
                        if (pt != null) {
                            val cx = pt.optDouble("cx", -1.0)
                            val cy = pt.optDouble("cy", -1.0)
                            val iw = pt.optDouble("iw", 0.0)
                            val ih = pt.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                                if (waitForElement(addMobileTargets, 1000L) != null) return
                            }
                        }
                        waitTick(140L)
                        continue
                    }
                    val contactInfoRow = waitForElement(listOf("Contact info"), 95L)
                    if (contactInfoRow != null &&
                        waitForElement(listOf("Add new contact info", "Add new contact"), 80L) == null
                    ) {
                        runCatching { clickElement(listOf("Contact info"), 1100L) }
                        waitTick(200L)
                        continue
                    }
                    waitTick(100L)
                }
                throw IllegalStateException("Add new contact info not found")
            }

            AutomationStep.CLICK_ADD_MOBILE -> {
                val addMobileTargets = listOf("Add mobile number", "Add a mobile number", "Add phone number", "Add a phone number")
                val phoneInputTargets = listOf(
                    "input[type=\"tel\"]",
                    "input[name*=\"phone\" i]",
                    "input[name*=\"mobile\" i]",
                    "input[placeholder*=\"mobile\" i]",
                    "input[placeholder*=\"phone\" i]",
                    "input[aria-label*=\"mobile\" i]",
                    "input[aria-label*=\"phone\" i]",
                    "Enter mobile number",
                    "Enter your mobile number",
                    "Enter your phone number"
                )
                if (waitForElement(phoneInputTargets, 110L) != null) return
                val matched = waitForElement(addMobileTargets, POLL_ELEMENT_MS)
                    ?: throw IllegalStateException("Add mobile number option not found")
                for (clickTry in 1..5) {
                    checkNotStopped()
                    if (waitForElement(phoneInputTargets, 100L) != null) return
                    val clicked = runCatching { clickElement(listOf(matched) + addMobileTargets, 1400L) }.getOrNull()
                    if (waitForElement(phoneInputTargets, 320L) != null) return
                    if (clicked != null) {
                        val cx = clicked.optDouble("cx", -1.0)
                        val cy = clicked.optDouble("cy", -1.0)
                        val iw = clicked.optDouble("iw", 0.0)
                        val ih = clicked.optDouble("ih", 0.0)
                        if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                            tapWebViewAtCssPoint(cx, cy, iw, ih)
                            if (waitForElement(phoneInputTargets, 1100L) != null) return
                        }
                    }
                }
                waitForElement(phoneInputTargets, LONG_POLL_MS)
                    ?: throw IllegalStateException("Mobile number input screen did not open")
            }

            AutomationStep.FILL_PHONE_CONTACT -> {
                val phoneSelectors = listOf(
                    "input[type=\"tel\"]",
                    "input[name*=\"phone\" i]",
                    "input[name*=\"mobile\" i]",
                    "input[placeholder*=\"mobile\" i]",
                    "input[placeholder*=\"phone\" i]",
                    "input[aria-label*=\"mobile\" i]",
                    "input[aria-label*=\"phone\" i]",
                    "input[type=\"text\"]",
                    "input:not([type])"
                )
                waitForElement(phoneSelectors, POLL_ELEMENT_MS)
                    ?: throw IllegalStateException("Phone input not visible on Contact Info")

                val national = ctx.phone2faNational.ifBlank { ctx.country.generatePhone() }
                val countryPicked = ensureCountryCodeSelectedIfPresent(ctx.country)
                val phone = if (ctx.country == Country2Fa.BD || countryPicked) {
                    national
                } else {
                    "${ctx.country.dialCode}$national"
                }
                ctx.phone2faNational = national
                ctx.phone2fa = if (ctx.country == Country2Fa.BD) national else "${ctx.country.dialCode}$national"
                onLog("Generated contact phone (${ctx.country.code}): ${ctx.phone2fa}", false)
                fillInput(phoneSelectors, phone, matchDigitsOnly = true)

                // Ensure at least one account checkbox is selected if Meta displays account checkboxes on Add mobile number
                val boxRes = evalJsJson(
                    """
                    (function() {
                      var queryDeep = function(sel) {
                        var out = [];
                        var visit = function(root) {
                          if (!root || typeof root.querySelectorAll !== 'function') return;
                          try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                          var all = root.querySelectorAll('*');
                          for (var i = 0; i < all.length; i++) if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                        };
                        visit(document);
                        return out;
                      };
                      var boxes = queryDeep('input[type="checkbox"], [role="checkbox"]');
                      if (boxes.length === 0) return JSON.stringify({ hasBoxes: false, checked: true });
                      var isChecked = function(b) {
                        return b.checked === true || b.getAttribute('aria-checked') === 'true';
                      };
                      if (boxes.some(isChecked)) return JSON.stringify({ hasBoxes: true, checked: true });
                      var first = boxes[0];
                      var row = (first.closest && first.closest('label, [role="checkbox"], [role="listitem"], [role="button"]')) || first;
                      if (row.scrollIntoView) row.scrollIntoView({ block: 'center', behavior: 'auto' });
                      var r = row.getBoundingClientRect();
                      if (!r || r.width < 2 || r.height < 2) r = first.getBoundingClientRect();
                      var vv = window.visualViewport;
                      var ox = vv ? (vv.offsetLeft || 0) : 0;
                      var oy = vv ? (vv.offsetTop || 0) : 0;
                      var iw = (vv && vv.width > 0) ? vv.width : window.innerWidth;
                      var ih = (vv && vv.height > 0) ? vv.height : window.innerHeight;
                      var cx = r.left + r.width / 2;
                      var cy = r.top + r.height / 2;
                      var opts = { bubbles: true, cancelable: true, composed: true, view: window, clientX: cx, clientY: cy, button: 0 };
                      try { row.dispatchEvent(new PointerEvent('pointerdown', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
                      row.dispatchEvent(new MouseEvent('mousedown', opts));
                      try { row.dispatchEvent(new PointerEvent('pointerup', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
                      row.dispatchEvent(new MouseEvent('mouseup', opts));
                      try { row.click(); } catch(e) {}
                      if (!isChecked(first)) { try { first.click(); } catch(e) {} }
                      return JSON.stringify({
                        hasBoxes: true,
                        checked: boxes.some(isChecked),
                        cx: cx - ox,
                        cy: cy - oy,
                        iw: iw,
                        ih: ih
                      });
                    })();
                    """.trimIndent()
                )
                if (boxRes?.optBoolean("hasBoxes") == true && boxRes.optBoolean("checked") != true) {
                    val cx = boxRes.optDouble("cx", -1.0)
                    val cy = boxRes.optDouble("cy", -1.0)
                    val iw = boxRes.optDouble("iw", 0.0)
                    val ih = boxRes.optDouble("ih", 0.0)
                    if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                        tapWebViewAtCssPoint(cx, cy, iw, ih)
                    }
                }
                waitTick(100L)

                var done = false
                for (clickTry in 1..5) {
                    checkNotStopped()
                    val res = runCatching { clickElement(listOf("Next", "Continue", "Save", "button[type=\"submit\"]"), 1400L) }.getOrNull()
                    waitTick(200L)
                    if (res != null) {
                        val quickState = evalJsJson(
                            """
                            (function() {
                              var b = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').toLowerCase();
                              var onForm = b.includes('add mobile number') || b.includes('add a mobile number') || b.includes('you can use this mobile number') || b.includes('choose accounts for this number');
                              return JSON.stringify({ onForm: onForm });
                            })();
                            """.trimIndent()
                        )
                        if (quickState?.optBoolean("onForm") == true) {
                            val cx = res.optDouble("cx", -1.0)
                            val cy = res.optDouble("cy", -1.0)
                            val iw = res.optDouble("iw", 0.0)
                            val ih = res.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                            }
                        }
                    }
                    val confirmDeadline = System.currentTimeMillis() + 3400L
                    while (System.currentTimeMillis() < confirmDeadline) {
                        checkNotStopped()
                        val st = evalJsJson(
                            """
                            (function() {
                              var b = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').toLowerCase();
                              var onForm = b.includes('add mobile number') || b.includes('add a mobile number') || b.includes('you can use this mobile number') || b.includes('choose accounts for this number');
                              var addedMsg = b.includes("you've added your number") || b.includes('you added your mobile number') || b.includes('your mobile number has been added') || b.includes('phone number added') || b.includes('added your number');
                              var backOnList = b.includes('add new contact info') || b.includes('add new contact') || b.includes('add a new contact');
                              var stayVisible = b.includes('stay on this page');
                              var pwdInput = !!document.querySelector('input[type="password"]');
                              var phoneInputs = Array.from(document.querySelectorAll('input[type="tel"], input[type="text"], input:not([type])')).filter(function(el) {
                                if (el.disabled || el.readOnly) return false;
                                var t = (el.type || '').toLowerCase();
                                if (t === 'hidden' || t === 'password' || t === 'checkbox' || t === 'radio' || t === 'submit' || t === 'button' || t === 'search') return false;
                                var r = el.getBoundingClientRect();
                                return r && r.width > 12 && r.height > 8;
                              });
                              var btns = Array.from(document.querySelectorAll('button, [role="button"], a[role="button"]')).filter(function(el) {
                                var r = el.getBoundingClientRect();
                                return r && r.width > 12 && r.height > 8 && !el.disabled && el.getAttribute('aria-disabled') !== 'true';
                              });
                              var doneBtn = btns.find(function(el) {
                                var l = (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
                                return l === 'done' || l === 'close' || l === 'confirm';
                              });
                              return JSON.stringify({
                                onForm: onForm,
                                addedMsg: addedMsg,
                                backOnList: backOnList,
                                stayVisible: stayVisible,
                                pwdInput: pwdInput,
                                hasPhoneInput: phoneInputs.length > 0,
                                hasDoneBtn: !!doneBtn,
                                doneText: doneBtn ? (doneBtn.innerText || doneBtn.textContent || '').trim() : ''
                              });
                            })();
                            """.trimIndent()
                        )
                        if (st != null) {
                            if (st.optBoolean("stayVisible")) {
                                runCatching { clickElement(listOf("Stay on this page"), 800L) }
                                waitTick(150L)
                            }
                            if (st.optBoolean("pwdInput") && fillPasswordFieldIfVisible()) {
                                runCatching { clickElement(listOf("Continue", "Next", "button[type=\"submit\"]"), 1400L) }
                                waitTick(250L)
                                continue
                            }
                            val onForm = st.optBoolean("onForm")
                            val addedMsg = st.optBoolean("addedMsg")
                            val backOnList = st.optBoolean("backOnList")
                            val hasPhoneInput = st.optBoolean("hasPhoneInput")
                            val hasDoneBtn = st.optBoolean("hasDoneBtn")
                            if (hasDoneBtn && (!onForm || addedMsg)) {
                                val label = st.optString("doneText").ifBlank { "Done" }
                                runCatching { clickElement(listOf(label, "Done", "Close", "Confirm"), 1000L) }
                                waitTick(180L)
                                done = true
                                break
                            }
                            if ((addedMsg || backOnList) && !onForm) {
                                done = true
                                break
                            }
                            if (!hasPhoneInput && !onForm) {
                                waitTick(150L)
                                done = true
                                break
                            }
                        }
                        waitTick(110L)
                    }
                    if (done) break
                }
                if (!done) {
                    throw IllegalStateException("Mobile number submission did not complete on Contact Info")
                }
                onLog("Added mobile number to Contact Info.", false)
            }

            else -> Unit
        }
    }

    private suspend fun runAuthApp2FaStep(
        step: AutomationStep,
        ctx: CycleContext,
        onLog: (String, Boolean) -> Unit
    ) {
        when (step) {
            AutomationStep.SETUP_AUTH_APP_2FA -> {
                if (ctx.twoFactorEnabled && ctx.twoFactorKey.isNotBlank()) return
                if (!getWebViewUrl().contains("two_factor", ignoreCase = true)) {
                    onLog("Opening Accounts Center 2FA for Authentication app...", false)
                    navigateAndWait("https://accountscenter.meta.com/password_and_security/two_factor", 240L)
                }

                val otpScreenTargets = listOf(
                    "Get your code from your authentication app",
                    "Enter the 6-digit code generated by your authentication app",
                    "input[aria-label*=\"Enter code\" i]",
                    "input[placeholder*=\"Enter code\" i]"
                )
                val qrTargets = listOf(
                    "Scan this QR code",
                    "Copy key",
                    "Copy and enter 6-digit code",
                    "Set up via third-party app",
                    "Instructions for setup",
                    "Use an authentication app",
                    "Enter this key"
                )
                val deadline = System.currentTimeMillis() + 45_000L
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (handleConnectDeviceIfPresent(onLog)) {
                        if (ctx.twoFactorKey.isNotBlank()) return
                        continue
                    }
                    if (ctx.twoFactorKey.isNotBlank() && waitForElement(otpScreenTargets, 100L) != null) {
                        return
                    }

                    val extracted = extract2FaSecretKeyFromDom()
                    if (extracted != null) {
                        ctx.twoFactorKey = extracted
                        onLog("Extracted 2FA Secret Key: $extracted", false)
                        runCatching {
                            clickElement(listOf("Enter code", "Next", "Continue", "button[type=\"submit\"]"), 1600L)
                        }
                        waitTick(240L)
                        if (isConnectDeviceScreen()) {
                            handleConnectDeviceIfPresent(onLog)
                            return
                        }
                        if (waitForElement(otpScreenTargets, 1400L) != null) return
                        continue
                    }

                    // If Meta resumed a pending SMS/WhatsApp verification prompt before key extraction, go back to method selection
                    if (ctx.twoFactorKey.isBlank() &&
                        waitForElement(listOf("Check your messages", "sent a code to", "Resend code", "SMS", "WhatsApp"), 95L) != null &&
                        waitForElement(listOf("input[autocomplete=\"one-time-code\"]", "input[maxlength=\"6\"]", "input[name*=\"code\" i]", "Enter confirmation code"), 95L) != null &&
                        waitForElement(listOf("Authentication app"), 90L) == null
                    ) {
                        onLog("Detected pending SMS verification; returning to select Authentication app...", false)
                        val switched = runCatching {
                            clickElement(listOf("Choose a different method", "Use another method", "Try another way", "Back", "[aria-label*=\"Back\" i]"), 1100L)
                        }.isSuccess
                        if (!switched) {
                            navigateAndWait("https://accountscenter.meta.com/password_and_security/two_factor", 240L)
                        }
                        waitTick(200L)
                        continue
                    }

                    if (waitForElement(qrTargets, 95L) != null) {
                        val showKeyBtn = waitForElement(
                            listOf("Can't scan", "Enter key manually", "Setup key", "Manual"),
                            95L
                        )
                        if (showKeyBtn != null) {
                            runCatching { clickElement(listOf(showKeyBtn), 1000L) }
                            waitTick(180L)
                            continue
                        }
                    }

                    if (waitForElement(listOf("input[type=\"password\"]", "Enter your password", "Re-enter your password"), 95L) != null &&
                        fillPasswordFieldIfVisible()
                    ) {
                        runCatching { clickElement(listOf("Continue", "Next", "Submit", "button[type=\"submit\"]"), 1400L) }
                        waitTick(240L)
                        continue
                    }

                    if (waitForElement(listOf("Authentication app"), 100L) != null) {
                        if (!isAuthApp2FaSelected()) {
                            selectAuthApp2FaOption()
                            waitTick(120L)
                        }
                        if (isAuthApp2FaSelected()) {
                            onLog("Selected 2FA method: Authentication app.", false)
                            val nxt = runCatching { clickElement(listOf("Next", "Continue", "button[type=\"submit\"]"), 1400L) }.getOrNull()
                            waitTick(250L)
                            if (nxt != null && waitForElement(qrTargets + otpScreenTargets, 140L) == null) {
                                val cx = nxt.optDouble("cx", -1.0)
                                val cy = nxt.optDouble("cy", -1.0)
                                val iw = nxt.optDouble("iw", 0.0)
                                val ih = nxt.optDouble("ih", 0.0)
                                if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                    tapWebViewAtCssPoint(cx, cy, iw, ih)
                                    waitTick(250L)
                                }
                            }
                            continue
                        }
                        val optClick = runCatching { clickElement(listOf("Authentication app", "Set up authentication app"), 1200L) }.getOrNull()
                        if (optClick != null && !isAuthApp2FaSelected()) {
                            val cx = optClick.optDouble("cx", -1.0)
                            val cy = optClick.optDouble("cy", -1.0)
                            val iw = optClick.optDouble("iw", 0.0)
                            val ih = optClick.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                            }
                        }
                        waitTick(220L)
                        continue
                    }

                    val addMethodBtn = waitForElement(
                        listOf(
                            "Add additional method",
                            "Additional methods",
                            "Add a method",
                            "Add method",
                            "Get started",
                            "Set up two-factor authentication"
                        ),
                        100L
                    )
                    if (addMethodBtn != null) {
                        val addClick = runCatching { clickElement(listOf(addMethodBtn), 1400L) }.getOrNull()
                        waitTick(220L)
                        if (addClick != null && waitForElement(listOf("Authentication app"), 140L) == null) {
                            val cx = addClick.optDouble("cx", -1.0)
                            val cy = addClick.optDouble("cy", -1.0)
                            val iw = addClick.optDouble("iw", 0.0)
                            val ih = addClick.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                                waitTick(200L)
                            }
                        }
                        continue
                    }

                    val accountCardTargets = listOfNotNull(
                        ctx.username.takeIf { it.isNotBlank() },
                        ctx.displayName.takeIf { it.isNotBlank() },
                        "Meta account"
                    )
                    val card = if (accountCardTargets.isNotEmpty()) waitForElement(accountCardTargets, 95L) else null
                    if (card != null) {
                        val cardClick = runCatching { clickElement(listOf(card), 1200L) }.getOrNull()
                        waitTick(220L)
                        if (cardClick != null && waitForElement(listOf("Authentication app", "Add additional method", "Add a method"), 140L) == null) {
                            val cx = cardClick.optDouble("cx", -1.0)
                            val cy = cardClick.optDouble("cy", -1.0)
                            val iw = cardClick.optDouble("iw", 0.0)
                            val ih = cardClick.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                                waitTick(200L)
                            }
                        }
                        continue
                    }
                    waitTick(110L)
                }
                if (ctx.twoFactorKey.isBlank()) {
                    throw IllegalStateException("Could not extract Authentication app 2FA secret key")
                }
            }

            AutomationStep.VERIFY_AUTH_APP_2FA -> {
                if (ctx.twoFactorEnabled) return
                val secret = ctx.twoFactorKey
                if (secret.isBlank()) {
                    throw IllegalStateException("Missing 2FA secret key before verification")
                }
                val doneTargets = listOf(
                    "The authentication app security method is ON",
                    "authentication app security method is on",
                    "security method is on",
                    "Two-factor authentication is on",
                    "Two-factor authentication is now on",
                    "You're all set",
                    "is turned on",
                    "Recovery codes",
                    "Backup codes"
                )
                val codeInputSelectors = listOf(
                    "input[aria-label*=\"Enter code\" i]",
                    "input[placeholder*=\"Enter code\" i]",
                    "input[autocomplete=\"one-time-code\"]",
                    "input[maxlength=\"6\"]",
                    "input[maxlength=\"1\"]",
                    "input[inputmode=\"numeric\"]",
                    "input[name*=\"code\" i]",
                    "input[aria-label*=\"code\" i]",
                    "input[placeholder*=\"code\" i]",
                    "input[type=\"tel\"]",
                    "input[type=\"number\"]",
                    "input[type=\"text\"]"
                )
                val deadline = System.currentTimeMillis() + 48_000L
                var lastSubmittedTotp = ""
                var submittedOnce = false
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (waitForElement(doneTargets, 95L) != null) {
                        ctx.twoFactorEnabled = true
                        val finishBtn = waitForElement(listOf("Done", "Finish"), 120L)
                        if (finishBtn != null) {
                            runCatching { clickElement(listOf(finishBtn), 1100L) }
                            waitTick(160L)
                        }
                        onLog("Authentication app 2FA turned ON (Key: $secret).", false)
                        return
                    }

                    // Handle Connect device ("Name this device" -> "Rs marketing" -> Next) BEFORE OTP screen
                    if (handleConnectDeviceIfPresent(onLog)) {
                        continue
                    }

                    // If still on QR/Key screen, tap "Enter code" button
                    if (waitForElement(listOf("Copy key", "Copy and enter 6-digit code", "Scan this QR code"), 90L) != null) {
                        runCatching { clickElement(listOf("Enter code", "Next", "Continue", "button[type=\"submit\"]"), 1400L) }
                        waitTick(220L)
                        continue
                    }

                    if (waitForElement(listOf("Check the code", "Invalid code", "didn't match", "doesn't match", "incorrect"), 90L) != null) {
                        lastSubmittedTotp = ""
                        waitTick(150L)
                    }

                    if (waitForElement(listOf("input[type=\"password\"]"), 90L) != null && fillPasswordFieldIfVisible()) {
                        runCatching { clickElement(listOf("Continue", "Next", "Submit", "button[type=\"submit\"]"), 1200L) }
                        waitTick(200L)
                        continue
                    }

                    val isGetYourCodeScreen = waitForElement(
                        listOf("Get your code from your authentication app", "Enter the 6-digit code generated by your authentication app"),
                        95L
                    ) != null
                    val hasCodeInput = !isConnectDeviceScreen() &&
                        (isGetYourCodeScreen || waitForElement(codeInputSelectors, 95L) != null)

                    if (!hasCodeInput) {
                        val curUrl = getWebViewUrl()
                        if (submittedOnce &&
                            (curUrl.contains("password_and_security", ignoreCase = true) || curUrl.contains("two_factor", ignoreCase = true)) &&
                            waitForElement(listOf("Login and security", "Contact info", "Two-factor authentication", "Authentication app", "Text message"), 95L) != null &&
                            waitForElement(listOf("Get your code", "Connect device", "Copy key"), 90L) == null
                        ) {
                            ctx.twoFactorEnabled = true
                            onLog("Authentication app 2FA verified and active (Key: $secret).", false)
                            return
                        }
                        runCatching { clickElement(listOf("Enter code", "Next", "Continue", "Done", "Finish", "button[type=\"submit\"]"), 1000L) }
                        waitTick(180L)
                        continue
                    }

                    val remSec = TotpGenerator.secondsRemainingInWindow()
                    if (remSec <= 3L) {
                        val waitMs = (remSec + 1L) * 1000L
                        onLog("Waiting ${remSec + 1}s for fresh 2FA TOTP window...", false)
                        waitTick(waitMs)
                    }
                    val totp = TotpGenerator.generateTotp(secret)
                    val submitBtnTargets = listOf("Next", "Continue", "Confirm", "Verify", "Submit", "Done", "button[type=\"submit\"]")
                    if (totp != lastSubmittedTotp) {
                        fillOtpCode(totp)
                        lastSubmittedTotp = totp
                        submittedOnce = true
                        onLog("Entered 2FA TOTP code: $totp", false)
                        val verifyClick = runCatching { clickElement(submitBtnTargets, 1500L) }.getOrNull()
                        waitTick(280L)
                        if (verifyClick != null && waitForElement(doneTargets, 120L) == null && waitForElement(codeInputSelectors, 100L) != null) {
                            val cx = verifyClick.optDouble("cx", -1.0)
                            val cy = verifyClick.optDouble("cy", -1.0)
                            val iw = verifyClick.optDouble("iw", 0.0)
                            val ih = verifyClick.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                                waitTick(250L)
                            }
                        }
                    } else {
                        val verifyClick = runCatching { clickElement(submitBtnTargets, 900L) }.getOrNull()
                        waitTick(200L)
                        if (verifyClick != null && waitForElement(doneTargets, 120L) == null && waitForElement(codeInputSelectors, 100L) != null) {
                            val cx = verifyClick.optDouble("cx", -1.0)
                            val cy = verifyClick.optDouble("cy", -1.0)
                            val iw = verifyClick.optDouble("iw", 0.0)
                            val ih = verifyClick.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                            }
                        }
                    }
                }
                throw IllegalStateException("Timed out waiting for Authentication app 2FA confirmation")
            }

            else -> Unit
        }
    }

    private suspend fun runEmailDeleteAndSaveStep(
        step: AutomationStep,
        ctx: CycleContext,
        onLog: (String, Boolean) -> Unit,
        onAccountCompleted: suspend (SavedAccountRecord) -> Unit
    ) {
        when (step) {
            AutomationStep.CLICK_EMAIL_CONTACT -> {
                if (ctx.email.isBlank()) return
                if (ctx.phone2fa.isBlank()) {
                    onLog("Safety guard: ensuring phone number is added before deleting email...", false)
                    runContactMobileStep(AutomationStep.OPEN_CONTACT_POINTS, ctx, onLog)
                    runContactMobileStep(AutomationStep.CLICK_ADD_CONTACT, ctx, onLog)
                    runContactMobileStep(AutomationStep.CLICK_ADD_MOBILE, ctx, onLog)
                    runContactMobileStep(AutomationStep.FILL_PHONE_CONTACT, ctx, onLog)
                }
                val url = getWebViewUrl()
                if (!url.contains("contact_points", ignoreCase = true) ||
                    waitForElement(listOf(ctx.email, ctx.email.lowercase()), 220L) == null
                ) {
                    navigateAndWait("https://accountscenter.meta.com/personal_info/contact_points", 240L)
                }
                val emailTargets = listOf(ctx.email, ctx.email.lowercase(), "${ctx.email.substringBefore("@")}@", "@")
                val deleteTargets = listOf("Delete email", "Delete email address", "Remove email", "Remove email address")
                val deadline = System.currentTimeMillis() + POLL_ELEMENT_MS
                var tapTries = 0
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (waitForElement(deleteTargets, 95L) != null) return
                    val matched = waitForElement(emailTargets, 140L)
                    if (matched != null) {
                        val res = runCatching { clickElement(listOf(matched), 1400L) }.getOrNull()
                        waitTick(220L)
                        if (waitForElement(deleteTargets, 320L) != null) return
                        if (res != null) {
                            val cx = res.optDouble("cx", -1.0)
                            val cy = res.optDouble("cy", -1.0)
                            val iw = res.optDouble("iw", 0.0)
                            val ih = res.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                            }
                        }
                        waitTick(180L)
                        if (waitForElement(deleteTargets, 700L) != null) return
                    } else {
                        waitTick(110L)
                    }
                }
                throw IllegalStateException("Email entry not found on Contact info")
            }

            AutomationStep.CLICK_DELETE_EMAIL_OPTION -> {
                if (ctx.email.isBlank()) return
                val deleteTargets = listOf("Delete email", "Delete email address", "Remove email", "Remove email address")
                val confirmModalTargets = listOf("Delete email address?", "You'll no longer be able to use this email", "input[type=\"password\"]")
                val deadline = System.currentTimeMillis() + POLL_ELEMENT_MS
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (waitForElement(confirmModalTargets, 95L) != null) return
                    val matched = waitForElement(deleteTargets, 140L)
                    if (matched != null) {
                        val res = runCatching { clickElement(listOf(matched), 1400L) }.getOrNull()
                        waitTick(220L)
                        if (waitForElement(confirmModalTargets, 320L) != null) return
                        if (res != null) {
                            val cx = res.optDouble("cx", -1.0)
                            val cy = res.optDouble("cy", -1.0)
                            val iw = res.optDouble("iw", 0.0)
                            val ih = res.optDouble("ih", 0.0)
                            if (cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                                tapWebViewAtCssPoint(cx, cy, iw, ih)
                            }
                        }
                        waitTick(180L)
                        if (waitForElement(confirmModalTargets, 700L) != null) return
                    } else {
                        waitTick(110L)
                    }
                }
                throw IllegalStateException("Delete email option not found")
            }

            AutomationStep.CONFIRM_DELETE_EMAIL -> {
                if (ctx.email.isBlank()) return
                val pageUnavailableTargets = listOf(
                    "This page isn't available",
                    "isn't available at the moment",
                    "try reloading this page",
                    "Reload page",
                    "Page isn't available"
                )
                val deadline = System.currentTimeMillis() + 35_000L
                var jsClickCount = 0
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (waitForElement(listOf("Email address deleted", "Email deleted", "Your email address has been deleted"), 180L) != null) {
                        ctx.emailDeleted = true
                        onLog("Deleted email from Meta account.", false)
                        return
                    }
                    if (waitForElement(pageUnavailableTargets, 160L) != null) {
                        ctx.emailDeleted = true
                        onLog("Email deleted (Meta showed Reload page); saving account & clearing session...", false)
                        return
                    }
                    val curUrl = getWebViewUrl()
                    if (curUrl.contains("contact_points", ignoreCase = true) &&
                        waitForElement(listOf("Add new contact", "Add a new contact"), 160L) != null &&
                        waitForElement(listOf(ctx.email, ctx.email.lowercase()), 160L) == null
                    ) {
                        ctx.emailDeleted = true
                        onLog("Deleted email from Meta account.", false)
                        return
                    }
                    if (jsClickCount > 0 &&
                        !curUrl.contains("contact_points", ignoreCase = true) &&
                        waitForElement(listOf("Enter your password", "Enter password instead", "Log in", "Authentication app"), 180L) != null
                    ) {
                        ctx.emailDeleted = true
                        onLog("Email deleted; Meta prompted re-authentication.", false)
                        return
                    }
                    if (waitForElement(listOf("input[type=\"password\"]", "re-enter your password"), 180L) != null) {
                        fillPasswordFieldIfVisible()
                        runCatching { clickElement(listOf("Continue", "Next", "Submit", "button[type=\"submit\"]"), 1800L) }
                        waitTick(450L)
                        continue
                    }
                    val deleteInfo = evalJsJson(
                        """
                        (function() {
                          var queryDeep = function(sel) {
                            var out = [];
                            var visit = function(root) {
                              if (!root || typeof root.querySelectorAll !== 'function') return;
                              try { out.push.apply(out, Array.from(root.querySelectorAll(sel))); } catch(e) {}
                              var all = root.querySelectorAll('*');
                              for (var i = 0; i < all.length; i++) {
                                if (all[i] && all[i].shadowRoot) visit(all[i].shadowRoot);
                                if (all[i] && all[i].tagName === 'IFRAME') {
                                  try { if (all[i].contentDocument) visit(all[i].contentDocument); } catch(e) {}
                                }
                              }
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
                            return r.width >= 20 && r.height >= 16;
                          };
                          var isEnabled = function(n) {
                            return !n.disabled && n.getAttribute('aria-disabled') !== 'true' && !(n.closest && n.closest('[aria-disabled="true"]'));
                          };
                          var getLabel = function(n) {
                            return (n.innerText || n.textContent || n.value || n.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim().toLowerCase();
                          };
                          var isOnTop = function(n) {
                            var r = n.getBoundingClientRect();
                            var cx = r.left + r.width / 2;
                            var cy = r.top + r.height / 2;
                            if (cx <= 0 || cy <= 0 || cx >= window.innerWidth || cy >= window.innerHeight) return false;
                            var doc = n.ownerDocument || document;
                            var topEl = doc.elementFromPoint(cx, cy);
                            if (!topEl) return true;
                            return n === topEl || n.contains(topEl) || topEl.contains(n);
                          };

                          var primaryBtns = queryDeep('button, [role="button"], input[type="submit"], input[type="button"], a[role="button"], [tabindex="0"]')
                            .filter(function(b) { return isVisible(b) && isEnabled(b); });

                          var targets = ['delete', 'delete email', 'delete email address', 'remove', 'confirm'];
                          var hit = null;

                          for (var i = 0; i < targets.length && !hit; i++) {
                            var topExact = primaryBtns.filter(function(b) { return getLabel(b) === targets[i] && isOnTop(b); });
                            if (topExact.length > 0) { hit = topExact[topExact.length - 1]; break; }
                          }
                          if (!hit) {
                            var textHits = queryDeep('span, div, p, a, button').filter(function(n) {
                              return isVisible(n) && getLabel(n) === 'delete';
                            });
                            for (var j = textHits.length - 1; j >= 0 && !hit; j--) {
                              var t = textHits[j];
                              var cand = (t.closest && t.closest('button, [role="button"], a, [tabindex="0"], input[type="submit"]')) || t;
                              if (cand && isVisible(cand) && isEnabled(cand)) {
                                if (cand.scrollIntoView) cand.scrollIntoView({ block: 'center', behavior: 'auto' });
                                if (isOnTop(cand)) hit = cand;
                              }
                            }
                          }
                          if (!hit) {
                            var fuzzy = primaryBtns.filter(function(b) {
                              var l = getLabel(b);
                              return (l.includes('delete') || l.includes('remove')) && !l.includes('cancel') && !l.includes('?') && isOnTop(b);
                            });
                            if (fuzzy.length > 0) hit = fuzzy[fuzzy.length - 1];
                          }
                          if (!hit) return JSON.stringify({ ok: false });

                          if (hit.scrollIntoView) hit.scrollIntoView({ block: 'center', behavior: 'auto' });
                          hit.focus();
                          var r = hit.getBoundingClientRect();
                          var vv = window.visualViewport;
                          var ox = vv ? (vv.offsetLeft || 0) : 0;
                          var oy = vv ? (vv.offsetTop || 0) : 0;
                          var iw = (vv && vv.width > 0) ? vv.width : window.innerWidth;
                          var ih = (vv && vv.height > 0) ? vv.height : window.innerHeight;
                          var cx = r.left + r.width / 2;
                          var cy = r.top + r.height / 2;
                          var opts = { bubbles: true, cancelable: true, composed: true, view: window, clientX: cx, clientY: cy, button: 0 };
                          try { hit.dispatchEvent(new PointerEvent('pointerdown', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
                          hit.dispatchEvent(new MouseEvent('mousedown', opts));
                          try { hit.dispatchEvent(new PointerEvent('pointerup', Object.assign({ pointerId: 1, pointerType: 'touch', isPrimary: true }, opts))); } catch(e) {}
                          hit.dispatchEvent(new MouseEvent('mouseup', opts));
                          hit.click();
                          return JSON.stringify({
                            ok: true,
                            label: getLabel(hit),
                            cx: cx - ox,
                            cy: cy - oy,
                            iw: iw,
                            ih: ih
                          });
                        })();
                        """.trimIndent()
                    )
                    if (deleteInfo?.optBoolean("ok") == true) {
                        jsClickCount++
                        val cx = deleteInfo.optDouble("cx", -1.0)
                        val cy = deleteInfo.optDouble("cy", -1.0)
                        val iw = deleteInfo.optDouble("iw", 0.0)
                        val ih = deleteInfo.optDouble("ih", 0.0)
                        if (jsClickCount >= 2 && cx > 0 && cy > 0 && iw > 0 && ih > 0) {
                            onLog("Tapping Delete button natively...", false)
                            tapWebViewAtCssPoint(cx, cy, iw, ih)
                        }
                        waitTick(550L)
                        continue
                    }
                    val closeBtn = waitForElement(listOf("Close", "Done"), 160L)
                    if (closeBtn != null) {
                        runCatching { clickElement(listOf(closeBtn), 1200L) }
                        waitTick(300L)
                        continue
                    }
                    delay(200L)
                }
                throw IllegalStateException("Timed out confirming email deletion")
            }

            AutomationStep.RELOGIN_AFTER_DELETE -> {
                if (ctx.email.isBlank() && !ctx.emailDeleted) return
                val pageUnavailableTargets = listOf(
                    "This page isn't available",
                    "isn't available at the moment",
                    "try reloading this page",
                    "Reload page",
                    "Page isn't available",
                    "Email address deleted",
                    "Email deleted"
                )
                if (ctx.emailDeleted && waitForElement(pageUnavailableTargets, 220L) != null) {
                    ctx.email = ""
                    return
                }
                val startMs = System.currentTimeMillis()
                val deadline = startMs + 30_000L
                while (System.currentTimeMillis() < deadline) {
                    checkNotStopped()
                    if (ctx.emailDeleted && waitForElement(pageUnavailableTargets, 140L) != null) {
                        ctx.email = ""
                        return
                    }
                    val url = getWebViewUrl()
                    if (url.contains("accountscenter.meta.com/home", ignoreCase = true)) {
                        ctx.email = ""
                        return
                    }
                    if (waitForElement(listOf("Enter your password", "input[type=\"password\"]"), 180L) != null) {
                        fillPasswordFieldIfVisible()
                        runCatching { clickElement(listOf("Log in", "Login", "Continue", "button[type=\"submit\"]"), 1600L) }
                        waitTick(500L)
                        continue
                    }
                    if (waitForElement(listOf("Enter password instead"), 180L) != null) {
                        runCatching { clickElement(listOf("Enter password instead"), 1500L) }
                        waitTick(250L)
                        continue
                    }
                    if (ctx.twoFactorKey.isNotBlank() &&
                        waitForElement(listOf("Authentication app", "Enter the 6-digit code", "Enter code", "input[autocomplete=\"one-time-code\"]"), 160L) != null
                    ) {
                        val rem = TotpGenerator.secondsRemainingInWindow()
                        if (rem <= 3L) waitTick((rem + 1L) * 1000L)
                        val totp = TotpGenerator.generateTotp(ctx.twoFactorKey)
                        fillOtpCode(totp)
                        runCatching { clickElement(listOf("Continue", "Confirm", "Verify", "Log in", "Next", "button[type=\"submit\"]"), 1500L) }
                        waitTick(500L)
                        continue
                    }
                    if (System.currentTimeMillis() - startMs > 2200L &&
                        url.contains("accountscenter.meta.com", ignoreCase = true) &&
                        waitForElement(listOf("Add new contact", "Contact information", "Accounts Center"), 150L) != null
                    ) {
                        ctx.email = ""
                        return
                    }
                    delay(200L)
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
                    twoFactorKey = ctx.twoFactorKey,
                    country = ctx.country.code,
                    dob = "${ctx.dobMonth.toString().padStart(2, '0')}/${ctx.dobDay.toString().padStart(2, '0')}/${ctx.dobYear}",
                    createdAtIso = isoFmt.format(Date())
                )
                onAccountCompleted(record)
                onLog("Saved account: ${record.phone} (${record.username})", false)
            }

            AutomationStep.CLEAR_AND_NEXT -> {
                wipeSessionAndCookies(loadStandbyAfterWipe = false) { m -> onLog(m, false) }
                rotateDeviceAndRebuildWebView(onLog)
                cycleAlreadyWiped = true
                val cooldown = Random.nextLong(350L, 650L)
                onLog("Cycle finished. Cooling down ${cooldown}ms before next run...", false)
                waitTick(cooldown)
            }

            else -> Unit
        }
    }
}
