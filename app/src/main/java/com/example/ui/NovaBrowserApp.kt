package com.example.ui

import android.content.Intent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.extension.ExtensionBadgeState
import com.example.extension.InstalledExtension
import com.example.ui.components.BrowserBottomBar
import com.example.ui.components.BrowserMenuSheet
import com.example.ui.components.BrowserTopBar
import com.example.ui.components.ExtensionPopupSheet
import com.example.ui.components.InstallBanner
import com.example.ui.screens.ExtensionsScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.StartHomeScreen
import com.example.ui.screens.TabsScreen
import java.io.File

@Composable
fun NovaBrowserApp(viewModel: BrowserViewModel) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val extensions by viewModel.extensions.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val installStatus by viewModel.installStatus.collectAsStateWithLifecycle()
    val badgeStates by viewModel.badgeStates.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.toastEvents.collect { evt ->
            snackbarHostState.showSnackbar("${evt.title}: ${evt.message}")
        }
    }

    val activeTab = uiState.activeTab
    val isBookmarked = remember(activeTab.url, bookmarks) {
        bookmarks.any { it.url == activeTab.url }
    }
    val pinnedActiveExtensions = remember(extensions) {
        extensions.filter { it.isEnabled && it.isPinned }
    }

    // Back handler covers sub-screens, modals, omnibox focus, and WebView history cleanly
    BackHandler(
        enabled = uiState.currentScreen != BrowserScreen.BROWSER ||
            uiState.isAddressBarFocused ||
            uiState.isMenuSheetVisible ||
            uiState.activePopupTarget != null ||
            !activeTab.isHome
    ) {
        viewModel.goBack()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (uiState.currentScreen == BrowserScreen.BROWSER) {
                Column {
                    BrowserTopBar(
                        activeTab = activeTab,
                        isAddressBarFocused = uiState.isAddressBarFocused,
                        addressBarDraft = uiState.addressBarDraft,
                        isFindBarVisible = uiState.isFindBarVisible,
                        findQuery = uiState.findQuery,
                        onAddressBarFocusRequest = { viewModel.setAddressBarFocused(true) },
                        onAddressBarDismiss = { viewModel.setAddressBarFocused(false) },
                        onDraftChange = viewModel::updateAddressBarDraft,
                        onSubmitUrl = viewModel::navigateTo,
                        onReload = viewModel::reload,
                        onStop = viewModel::stopLoading,
                        onFindQueryChange = viewModel::updateFindQuery,
                        onFindNext = viewModel::findNext,
                        onCloseFindBar = { viewModel.setFindBarVisible(false) }
                    )
                    // Pinned Extension quick strip when browsing live websites
                    if (!activeTab.isHome && pinnedActiveExtensions.isNotEmpty() && !uiState.isAddressBarFocused) {
                        PinnedExtensionsStrip(
                            extensions = pinnedActiveExtensions,
                            badgeStates = badgeStates,
                            onExtensionClick = viewModel::openExtensionPopup
                        )
                    }
                }
            }
        },
        bottomBar = {
            BrowserBottomBar(
                currentScreen = uiState.currentScreen,
                canGoBack = activeTab.canGoBack || !activeTab.isHome,
                canGoForward = activeTab.canGoForward,
                tabCount = uiState.tabs.size,
                extensionCount = extensions.count { it.isEnabled },
                onBack = { viewModel.goBack() },
                onForward = viewModel::goForward,
                onHome = {
                    if (uiState.currentScreen != BrowserScreen.BROWSER) {
                        viewModel.navigateToScreen(BrowserScreen.BROWSER)
                    } else {
                        viewModel.goHome()
                    }
                },
                onExtensions = {
                    val target = if (uiState.currentScreen == BrowserScreen.EXTENSIONS) {
                        BrowserScreen.BROWSER
                    } else BrowserScreen.EXTENSIONS
                    viewModel.navigateToScreen(target)
                },
                onTabs = {
                    val target = if (uiState.currentScreen == BrowserScreen.TABS) {
                        BrowserScreen.BROWSER
                    } else BrowserScreen.TABS
                    viewModel.navigateToScreen(target)
                },
                onMenu = { viewModel.setMenuSheetVisible(true) }
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (uiState.currentScreen) {
                BrowserScreen.BROWSER -> {
                    if (activeTab.isHome) {
                        StartHomeScreen(
                            installedExtensions = extensions.filter { it.isEnabled },
                            onSearchClick = { viewModel.setAddressBarFocused(true) },
                            onOpenWebStore = viewModel::openChromeWebStore,
                            onOpenExtensions = { viewModel.navigateToScreen(BrowserScreen.EXTENSIONS) },
                            onOpenExtensionPopup = viewModel::openExtensionPopup,
                            onNavigateShortcut = viewModel::navigateTo
                        )
                    } else {
                        // Attach persistent pooled WebView for this tab
                        AndroidView(
                            factory = { ctx ->
                                FrameLayout(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                }
                            },
                            update = { container ->
                                val wv = viewModel.getOrCreateActiveWebView(activeTab)
                                if (container.childCount != 1 || container.getChildAt(0) !== wv) {
                                    container.removeAllViews()
                                    (wv.parent as? ViewGroup)?.removeView(wv)
                                    container.addView(
                                        wv,
                                        FrameLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                BrowserScreen.EXTENSIONS -> {
                    ExtensionsScreen(
                        extensions = extensions,
                        badgeStates = badgeStates,
                        permissionDialogExt = uiState.permissionDialogExtension,
                        onOpenWebStore = viewModel::openChromeWebStore,
                        onToggleEnabled = viewModel::setExtensionEnabled,
                        onTogglePinned = viewModel::setExtensionPinned,
                        onOpenPopup = viewModel::openExtensionPopup,
                        onOpenOptions = viewModel::openExtensionOptions,
                        onOpenPermissions = viewModel::openPermissionDialog,
                        onDismissPermissions = viewModel::dismissPermissionDialog,
                        onChangeAccessMode = viewModel::setExtensionSiteAccessMode,
                        onUninstall = viewModel::uninstallExtension
                    )
                }

                BrowserScreen.TABS -> {
                    TabsScreen(
                        tabs = uiState.tabs,
                        activeTabId = uiState.activeTabId,
                        onSelectTab = viewModel::selectTab,
                        onCloseTab = viewModel::closeTab,
                        onNewTab = { viewModel.openNewTab() }
                    )
                }

                BrowserScreen.LIBRARY -> {
                    LibraryScreen(
                        bookmarks = bookmarks,
                        history = history,
                        onOpenUrl = viewModel::navigateTo,
                        onRemoveBookmark = viewModel::removeBookmark,
                        onDeleteHistoryItem = viewModel::deleteHistoryItem,
                        onClearHistory = viewModel::clearHistory
                    )
                }
            }

            // Floating CRX install progress & completion banner
            InstallBanner(
                status = installStatus,
                onOpenExtension = viewModel::openExtensionPopup,
                onOpenManager = { viewModel.navigateToScreen(BrowserScreen.EXTENSIONS) },
                onCancel = viewModel::cancelInstall,
                onDismiss = viewModel::dismissInstallBanner,
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    }

    // Browser Menu Bottom Sheet
    if (uiState.isMenuSheetVisible) {
        BrowserMenuSheet(
            activeTab = activeTab,
            isBookmarked = isBookmarked,
            extensionCount = extensions.size,
            onNewTab = { viewModel.openNewTab() },
            onOpenWebStore = viewModel::openChromeWebStore,
            onOpenExtensions = { viewModel.navigateToScreen(BrowserScreen.EXTENSIONS) },
            onToggleBookmark = viewModel::toggleBookmarkForActiveTab,
            onOpenLibrary = { viewModel.navigateToScreen(BrowserScreen.LIBRARY) },
            onToggleDesktopMode = viewModel::toggleDesktopModeForActiveTab,
            onFindInPage = { viewModel.setFindBarVisible(true) },
            onShare = {
                if (!activeTab.isHome) {
                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, activeTab.title)
                        putExtra(Intent.EXTRA_TEXT, activeTab.url)
                    }
                    context.startActivity(Intent.createChooser(shareIntent, "Bağlantıyı paylaş"))
                }
            },
            onClearData = viewModel::clearAllBrowserData,
            onDismiss = { viewModel.setMenuSheetVisible(false) }
        )
    }

    // Extension Popup / Options Sheet
    val popupTarget = uiState.activePopupTarget
    if (popupTarget != null) {
        ExtensionPopupSheet(
            target = popupTarget,
            extensionRuntime = viewModel.extensionRuntime,
            onOpenOptions = { viewModel.openExtensionOptions(popupTarget.extension) },
            onDismiss = viewModel::closeExtensionPopup
        )
    }
}

@Composable
private fun PinnedExtensionsStrip(
    extensions: List<InstalledExtension>,
    badgeStates: Map<String, ExtensionBadgeState>,
    onExtensionClick: (InstalledExtension) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items(extensions, key = { it.id }) { ext ->
                val badge = badgeStates[ext.id]
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onExtensionClick(ext) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!ext.iconPath.isNullOrBlank() && File(ext.iconPath).exists()) {
                            AsyncImage(
                                model = File(ext.iconPath),
                                contentDescription = ext.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Extension,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = ext.name,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!badge?.text.isNullOrBlank()) {
                            Spacer(modifier = Modifier.width(5.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.primary)
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    text = badge!!.text,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
