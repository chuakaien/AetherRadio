package com.chuakaien.aether.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

data class UpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val hasUpdate: Boolean,
    val assetName: String?,
    val downloadUrl: String?,
    val assetSize: Long?,
    val sha256Url: String?,
    val releaseUrl: String,
    val notes: String,
)

@Serializable
private data class GhAsset(
    val name: String = "",
    val browser_download_url: String = "",
    val size: Long = 0L,
)

@Serializable
private data class GhRelease(
    val tag_name: String = "",
    val html_url: String = "",
    val body: String? = null,
    val assets: List<GhAsset> = emptyList(),
)

object AppUpdater {

    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/chuakaien/AetherRadio/releases/latest"

    private val json = Json { ignoreUnknownKeys = true }

    fun parseSemver(raw: String): Triple<Long, Long, Long>? {
        val core = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        val parts = core.split('.')
        val major = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val minor = parts.getOrNull(1)?.toLongOrNull() ?: 0L
        val patch = parts.getOrNull(2)?.toLongOrNull() ?: 0L
        return Triple(major, minor, patch)
    }

    fun isNewerVersion(current: String, latest: String): Boolean {
        val cur = parseSemver(current) ?: return false
        val lat = parseSemver(latest) ?: return false
        return when {
            lat.first != cur.first -> lat.first > cur.first
            lat.second != cur.second -> lat.second > cur.second
            else -> lat.third > cur.third
        }
    }

    fun parseSha256Sums(content: String, assetName: String): String? {
        for (line in content.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val parts = trimmed.split(Regex("\\s+"), limit = 2)
            if (parts.size < 2) continue
            val hash = parts[0].trim()
            val name = parts[1].trim().removePrefix("*")
            if (name.equals(assetName, ignoreCase = true) &&
                hash.length == 64 &&
                hash.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            ) {
                return hash.lowercase()
            }
        }
        return null
    }

    fun isTrustedDownloadUrl(raw: String): Boolean {
        val parsed = raw.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "https") return false
        val host = parsed.host.lowercase()
        return host == "github.com" ||
            host == "api.github.com" ||
            host.endsWith(".githubusercontent.com")
    }

    suspend fun checkForUpdate(
        client: OkHttpClient,
        currentVersion: String,
    ): Result<UpdateInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(LATEST_RELEASE_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", StationRepository.USER_AGENT)
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("GitHub Releases returned HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                val release = json.decodeFromString<GhRelease>(body)
                val latest = release.tag_name.trim().removePrefix("v").removePrefix("V")
                val apkAsset = release.assets.firstOrNull {
                    it.name.lowercase().endsWith("-android.apk")
                }
                val shaAsset = release.assets.firstOrNull {
                    it.name.equals("SHA256SUMS.txt", ignoreCase = true)
                }
                UpdateInfo(
                    currentVersion = currentVersion,
                    latestVersion = latest,
                    hasUpdate = isNewerVersion(currentVersion, latest),
                    assetName = apkAsset?.name,
                    downloadUrl = apkAsset?.browser_download_url,
                    assetSize = apkAsset?.size,
                    sha256Url = shaAsset?.browser_download_url,
                    releaseUrl = release.html_url,
                    notes = release.body?.trim().orEmpty(),
                )
            }
        }
    }

    suspend fun downloadAndVerifyApk(
        context: Context,
        client: OkHttpClient,
        info: UpdateInfo,
        onProgress: (downloaded: Long, total: Long, stage: String) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val url = info.downloadUrl ?: throw IllegalStateException("No Android APK asset found")
            val assetName = info.assetName?.trim()
                ?.takeIf { it.isNotEmpty() && !it.contains('/') && !it.contains('\\') && !it.contains("..") }
                ?: throw IllegalStateException("Invalid APK filename")

            if (!isTrustedDownloadUrl(url)) {
                throw IllegalStateException("Refusing to download from untrusted host")
            }

            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            // Clean previous cached APKs so storage never accumulates
            updatesDir.listFiles()?.forEach { it.delete() }
            val outFile = File(updatesDir, assetName)

            onProgress(0L, info.assetSize ?: 0L, "Downloading...")
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", StationRepository.USER_AGENT)
                .get()
                .build()

            val digest = MessageDigest.getInstance("SHA-256")
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Download failed with HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IllegalStateException("Empty download response")
                val total = body.contentLength().takeIf { it > 0 } ?: (info.assetSize ?: 0L)
                var downloaded = 0L
                var lastEmitMs = 0L

                body.byteStream().use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 120L || (total > 0 && downloaded >= total)) {
                                onProgress(downloaded, total, "Downloading...")
                                lastEmitMs = now
                            }
                        }
                        output.flush()
                    }
                }
            }

            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            val shaUrl = info.sha256Url
            if (!shaUrl.isNullOrBlank()) {
                if (!isTrustedDownloadUrl(shaUrl)) {
                    outFile.delete()
                    throw IllegalStateException("Untrusted checksum URL")
                }
                onProgress(100L, 100L, "Verifying SHA-256...")
                val shaReq = Request.Builder()
                    .url(shaUrl)
                    .header("User-Agent", StationRepository.USER_AGENT)
                    .get()
                    .build()
                val sumsText = client.newCall(shaReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("Failed to fetch SHA256SUMS.txt (HTTP ${resp.code})")
                    }
                    resp.body?.string().orEmpty()
                }
                val expected = parseSha256Sums(sumsText, assetName)
                if (expected != null && !expected.equals(actualHash, ignoreCase = true)) {
                    outFile.delete()
                    throw IllegalStateException("SHA-256 checksum mismatch")
                }
            }

            outFile
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun buildInstallUnknownAppsIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun buildInstallApkIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
