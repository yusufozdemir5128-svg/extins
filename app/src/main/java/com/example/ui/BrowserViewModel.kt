package com.example.ui

import android.app.Application
import android.webkit.WebView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.BookmarkEntity
import com.example.data.BrowserRepository
import com.example.data.HistoryEntity
import com.example.extension.ExtensionBadgeState
import com.example.extension.ExtensionBrowserCallbacks
import com.example.extension.ExtensionRuntime
import com.example.extension.InstallStatus
import com.example.extension.InstalledExtension
import com.example.extension.SiteAccessMode
import com.example.extension.toDomain
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

data class ExtensionPopupTarget(
    val extension: InstalledExtension,
    val isOptionsPage: Boolean = false
)

data class BrowserUiState(
    val tabs: List<BrowserTab> = listOf(BrowserTab(numericId = 1)),
    val activeTabId: String = "",
    val currentScreen: BrowserScreen = BrowserScreen.BROWSER,
    val isAddressBarFocused: Boolean = false,
    val addressBarDraft: String = "",
    val isFindBarVisible: Boolean = false,
    val findQuery: String = "",
    val isMenuSheetVisible: Boolean = false,
    val activePopupTarget: ExtensionPopupTarget? = null,
    val permissionDialogExtension: InstalledExtension? = null
) {
    val activeTab: BrowserTab
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
}

data class ToastEvent(val title: String, val message: String)

class BrowserViewModel(application: Application) : AndroidViewModel(application) {
    private val db = AppDatabase.getInstance(application)
    private val repository = BrowserRepository(db)

    private var nextTabNumericId = 2

    private val initialTab = BrowserTab(numericId = 1)
    private val _uiState = MutableStateFlow(
        BrowserUiState(
            tabs = listOf(initialTab),
            activeTabId = initialTab.id
        )
    )
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<ToastEvent>(extraBufferCapacity = 8)
    val toastEvents = _toastEvents.asSharedFlow()

    val extensions: StateFlow<List<InstalledExtension>> = repository.extensions
        .map { list -> list.map { it.toDomain() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val bookmarks: StateFlow<List<BookmarkEntity>> = repository.bookmarks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val history: StateFlow<List<HistoryEntity>> = repository.history
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val extensionRuntime: ExtensionRuntime = ExtensionRuntime(
        context = application.applicationContext,
        repository = repository,
        callbacks = object : ExtensionBrowserCallbacks {
            override fun getTabsJson(): String {
                val st = _uiState.value
                val arr = JSONArray()
                st.tabs.forEachIndexed { idx, t ->
                    arr.put(JSONObject().apply {
                        put("id", t.numericId)
                        put("index", idx)
                        put("active", t.id == st.activeTabId)
                        put("highlighted", t.id == st.activeTabId)
                        put("url", if (t.isHome) "chrome://newtab/" else t.url)
                        put("title", t.title)
                        put("status", if (t.isLoading) "loading" else "complete")
                    })
                }
                return arr.toString()
            }

            override fun createTab(url: String) {
                openNewTab(url.ifBlank { NOVA_HOME_URL })
            }

            override fun navigateActiveTab(url: String) {
                if (url.isNotBlank()) navigateTo(url)
            }

            override fun reloadActiveTab() {
                reload()
            }

            override fun openOptionsPage(extensionId: String) {
                val ext = extensions.value.firstOrNull { it.id == extensionId } ?: return
                if (ext.hasOptions) {
                    _uiState.update {
                        it.copy(activePopupTarget = ExtensionPopupTarget(ext, isOptionsPage = true))
                    }
                }
            }

            override fun openExtensionsManager() {
                navigateToScreen(BrowserScreen.EXTENSIONS)
            }

            override fun showToast(title: String, message: String) {
                _toastEvents.tryEmit(ToastEvent(title, message))
            }

            override fun evaluateOnActiveTab(script: String) {
                val activeId = _uiState.value.activeTabId
                webViewPool.getExisting(activeId)?.let { wv ->
                    wv.post { wv.evaluateJavascript(script, null) }
                }
            }

            override fun broadcastToWebViews(script: String) {
                webViewPool.broadcastJs(script)
            }

            override fun notifyWebStoreInstallState(extensionId: String, state: String, message: String) {
                webViewPool.notifyWebStoreState(extensionId, state, message)
            }
        }
    )

    val installStatus: StateFlow<InstallStatus> = extensionRuntime.installStatus
    val badgeStates: StateFlow<Map<String, ExtensionBadgeState>> = extensionRuntime.badgeStates

    val webViewPool = BrowserWebViewPool(
        context = application.applicationContext,
        extensionRuntime = extensionRuntime,
        onTabStateUpdate = { tabId, updater ->
            _uiState.update { st ->
                st.copy(tabs = st.tabs.map { if (it.id == tabId) updater(it) else it })
            }
        },
        onPageFinishedHistory = { url, title ->
            viewModelScope.launch { repository.recordHistory(url, title) }
        },
        onOpenNewTabWithUrl = { url ->
            openNewTab(url)
        }
    )

    fun getOrCreateActiveWebView(tab: BrowserTab): WebView = webViewPool.getOrCreate(tab)

    fun navigateToScreen(screen: BrowserScreen) {
        _uiState.update {
            it.copy(
                currentScreen = screen,
                isMenuSheetVisible = false,
                isAddressBarFocused = false
            )
        }
    }

    fun navigateTo(rawInput: String) {
        val target = normalizeInputToUrl(rawInput)
        val activeTab = _uiState.value.activeTab
        val updatedTab = activeTab.copy(
            url = target,
            title = if (target == NOVA_HOME_URL) "Yeni Sekme" else activeTab.title,
            isWebStoreSpoofActive = isChromeWebStoreUrl(target)
        )
        _uiState.update { st ->
            st.copy(
                tabs = st.tabs.map { if (it.id == activeTab.id) updatedTab else it },
                currentScreen = BrowserScreen.BROWSER,
                isAddressBarFocused = false,
                addressBarDraft = ""
            )
        }
        webViewPool.loadUrl(updatedTab, target)
    }

    fun openChromeWebStore() {
        val existingStoreTab = _uiState.value.tabs.firstOrNull { isChromeWebStoreUrl(it.url) }
        if (existingStoreTab != null) {
            selectTab(existingStoreTab.id)
        } else {
            navigateTo(CHROME_WEB_STORE_URL)
        }
    }

    fun goHome() {
        navigateTo(NOVA_HOME_URL)
    }

    fun goBack(): Boolean {
        val st = _uiState.value
        if (st.activePopupTarget != null) {
            closeExtensionPopup()
            return true
        }
        if (st.permissionDialogExtension != null) {
            dismissPermissionDialog()
            return true
        }
        if (st.isMenuSheetVisible) {
            setMenuSheetVisible(false)
            return true
        }
        if (st.isAddressBarFocused) {
            setAddressBarFocused(false)
            return true
        }
        if (st.currentScreen != BrowserScreen.BROWSER) {
            navigateToScreen(BrowserScreen.BROWSER)
            return true
        }
        val activeTab = st.activeTab
        if (activeTab.isHome) return false
        val wv = webViewPool.getExisting(activeTab.id)
        return if (wv != null && wv.canGoBack()) {
            wv.goBack()
            true
        } else {
            goHome()
            true
        }
    }

    fun goForward() {
        val wv = webViewPool.getExisting(_uiState.value.activeTabId)
        if (wv != null && wv.canGoForward()) {
            wv.goForward()
        }
    }

    fun reload() {
        val tab = _uiState.value.activeTab
        if (!tab.isHome) {
            webViewPool.getExisting(tab.id)?.reload()
        }
    }

    fun stopLoading() {
        webViewPool.getExisting(_uiState.value.activeTabId)?.stopLoading()
    }

    fun toggleDesktopModeForActiveTab() {
        val active = _uiState.value.activeTab
        if (active.isHome) return
        val updated = active.copy(isDesktopMode = !active.isDesktopMode)
        _uiState.update { st ->
            st.copy(
                tabs = st.tabs.map { if (it.id == active.id) updated else it },
                isMenuSheetVisible = false
            )
        }
        webViewPool.applyDesktopMode(updated)
        _toastEvents.tryEmit(
            ToastEvent(
                if (updated.isDesktopMode) "Masaüstü Modu Açık" else "Mobil Mod Açık",
                if (updated.isDesktopMode) "Bu site artık masaüstü olarak görüntüleniyor." else "Bu site mobil görünüme döndü."
            )
        )
    }

    fun openNewTab(url: String = NOVA_HOME_URL) {
        val newTab = BrowserTab(
            numericId = nextTabNumericId++,
            url = normalizeInputToUrl(url),
            title = if (url == NOVA_HOME_URL) "Yeni Sekme" else "Yükleniyor...",
            isWebStoreSpoofActive = isChromeWebStoreUrl(url)
        )
        _uiState.update { st ->
            st.copy(
                tabs = st.tabs + newTab,
                activeTabId = newTab.id,
                currentScreen = BrowserScreen.BROWSER,
                isAddressBarFocused = false,
                isMenuSheetVisible = false
            )
        }
        if (!newTab.isHome) {
            webViewPool.loadUrl(newTab, newTab.url)
        }
    }

    fun selectTab(tabId: String) {
        if (_uiState.value.tabs.none { it.id == tabId }) return
        _uiState.update {
            it.copy(
                activeTabId = tabId,
                currentScreen = BrowserScreen.BROWSER,
                isAddressBarFocused = false
            )
        }
    }

    fun closeTab(tabId: String) {
        webViewPool.removeTab(tabId)
        _uiState.update { st ->
            val remaining = st.tabs.filterNot { it.id == tabId }
            if (remaining.isEmpty()) {
                val fresh = BrowserTab(numericId = nextTabNumericId++)
                st.copy(tabs = listOf(fresh), activeTabId = fresh.id)
            } else {
                val newActive = if (st.activeTabId == tabId) remaining.last().id else st.activeTabId
                st.copy(tabs = remaining, activeTabId = newActive)
            }
        }
    }

    fun setAddressBarFocused(focused: Boolean) {
        _uiState.update { st ->
            st.copy(
                isAddressBarFocused = focused,
                addressBarDraft = if (focused && !st.activeTab.isHome) st.activeTab.url else ""
            )
        }
    }

    fun updateAddressBarDraft(draft: String) {
        _uiState.update { it.copy(addressBarDraft = draft) }
    }

    fun setMenuSheetVisible(visible: Boolean) {
        _uiState.update { it.copy(isMenuSheetVisible = visible) }
    }

    fun setFindBarVisible(visible: Boolean) {
        _uiState.update { it.copy(isFindBarVisible = visible, isMenuSheetVisible = false) }
        if (!visible) {
            webViewPool.getExisting(_uiState.value.activeTabId)?.clearMatches()
            _uiState.update { it.copy(findQuery = "") }
        }
    }

    fun updateFindQuery(query: String) {
        _uiState.update { it.copy(findQuery = query) }
        val wv = webViewPool.getExisting(_uiState.value.activeTabId) ?: return
        if (query.isBlank()) {
            wv.clearMatches()
        } else {
            wv.findAllAsync(query)
        }
    }

    fun findNext(forward: Boolean) {
        webViewPool.getExisting(_uiState.value.activeTabId)?.findNext(forward)
    }

    fun toggleBookmarkForActiveTab() {
        val tab = _uiState.value.activeTab
        if (tab.isHome) return
        viewModelScope.launch {
            val isBookmarked = bookmarks.value.any { it.url == tab.url }
            if (isBookmarked) {
                repository.removeBookmark(tab.url)
                _toastEvents.tryEmit(ToastEvent("Yer İmi Kaldırıldı", tab.displayHost))
            } else {
                repository.addBookmark(tab.url, tab.title)
                _toastEvents.tryEmit(ToastEvent("Yer İmlerine Eklendi", tab.title))
            }
        }
    }

    fun removeBookmark(url: String) {
        viewModelScope.launch { repository.removeBookmark(url) }
    }

    fun deleteHistoryItem(id: Long) {
        viewModelScope.launch { repository.deleteHistoryItem(id) }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
            _toastEvents.tryEmit(ToastEvent("Temizlendi", "Tarama geçmişi silindi."))
        }
    }

    fun clearAllBrowserData() {
        webViewPool.clearBrowsingData()
        viewModelScope.launch {
            repository.clearHistory()
            _toastEvents.tryEmit(ToastEvent("Veriler Temizlendi", "Önbellek, çerezler ve geçmiş temizlendi."))
        }
        _uiState.update { it.copy(isMenuSheetVisible = false) }
    }

    // Extension actions
    fun openExtensionPopup(ext: InstalledExtension) {
        val activeUrl = _uiState.value.activeTab.url
        if (ext.isEnabled && ext.siteAccessMode == SiteAccessMode.ACTIVE_TAB_ONLY && !activeUrl.startsWith("nova://")) {
            extensionRuntime.triggerActiveTabInjection(ext.id, activeUrl)
        }
        if (ext.hasPopup) {
            _uiState.update {
                it.copy(
                    activePopupTarget = ExtensionPopupTarget(ext, isOptionsPage = false),
                    currentScreen = BrowserScreen.BROWSER.takeIf { _ -> !activeUrl.startsWith("nova://") } ?: it.currentScreen
                )
            }
        } else if (ext.hasOptions) {
            openExtensionOptions(ext)
        } else if (!activeUrl.startsWith("nova://")) {
            extensionRuntime.triggerActiveTabInjection(ext.id, activeUrl)
            _toastEvents.tryEmit(ToastEvent(ext.name, "Eklenti aktif sekmede çalıştırıldı."))
        } else {
            _toastEvents.tryEmit(ToastEvent(ext.name, "Bu eklentinin açılabilir arayüzü yok, desteklenen sitelerde otomatik çalışır."))
        }
    }

    fun openExtensionOptions(ext: InstalledExtension) {
        if (!ext.hasOptions) return
        _uiState.update {
            it.copy(activePopupTarget = ExtensionPopupTarget(ext, isOptionsPage = true))
        }
    }

    fun closeExtensionPopup() {
        val target = _uiState.value.activePopupTarget
        if (target != null) {
            extensionRuntime.registerPopupWebView(target.extension.id, null)
        }
        _uiState.update { it.copy(activePopupTarget = null) }
    }

    fun setExtensionEnabled(extId: String, enabled: Boolean) {
        viewModelScope.launch {
            repository.setExtensionEnabled(extId, enabled)
        }
    }

    fun setExtensionPinned(extId: String, pinned: Boolean) {
        viewModelScope.launch {
            repository.setExtensionPinned(extId, pinned)
        }
    }

    fun openPermissionDialog(ext: InstalledExtension) {
        _uiState.update { it.copy(permissionDialogExtension = ext) }
    }

    fun dismissPermissionDialog() {
        _uiState.update { it.copy(permissionDialogExtension = null) }
    }

    fun setExtensionSiteAccessMode(extId: String, mode: SiteAccessMode) {
        viewModelScope.launch {
            repository.setExtensionAccessMode(extId, mode.code)
        }
        _uiState.update { st ->
            st.copy(
                permissionDialogExtension = st.permissionDialogExtension?.let {
                    if (it.id == extId) it.copy(siteAccessMode = mode) else it
                }
            )
        }
    }

    fun uninstallExtension(extId: String) {
        if (_uiState.value.activePopupTarget?.extension?.id == extId) {
            closeExtensionPopup()
        }
        extensionRuntime.uninstallExtension(extId)
        _toastEvents.tryEmit(ToastEvent("Eklenti Kaldırıldı", "Eklenti ve verileri silindi."))
    }

    fun dismissInstallBanner() = extensionRuntime.dismissInstallBanner()

    fun cancelInstall() = extensionRuntime.cancelCurrentInstall()

    override fun onCleared() {
        webViewPool.destroyAll()
        extensionRuntime.shutdown()
        super.onCleared()
    }
}
