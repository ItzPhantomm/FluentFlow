package com.fluentflow.app.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val changelog: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val apkName: String?,
    val apkSizeBytes: Long,
    val publishedAt: String
)

data class UpdateDownloadState(
    val downloading: Boolean = false,
    val bytesRead: Long = 0L,
    val totalBytes: Long = 0L,
    val completed: Boolean = false,
    val error: String? = null
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

object AppUpdater {

    const val DEFAULT_REPO = "ItzPhantomm/FluentFlow"

    fun normalizeRepo(raw: String): String {
        val cleaned = raw.trim()
            .removePrefix("https://github.com/")
            .removePrefix("http://github.com/")
            .trim('/')
        return cleaned
    }

    suspend fun checkLatestRelease(
        repoInput: String,
        currentVersion: String
    ): Result<ReleaseInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val repo = normalizeRepo(repoInput)
            if (repo.isBlank() || !repo.contains("/")) {
                error("Enter a GitHub repo as owner/name first.")
            }
            val url = URL("https://api.github.com/repos/$repo/releases/latest")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 12_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "FluentFlow-Android/$currentVersion")
            }
            val code = conn.responseCode
            if (code == 404) {
                conn.disconnect()
                error("No published GitHub releases found for $repo.")
            }
            if (code !in 200..299) {
                conn.disconnect()
                error("GitHub check failed (HTTP $code).")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val obj = JSONObject(body)
            val tag = obj.optString("tag_name", "")
            val remoteVer = tag.removePrefix("v").removePrefix("V").trim()
            val htmlUrl = obj.optString("html_url", "https://github.com/$repo/releases")
            val title = obj.optString("name", tag).ifBlank { "FluentFlow $tag" }
            val changelog = obj.optString("body", "No changelog provided for this release.").trim()
            val publishedAt = obj.optString("published_at", "").take(10)

            var apkUrl: String? = null
            var apkName: String? = null
            var apkSize = 0L
            val assets = obj.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    val name = a.optString("name", "")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        apkUrl = a.optString("browser_download_url", "").ifBlank { null }
                        apkName = name
                        apkSize = a.optLong("size", 0L)
                        break
                    }
                }
            }

            if (remoteVer.isBlank() || !isNewerVersion(remoteVer, currentVersion)) {
                return@runCatching null
            }

            ReleaseInfo(
                tagName = tag,
                versionName = remoteVer,
                title = title,
                changelog = changelog,
                htmlUrl = htmlUrl,
                apkDownloadUrl = apkUrl,
                apkName = apkName,
                apkSizeBytes = apkSize,
                publishedAt = publishedAt
            )
        }
    }

    fun isNewerVersion(remote: String, local: String): Boolean {
        val rParts = remote.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val lParts = local.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }

    suspend fun downloadAndInstallApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (UpdateDownloadState) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val urlStr = release.apkDownloadUrl
            ?: return@withContext Result.failure(IllegalStateException("This release has no APK asset attached."))
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val fileName = (release.apkName ?: "FluentFlow-${release.tagName}.apk")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val dest = File(dir, fileName)
        var conn: HttpURLConnection? = null
        try {
            var currentUrl = urlStr
            var redirects = 0
            while (redirects < 6) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "FluentFlow-Android/Updater")
                }
                val code = conn.responseCode
                if (code in 301..308) {
                    val next = conn.getHeaderField("Location") ?: error("Redirect missing Location")
                    conn.disconnect()
                    currentUrl = next
                    redirects++
                    continue
                }
                if (code !in 200..299) error("APK download failed (HTTP $code)")
                break
            }
            val finalConn = conn ?: error("Connection failed")
            val total = finalConn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            var readTotal = 0L
            var lastEmit = 0L
            finalConn.inputStream.use { input ->
                FileOutputStream(dest).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        readTotal += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 120L) {
                            lastEmit = now
                            onProgress(UpdateDownloadState(downloading = true, bytesRead = readTotal, totalBytes = total))
                        }
                    }
                }
            }
            onProgress(
                UpdateDownloadState(
                    downloading = false,
                    bytesRead = readTotal,
                    totalBytes = readTotal,
                    completed = true
                )
            )

            withContext(Dispatchers.Main) {
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest)
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
            }
            Result.success(Unit)
        } catch (e: Throwable) {
            dest.delete()
            onProgress(UpdateDownloadState(downloading = false, error = e.message ?: "Update failed"))
            Result.failure(e)
        } finally {
            conn?.disconnect()
        }
    }
}
