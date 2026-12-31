package com.example.extension

import java.net.URI
import java.util.regex.Pattern

/**
 * Matches URLs against Chrome Extension match patterns (MV2 & MV3).
 * Supports <all_urls>, wildcard subdomains, and path patterns.
 */
object UrlPatternMatcher {

    fun matchesAny(url: String, patterns: List<String>, excludePatterns: List<String> = emptyList()): Boolean {
        if (url.isBlank() || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            return false
        }
        val excluded = excludePatterns.any { matches(url, it) }
        if (excluded) return false
        return patterns.any { matches(url, it) }
    }

    fun matches(rawUrl: String, rawPattern: String): Boolean {
        val pattern = rawPattern.trim()
        if (pattern.isEmpty()) return false
        if (pattern == "<all_urls>") {
            return rawUrl.startsWith("http://") || rawUrl.startsWith("https://") || rawUrl.startsWith("ftp://")
        }

        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        val urlScheme = uri.scheme?.lowercase() ?: return false
        val urlHost = uri.host?.lowercase() ?: return false
        val urlPath = buildString {
            append(uri.rawPath.orEmpty().ifEmpty { "/" })
            if (!uri.rawQuery.isNullOrEmpty()) {
                append('?').append(uri.rawQuery)
            }
        }

        val schemeSep = pattern.indexOf("://")
        if (schemeSep <= 0) return false
        val patScheme = pattern.substring(0, schemeSep).lowercase()
        val remainder = pattern.substring(schemeSep + 3)

        val schemeMatches = when (patScheme) {
            "*" -> urlScheme == "http" || urlScheme == "https"
            else -> patScheme == urlScheme
        }
        if (!schemeMatches) return false

        val pathSep = remainder.indexOf('/')
        val patHostRaw = if (pathSep >= 0) remainder.substring(0, pathSep) else remainder
        val patPath = if (pathSep >= 0) remainder.substring(pathSep) else "/*"
        val patHost = patHostRaw.substringBefore(':').lowercase()

        val hostMatches = when {
            patHost == "*" -> true
            patHost.startsWith("*.") -> {
                val baseDomain = patHost.removePrefix("*.")
                urlHost == baseDomain || urlHost.endsWith(".$baseDomain")
            }
            else -> urlHost == patHost
        }
        if (!hostMatches) return false

        return wildcardMatch(urlPath, patPath)
    }

    private fun wildcardMatch(text: String, pattern: String): Boolean {
        if (pattern == "*" || pattern == "/*") return true
        val sb = StringBuilder("^")
        for (ch in pattern) {
            when (ch) {
                '*' -> sb.append(".*")
                '.', '?', '+', '^', '$', '{', '}', '(', ')', '|', '[', ']', '\\' -> {
                    sb.append('\\').append(ch)
                }
                else -> sb.append(ch)
            }
        }
        sb.append('$')
        return runCatching { Pattern.compile(sb.toString()).matcher(text).matches() }.getOrDefault(false)
    }
}
