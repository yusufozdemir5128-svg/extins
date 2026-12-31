package com.example.data

import kotlinx.coroutines.flow.Flow

class BrowserRepository(private val db: AppDatabase) {
    val extensions: Flow<List<InstalledExtensionEntity>> = db.extensionDao().observeAll()
    val bookmarks: Flow<List<BookmarkEntity>> = db.bookmarkDao().observeAll()
    val history: Flow<List<HistoryEntity>> = db.historyDao().observeRecent()

    suspend fun getExtensionsOnce(): List<InstalledExtensionEntity> = db.extensionDao().getAllOnce()
    suspend fun getExtension(id: String): InstalledExtensionEntity? = db.extensionDao().getById(id)
    suspend fun saveExtension(entity: InstalledExtensionEntity) = db.extensionDao().upsert(entity)
    suspend fun setExtensionEnabled(id: String, enabled: Boolean) = db.extensionDao().setEnabled(id, enabled)
    suspend fun setExtensionPinned(id: String, pinned: Boolean) = db.extensionDao().setPinned(id, pinned)
    suspend fun setExtensionAccessMode(id: String, mode: String) = db.extensionDao().setSiteAccessMode(id, mode)

    suspend fun deleteExtension(id: String) {
        db.extensionDao().deleteById(id)
        db.extensionStorageDao().deleteForExtension(id)
    }

    suspend fun addBookmark(url: String, title: String) {
        db.bookmarkDao().upsert(BookmarkEntity(url = url, title = title.ifBlank { url }))
    }

    suspend fun removeBookmark(url: String) = db.bookmarkDao().deleteByUrl(url)

    suspend fun recordHistory(url: String, title: String) {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            db.historyDao().insert(
                HistoryEntity(url = url, title = title.ifBlank { url })
            )
        }
    }

    suspend fun deleteHistoryItem(id: Long) = db.historyDao().deleteById(id)
    suspend fun clearHistory() = db.historyDao().clearAll()

    suspend fun getStorageJson(extId: String, area: String): String {
        return db.extensionStorageDao().getJson(extId, area) ?: "{}"
    }

    suspend fun saveStorageJson(extId: String, area: String, json: String) {
        db.extensionStorageDao().put(ExtensionStorageEntity(extId, area, json))
    }
}
