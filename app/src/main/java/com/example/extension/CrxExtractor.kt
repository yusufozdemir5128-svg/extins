package com.example.extension

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Downloads real .crx packages directly from Google's official Chrome update server
 * (triggered exclusively when the user clicks the Chrome Web Store install button),
 * streams safely to disk, strips CRX2 / CRX3 binary headers, and unpacks ZIP contents.
 */
class CrxExtractor {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    companion object {
        const val DESKTOP_CHROME_VERSION = "131.0.6778.204"
        const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun buildCrxCandidateUrls(extensionId: String): List<String> = listOf(
            "https://clients2.google.com/service/update2/crx" +
                "?response=redirect" +
                "&prodversion=$DESKTOP_CHROME_VERSION" +
                "&os=win&arch=x64&os_arch=x86_64&nacl_arch=x86-64" +
                "&prod=chromecrx&prodchannel=stable&lang=tr" +
                "&acceptformat=crx2,crx3" +
                "&x=id%3D${extensionId}%26installsource%3Dondemand%26uc",
            "https://clients2.google.com/service/update2/crx" +
                "?response=redirect" +
                "&prodversion=130.0.6723.70" +
                "&acceptformat=crx2,crx3" +
                "&x=id%3D${extensionId}%26uc"
        )

        private val EXT_ID_REGEX = Regex("^[a-p]{32}$")
        private val URL_EXT_ID_REGEX = Regex("/([a-p]{32})(?:[/?#]|$)")

        fun isValidExtensionId(id: String): Boolean = EXT_ID_REGEX.matches(id.trim())

        fun extractExtensionIdFromUrl(url: String): String? {
            if (!url.contains("chromewebstore.google.com") && !url.contains("chrome.google.com/webstore")) {
                return null
            }
            return URL_EXT_ID_REGEX.find(url)?.groupValues?.getOrNull(1)
        }
    }

    suspend fun downloadAndUnpack(
        extensionId: String,
        targetDir: File,
        explicitCrxUrl: String? = null,
        onProgress: (percent: Int, downloadedBytes: Long) -> Unit = { _, _ -> },
        onExtracting: () -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        val tempCrx = File(targetDir.parentFile, "${extensionId}.download.crx")
        val stagingDir = File(targetDir.parentFile, "${extensionId}.staging")

        try {
            require(isValidExtensionId(extensionId)) {
                "Geçersiz eklenti kimliği: $extensionId"
            }

            val candidates = buildList {
                if (!explicitCrxUrl.isNullOrBlank() && explicitCrxUrl.startsWith("https://")) {
                    add(explicitCrxUrl)
                }
                addAll(buildCrxCandidateUrls(extensionId))
            }.distinct()

            var downloadedOk = false
            var lastErrorMsg = "Mağaza paketi indirilemedi."

            for (url in candidates) {
                currentCoroutineContext().ensureActive()
                if (tempCrx.exists()) tempCrx.delete()

                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", DESKTOP_CHROME_UA)
                    .header("Accept", "application/x-chrome-extension,application/octet-stream,*/*")
                    .header("Accept-Language", "tr-TR,tr;q=0.9,en-US;q=0.8,en;q=0.7")
                    .header("Referer", "https://chromewebstore.google.com/")
                    .build()

                try {
                    client.newCall(request).execute().use { response ->
                        if (response.code == 204) {
                            lastErrorMsg = "Google bu eklenti için paket döndürmedi (HTTP 204)."
                            return@use
                        }
                        if (!response.isSuccessful) {
                            lastErrorMsg = "Mağaza paketi indirilemedi (HTTP ${response.code})."
                            return@use
                        }
                        val body = response.body ?: run {
                            lastErrorMsg = "Boş yanıt alındı."
                            return@use
                        }
                        val totalBytes = body.contentLength()
                        var downloaded = 0L
                        var lastReportMs = 0L

                        tempCrx.parentFile?.mkdirs()
                        body.byteStream().use { input ->
                            FileOutputStream(tempCrx).use { output ->
                                val buffer = ByteArray(16 * 1024)
                                var read: Int
                                while (input.read(buffer).also { read = it } != -1) {
                                    currentCoroutineContext().ensureActive()
                                    output.write(buffer, 0, read)
                                    downloaded += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastReportMs >= 80L) {
                                        lastReportMs = now
                                        val pct = if (totalBytes > 0) {
                                            ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                                        } else {
                                            -1
                                        }
                                        onProgress(pct, downloaded)
                                    }
                                }
                            }
                        }

                        if (downloaded >= 16L) {
                            onProgress(100, downloaded)
                            downloadedOk = true
                        } else {
                            lastErrorMsg = "İndirilen paket boş veya çok küçük."
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    lastErrorMsg = e.message ?: "Bağlantı hatası."
                }

                if (downloadedOk) break
            }

            if (!downloadedOk || !tempCrx.exists() || tempCrx.length() < 16L) {
                return@withContext Result.failure(IllegalStateException(lastErrorMsg))
            }

            currentCoroutineContext().ensureActive()
            onExtracting()

            val zipOffset = findZipPayloadOffset(tempCrx)
                ?: return@withContext Result.failure(
                    IllegalStateException("CRX paket başlığı çözümlenemedi. Bu öğe bir tema veya desteklenmeyen paket olabilir.")
                )

            if (stagingDir.exists()) stagingDir.deleteRecursively()
            stagingDir.mkdirs()

            val canonicalTarget = stagingDir.canonicalPath + File.separator
            var extractedAny = false

            FileInputStream(tempCrx).use { fis ->
                var remaining = zipOffset
                while (remaining > 0) {
                    val skipped = fis.skip(remaining)
                    if (skipped <= 0) {
                        if (fis.read() == -1) break
                        remaining -= 1
                    } else {
                        remaining -= skipped
                    }
                }
                ZipInputStream(BufferedInputStream(fis, 32 * 1024)).use { zis ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val entry = zis.nextEntry ?: break
                        val entryName = entry.name.replace('\\', '/')
                        val outFile = File(stagingDir, entryName)
                        val canonicalOut = outFile.canonicalPath
                        if (!canonicalOut.startsWith(canonicalTarget) && canonicalOut != stagingDir.canonicalPath) {
                            zis.closeEntry()
                            continue
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                var len: Int
                                while (zis.read(buf).also { len = it } != -1) {
                                    fos.write(buf, 0, len)
                                }
                            }
                            extractedAny = true
                        }
                        zis.closeEntry()
                    }
                }
            }

            if (!extractedAny || !File(stagingDir, "manifest.json").exists()) {
                stagingDir.deleteRecursively()
                return@withContext Result.failure(
                    IllegalStateException("Eklenti paketinde manifest.json dosyası bulunamadı.")
                )
            }

            if (targetDir.exists()) targetDir.deleteRecursively()
            if (!stagingDir.renameTo(targetDir)) {
                stagingDir.copyRecursively(targetDir, overwrite = true)
                stagingDir.deleteRecursively()
            }

            Result.success(targetDir)
        } catch (ce: CancellationException) {
            stagingDir.deleteRecursively()
            throw ce
        } catch (e: Throwable) {
            stagingDir.deleteRecursively()
            Result.failure(e)
        } finally {
            if (tempCrx.exists()) tempCrx.delete()
        }
    }

    /**
     * Parses CRX2 and CRX3 headers from file without loading the entire package into memory.
     */
    private fun findZipPayloadOffset(file: File): Long? {
        val fileLen = file.length()
        if (fileLen < 12L) return null

        RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(16.coerceAtMost(fileLen.toInt()))
            raf.readFully(header)

            if (header[0] == 'C'.code.toByte() &&
                header[1] == 'r'.code.toByte() &&
                header[2] == '2'.code.toByte() &&
                header[3] == '4'.code.toByte()
            ) {
                val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                val version = bb.getInt(4)
                if (version == 3) {
                    val headerSize = bb.getInt(8).toLong() and 0xFFFFFFFFL
                    val offset = 12L + headerSize
                    if (offset < fileLen - 4L && checkZipMagicAt(raf, offset)) {
                        return offset
                    }
                } else if (version == 2 && header.size >= 16) {
                    val pubKeyLen = bb.getInt(8).toLong() and 0xFFFFFFFFL
                    val sigLen = bb.getInt(12).toLong() and 0xFFFFFFFFL
                    val offset = 16L + pubKeyLen + sigLen
                    if (offset < fileLen - 4L && checkZipMagicAt(raf, offset)) {
                        return offset
                    }
                }
            }

            if (isZipMagic(header, 0)) return 0L

            // Fallback scan within first 256 KB
            val scanLen = minOf(fileLen, 256L * 1024L).toInt()
            val scanBuf = ByteArray(scanLen)
            raf.seek(0)
            raf.readFully(scanBuf)
            for (i in 0 until scanLen - 4) {
                if (isZipMagic(scanBuf, i)) return i.toLong()
            }
        }
        return null
    }

    private fun checkZipMagicAt(raf: RandomAccessFile, offset: Long): Boolean {
        val m = ByteArray(4)
        raf.seek(offset)
        raf.readFully(m)
        return isZipMagic(m, 0)
    }

    private fun isZipMagic(bytes: ByteArray, offset: Int): Boolean {
        return offset + 3 < bytes.size &&
            bytes[offset] == 0x50.toByte() &&
            bytes[offset + 1] == 0x4B.toByte() &&
            bytes[offset + 2] == 0x03.toByte() &&
            bytes[offset + 3] == 0x04.toByte()
    }
}
