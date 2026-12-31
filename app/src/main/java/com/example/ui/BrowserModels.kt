package com.example.ui

import java.util.UUID

const val NOVA_HOME_URL = "nova://home"
const val CHROME_WEB_STORE_URL = "https://chromewebstore.google.com"

enum class BrowserScreen {
    BROWSER,
    EXTENSIONS,
    TABS,
    LIBRARY
}

data class BrowserTab(
    val id: String = UUID.randomUUID().toString(),
    val numericId: Int,
    val url: String = NOVA_HOME_URL,
    val title: String = "Yeni Sekme",
    val progress: Int = 0,
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isDesktopMode: Boolean = false,
    val isWebStoreSpoofActive: Boolean = false
) {
    val isHome: Boolean get() = url == NOVA_HOME_URL || url.isBlank()
    val effectiveDesktopMode: Boolean
        get() = isDesktopMode || isChromeWebStoreUrl(url)
    val displayHost: String
        get() = when {
            isHome -> ""
            url.startsWith("https://") || url.startsWith("http://") -> {
                url.substringAfter("://").substringBefore('/').removePrefix("www.")
            }
            else -> url
        }
}

data class QuickShortcut(
    val label: String,
    val url: String,
    val badgeLetter: String,
    val colorHex: Long
)

val DefaultShortcuts = listOf(
    QuickShortcut("Google", "https://www.google.com", "G", 0xFF38BDF8),
    QuickShortcut("YouTube", "https://www.youtube.com", "Y", 0xFFEF4444),
    QuickShortcut("GitHub", "https://github.com", "GH", 0xFF8B5CF6),
    QuickShortcut("Wikipedia", "https://tr.wikipedia.org", "W", 0xFF64748B),
    QuickShortcut("Reddit", "https://www.reddit.com", "R", 0xFFF97316),
    QuickShortcut("Ekşi", "https://eksisozluk.com", "E", 0xFF10B981)
)

fun isChromeWebStoreUrl(url: String): Boolean {
    val lower = url.lowercase()
    return lower.contains("chromewebstore.google.com") || lower.contains("chrome.google.com/webstore")
}

fun normalizeInputToUrl(input: String): String {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return NOVA_HOME_URL
    if (trimmed == NOVA_HOME_URL) return NOVA_HOME_URL
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
    if (trimmed.contains('.') && !trimmed.contains(' ')) {
        return "https://$trimmed"
    }
    return "https://www.google.com/search?q=" + java.net.URLEncoder.encode(trimmed, "UTF-8")
}
