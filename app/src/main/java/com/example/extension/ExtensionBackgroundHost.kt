package com.example.extension

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Hosts lightweight headless background WebViews for enabled extensions that declare
 * MV3 `background.service_worker` or MV2 `background.scripts` / `background.page`.
 */
class ExtensionBackgroundHost(
    private val context: Context,
    private val runtime: ExtensionRuntime
) {
    private val hosts = ConcurrentHashMap<String, WebView>()

    @SuppressLint("SetJavaScriptEnabled")
    fun syncExtensions(extensions: List<InstalledExtension>) {
        val desiredIds = extensions
            .filter { it.isEnabled && (it.backgroundScripts.isNotEmpty() || !it.backgroundPage.isNullOrBlank()) }
            .map { it.id }
            .toSet()

        // Destroy removed or disabled background workers
        val toRemove = hosts.keys.filter { it !in desiredIds }
        toRemove.forEach { id ->
            hosts.remove(id)?.let { wv ->
                wv.stopLoading()
                wv.destroy()
            }
        }

        // Start newly enabled ones
        extensions.filter { it.id in desiredIds && !hosts.containsKey(it.id) }.forEach { ext ->
            startBackgroundFor(ext)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun startBackgroundFor(ext: InstalledExtension) {
        runCatching {
            val wv = WebView(context.applicationContext)
            val s = wv.settings
            s.javaScriptEnabled = true
            s.domStorageEnabled = true
            s.allowContentAccess = true
            s.allowFileAccess = false
            s.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            s.userAgentString = CrxExtractor.DESKTOP_CHROME_UA

            CookieManager.getInstance().setAcceptCookie(true)
            wv.addJavascriptInterface(runtime.createExtensionBridge(ext.id), "NovaExtBridge")

            wv.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(cm: ConsoleMessage?): Boolean = true
            }

            wv.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    val parsed = ExtensionAssetServer.parseVirtualExtensionRequest(uri)
                    if (parsed != null && parsed.first == ext.id) {
                        val path = parsed.second
                        if (path == "__nova_bg_runner__.html") {
                            val html = buildBackgroundRunnerHtml(ext)
                            return WebResourceResponse(
                                "text/html",
                                "utf-8",
                                200,
                                "OK",
                                mapOf("Access-Control-Allow-Origin" to "*"),
                                ByteArrayInputStream(html.toByteArray(Charsets.UTF_8))
                            )
                        }
                        val shim = runtime.buildShimScriptForExtension(ext, "background")
                        return ExtensionAssetServer.serveAsset(ext, path, shim)
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }

            val startUrl = if (!ext.backgroundPage.isNullOrBlank()) {
                "${ext.virtualOrigin}/${ext.backgroundPage.trimStart('/')}"
            } else {
                "${ext.virtualOrigin}/__nova_bg_runner__.html"
            }

            hosts[ext.id] = wv
            wv.loadUrl(startUrl)
        }
    }

    private fun buildBackgroundRunnerHtml(ext: InstalledExtension): String {
        val shim = runtime.buildShimScriptForExtension(ext, "background")
        val scriptsHtml = ext.backgroundScripts.joinToString("\n") { scriptPath ->
            val clean = scriptPath.trimStart('/')
            val moduleAttr = if (ext.backgroundIsServiceWorker) {
                val manifestFile = File(ext.installDir, "manifest.json")
                val isModule = runCatching {
                    JSONObject(manifestFile.readText(Charsets.UTF_8))
                        .optJSONObject("background")
                        ?.optString("type") == "module"
                }.getOrDefault(false)
                if (isModule) " type=\"module\"" else ""
            } else ""
            "<script$moduleAttr src=\"${ext.virtualOrigin}/$clean\"></script>"
        }
        return """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8">
<script>
$shim
// Provide basic Service Worker global stubs for MV3 background scripts
if (typeof self !== 'undefined') {
  self.clients = self.clients || { matchAll: function() { return Promise.resolve([]); }, claim: function() { return Promise.resolve(); } };
  self.skipWaiting = self.skipWaiting || function() { return Promise.resolve(); };
  self.importScripts = self.importScripts || function() {
    for (var i = 0; i < arguments.length; i++) {
      var xhr = new XMLHttpRequest();
      xhr.open('GET', arguments[i], false);
      xhr.send(null);
      if (xhr.status === 200) eval(xhr.responseText);
    }
  };
}
</script>
</head>
<body>
$scriptsHtml
</body>
</html>
        """.trimIndent()
    }

    fun dispatchMessage(extId: String, payloadJson: String, senderJson: String, replyId: String): Boolean {
        val wv = hosts[extId] ?: return false
        val p = JSONObject.quote(payloadJson)
        val s = JSONObject.quote(senderJson)
        val r = JSONObject.quote(replyId)
        wv.post {
            wv.evaluateJavascript(
                "window.__novaExtDispatchMessage && window.__novaExtDispatchMessage['$extId'] && window.__novaExtDispatchMessage['$extId']($p, $s, $r);",
                null
            )
        }
        return true
    }

    fun deliverReply(extId: String, replyId: String, responseJson: String) {
        val wv = hosts[extId] ?: return
        val r = JSONObject.quote(replyId)
        val resp = JSONObject.quote(responseJson)
        wv.post {
            wv.evaluateJavascript(
                "window.__novaExtReceiveReply && window.__novaExtReceiveReply($r, $resp);",
                null
            )
        }
    }

    fun syncStorageToBackground(extId: String, area: String, json: String) {
        val wv = hosts[extId] ?: return
        val a = JSONObject.quote(area)
        val j = JSONObject.quote(json)
        wv.post {
            wv.evaluateJavascript(
                "window.__novaExtSyncStorage && window.__novaExtSyncStorage['$extId'] && window.__novaExtSyncStorage['$extId']($a, $j);",
                null
            )
        }
    }

    fun destroyAll() {
        hosts.values.forEach { wv ->
            runCatching {
                wv.stopLoading()
                wv.destroy()
            }
        }
        hosts.clear()
    }
}
