package com.example.extension

import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.Locale

/**
 * Serves unpacked extension assets over virtual HTTPS origins:
 *   https://<extensionId>.nova-ext.local/<path>
 *   chrome-extension://<extensionId>/<path>
 *
 * Using a real HTTPS virtual origin avoids file:// cross-origin bugs with ES modules,
 * fetch(), localStorage, CSS @font-face, and Chrome Extension APIs.
 */
object ExtensionAssetServer {
    const val VIRTUAL_HOST_SUFFIX = ".nova-ext.local"

    fun parseVirtualExtensionRequest(uri: Uri?): Pair<String, String>? {
        if (uri == null) return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val rawPath = uri.path?.trimStart('/').orEmpty()

        return when {
            scheme == "chrome-extension" && CrxExtractor.isValidExtensionId(host) -> {
                host to rawPath
            }
            (scheme == "https" || scheme == "http") && host.endsWith(VIRTUAL_HOST_SUFFIX) -> {
                val extId = host.removeSuffix(VIRTUAL_HOST_SUFFIX)
                if (CrxExtractor.isValidExtensionId(extId)) extId to rawPath else null
            }
            else -> null
        }
    }

    fun serveAsset(
        extension: InstalledExtension,
        relativePath: String,
        injectScriptIntoHtml: String? = null
    ): WebResourceResponse? {
        val baseDir = File(extension.installDir)
        val cleanPath = relativePath.substringBefore('?').substringBefore('#').trimStart('/')
        val resolvedPath = if (cleanPath.isEmpty()) {
            extension.popupPath ?: "index.html"
        } else {
            cleanPath
        }

        val targetFile = File(baseDir, resolvedPath)
        val canonicalBase = runCatching { baseDir.canonicalPath + File.separator }.getOrNull() ?: return null
        val canonicalTarget = runCatching { targetFile.canonicalPath }.getOrNull() ?: return null

        if (!canonicalTarget.startsWith(canonicalBase) || !targetFile.exists() || !targetFile.isFile) {
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                404,
                "Not Found",
                corsHeaders(),
                ByteArrayInputStream("Dosya bulunamadı: $resolvedPath".toByteArray())
            )
        }

        val mime = guessMimeType(targetFile.name)

        // For HTML files inside the extension origin, inject ChromeApiShim right inside <head>
        // so extension popup/options/background scripts immediately see window.chrome at parse time!
        if (mime == "text/html" && injectScriptIntoHtml != null) {
            val html = runCatching { targetFile.readText(Charsets.UTF_8) }.getOrNull() ?: return null
            val patchedHtml = rewriteChromeExtensionUrls(
                injectBeforeHeadClose(html, injectScriptIntoHtml),
                extension.id
            )
            return WebResourceResponse(
                "text/html",
                "utf-8",
                200,
                "OK",
                corsHeaders(),
                ByteArrayInputStream(patchedHtml.toByteArray(Charsets.UTF_8))
            )
        }

        // Rewrite chrome-extension:// URLs in JS and CSS files dynamically so ES modules & assets resolve seamlessly
        if (mime == "application/javascript" || mime == "text/css") {
            val text = runCatching { targetFile.readText(Charsets.UTF_8) }.getOrNull()
            if (text != null && text.contains("chrome-extension://")) {
                val rewritten = rewriteChromeExtensionUrls(text, extension.id)
                return WebResourceResponse(
                    mime,
                    "utf-8",
                    200,
                    "OK",
                    corsHeaders(),
                    ByteArrayInputStream(rewritten.toByteArray(Charsets.UTF_8))
                )
            }
        }

        return WebResourceResponse(
            mime,
            if (isTextMime(mime)) "utf-8" else null,
            200,
            "OK",
            corsHeaders(),
            FileInputStream(targetFile)
        )
    }

    fun rewriteChromeExtensionUrls(content: String, extensionId: String): String {
        return content.replace(
            "chrome-extension://$extensionId",
            "https://$extensionId$VIRTUAL_HOST_SUFFIX"
        )
    }

    private fun injectBeforeHeadClose(html: String, script: String): String {
        val tag = "<script>\n$script\n</script>\n"
        val headStart = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)
        if (headStart != null) {
            val insertAt = headStart.range.last + 1
            return html.substring(0, insertAt) + "\n" + tag + html.substring(insertAt)
        }
        return "$tag$html"
    }

    private fun corsHeaders(): Map<String, String> = mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
        "Access-Control-Allow-Headers" to "*",
        "Cache-Control" to "no-store"
    )

    private fun guessMimeType(filename: String): String {
        val ext = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "html", "htm" -> "text/html"
            "js", "mjs", "cjs" -> "application/javascript"
            "css" -> "text/css"
            "json", "map" -> "application/json"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "ico" -> "image/x-icon"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "wasm" -> "application/wasm"
            "mp3" -> "audio/mpeg"
            "ogg" -> "audio/ogg"
            "wav" -> "audio/wav"
            "xml" -> "application/xml"
            "txt" -> "text/plain"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    private fun isTextMime(mime: String): Boolean {
        return mime.startsWith("text/") ||
            mime == "application/javascript" ||
            mime == "application/json" ||
            mime == "application/xml" ||
            mime == "image/svg+xml"
    }
}
