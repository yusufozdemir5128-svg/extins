package com.example.ui.components

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import com.example.R
import com.example.extension.CrxExtractor
import com.example.extension.ExtensionAssetServer
import com.example.extension.ExtensionRuntime
import com.example.ui.ExtensionPopupTarget
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ExtensionPopupSheet(
    target: ExtensionPopupTarget,
    extensionRuntime: ExtensionRuntime,
    onOpenOptions: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val ext = target.extension
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val startUrl = if (target.isOptionsPage) {
        ext.optionsUrl ?: ext.popupUrl.orEmpty()
    } else {
        ext.popupUrl ?: ext.optionsUrl.orEmpty()
    }
    val contextMode = if (target.isOptionsPage) "options" else "popup"

    val popupWebView = remember(ext.id, target.isOptionsPage) {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            settings.userAgentString = CrxExtractor.DESKTOP_CHROME_UA
            settings.allowFileAccess = false
            settings.allowContentAccess = true

            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            addJavascriptInterface(extensionRuntime.createExtensionBridge(ext.id), "NovaExtBridge")
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val uri = request?.url ?: return null
                    val parsed = ExtensionAssetServer.parseVirtualExtensionRequest(uri)
                    if (parsed != null && parsed.first == ext.id) {
                        val shim = extensionRuntime.buildShimScriptForExtension(ext, contextMode)
                        return ExtensionAssetServer.serveAsset(ext, parsed.second, shim)
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?
                ): Boolean {
                    val urlStr = request?.url?.toString().orEmpty()
                    if (urlStr.startsWith("http://") || urlStr.startsWith("https://")) {
                        if (!urlStr.contains(ExtensionAssetServer.VIRTUAL_HOST_SUFFIX)) {
                            return false
                        }
                    }
                    return false
                }
            }

            if (startUrl.isNotBlank()) {
                loadUrl(startUrl)
            }
        }
    }

    DisposableEffect(ext.id, popupWebView) {
        extensionRuntime.registerPopupWebView(ext.id, popupWebView)
        onDispose {
            extensionRuntime.registerPopupWebView(ext.id, null)
            popupWebView.stopLoading()
            popupWebView.destroy()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(if (target.isOptionsPage) 0.9f else 0.72f)
        ) {
            // Popup header toolbar
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                tonalElevation = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!ext.iconPath.isNullOrBlank() && File(ext.iconPath).exists()) {
                        AsyncImage(
                            model = File(ext.iconPath),
                            contentDescription = stringResource(R.string.cd_extension_icon),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Extension,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ext.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (target.isOptionsPage) "Ayarlar • v${ext.version}" else "Eklenti Arayüzü • v${ext.version}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (!target.isOptionsPage && ext.hasOptions) {
                        IconButton(
                            onClick = onOpenOptions,
                            modifier = Modifier.testTag("popup_options_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = stringResource(R.string.action_options),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    IconButton(onClick = { popupWebView.reload() }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.cd_reload),
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("popup_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_close),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // Extension popup HTML rendered in real WebView with full chrome.* bridge
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                AndroidView(
                    factory = { popupWebView },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}
