package com.example.extension

import com.example.data.InstalledExtensionEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Parses Manifest V2 & V3 manifest.json files, resolves _locales i18n messages,
 * selects the highest-resolution usable icon, and normalizes popup/options/background/content scripts.
 */
object ManifestParser {

    fun parseToEntity(extensionId: String, installDir: File, fallbackTitle: String? = null): InstalledExtensionEntity {
        val manifestFile = File(installDir, "manifest.json")
        require(manifestFile.exists()) { "manifest.json bulunamadı." }

        val rawJson = manifestFile.readText(Charsets.UTF_8)
        val manifest = JSONObject(rawJson)
        val defaultLocale = manifest.optString("default_locale", "en").ifBlank { "en" }
        val messages = loadBestLocaleMessages(installDir, defaultLocale)

        fun resolveMsg(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            return raw.replace(Regex("__MSG_([A-Za-z0-9_@]+)__")) { match ->
                val key = match.groupValues[1]
                messages[key] ?: messages[key.lowercase(Locale.ROOT)] ?: match.value
            }
        }

        val name = resolveMsg(manifest.optString("name", "")).ifBlank { fallbackTitle ?: extensionId }
        val version = manifest.optString("version", "1.0.0")
        val description = resolveMsg(manifest.optString("description", ""))
        val manifestVersion = manifest.optInt("manifest_version", 3)

        // Icons: prefer 128 -> 96 -> 64 -> 48 -> 32 -> 16
        val iconsObj = manifest.optJSONObject("icons")
        val iconPath = pickBestIcon(iconsObj, installDir)
            ?: pickBestIcon(manifest.optJSONObject("action")?.optJSONObject("default_icon"), installDir)
            ?: pickBestIcon(manifest.optJSONObject("browser_action")?.optJSONObject("default_icon"), installDir)

        // Popup path (MV3 action / MV2 browser_action / page_action)
        val popupPath = manifest.optJSONObject("action")?.optString("default_popup")?.takeIf { it.isNotBlank() }
            ?: manifest.optJSONObject("browser_action")?.optString("default_popup")?.takeIf { it.isNotBlank() }
            ?: manifest.optJSONObject("page_action")?.optString("default_popup")?.takeIf { it.isNotBlank() }

        // Options path
        val optionsPath = manifest.optString("options_page").takeIf { it.isNotBlank() }
            ?: manifest.optJSONObject("options_ui")?.optString("page")?.takeIf { it.isNotBlank() }

        // Background worker / scripts / page
        val bgObj = manifest.optJSONObject("background")
        val bgServiceWorker = bgObj?.optString("service_worker")?.takeIf { it.isNotBlank() }
        val bgPage = bgObj?.optString("page")?.takeIf { it.isNotBlank() }
        val bgScriptsList = when {
            bgServiceWorker != null -> listOf(bgServiceWorker)
            bgObj?.optJSONArray("scripts") != null -> bgObj.optJSONArray("scripts").toStringList()
            else -> emptyList()
        }

        // Permissions & host permissions
        val permissions = ArrayList<String>()
        val hostPermissions = ArrayList<String>()

        manifest.optJSONArray("permissions").toStringList().forEach { perm ->
            if (perm.contains("://") || perm == "<all_urls>") {
                hostPermissions.add(perm)
            } else {
                permissions.add(perm)
            }
        }
        manifest.optJSONArray("host_permissions").toStringList().forEach { host ->
            if (host !in hostPermissions) hostPermissions.add(host)
        }

        // Content scripts
        val contentScriptsJson = JSONArray()
        val csArr = manifest.optJSONArray("content_scripts")
        if (csArr != null) {
            for (i in 0 until csArr.length()) {
                val obj = csArr.optJSONObject(i) ?: continue
                val spec = ContentScriptSpec(
                    matches = obj.optJSONArray("matches").toStringList(),
                    excludeMatches = obj.optJSONArray("exclude_matches").toStringList(),
                    jsFiles = obj.optJSONArray("js").toStringList(),
                    cssFiles = obj.optJSONArray("css").toStringList(),
                    runAt = obj.optString("run_at", "document_idle"),
                    allFrames = obj.optBoolean("all_frames", false)
                )
                contentScriptsJson.put(spec.toJson())
            }
        }

        return InstalledExtensionEntity(
            id = extensionId,
            name = name,
            version = version,
            description = description,
            manifestVersion = manifestVersion,
            installDir = installDir.absolutePath,
            iconPath = iconPath,
            popupPath = popupPath,
            optionsPath = optionsPath,
            backgroundScriptJson = JSONArray(bgScriptsList).toString(),
            backgroundIsServiceWorker = bgServiceWorker != null,
            backgroundPage = bgPage,
            permissionsJson = JSONArray(permissions).toString(),
            hostPermissionsJson = JSONArray(hostPermissions).toString(),
            contentScriptsJson = contentScriptsJson.toString(),
            isEnabled = true,
            isPinned = true,
            siteAccessMode = SiteAccessMode.ALL_SITES.code,
            installedAt = System.currentTimeMillis()
        )
    }

    fun loadBestLocaleMessages(installDir: File, defaultLocale: String): Map<String, String> {
        val localesDir = File(installDir, "_locales")
        if (!localesDir.exists() || !localesDir.isDirectory) return emptyMap()

        val candidates = listOf(
            defaultLocale,
            "tr",
            "tr_TR",
            "en",
            "en_US",
            "en_GB"
        )

        val result = LinkedHashMap<String, String>()
        // Load default locale first, then overlay Turkish if present
        val ordered = listOfNotNull(
            File(localesDir, defaultLocale).takeIf { it.exists() },
            File(localesDir, "en").takeIf { it.exists() && defaultLocale != "en" },
            File(localesDir, "en_US").takeIf { it.exists() && defaultLocale != "en_US" },
            File(localesDir, "tr").takeIf { it.exists() },
            File(localesDir, "tr_TR").takeIf { it.exists() }
        ).distinctBy { it.name }

        if (ordered.isEmpty()) {
            localesDir.listFiles()?.firstOrNull { it.isDirectory && File(it, "messages.json").exists() }
                ?.let { mergeMessagesFile(File(it, "messages.json"), result) }
        } else {
            ordered.forEach { dir ->
                val msgFile = File(dir, "messages.json")
                if (msgFile.exists()) {
                    mergeMessagesFile(msgFile, result)
                }
            }
        }
        return result
    }

    private fun mergeMessagesFile(file: File, target: MutableMap<String, String>) {
        runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val msg = json.optJSONObject(key)?.optString("message") ?: continue
                if (msg.isNotBlank()) {
                    target[key] = msg
                    target[key.lowercase(Locale.ROOT)] = msg
                }
            }
        }
    }

    private fun pickBestIcon(iconsObj: JSONObject?, installDir: File): String? {
        if (iconsObj == null) return null
        val preferredSizes = listOf("128", "96", "64", "48", "32", "24", "19", "16")
        for (size in preferredSizes) {
            val rel = iconsObj.optString(size, "").trimStart('/')
            if (rel.isNotEmpty() && File(installDir, rel).exists()) {
                return File(installDir, rel).absolutePath
            }
        }
        val keys = iconsObj.keys()
        while (keys.hasNext()) {
            val rel = iconsObj.optString(keys.next(), "").trimStart('/')
            if (rel.isNotEmpty() && File(installDir, rel).exists()) {
                return File(installDir, rel).absolutePath
            }
        }
        return null
    }
}
