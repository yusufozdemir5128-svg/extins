package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ExtensionDao {
    @Query("SELECT * FROM installed_extensions ORDER BY installedAt DESC")
    fun observeAll(): Flow<List<InstalledExtensionEntity>>

    @Query("SELECT * FROM installed_extensions ORDER BY installedAt DESC")
    suspend fun getAllOnce(): List<InstalledExtensionEntity>

    @Query("SELECT * FROM installed_extensions WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): InstalledExtensionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(extension: InstalledExtensionEntity)

    @Query("UPDATE installed_extensions SET isEnabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("UPDATE installed_extensions SET isPinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query("UPDATE installed_extensions SET siteAccessMode = :mode WHERE id = :id")
    suspend fun setSiteAccessMode(id: String, mode: String)

    @Query("DELETE FROM installed_extensions WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface BookmarkDao {
    @Query("SELECT * FROM bookmarks ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<BookmarkEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(bookmark: BookmarkEntity)

    @Query("DELETE FROM bookmarks WHERE url = :url")
    suspend fun deleteByUrl(url: String)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY visitedAt DESC LIMIT 200")
    fun observeRecent(): Flow<List<HistoryEntity>>

    @Insert
    suspend fun insert(entry: HistoryEntity)

    @Query("DELETE FROM history WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM history")
    suspend fun clearAll()
}

@Dao
interface ExtensionStorageDao {
    @Query("SELECT jsonData FROM extension_storage WHERE extensionId = :extId AND storageArea = :area LIMIT 1")
    suspend fun getJson(extId: String, area: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(entity: ExtensionStorageEntity)

    @Query("DELETE FROM extension_storage WHERE extensionId = :extId")
    suspend fun deleteForExtension(extId: String)
}
