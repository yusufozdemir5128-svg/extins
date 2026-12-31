package com.example.extension

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.example.data.BrowserRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

interface ExtensionBrowserCallbacks {
    fun getTabsJson(): String
    fun createTab(url: String)
    fun navigateActiveTab(url: String)
    fun reloadActiveTab()
    fun openOptionsPage(extensionId: String)
    fun openExtensionsManager()
    fun showToast(title: String, message: String)
    fun evaluateOnActiveTab(script: String)
    fun broadcastToWebViews(script: String)
    fun notifyWebStoreInstallState(extensionId: String, state: String, message: String)
}

/**
 * Central Chrome Extension runtime for Android:
 * - Downloads and unpacks real CRX packages from Chrome Web Store button clicks
 * - Maintains in-memory caches for manifest/storage/locales for synchronous JS bridge reads
 * - Injects content scripts & CSS onto matching websites respecting SiteAccessMode
 * - Proxies cross-origin fetch() calls for extension popups & background workers via OkHttp
 * - Coordinates message passing between Popup <-> Background <-> Active Tab Content Scripts
 */
class ExtensionRuntime(
    private val context: Context,
    private val repository: BrowserRepository,
    private val callbacks: ExtensionBrowserCallbacks
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val extractor = CrxExtractor()
    private val backgroundHost = ExtensionBackgroundHost(context, this)

    private val extensionsDir: File by lazy {
        File(context.filesDir, "extensions").apply { mkdirs() }
    }

    private val proxyClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    // In-memory fast caches
    private val installedMap = ConcurrentHashMap<String, InstalledExtension>()
    private val manifestCache = ConcurrentHashMap<String, String>()
    private val localeCache = ConcurrentHashMap<String, String>()
    private val localStorageCache = ConcurrentHashMap<String, String>()
    private val syncStorageCache = ConcurrentHashMap<String, String>()
    private val activePopupWebViews = ConcurrentHashMap<String, WebView>()

    private var activeInstallJob: Job? = null
    private var activeInstallExtId: String? = null

    private val _installStatus = MutableStateFlow<InstallStatus>(InstallStatus.Idle)
    val installStatus: StateFlow<InstallStatus> = _installStatus.asStateFlow()

    private val _badgeStates = MutableStateFlow<Map<String, ExtensionBadgeState>>(emptyMap())
    val badgeStates: StateFlow<Map<String, ExtensionBadgeState>> = _badgeStates.asStateFlow()

    init {
        scope.launch {
            repository.extensions.collect { entities ->
                val list = entities.map { it.toDomain() }
                installedMap.clear()
                list.forEach { ext ->
                    installedMap[ext.id] = ext
                    preloadCachesAsync(ext)
                }
                mainHandler.post {
                    backgroundHost.syncExtensions(list)
                }
            }
        }
    }

    fun getInstalledExtensionsSnapshot(): List<InstalledExtension> =
        installedMap.values.sortedByDescending { it.installedAt }

    fun getExtensionById(id: String): InstalledExtension? = installedMap[id]

    fun getInstalledIdsJson(): String = JSONArray(installedMap.keys.toList()).toString()

    fun dismissInstallBanner() {
        _installStatus.value = InstallStatus.Idle
    }

    fun cancelCurrentInstall() {
        val extId = activeInstallExtId
        activeInstallJob?.cancel()
        activeInstallJob = null
        activeInstallExtId = null
        _installStatus.value = InstallStatus.Idle
        if (!extId.isNullOrBlank()) {
            notifyStoreOnMain(extId, "cancelled", "Chrome'a ekle")
        }
    }

    private fun notifyStoreOnMain(extId: String, state: String, msg: String) {
        mainHandler.post {
            callbacks.notifyWebStoreInstallState(extId, state, msg)
        }
    }

    private fun toastOnMain(title: String, msg: String) {
        mainHandler.post {
            callbacks.showToast(title, msg)
        }
    }

    fun registerPopupWebView(extId: String, webView: WebView?) {
        if (webView == null) activePopupWebViews.remove(extId)
        else activePopupWebViews[extId] = webView
    }

    /**
     * Triggered exclusively by the Chrome Web Store's own "Chrome'a Ekle" / "Add to Chrome" button
     * or by a direct .crx download link on Google servers.
     */
    fun installFromWebStore(extensionId: String, titleHint: String, explicitCrxUrl: String? = null) {
        val cleanId = extensionId.trim().lowercase()
        val displayTitle = titleHint.ifBlank { "Chrome Eklentisi" }

        if (!CrxExtractor.isValidExtensionId(cleanId)) {
            _installStatus.value = InstallStatus.Failed(
                extensionId = cleanId,
                title = displayTitle,
                reason = "Geçerli bir eklenti kimliği bulunamadı."
            )
            notifyStoreOnMain(cleanId, "failed", "Chrome'a ekle")
            return
        }

        // Prevent duplicate concurrent installs for the same ID
        if (activeInstallJob?.isActive == true && activeInstallExtId == cleanId) return

        // Cancel any previous hung download before starting the new one
        activeInstallJob?.cancel()
        activeInstallExtId = cleanId

        _installStatus.value = InstallStatus.Downloading(cleanId, displayTitle, -1, 0L)
        notifyStoreOnMain(cleanId, "downloading", "İndiriliyor...")

        activeInstallJob = scope.launch {
            try {
                val targetDir = File(extensionsDir, cleanId)
                val result = extractor.downloadAndUnpack(
                    extensionId = cleanId,
                    targetDir = targetDir,
                    explicitCrxUrl = explicitCrxUrl,
                    onProgress = { pct, bytes ->
                        _installStatus.value = InstallStatus.Downloading(cleanId, displayTitle, pct, bytes)
                    },
                    onExtracting = {
                        _installStatus.value = InstallStatus.Extracting(cleanId, displayTitle)
                    }
                )

                result.fold(
                    onSuccess = { unpackedDir ->
                        runCatching {
                            val entity = ManifestParser.parseToEntity(cleanId, unpackedDir, displayTitle)
                            repository.saveExtension(entity)
                            val domain = entity.toDomain()
                            installedMap[cleanId] = domain
                            preloadCachesAsync(domain)
                            _installStatus.value = InstallStatus.Installed(domain)
                            notifyStoreOnMain(cleanId, "installed", "Kuruldu")
                            toastOnMain("Eklenti Kuruldu", "${domain.name} kullanıma hazır.")
                        }.onFailure { err ->
                            unpackedDir.deleteRecursively()
                            _installStatus.value = InstallStatus.Failed(
                                extensionId = cleanId,
                                title = displayTitle,
                                reason = err.message ?: "manifest.json çözümlenemedi."
                            )
                            notifyStoreOnMain(cleanId, "failed", "Chrome'a ekle")
                        }
                    },
                    onFailure = { err ->
                        _installStatus.value = InstallStatus.Failed(
                            extensionId = cleanId,
                            title = displayTitle,
                            reason = err.message ?: "Eklenti indirilemedi."
                        )
                        notifyStoreOnMain(cleanId, "failed", "Chrome'a ekle")
                    }
                )
            } catch (_: CancellationException) {
                notifyStoreOnMain(cleanId, "cancelled", "Chrome'a ekle")
            } finally {
                if (activeInstallExtId == cleanId) {
                    activeInstallJob = null
                    activeInstallExtId = null
                }
            }
        }
    }

    fun uninstallExtension(extId: String) {
        scope.launch {
            installedMap.remove(extId)
            manifestCache.remove(extId)
            localeCache.remove(extId)
            localStorageCache.remove(extId)
            syncStorageCache.remove(extId)
            File(extensionsDir, extId).deleteRecursively()
            repository.deleteExtension(extId)
            _badgeStates.update { it - extId }
            notifyStoreOnMain(extId, "removed", "Chrome'a ekle")
        }
    }

    private suspend fun preloadCachesAsync(ext: InstalledExtension) {
        preloadStaticCaches(ext)
        if (!localStorageCache.containsKey(ext.id)) {
            localStorageCache[ext.id] = repository.getStorageJson(ext.id, "local")
        }
        if (!syncStorageCache.containsKey(ext.id)) {
            syncStorageCache[ext.id] = repository.getStorageJson(ext.id, "sync")
        }
    }

    private fun preloadCaches(ext: InstalledExtension) {
        preloadStaticCaches(ext)
        if (!localStorageCache.containsKey(ext.id)) {
            localStorageCache[ext.id] = "{}"
            scope.launch {
                localStorageCache[ext.id] = repository.getStorageJson(ext.id, "local")
            }
        }
        if (!syncStorageCache.containsKey(ext.id)) {
            syncStorageCache[ext.id] = "{}"
            scope.launch {
                syncStorageCache[ext.id] = repository.getStorageJson(ext.id, "sync")
            }
        }
    }

    private fun preloadStaticCaches(ext: InstalledExtension) {
        if (!manifestCache.containsKey(ext.id)) {
            val mf = File(ext.installDir, "manifest.json")
            manifestCache[ext.id] = if (mf.exists()) {
                runCatching { mf.readText(Charsets.UTF_8) }.getOrDefault("{}")
            } else "{}"
        }
        if (!localeCache.containsKey(ext.id)) {
            val defaultLoc = runCatching {
                JSONObject(manifestCache[ext.id] ?: "{}").optString("default_locale", "en")
            }.getOrDefault("en")
            val msgs = ManifestParser.loadBestLocaleMessages(File(ext.installDir), defaultLoc)
            localeCache[ext.id] = JSONObject(msgs as Map<*, *>).toString()
        }
    }

    fun buildShimScriptForExtension(ext: InstalledExtension, contextType: String): String {
        preloadCaches(ext)
        return ChromeApiShim.buildExtensionChromeApiScript(
            extension = ext,
            manifestJson = manifestCache[ext.id] ?: "{}",
            initialLocalStorageJson = localStorageCache[ext.id] ?: "{}",
            initialSyncStorageJson = syncStorageCache[ext.id] ?: "{}",
            localeMessagesJson = localeCache[ext.id] ?: "{}",
            contextType = contextType
        )
    }

    /**
     * Injects all matching enabled extension content scripts & CSS for a given page URL and runAt phase.
     */
    fun injectContentScriptsForUrl(webView: WebView, url: String, phase: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        // Do not inject third-party content scripts directly onto Chrome Web Store UI to keep spoofing clean
        if (url.contains("chromewebstore.google.com") || url.contains("chrome.google.com/webstore")) return

        val enabled = installedMap.values.filter {
            it.isEnabled && it.siteAccessMode == SiteAccessMode.ALL_SITES
        }
        if (enabled.isEmpty()) return

        enabled.forEach { ext ->
            val matchingSpecs = ext.contentScripts.filter { spec ->
                val phaseMatches = when (phase) {
                    "document_start" -> spec.runAt == "document_start"
                    "document_end" -> spec.runAt == "document_end" || spec.runAt == "document_idle"
                    else -> false
                }
                phaseMatches && UrlPatternMatcher.matchesAny(url, spec.matches, spec.excludeMatches)
            }
            if (matchingSpecs.isEmpty()) return@forEach

            val dir = File(ext.installDir)
            val shimScript = buildShimScriptForExtension(ext, "content")

            val payload = StringBuilder()
            payload.append(shimScript).append("\n")

            matchingSpecs.forEachIndexed { specIdx, spec ->
                spec.cssFiles.forEachIndexed { cssIdx, relCss ->
                    val cssFile = File(dir, relCss.trimStart('/'))
                    if (cssFile.exists()) {
                        val rawCss = runCatching { cssFile.readText(Charsets.UTF_8) }.getOrNull()
                        if (!rawCss.isNullOrBlank()) {
                            val rewritten = ExtensionAssetServer.rewriteChromeExtensionUrls(rawCss, ext.id)
                            payload.append(ChromeApiShim.wrapCssInjection(ext.id, rewritten, "${specIdx}_$cssIdx"))
                                .append("\n")
                        }
                    }
                }
                spec.jsFiles.forEach { relJs ->
                    val jsFile = File(dir, relJs.trimStart('/'))
                    if (jsFile.exists()) {
                        val rawJs = runCatching { jsFile.readText(Charsets.UTF_8) }.getOrNull()
                        if (!rawJs.isNullOrBlank()) {
                            val rewritten = ExtensionAssetServer.rewriteChromeExtensionUrls(rawJs, ext.id)
                            payload.append(ChromeApiShim.wrapContentScript(ext.id, rewritten, relJs))
                                .append("\n")
                        }
                    }
                }
            }

            val finalJs = payload.toString()
            webView.post {
                webView.evaluateJavascript(finalJs, null)
            }
        }
    }

    /**
     * Manually runs an extension's matching content scripts on the active tab
     * (useful when siteAccessMode == ACTIVE_TAB_ONLY).
     */
    fun triggerActiveTabInjection(extId: String, currentUrl: String) {
        val ext = installedMap[extId] ?: return
        if (!ext.isEnabled || ext.siteAccessMode == SiteAccessMode.BLOCKED) return
        val dir = File(ext.installDir)
        val shim = buildShimScriptForExtension(ext, "content")
        val sb = StringBuilder(shim).append("\n")

        ext.contentScripts.filter {
            UrlPatternMatcher.matchesAny(currentUrl, it.matches, it.excludeMatches)
        }.forEachIndexed { specIdx, spec ->
            spec.cssFiles.forEachIndexed { cssIdx, rel ->
                val f = File(dir, rel.trimStart('/'))
                if (f.exists()) {
                    sb.append(ChromeApiShim.wrapCssInjection(ext.id, f.readText(Charsets.UTF_8), "act_${specIdx}_$cssIdx")).append("\n")
                }
            }
            spec.jsFiles.forEach { rel ->
                val f = File(dir, rel.trimStart('/'))
                if (f.exists()) {
                    sb.append(ChromeApiShim.wrapContentScript(ext.id, f.readText(Charsets.UTF_8), rel)).append("\n")
                }
            }
        }
        callbacks.evaluateOnActiveTab(sb.toString())
    }

    /**
     * JavascriptInterface exposed as `window.NovaStoreBridge` on Chrome Web Store tabs.
     */
    fun createStoreBridge(): Any = object {
        @JavascriptInterface
        fun installFromWebStore(extensionId: String, title: String, crxUrl: String) {
            this@ExtensionRuntime.installFromWebStore(
                extensionId = extensionId,
                titleHint = title,
                explicitCrxUrl = crxUrl.takeIf { it.isNotBlank() }
            )
        }

        @JavascriptInterface
        fun openExtensionsOrUninstall(extensionId: String, title: String) {
            mainHandler.post {
                callbacks.openExtensionsManager()
            }
        }
    }

    /**
     * JavascriptInterface exposed as `window.NovaExtBridge` inside pages, popups, options, and background workers.
     */
    fun createExtensionBridge(ownerExtId: String? = null): Any = object {
        @JavascriptInterface
        fun saveStorage(extId: String, area: String, json: String) {
            val cleanArea = if (area == "sync") "sync" else "local"
            if (cleanArea == "sync") syncStorageCache[extId] = json else localStorageCache[extId] = json
            scope.launch {
                repository.saveStorageJson(extId, cleanArea, json)
            }
            // Live sync to background & popup & tabs
            backgroundHost.syncStorageToBackground(extId, cleanArea, json)
            val syncJs = "window.__novaExtSyncStorage && window.__novaExtSyncStorage['$extId'] && window.__novaExtSyncStorage['$extId'](${JSONObject.quote(cleanArea)}, ${JSONObject.quote(json)});"
            callbacks.broadcastToWebViews(syncJs)
            activePopupWebViews[extId]?.let { wv -> wv.post { wv.evaluateJavascript(syncJs, null) } }
        }

        @JavascriptInterface
        fun sendRuntimeMessage(extId: String, senderContext: String, payloadJson: String, replyId: String) {
            val senderJson = JSONObject().put("id", extId).put("context", senderContext).toString()
            if (senderContext != "background") {
                backgroundHost.dispatchMessage(extId, payloadJson, senderJson, replyId)
            }
            if (senderContext != "popup") {
                activePopupWebViews[extId]?.let { wv ->
                    val js = "window.__novaExtDispatchMessage && window.__novaExtDispatchMessage['$extId'] && window.__novaExtDispatchMessage['$extId'](${JSONObject.quote(payloadJson)}, ${JSONObject.quote(senderJson)}, ${JSONObject.quote(replyId)});"
                    wv.post { wv.evaluateJavascript(js, null) }
                }
            }
            if (senderContext == "background") {
                val js = "window.__novaExtDispatchMessage && window.__novaExtDispatchMessage['$extId'] && window.__novaExtDispatchMessage['$extId'](${JSONObject.quote(payloadJson)}, ${JSONObject.quote(senderJson)}, ${JSONObject.quote(replyId)});"
                callbacks.evaluateOnActiveTab(js)
            }
        }

        @JavascriptInterface
        fun sendTabMessage(extId: String, tabId: Int, payloadJson: String, replyId: String) {
            val senderJson = JSONObject().put("id", extId).toString()
            val js = "window.__novaExtDispatchMessage && window.__novaExtDispatchMessage['$extId'] && window.__novaExtDispatchMessage['$extId'](${JSONObject.quote(payloadJson)}, ${JSONObject.quote(senderJson)}, ${JSONObject.quote(replyId)});"
            callbacks.evaluateOnActiveTab(js)
        }

        @JavascriptInterface
        fun deliverMessageReply(replyId: String, responseJson: String) {
            val extId = replyId.substringBefore('_')
            backgroundHost.deliverReply(extId, replyId, responseJson)
            val js = "window.__novaExtReceiveReply && window.__novaExtReceiveReply(${JSONObject.quote(replyId)}, ${JSONObject.quote(responseJson)});"
            callbacks.broadcastToWebViews(js)
            activePopupWebViews[extId]?.let { wv -> wv.post { wv.evaluateJavascript(js, null) } }
        }

        @JavascriptInterface
        fun getTabsJson(): String = callbacks.getTabsJson()

        @JavascriptInterface
        fun createTab(url: String) {
            mainHandler.post { callbacks.createTab(url) }
        }

        @JavascriptInterface
        fun navigateActiveTab(url: String) {
            mainHandler.post { callbacks.navigateActiveTab(url) }
        }

        @JavascriptInterface
        fun reloadActiveTab() {
            mainHandler.post { callbacks.reloadActiveTab() }
        }

        @JavascriptInterface
        fun openOptionsPage(extId: String) {
            mainHandler.post { callbacks.openOptionsPage(extId) }
        }

        @JavascriptInterface
        fun executeCodeOnActiveTab(extId: String, code: String) {
            val ext = installedMap[extId] ?: return
            if (!ext.isEnabled || ext.siteAccessMode == SiteAccessMode.BLOCKED) return
            val shim = buildShimScriptForExtension(ext, "content")
            val wrapped = "$shim\n${ChromeApiShim.wrapContentScript(extId, code, "executeScript")}"
            mainHandler.post { callbacks.evaluateOnActiveTab(wrapped) }
        }

        @JavascriptInterface
        fun executeFileOnActiveTab(extId: String, filePath: String) {
            val ext = installedMap[extId] ?: return
            if (!ext.isEnabled || ext.siteAccessMode == SiteAccessMode.BLOCKED) return
            val f = File(ext.installDir, filePath.trimStart('/'))
            if (!f.exists()) return
            val code = runCatching { f.readText(Charsets.UTF_8) }.getOrNull() ?: return
            executeCodeOnActiveTab(extId, code)
        }

        @JavascriptInterface
        fun insertCssOnActiveTab(extId: String, cssCode: String) {
            val ext = installedMap[extId] ?: return
            if (!ext.isEnabled || ext.siteAccessMode == SiteAccessMode.BLOCKED) return
            val js = ChromeApiShim.wrapCssInjection(extId, cssCode, System.currentTimeMillis().toString())
            mainHandler.post { callbacks.evaluateOnActiveTab(js) }
        }

        @JavascriptInterface
        fun insertCssFileOnActiveTab(extId: String, filePath: String) {
            val ext = installedMap[extId] ?: return
            val f = File(ext.installDir, filePath.trimStart('/'))
            if (!f.exists()) return
            val css = runCatching { f.readText(Charsets.UTF_8) }.getOrNull() ?: return
            insertCssOnActiveTab(extId, css)
        }

        @JavascriptInterface
        fun setBadgeText(extId: String, text: String) {
            _badgeStates.update { map ->
                val cur = map[extId] ?: ExtensionBadgeState()
                map + (extId to cur.copy(text = text.take(4)))
            }
        }

        @JavascriptInterface
        fun setBadgeColor(extId: String, hexColor: String) {
            _badgeStates.update { map ->
                val cur = map[extId] ?: ExtensionBadgeState()
                map + (extId to cur.copy(backgroundColorHex = hexColor))
            }
        }

        @JavascriptInterface
        fun setBadgeTitle(extId: String, title: String) {
            _badgeStates.update { map ->
                val cur = map[extId] ?: ExtensionBadgeState()
                map + (extId to cur.copy(title = title))
            }
        }

        @JavascriptInterface
        fun showNotification(title: String, message: String) {
            mainHandler.post { callbacks.showToast(title, message) }
        }

        @JavascriptInterface
        fun getCookies(url: String): String {
            return runCatching { CookieManager.getInstance().getCookie(url).orEmpty() }.getOrDefault("")
        }

        @JavascriptInterface
        fun setCookie(url: String, cookieValue: String) {
            runCatching { CookieManager.getInstance().setCookie(url, cookieValue) }
        }

        /**
         * CORS-bypassing HTTP proxy used by extension popups & background workers
         * so Chrome extensions can seamlessly access external websites & APIs.
         */
        @JavascriptInterface
        fun fetchProxy(url: String, method: String, headersJson: String, bodyStr: String): String {
            return runCatching {
                val reqBuilder = Request.Builder()
                    .url(url)
                    .header("User-Agent", CrxExtractor.DESKTOP_CHROME_UA)

                if (headersJson.isNotBlank() && headersJson != "{}") {
                    runCatching {
                        val hObj = JSONObject(headersJson)
                        val keys = hObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = hObj.optString(k)
                            if (v.isNotBlank()) reqBuilder.header(k, v)
                        }
                    }
                }

                val upperMethod = method.uppercase()
                if (upperMethod == "POST" || upperMethod == "PUT" || upperMethod == "PATCH") {
                    reqBuilder.method(
                        upperMethod,
                        bodyStr.toRequestBody("application/json; charset=utf-8".toMediaTypeOrNull())
                    )
                } else {
                    reqBuilder.method(upperMethod, null)
                }

                proxyClient.newCall(reqBuilder.build()).execute().use { resp ->
                    val respHeaders = JSONObject()
                    resp.headers.names().forEach { name ->
                        respHeaders.put(name, resp.header(name).orEmpty())
                    }
                    JSONObject().apply {
                        put("status", resp.code)
                        put("statusText", resp.message.ifBlank { "OK" })
                        put("body", resp.body?.string().orEmpty())
                        put("headers", respHeaders)
                    }.toString()
                }
            }.getOrElse { err ->
                JSONObject().put("error", err.message ?: "fetch error").toString()
            }
        }
    }

    fun shutdown() {
        backgroundHost.destroyAll()
    }
}
