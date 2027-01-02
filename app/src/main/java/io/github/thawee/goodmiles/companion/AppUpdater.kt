package io.github.thawee.goodmiles.companion

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest

data class CompanionUpdateManifest(
    val schemaVersion: Int,
    val versionCode: Int,
    val versionName: String,
    val tag: String,
    val size: Long,
    val sha256: String,
    val url: String,
)

sealed interface UpdateCheckResult {
    data class Available(val manifest: CompanionUpdateManifest) : UpdateCheckResult
    data object UpToDate : UpdateCheckResult
    data class Failed(val reason: String) : UpdateCheckResult
}

sealed interface InstallLaunchResult {
    data object Launched : InstallLaunchResult
    data object NeedsPermission : InstallLaunchResult
    data class Failed(val reason: String) : InstallLaunchResult
}

/**
 * Self-updater for Goodmiles Roam using GitHub Releases download permalinks
 * (zero REST API rate limit) with strict host pinning, size ceiling, and SHA-256 verification.
 */
object AppUpdater {
    const val RELEASES_PAGE_URL = "https://github.com/thawee/goodmiles-roam/releases"
    const val MANIFEST_URL = "$RELEASES_PAGE_URL/latest/download/goodmiles-roam-update.json"
    private const val ALLOWED_DOWNLOAD_PREFIX = "$RELEASES_PAGE_URL/download/"
    private const val LEGACY_DOWNLOAD_PREFIX = "https://github.com/thawee/goodmiles-companion/releases/download/"
    private const val MAX_APK_BYTES = 200L * 1024L * 1024L
    private val SHA256_REGEX = Regex("^[0-9a-f]{64}$")

    fun parseUpdateManifest(jsonText: String): CompanionUpdateManifest? {
        val obj = runCatching { SimpleJson.parseObject(jsonText) }.getOrNull() ?: return null
        val schema = obj.intVal("schemaVersion") ?: return null
        val code = obj.intVal("versionCode") ?: return null
        val name = obj.str("versionName")?.takeIf { it.isNotBlank() } ?: return null
        val tag = obj.str("tag")?.takeIf { it.isNotBlank() } ?: "v$name"
        val size = obj.longVal("size") ?: return null
        val sha = obj.str("sha256")?.trim()?.lowercase() ?: return null
        val rawUrl = obj.str("url")?.trim() ?: return null
        // Resolve older manifests against the renamed repository, without following an old owner path.
        val url = if (rawUrl.startsWith(LEGACY_DOWNLOAD_PREFIX)) {
            ALLOWED_DOWNLOAD_PREFIX + rawUrl.removePrefix(LEGACY_DOWNLOAD_PREFIX)
        } else {
            rawUrl
        }
        val manifest = CompanionUpdateManifest(schema, code, name, tag, size, sha, url)
        return manifest.takeIf { isValidManifest(it) }
    }

    fun isValidManifest(m: CompanionUpdateManifest): Boolean =
        m.schemaVersion == 1 &&
            m.versionCode > 0 &&
            m.size in 1L..MAX_APK_BYTES &&
            SHA256_REGEX.matches(m.sha256) &&
            m.url.startsWith(ALLOWED_DOWNLOAD_PREFIX)

    fun isNewer(manifest: CompanionUpdateManifest, currentVersionCode: Int): Boolean =
        isValidManifest(manifest) && manifest.versionCode > currentVersionCode

    fun checkForUpdate(currentVersionCode: Int = BuildConfig.VERSION_CODE): UpdateCheckResult {
        val conn =
            try {
                (URI(MANIFEST_URL).toURL().openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 6_000
                    readTimeout = 8_000
                    setRequestProperty("User-Agent", "GoodmilesRoam/${BuildConfig.VERSION_NAME}")
                }
            } catch (e: Exception) {
                return UpdateCheckResult.Failed(e.message ?: "Connection failed")
            }
        return try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_FOUND) {
                UpdateCheckResult.UpToDate
            } else if (code !in 200..299) {
                UpdateCheckResult.Failed("HTTP $code")
            } else {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val manifest = parseUpdateManifest(body) ?: return UpdateCheckResult.Failed("Invalid update manifest")
                if (isNewer(manifest, currentVersionCode)) {
                    UpdateCheckResult.Available(manifest)
                } else {
                    UpdateCheckResult.UpToDate
                }
            }
        } catch (e: Exception) {
            UpdateCheckResult.Failed(e.message ?: "Network unavailable")
        } finally {
            conn.disconnect()
        }
    }

    /** Downloads [manifest.url] into app cache, verifies exact byte length and SHA-256, and returns the APK file. */
    fun downloadAndVerify(
        context: Context,
        manifest: CompanionUpdateManifest,
        onProgress: (Float) -> Unit,
    ): File {
        require(isValidManifest(manifest)) { "Refused invalid update manifest" }
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val temp = File(dir, "goodmiles-roam.apk.part")
        val target = File(dir, "goodmiles-roam.apk")
        temp.delete()

        val conn =
            (URI(manifest.url).toURL().openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "GoodmilesRoam/${BuildConfig.VERSION_NAME}")
            }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("Download failed (HTTP $code)")
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val buf = ByteArray(16 * 1024)
            conn.inputStream.use { input ->
                FileOutputStream(temp).use { out ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > manifest.size) {
                            throw IOException("Downloaded file exceeds expected size")
                        }
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        onProgress((total.toFloat() / manifest.size.toFloat()).coerceIn(0f, 1f))
                    }
                }
            }
            if (total != manifest.size) {
                throw IOException("Incomplete download ($total / ${manifest.size} bytes)")
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (actualSha != manifest.sha256) {
                throw IOException("SHA-256 mismatch — aborted install")
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            return target
        } catch (e: Exception) {
            temp.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    fun launchInstaller(context: Context, apkFile: File): InstallLaunchResult {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val intent =
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(intent)
                InstallLaunchResult.NeedsPermission
            } catch (e: Exception) {
                InstallLaunchResult.Failed(e.message ?: "Could not open install permission settings")
            }
        }
        return try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val intent =
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(intent)
            InstallLaunchResult.Launched
        } catch (e: Exception) {
            InstallLaunchResult.Failed(e.message ?: "Could not launch installer")
        }
    }
}
