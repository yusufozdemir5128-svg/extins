package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "installed_extensions")
data class InstalledExtensionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val version: String,
    val description: String,
    val manifestVersion: Int,
    val installDir: String,
    val iconPath: String?,
    val popupPath: String?,
    val optionsPath: String?,
    val backgroundScriptJson: String, // JSON array of background scripts or single SW marker
    val backgroundIsServiceWorker: Boolean,
    val backgroundPage: String?,
    val permissionsJson: String,
    val hostPermissionsJson: String,
    val contentScriptsJson: String,
    val isEnabled: Boolean = true,
    val isPinned: Boolean = true,
    val siteAccessMode: String = "ALL_SITES", // ALL_SITES, ACTIVE_TAB_ONLY, BLOCKED
    val allowedHostsJson: String = "[]",
    val installedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "bookmarks")
data class BookmarkEntity(
    @PrimaryKey val url: String,
    val title: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "history")
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val url: String,
    val title: String,
    val visitedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "extension_storage", primaryKeys = ["extensionId", "storageArea"])
data class ExtensionStorageEntity(
    val extensionId: String,
    val storageArea: String, // "local" or "sync"
    val jsonData: String = "{}"
)
