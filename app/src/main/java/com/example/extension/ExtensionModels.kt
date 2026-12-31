package com.example.extension

import com.example.data.InstalledExtensionEntity
import org.json.JSONArray
import org.json.JSONObject

enum class SiteAccessMode(val code: String, val labelTr: String, val descriptionTr: String) {
    ALL_SITES(
        code = "ALL_SITES",
        labelTr = "Tüm Siteler",
        descriptionTr = "Eklenti eşleşen tüm sitelere otomatik erişir ve içerik betiklerini çalıştırır."
    ),
    ACTIVE_TAB_ONLY(
        code = "ACTIVE_TAB_ONLY",
        labelTr = "Yalnızca Açıldığında",
        descriptionTr = "Eklenti yalnızca simgesine dokunduğunuzda aktif sekmede çalışır."
    ),
    BLOCKED(
        code = "BLOCKED",
        labelTr = "Engellendi",
        descriptionTr = "Eklenti hiçbir siteye içerik enjekte edemez."
    );

    companion object {
        fun fromCode(code: String): SiteAccessMode =
            entries.firstOrNull { it.code == code } ?: ALL_SITES
    }
}

data class ContentScriptSpec(
    val matches: List<String>,
    val excludeMatches: List<String>,
    val jsFiles: List<String>,
    val cssFiles: List<String>,
    val runAt: String, // "document_start", "document_end", "document_idle"
    val allFrames: Boolean
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("matches", JSONArray(matches))
        put("excludeMatches", JSONArray(excludeMatches))
        put("js", JSONArray(jsFiles))
        put("css", JSONArray(cssFiles))
        put("runAt", runAt)
        put("allFrames", allFrames)
    }

    companion object {
        fun fromJson(obj: JSONObject): ContentScriptSpec {
            return ContentScriptSpec(
                matches = obj.optJSONArray("matches").toStringList(),
                excludeMatches = obj.optJSONArray("excludeMatches").toStringList(),
                jsFiles = obj.optJSONArray("js").toStringList(),
                cssFiles = obj.optJSONArray("css").toStringList(),
                runAt = obj.optString("runAt", "document_idle"),
                allFrames = obj.optBoolean("allFrames", false)
            )
        }
    }
}

data class ExtensionBadgeState(
    val text: String = "",
    val backgroundColorHex: String = "#38BDF8",
    val title: String = ""
)

data class InstalledExtension(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val manifestVersion: Int,
    val installDir: String,
    val iconPath: String?,
    val popupPath: String?,
    val optionsPath: String?,
    val backgroundScripts: List<String>,
    val backgroundIsServiceWorker: Boolean,
    val backgroundPage: String?,
    val permissions: List<String>,
    val hostPermissions: List<String>,
    val contentScripts: List<ContentScriptSpec>,
    val isEnabled: Boolean,
    val isPinned: Boolean,
    val siteAccessMode: SiteAccessMode,
    val installedAt: Long
) {
    val hasPopup: Boolean get() = !popupPath.isNullOrBlank()
    val hasOptions: Boolean get() = !optionsPath.isNullOrBlank()
    val virtualOrigin: String get() = "https://$id.nova-ext.local"
    val popupUrl: String? get() = popupPath?.let { "$virtualOrigin/${it.trimStart('/')}" }
    val optionsUrl: String? get() = optionsPath?.let { "$virtualOrigin/${it.trimStart('/')}" }
}

sealed interface InstallStatus {
    data object Idle : InstallStatus
    data class Downloading(
        val extensionId: String,
        val title: String,
        val progressPercent: Int, // -1 if total size is unknown (chunked response)
        val downloadedBytes: Long = 0L
    ) : InstallStatus
    data class Extracting(
        val extensionId: String,
        val title: String
    ) : InstallStatus
    data class Installed(
        val extension: InstalledExtension
    ) : InstallStatus
    data class Failed(
        val extensionId: String,
        val title: String,
        val reason: String
    ) : InstallStatus
}

fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    val list = ArrayList<String>(length())
    for (i in 0 until length()) {
        val value = optString(i, "").trim()
        if (value.isNotEmpty()) list.add(value)
    }
    return list
}

fun InstalledExtensionEntity.toDomain(): InstalledExtension {
    val bgScripts = runCatching { JSONArray(backgroundScriptJson).toStringList() }.getOrDefault(emptyList())
    val perms = runCatching { JSONArray(permissionsJson).toStringList() }.getOrDefault(emptyList())
    val hosts = runCatching { JSONArray(hostPermissionsJson).toStringList() }.getOrDefault(emptyList())
    val scripts = runCatching {
        val arr = JSONArray(contentScriptsJson)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                add(ContentScriptSpec.fromJson(obj))
            }
        }
    }.getOrDefault(emptyList())

    return InstalledExtension(
        id = id,
        name = name,
        version = version,
        description = description,
        manifestVersion = manifestVersion,
        installDir = installDir,
        iconPath = iconPath,
        popupPath = popupPath,
        optionsPath = optionsPath,
        backgroundScripts = bgScripts,
        backgroundIsServiceWorker = backgroundIsServiceWorker,
        backgroundPage = backgroundPage,
        permissions = perms,
        hostPermissions = hosts,
        contentScripts = scripts,
        isEnabled = isEnabled,
        isPinned = isPinned,
        siteAccessMode = SiteAccessMode.fromCode(siteAccessMode),
        installedAt = installedAt
    )
}
