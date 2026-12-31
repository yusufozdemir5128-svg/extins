package com.example.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.extension.ChromeApiShim
import com.example.extension.CrxExtractor
import com.example.extension.ExtensionAssetServer
import com.example.extension.ExtensionRuntime
import org.json.JSONObject

/**
 * Manages persistent Android WebView instances per browser tab so switching tabs or opening
 * the Extensions manager never reloads or loses page state.
 *
 * Key responsibilities:
 * - Applies true document-start Desktop Chrome spoofing on Chrome Web Store (via WebViewCompat.addDocumentStartJavaScript)
 * - Hooks both the Web Store's own "Chrome'a Ekle" button AND DownloadListener for CRX downloads
 * - Serves extension virtual origin assets (https://extId.nova-ext.local) seamlessly
 * - Injects matching enabled extension content scripts & CSS at document_start and document_end
 */
class BrowserWebViewPool(
    private val context: Context,
    private val extensionRuntime: ExtensionRuntime,
    private val onTabStateUpdate: (tabId: String, updater: (BrowserTab) -> BrowserTab) -> Unit,
    private val onPageFinishedHistory: (url: String, title: String) -> Unit,
    private val onOpenNewTabWithUrl: (url: String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val webViews = mutableMapOf<String, WebView>()
    private val mobileUserAgents = mutableMapOf<String, String>()
    private val docStartScriptRegistered = mutableSetOf<String>()

    fun getOrCreate(tab: BrowserTab): WebView {
        webViews[tab.id]?.let { existing ->
            (existing.parent as? ViewGroup)?.removeView(existing)
            return existing
        }
        val created = createConfiguredWebView(tab)
        webViews[tab.id] = created
        if (!tab.isHome) {
            applyUserAgentForUrl(created, tab.id, tab.url, tab.isDesktopMode)
            created.loadUrl(tab.url)
        }
        return created
    }

    fun getExisting(tabId: String): WebView? = webViews[tabId]

    fun loadUrl(tab: BrowserTab, targetUrl: String) {
        val wv = getOrCreate(tab)
        if (targetUrl == NOVA_HOME_URL) {
            wv.stopLoading()
            return
        }
        applyUserAgentForUrl(wv, tab.id, targetUrl, tab.isDesktopMode)
        wv.loadUrl(targetUrl)
    }

    fun applyDesktopMode(tab: BrowserTab) {
        val wv = webViews[tab.id] ?: return
        applyUserAgentForUrl(wv, tab.id, wv.url ?: tab.url, tab.isDesktopMode)
        wv.reload()
    }

    fun notifyWebStoreState(extId: String, state: String, message: String) {
        val idJson = JSONObject.quote(extId)
        val stateJson = JSONObject.quote(state)
        val msgJson = JSONObject.quote(message)
        val js = "window.__novaOnExtensionInstallState && window.__novaOnExtensionInstallState($idJson, $stateJson, $msgJson);"
        mainHandler.post {
            webViews.values.forEach { wv ->
                val u = runCatching { wv.url.orEmpty() }.getOrDefault("")
                if (isChromeWebStoreUrl(u)) {
                    runCatching { wv.evaluateJavascript(js, null) }
                }
            }
        }
    }

    fun broadcastJs(script: String) {
        mainHandler.post {
            webViews.values.forEach { wv ->
                runCatching { wv.evaluateJavascript(script, null) }
            }
        }
    }

    fun removeTab(tabId: String) {
        docStartScriptRegistered.remove(tabId)
        mobileUserAgents.remove(tabId)
        webViews.remove(tabId)?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.stopLoading()
            wv.destroy()
        }
    }

    fun clearBrowsingData() {
        webViews.values.forEach { wv ->
            wv.clearCache(true)
            wv.clearFormData()
            wv.clearHistory()
        }
        CookieManager.getInstance().removeAllCookies(null)
    }

    fun destroyAll() {
        webViews.values.forEach { wv ->
            runCatching {
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            }
        }
        webViews.clear()
        docStartScriptRegistered.clear()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(tab: BrowserTab): WebView {
        val wv = WebView(context)
        wv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        wv.isFocusable = true
        wv.isFocusableInTouchMode = true

        val settings = wv.settings
        mobileUserAgents[tab.id] = settings.userAgentString
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mediaPlaybackRequiresUserGesture = false
        settings.allowFileAccess = false
        settings.allowContentAccess = true

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)

        // Attach Chrome Web Store button bridge + universal extension API bridge
        wv.addJavascriptInterface(extensionRuntime.createStoreBridge(), "NovaStoreBridge")
        wv.addJavascriptInterface(extensionRuntime.createExtensionBridge(), "NovaExtBridge")

        // Register true document-start script for Chrome Web Store spoofing if supported by WebView
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            !docStartScriptRegistered.contains(tab.id)
        ) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(
                    wv,
                    ChromeApiShim.buildWebStoreSpoofAndBridgeScript(extensionRuntime.getInstalledIdsJson()),
                    setOf("https://chromewebstore.google.com", "https://chrome.google.com")
                )
                docStartScriptRegistered.add(tab.id)
            }
        }

        // Catch any direct .crx downloads emitted by Chrome Web Store or Google update servers
        wv.setDownloadListener(DownloadListener { url, _, _, mimeType, _ ->
            val currentUrl = wv.url.orEmpty()
            val isCrx = url.contains(".crx", ignoreCase = true) ||
                url.contains("clients2.google.com/service/update2/crx", ignoreCase = true) ||
                mimeType == "application/x-chrome-extension"
            if (isCrx) {
                val extId = CrxExtractor.extractExtensionIdFromUrl(currentUrl)
                    ?: Regex("id%3D([a-p]{32})|id=([a-p]{32})").find(url)?.let { m ->
                        m.groupValues[1].ifBlank { m.groupValues[2] }
                    }
                if (!extId.isNullOrBlank()) {
                    extensionRuntime.installFromWebStore(
                        extensionId = extId,
                        titleHint = wv.title.orEmpty().substringBefore(" - "),
                        explicitCrxUrl = url
                    )
                }
            }
        })

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                onTabStateUpdate(tab.id) {
                    it.copy(
                        progress = newProgress,
                        isLoading = newProgress in 1..99
                    )
                }
            }

            override fun onReceivedTitle(view: WebView?, title: String?) {
                if (!title.isNullOrBlank()) {
                    onTabStateUpdate(tab.id) { it.copy(title = title) }
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val hitTest = view?.hitTestResult
                val extraUrl = hitTest?.extra
                if (!extraUrl.isNullOrBlank() && extraUrl.startsWith("http")) {
                    onOpenNewTabWithUrl(extraUrl)
                    return true
                }
                return false
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                // Serve extension virtual HTTPS origins & chrome-extension:// URLs directly from disk
                val extReq = ExtensionAssetServer.parseVirtualExtensionRequest(uri)
                if (extReq != null) {
                    val ext = extensionRuntime.getExtensionById(extReq.first) ?: return null
                    val shim = if (extReq.second.endsWith(".html", ignoreCase = true)) {
                        extensionRuntime.buildShimScriptForExtension(ext, "options")
                    } else null
                    return ExtensionAssetServer.serveAsset(ext, extReq.second, shim)
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase().orEmpty()
                val urlStr = uri.toString()

                // Intercept Google CRX update URLs directly if navigated
                if (urlStr.contains("clients2.google.com/service/update2/crx")) {
                    val extId = Regex("id%3D([a-p]{32})|id=([a-p]{32})").find(urlStr)?.let { m ->
                        m.groupValues[1].ifBlank { m.groupValues[2] }
                    }
                    if (!extId.isNullOrBlank()) {
                        extensionRuntime.installFromWebStore(extId, view?.title.orEmpty(), urlStr)
                        return true
                    }
                }

                // Keep Chrome Web Store inside this WebView (never bounce to Play Store/external app!)
                if (isChromeWebStoreUrl(urlStr) && view != null) {
                    applyUserAgentForUrl(view, tab.id, urlStr, true)
                    return false
                }

                // Stay inside WebView for http/https/virtual extension URLs
                if (scheme == "http" || scheme == "https" || scheme == "chrome-extension") {
                    if (view != null) {
                        applyUserAgentForUrl(view, tab.id, urlStr, false)
                    }
                    return false
                }

                // Block unwanted Play Store / intent redirects from Web Store banners
                if (scheme == "intent" || scheme == "market") {
                    return true
                }
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val u = url.orEmpty()
                val isStore = isChromeWebStoreUrl(u)
                onTabStateUpdate(tab.id) {
                    it.copy(
                        url = u.ifBlank { it.url },
                        isLoading = true,
                        progress = 10,
                        canGoBack = view?.canGoBack() ?: false,
                        canGoForward = view?.canGoForward() ?: false,
                        isWebStoreSpoofActive = isStore
                    )
                }
                if (view != null) {
                    if (isStore) {
                        // Also evaluate spoof/bridge at onPageStarted for WebViews without DOCUMENT_START_SCRIPT
                        view.evaluateJavascript(
                            ChromeApiShim.buildWebStoreSpoofAndBridgeScript(
                                extensionRuntime.getInstalledIdsJson()
                            ),
                            null
                        )
                    } else {
                        extensionRuntime.injectContentScriptsForUrl(view, u, "document_start")
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val u = url.orEmpty()
                val t = view?.title.orEmpty().ifBlank { u }
                val isStore = isChromeWebStoreUrl(u)
                onTabStateUpdate(tab.id) {
                    it.copy(
                        url = u.ifBlank { it.url },
                        title = t,
                        isLoading = false,
                        progress = 100,
                        canGoBack = view?.canGoBack() ?: false,
                        canGoForward = view?.canGoForward() ?: false,
                        isWebStoreSpoofActive = isStore
                    )
                }
                if (view != null) {
                    if (isStore) {
                        // Re-apply to guarantee Chrome Web Store button is enabled & bound after SPA hydration
                        view.evaluateJavascript(
                            ChromeApiShim.buildWebStoreSpoofAndBridgeScript(
                                extensionRuntime.getInstalledIdsJson()
                            ),
                            null
                        )
                    } else {
                        extensionRuntime.injectContentScriptsForUrl(view, u, "document_end")
                    }
                }
                if (u.startsWith("http://") || u.startsWith("https://")) {
                    onPageFinishedHistory(u, t)
                }
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                val u = url.orEmpty()
                if (u.startsWith("http://") || u.startsWith("https://")) {
                    val isStore = isChromeWebStoreUrl(u)
                    onTabStateUpdate(tab.id) {
                        it.copy(
                            url = u,
                            canGoBack = view?.canGoBack() ?: false,
                            canGoForward = view?.canGoForward() ?: false,
                            isWebStoreSpoofActive = isStore
                        )
                    }
                }
            }
        }

        return wv
    }

    private fun applyUserAgentForUrl(
        wv: WebView,
        tabId: String,
        url: String,
        forceDesktop: Boolean
    ) {
        val shouldDesktop = forceDesktop || isChromeWebStoreUrl(url)
        val desired = if (shouldDesktop) {
            CrxExtractor.DESKTOP_CHROME_UA
        } else {
            mobileUserAgents[tabId] ?: wv.settings.userAgentString
        }
        if (wv.settings.userAgentString != desired) {
            wv.settings.userAgentString = desired
        }
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = true
    }
}
