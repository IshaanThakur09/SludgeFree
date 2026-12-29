package com.nofudge.app.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.nofudge.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val tagName: String,
    val version: String,
    val title: String,
    val notes: String,
    val publishedAt: String,
    val htmlUrl: String,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val expectedSha256: String?,
    val sha256AssetUrl: String?,
    val sha256Source: String?
)

sealed class UpdateCheckOutcome {
    data class UpToDate(val checkedAtMs: Long, val etag: String, val rawJson: String) : UpdateCheckOutcome()
    data class NoRelease(val checkedAtMs: Long) : UpdateCheckOutcome()
    data class UpdateAvailable(
        val release: ReleaseInfo,
        val checkedAtMs: Long,
        val etag: String,
        val rawJson: String
    ) : UpdateCheckOutcome()
    data class Failed(val message: String) : UpdateCheckOutcome()
}

sealed class UpdateState {
    data object Idle : UpdateState()
    data object Checking : UpdateState()
    data class UpToDate(val checkedAtMs: Long) : UpdateState()
    data class NoRelease(val checkedAtMs: Long) : UpdateState()
    data class Available(val release: ReleaseInfo) : UpdateState()
    data class Downloading(
        val release: ReleaseInfo,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val progress: Float?
    ) : UpdateState()
    data class Verifying(val release: ReleaseInfo) : UpdateState()
    data class ReadyToInstall(
        val release: ReleaseInfo,
        val apkPath: String,
        val sha256Verified: Boolean,
        val needsInstallPermission: Boolean
    ) : UpdateState()
    data class Error(val message: String, val retryRelease: ReleaseInfo? = null) : UpdateState()
}

data class ParsedVersion(
    val core: List<Int>,
    val preRelease: String?
) : Comparable<ParsedVersion> {
    override fun compareTo(other: ParsedVersion): Int {
        val maxLen = maxOf(core.size, other.core.size)
        for (i in 0 until maxLen) {
            val a = core.getOrElse(i) { 0 }
            val b = other.core.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        val aPre = preRelease
        val bPre = other.preRelease
        return when {
            aPre == null && bPre == null -> 0
            aPre == null -> 1 // stable > prerelease
            bPre == null -> -1
            else -> comparePreRelease(aPre, bPre)
        }
    }

    private fun comparePreRelease(a: String, b: String): Int {
        val aParts = a.split(".")
        val bParts = b.split(".")
        val max = maxOf(aParts.size, bParts.size)
        for (i in 0 until max) {
            val ap = aParts.getOrNull(i) ?: return -1
            val bp = bParts.getOrNull(i) ?: return 1
            if (ap == bp) continue
            val ai = ap.toIntOrNull()
            val bi = bp.toIntOrNull()
            return when {
                ai != null && bi != null -> ai.compareTo(bi)
                ai != null -> -1
                bi != null -> 1
                else -> ap.compareTo(bp, ignoreCase = true)
            }
        }
        return 0
    }
}

sealed class DownloadVerifyResult {
    data class Ready(val apkFile: File, val sha256Verified: Boolean) : DownloadVerifyResult()
    data class Failed(val message: String) : DownloadVerifyResult()
}

/**
 * GitHub Releases self-updater for release builds only:
 * - Checks releases/latest with ETag support on auto-check (12h throttle).
 * - Streams APK to cacheDir/updates/ over HTTPS with strict host allowlist.
 * - Verifies byte size, SHA-256 (asset digest, .sha256 sidecar, or release body),
 *   packageName, longVersionCode, and signing certificate before launching installer.
 */
class AppUpdater {

    private val ipv4FirstDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            val v4 = all.filterIsInstance<Inet4Address>()
            val rest = all.filterNot { it is Inet4Address }
            return v4 + rest
        }
    }

    private val apiClient = OkHttpClient.Builder()
        .dns(ipv4FirstDns)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .dns(ipv4FirstDns)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun checkForUpdates(
        currentVersionName: String,
        manual: Boolean,
        cachedEtag: String,
        cachedJson: String
    ): UpdateCheckOutcome = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        try {
            val reqBuilder = Request.Builder()
                .url(RELEASES_LATEST_URL)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "SludgeFree-Android/${BuildConfig.VERSION_NAME}")
            if (!manual && cachedEtag.isNotBlank() && cachedJson.isNotBlank()) {
                reqBuilder.header("If-None-Match", cachedEtag)
            }

            apiClient.newCall(reqBuilder.build()).execute().use { resp ->
                when (resp.code) {
                    404 -> UpdateCheckOutcome.NoRelease(now)
                    304 -> {
                        if (cachedJson.isBlank()) {
                            return@withContext UpdateCheckOutcome.Failed("Empty cached release metadata.")
                        }
                        evaluateReleaseJson(cachedJson, currentVersionName, now, cachedEtag)
                    }
                    403, 429 -> {
                        val remaining = resp.header("X-RateLimit-Remaining")
                        val msg = if (remaining == "0" || resp.code == 429) {
                            "GitHub rate limit reached. Try again later."
                        } else {
                            "Update check denied (HTTP ${resp.code})."
                        }
                        UpdateCheckOutcome.Failed(msg)
                    }
                    in 200..299 -> {
                        val body = resp.body?.string().orEmpty()
                        if (body.isBlank()) {
                            return@withContext UpdateCheckOutcome.Failed("Empty response from GitHub.")
                        }
                        val etag = resp.header("ETag").orEmpty()
                        evaluateReleaseJson(body, currentVersionName, now, etag)
                    }
                    else -> UpdateCheckOutcome.Failed("GitHub returned HTTP ${resp.code}.")
                }
            }
        } catch (e: Exception) {
            UpdateCheckOutcome.Failed(e.message?.takeIf { it.isNotBlank() } ?: "Couldn't reach GitHub.")
        }
    }

    private fun evaluateReleaseJson(
        rawJson: String,
        currentVersionName: String,
        checkedAtMs: Long,
        etag: String
    ): UpdateCheckOutcome {
        val release = parseLatestReleaseJson(
            rawJson = rawJson,
            supportedAbis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        ) ?: return UpdateCheckOutcome.UpToDate(checkedAtMs, etag, rawJson)

        return if (isNewerVersion(release.tagName, currentVersionName)) {
            UpdateCheckOutcome.UpdateAvailable(release, checkedAtMs, etag, rawJson)
        } else {
            UpdateCheckOutcome.UpToDate(checkedAtMs, etag, rawJson)
        }
    }

    suspend fun downloadAndVerify(
        context: Context,
        release: ReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long, progress: Float?) -> Unit,
        onVerifying: () -> Unit
    ): DownloadVerifyResult = withContext(Dispatchers.IO) {
        if (!isAllowedDownloadUrl(release.apkUrl)) {
            return@withContext DownloadVerifyResult.Failed("Blocked untrusted download URL.")
        }
        if (release.apkSizeBytes > MAX_APK_BYTES) {
            return@withContext DownloadVerifyResult.Failed("APK exceeds maximum allowed size (${formatBytes(MAX_APK_BYTES)}).")
        }

        val updatesDir = File(context.cacheDir, UPDATES_DIR_NAME).apply { mkdirs() }
        val safeName = sanitizeApkFileName(release.apkName)
        val finalFile = File(updatesDir, safeName)
        val partFile = File(updatesDir, "$safeName.part")
        if (finalFile.canonicalFile.parentFile != updatesDir.canonicalFile ||
            partFile.canonicalFile.parentFile != updatesDir.canonicalFile
        ) {
            return@withContext DownloadVerifyResult.Failed("Invalid target file path.")
        }

        // Remove leftovers from other versions while keeping this version's .part for resume.
        updatesDir.listFiles()?.forEach { file ->
            if (file.isFile && file != finalFile && file != partFile) {
                file.delete()
            }
        }
        if (release.apkSizeBytes > 0L && partFile.exists() && partFile.length() > release.apkSizeBytes) {
            partFile.delete()
        }

        try {
            val expectedSha = resolveExpectedSha256(release)
            val job = currentCoroutineContext()[Job]
            val already = if (partFile.exists()) partFile.length() else 0L
            val needDownload = !(release.apkSizeBytes > 0L && already == release.apkSizeBytes)

            if (needDownload) {
                openHttpsGetWithRedirects(downloadClient, release.apkUrl, job, rangeStart = already).use { resp ->
                    if (resp.code == 416 && already > 0L) {
                        // Server says partial file already holds the full APK; proceed to verify.
                    } else {
                        if (!resp.isSuccessful) {
                            return@withContext DownloadVerifyResult.Failed("Download failed (HTTP ${resp.code}).")
                        }
                        val body = resp.body ?: return@withContext DownloadVerifyResult.Failed("Empty download response.")
                        val resumed = resp.code == 206 && already > 0L
                        val startOffset = if (resumed) already else 0L
                        val contentLength = body.contentLength()
                        val totalBytes = when {
                            release.apkSizeBytes > 0L -> release.apkSizeBytes
                            contentLength > 0L -> startOffset + contentLength
                            else -> -1L
                        }
                        if (contentLength > MAX_APK_BYTES || (totalBytes > MAX_APK_BYTES)) {
                            return@withContext DownloadVerifyResult.Failed("Download exceeds maximum allowed size.")
                        }

                        var downloaded = startOffset
                        var lastPct = -1
                        var lastEmitMs = 0L
                        val buffer = ByteArray(16 * 1024)

                        body.byteStream().use { input ->
                            FileOutputStream(partFile, resumed).use { output ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    downloaded += read
                                    if (downloaded > MAX_APK_BYTES) {
                                        throw IllegalStateException("Download exceeded maximum allowed size.")
                                    }
                                    output.write(buffer, 0, read)

                                    val pct = if (totalBytes > 0L) ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else -1
                                    val now = System.currentTimeMillis()
                                    if (pct != lastPct || now - lastEmitMs >= 150L) {
                                        lastPct = pct
                                        lastEmitMs = now
                                        val progress = if (totalBytes > 0L) (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
                                        onProgress(downloaded, totalBytes, progress)
                                    }
                                }
                                output.flush()
                            }
                        }
                    }
                }
            }

            onVerifying()

            val downloadedBytes = partFile.length()
            if (release.apkSizeBytes > 0L && downloadedBytes != release.apkSizeBytes) {
                partFile.delete()
                return@withContext DownloadVerifyResult.Failed(
                    "Incomplete download (${formatBytes(downloadedBytes)} of ${formatBytes(release.apkSizeBytes)})."
                )
            }

            // Always hash the complete file so resumed downloads are verified end-to-end.
            val actualSha = computeSha256Hex(partFile)
            var shaVerified = false
            if (expectedSha != null) {
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    partFile.delete()
                    return@withContext DownloadVerifyResult.Failed("SHA-256 verification failed. Update deleted.")
                }
                shaVerified = true
            }

            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }

            val archiveError = verifyApkArchive(context, finalFile)
            if (archiveError != null) {
                finalFile.delete()
                return@withContext DownloadVerifyResult.Failed(archiveError)
            }

            DownloadVerifyResult.Ready(finalFile, sha256Verified = shaVerified)
        } catch (ce: kotlinx.coroutines.CancellationException) {
            // Keep .part on cancel so the next attempt can resume via HTTP Range.
            throw ce
        } catch (e: Exception) {
            DownloadVerifyResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: "Update download failed.")
        }
    }

    private suspend fun resolveExpectedSha256(release: ReleaseInfo): String? {
        if (!release.expectedSha256.isNullOrBlank()) return release.expectedSha256.lowercase(Locale.US)
        val shaUrl = release.sha256AssetUrl ?: return null
        if (!isAllowedDownloadUrl(shaUrl)) return null
        return runCatching {
            val job = currentCoroutineContext()[Job]
            openHttpsGetWithRedirects(apiClient, shaUrl, job).use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body ?: return@use null
                if (body.contentLength() > MAX_CHECKSUM_BYTES) return@use null
                val bytes = body.byteStream().use { input ->
                    val chunk = ByteArray(MAX_CHECKSUM_BYTES + 1)
                    var total = 0
                    while (total < chunk.size) {
                        val r = input.read(chunk, total, chunk.size - total)
                        if (r == -1) break
                        total += r
                    }
                    if (total > MAX_CHECKSUM_BYTES) null else chunk.copyOf(total)
                } ?: return@use null
                parseSha256Text(bytes.toString(Charsets.UTF_8), release.apkName)
            }
        }.getOrNull()
    }

    private fun openHttpsGetWithRedirects(
        client: OkHttpClient,
        initialUrl: String,
        job: Job?,
        rangeStart: Long = 0L
    ): Response {
        var currentUrl = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (!isAllowedDownloadUrl(currentUrl)) {
                throw IllegalStateException("Blocked redirect to untrusted URL.")
            }
            val req = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", "SludgeFree-Android/${BuildConfig.VERSION_NAME}")
                .apply {
                    if (rangeStart > 0L) header("Range", "bytes=$rangeStart-")
                }
                .build()
            val call = client.newCall(req)
            val handle = job?.invokeOnCompletion { cause -> if (cause != null) call.cancel() }
            val resp = try {
                call.execute()
            } catch (e: Exception) {
                handle?.dispose()
                throw e
            }
            if (resp.code in setOf(301, 302, 303, 307, 308)) {
                val location = resp.header("Location")
                resp.close()
                handle?.dispose()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Redirect missing Location header.")
                }
                val resolved = currentUrl.toHttpUrlOrNull()?.resolve(location)?.toString()
                    ?: throw IllegalStateException("Invalid redirect URL.")
                currentUrl = resolved
                continue
            }
            return resp
        }
        throw IllegalStateException("Too many redirects while downloading update.")
    }

    private fun verifyApkArchive(context: Context, apkFile: File): String? {
        return try {
            val pm = context.packageManager
            val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            val archiveInfo = getPackageArchiveInfoCompat(pm, apkFile.absolutePath, flag)
                ?: return "Downloaded file isn't a valid Android APK."

            if (archiveInfo.packageName != context.packageName) {
                return "APK package mismatch (${archiveInfo.packageName})."
            }

            val installedInfo = getPackageInfoCompat(pm, context.packageName, flag)
            val installedCode = getLongVersionCodeCompat(installedInfo)
            val archiveCode = getLongVersionCodeCompat(archiveInfo)
            if (archiveCode <= installedCode) {
                return "Downloaded APK versionCode ($archiveCode) isn't newer than installed ($installedCode)."
            }

            val installedCerts = extractSignerSha256s(installedInfo)
            val archiveCerts = extractSignerSha256s(archiveInfo)
            if (installedCerts.isEmpty() || archiveCerts.isEmpty() || installedCerts != archiveCerts) {
                return "APK signing certificate doesn't match the installed app."
            }

            null
        } catch (e: Exception) {
            e.message?.takeIf { it.isNotBlank() } ?: "Couldn't verify downloaded APK."
        }
    }

    fun cleanupOldApks(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, UPDATES_DIR_NAME)
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { file ->
                    if (file.isFile && (file.name.endsWith(".apk") || file.name.endsWith(".part"))) {
                        file.delete()
                    }
                }
            }
        }
    }

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    fun buildUnknownSourcesIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildInstallIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun buildReleasePageIntent(url: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    private fun getPackageArchiveInfoCompat(pm: PackageManager, path: String, flags: Int): PackageInfo? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageArchiveInfo(path, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageArchiveInfo(path, flags)
        }

    private fun getPackageInfoCompat(pm: PackageManager, packageName: String, flags: Int): PackageInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, flags)
        }

    private fun getLongVersionCodeCompat(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

    private fun extractSignerSha256s(info: PackageInfo): Set<String> {
        val sigBytes: List<ByteArray> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            signingInfo.apkContentsSigners?.map { it.toByteArray() }.orEmpty()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.map { it.toByteArray() }.orEmpty()
        }
        return sigBytes.map { bytes ->
            MessageDigest.getInstance("SHA-256").digest(bytes).toHexLower()
        }.toSet()
    }

    companion object {
        const val GITHUB_OWNER = "IshaanThakur09"
        const val GITHUB_REPO = "SludgeFree"
        const val RELEASES_LATEST_URL = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
        const val CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L
        private const val UPDATES_DIR_NAME = "updates"
        private const val MAX_APK_BYTES = 100L * 1024L * 1024L
        private const val MAX_CHECKSUM_BYTES = 64 * 1024
        private const val MAX_REDIRECTS = 5

        private val ALLOWED_HOSTS = setOf(
            "github.com",
            "api.github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "raw.githubusercontent.com"
        )

        private val VERSION_REGEX = Regex("^[vV]?([0-9]+(?:\\.[0-9]+)*)(?:-([0-9A-Za-z.-]+))?(?:\\+[0-9A-Za-z.-]+)?$")
        private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")
        private val BODY_SHA256_REGEX = Regex("(?im)^\\s*(?:[-*]\\s*)?sha-?256\\s*[:=]\\s*`?([0-9a-fA-F]{64})`?\\b")
        private val KNOWN_ABI_TOKENS = listOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86")

        fun parseVersion(raw: String): ParsedVersion? {
            val match = VERSION_REGEX.matchEntire(raw.trim()) ?: return null
            val core = match.groupValues[1].split(".").map { it.toIntOrNull() ?: return null }
            val pre = match.groupValues[2].takeIf { it.isNotEmpty() }
            return ParsedVersion(core = core, preRelease = pre)
        }

        fun isNewerVersion(candidateTag: String, currentVersion: String): Boolean {
            val cand = parseVersion(candidateTag) ?: return false
            val curr = parseVersion(currentVersion) ?: return false
            return cand > curr
        }

        fun isAllowedDownloadUrl(rawUrl: String): Boolean {
            val url = rawUrl.trim().toHttpUrlOrNull() ?: return false
            if (!url.isHttps) return false
            if (url.username.isNotEmpty() || url.password.isNotEmpty()) return false
            return url.host.lowercase(Locale.US) in ALLOWED_HOSTS
        }

        fun sanitizeApkFileName(rawName: String): String {
            val base = rawName.substringAfterLast('/').substringAfterLast('\\')
            val cleaned = base.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.', '_')
            val withName = cleaned.ifBlank { "sludgefree-update.apk" }
            return if (withName.endsWith(".apk", ignoreCase = true)) withName else "$withName.apk"
        }

        fun parseDigestField(rawDigest: String?): String? {
            val d = rawDigest?.trim().orEmpty()
            if (d.isEmpty()) return null
            val hex = if (d.startsWith("sha256:", ignoreCase = true)) d.substring(7).trim() else d
            return if (SHA256_HEX_REGEX.matches(hex)) hex.lowercase(Locale.US) else null
        }

        fun parseSha256Text(text: String, expectedApkName: String? = null): String? {
            val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            if (lines.isEmpty()) return null

            val target = expectedApkName?.substringAfterLast('/')?.trim()
            if (!target.isNullOrEmpty()) {
                for (line in lines) {
                    val m = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$").matchEntire(line)
                    if (m != null) {
                        val filePart = m.groupValues[2].trim().substringAfterLast('/')
                        if (filePart.equals(target, ignoreCase = true)) {
                            return m.groupValues[1].lowercase(Locale.US)
                        }
                    }
                }
            }

            if (lines.size == 1) {
                val single = lines[0]
                if (SHA256_HEX_REGEX.matches(single)) return single.lowercase(Locale.US)
                val m = Regex("^([0-9a-fA-F]{64})\\s+\\*?.+$").matchEntire(single)
                if (m != null) return m.groupValues[1].lowercase(Locale.US)
            }
            return null
        }

        fun parseSha256FromBody(body: String): String? {
            val match = BODY_SHA256_REGEX.find(body) ?: return null
            return match.groupValues[1].lowercase(Locale.US)
        }

        fun parseLatestReleaseJson(
            rawJson: String,
            supportedAbis: List<String> = emptyList()
        ): ReleaseInfo? {
            val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
            if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) return null

            val tagName = obj.optString("tag_name").trim()
            if (parseVersion(tagName) == null) return null
            val version = tagName.removePrefix("v").removePrefix("V")
            val title = obj.optString("name").trim().ifBlank { tagName }
            val notes = obj.optString("body").trim()
            val publishedAt = obj.optString("published_at").trim()
            val htmlUrl = obj.optString("html_url").trim().takeIf { isAllowedDownloadUrl(it) }
                ?: "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases"

            val assets = obj.optJSONArray("assets") ?: return null
            data class RawAsset(val name: String, val url: String, val size: Long, val digest: String?)
            val apkAssets = mutableListOf<RawAsset>()
            val checksumAssets = mutableListOf<RawAsset>()

            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name").trim()
                val url = a.optString("browser_download_url").trim()
                val state = a.optString("state", "uploaded")
                if (name.isEmpty() || !state.equals("uploaded", ignoreCase = true) || !isAllowedDownloadUrl(url)) continue
                val size = a.optLong("size", -1L)
                val digest = parseDigestField(if (a.isNull("digest")) null else a.optString("digest"))
                when {
                    name.endsWith(".apk", ignoreCase = true) -> apkAssets.add(RawAsset(name, url, size, digest))
                    name.endsWith(".sha256", ignoreCase = true) ||
                        name.equals("checksums.txt", ignoreCase = true) ||
                        name.equals("SHA256SUMS", ignoreCase = true) -> checksumAssets.add(RawAsset(name, url, size, null))
                }
            }

            if (apkAssets.isEmpty()) return null
            val chosen = selectBestApk(apkAssets.map { it.name }, supportedAbis)
                ?.let { pickedName -> apkAssets.firstOrNull { it.name == pickedName } }
                ?: apkAssets.first()

            val companionShaUrl = checksumAssets.firstOrNull {
                it.name.equals("${chosen.name}.sha256", ignoreCase = true)
            }?.url ?: checksumAssets.firstOrNull {
                it.name.equals("checksums.txt", ignoreCase = true) || it.name.equals("SHA256SUMS", ignoreCase = true)
            }?.url

            val bodySha = parseSha256FromBody(notes)
            val expectedSha: String?
            val shaSource: String?
            when {
                chosen.digest != null -> {
                    expectedSha = chosen.digest
                    shaSource = "GitHub asset digest"
                }
                companionShaUrl != null -> {
                    expectedSha = null
                    shaSource = "SHA-256 checksum asset"
                }
                bodySha != null -> {
                    expectedSha = bodySha
                    shaSource = "Release notes"
                }
                else -> {
                    expectedSha = null
                    shaSource = null
                }
            }

            return ReleaseInfo(
                tagName = tagName,
                version = version,
                title = title,
                notes = notes,
                publishedAt = publishedAt,
                htmlUrl = htmlUrl,
                apkName = chosen.name,
                apkUrl = chosen.url,
                apkSizeBytes = chosen.size,
                expectedSha256 = expectedSha,
                sha256AssetUrl = if (chosen.digest == null) companionShaUrl else null,
                sha256Source = shaSource
            )
        }

        private fun selectBestApk(names: List<String>, supportedAbis: List<String>): String? {
            if (names.isEmpty()) return null
            val nonDebug = names.filterNot { it.contains("debug", ignoreCase = true) }
            val pool = nonDebug.ifEmpty { names }

            val universal = pool.filter { name -> KNOWN_ABI_TOKENS.none { abi -> name.contains(abi, ignoreCase = true) } }
            for (abi in supportedAbis) {
                val abiMatch = pool.firstOrNull { it.contains(abi, ignoreCase = true) }
                if (abiMatch != null) return abiMatch
            }
            return universal.firstOrNull {
                it.contains("sludgefree", ignoreCase = true) || it.contains("nofudge", ignoreCase = true)
            } ?: universal.firstOrNull() ?: pool.first()
        }

        fun computeSha256Hex(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read == -1) break
                    md.update(buf, 0, read)
                }
            }
            return md.digest().toHexLower()
        }

        fun formatBytes(bytes: Long): String {
            if (bytes < 0L) return "Unknown size"
            return when {
                bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
                bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
                else -> "$bytes B"
            }
        }

        fun formatRelativeTime(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
            if (timestampMs <= 0L) return "Never checked"
            val diffSec = ((nowMs - timestampMs) / 1000L).coerceAtLeast(0L)
            return when {
                diffSec < 60L -> "Checked just now"
                diffSec < 3600L -> "Checked ${diffSec / 60L}m ago"
                diffSec < 86_400L -> "Checked ${diffSec / 3600L}h ago"
                else -> "Checked ${diffSec / 86_400L}d ago"
            }
        }

        private fun ByteArray.toHexLower(): String {
            val hex = "0123456789abcdef"
            val out = CharArray(size * 2)
            for (i in indices) {
                val v = this[i].toInt() and 0xFF
                out[i * 2] = hex[v ushr 4]
                out[i * 2 + 1] = hex[v and 0x0F]
            }
            return String(out)
        }
    }
}
