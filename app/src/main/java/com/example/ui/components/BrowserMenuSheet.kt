package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkRemove
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FindInPage
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.BrowserTab

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserMenuSheet(
    activeTab: BrowserTab,
    isBookmarked: Boolean,
    extensionCount: Int,
    onNewTab: () -> Unit,
    onOpenWebStore: () -> Unit,
    onOpenExtensions: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenLibrary: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onFindInPage: () -> Unit,
    onShare: () -> Unit,
    onClearData: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            MenuRow(
                icon = Icons.Rounded.Add,
                label = "Yeni sekme",
                onClick = { onNewTab(); onDismiss() },
                testTag = "menu_new_tab"
            )
            MenuRow(
                icon = Icons.Rounded.Storefront,
                label = "Chrome Web Mağazası",
                subtitle = "Masaüstü modunda açılır",
                onClick = { onOpenWebStore(); onDismiss() },
                testTag = "menu_web_store"
            )
            MenuRow(
                icon = Icons.Rounded.Extension,
                label = "Eklentiler ($extensionCount)",
                subtitle = "Kurulu Chrome eklentilerini yönet",
                onClick = { onOpenExtensions(); onDismiss() },
                testTag = "menu_extensions"
            )
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )
            if (!activeTab.isHome) {
                MenuRow(
                    icon = if (isBookmarked) Icons.Rounded.BookmarkRemove else Icons.Rounded.BookmarkAdd,
                    label = if (isBookmarked) "Yer iminden kaldır" else "Yer imlerine ekle",
                    onClick = { onToggleBookmark(); onDismiss() },
                    testTag = "menu_bookmark"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onToggleDesktopMode)
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                        .testTag("menu_desktop_toggle"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DesktopWindows,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Masaüstü sitesi",
                            style = MaterialTheme.typography.bodyLarge
                        )
                        if (activeTab.isWebStoreSpoofActive) {
                            Text(
                                text = "Web Mağazası için otomatik aktif",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.tertiary
                            )
                        }
                    }
                    Switch(
                        checked = activeTab.effectiveDesktopMode,
                        onCheckedChange = { onToggleDesktopMode() }
                    )
                }
                MenuRow(
                    icon = Icons.Rounded.FindInPage,
                    label = "Sayfada bul",
                    onClick = onFindInPage,
                    testTag = "menu_find"
                )
                MenuRow(
                    icon = Icons.Rounded.Share,
                    label = "Bağlantıyı paylaş",
                    onClick = { onShare(); onDismiss() },
                    testTag = "menu_share"
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 6.dp),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }
            MenuRow(
                icon = Icons.Rounded.Bookmarks,
                label = "Yer imleri ve geçmiş",
                onClick = { onOpenLibrary(); onDismiss() },
                testTag = "menu_library"
            )
            MenuRow(
                icon = Icons.Rounded.DeleteSweep,
                label = "Tarama verilerini temizle",
                onClick = onClearData,
                testTag = "menu_clear_data"
            )
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun MenuRow(
    icon: ImageVector,
    label: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
