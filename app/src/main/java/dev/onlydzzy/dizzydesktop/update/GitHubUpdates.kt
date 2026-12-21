package dev.onlydzzy.dizzydesktop.update

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val REPOSITORY = "https://api.github.com/repos/OnlyDzzy/Dizzy-Desktop"
private const val MAX_APK_BYTES = 512L * 1024 * 1024
private val apkName = Regex("""dizzy-desktop-([1-9][0-9]*)\.apk""")
private val digestFormat = Regex("sha256:[a-f0-9]{64}")
private val downloadHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")

internal data class UpdateAsset(
    val versionCode: Long,
    val tag: String,
    val url: URI,
    val size: Long,
    val digest: String,
)

internal sealed interface UpdateCheck {
    data object NoRelease : UpdateCheck
    data object NoApk : UpdateCheck
    data object UpToDate : UpdateCheck
    data class Available(val asset: UpdateAsset) : UpdateCheck
}

internal object GitHubUpdates {
    suspend fun check(context: Context): UpdateCheck = withContext(Dispatchers.IO) {
        val release = getJson("$REPOSITORY/releases/latest") ?: run {
            if (getJson(REPOSITORY) == null) throw IOException("Update repository unavailable")
            return@withContext UpdateCheck.NoRelease
        }
        val assets = release.getJSONArray("assets")
        val tag = release.getString("tag_name")
        val candidates = (0 until assets.length()).mapNotNull { index ->
            val asset = assets.getJSONObject(index)
            val name = asset.optString("name")
            val code = apkName.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull()
                ?: return@mapNotNull null
            if (asset.optString("state") != "uploaded") return@mapNotNull null
            code to asset
        }
        val (code, asset) = candidates.maxByOrNull { it.first } ?: return@withContext UpdateCheck.NoApk
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
        if (code <= packageInfo.longVersionCode) return@withContext UpdateCheck.UpToDate

        val url = URI(asset.getString("browser_download_url"))
        val size = asset.getLong("size")
        val digest = asset.getString("digest")
        val path = url.path.orEmpty()
        if (url.host != "github.com" ||
            !path.startsWith("/OnlyDzzy/Dizzy-Desktop/releases/download/") ||
            !path.endsWith("/${asset.getString("name")}") ||
            size !in 1..MAX_APK_BYTES || !digestFormat.matches(digest)
        ) throw IOException("Invalid update metadata")
        UpdateCheck.Available(UpdateAsset(code, tag, url, size, digest.removePrefix("sha256:")))
    }

    suspend fun download(
        context: Context,
        asset: UpdateAsset,
        onProgress: suspend (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "updates")
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create update cache")
        val pending = File.createTempFile("dizzy-download-", ".apk", context.cacheDir)
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            val connection = open(asset.url, downloadHosts, "application/octet-stream")
            try {
                if (connection.responseCode != 200) throw IOException("APK HTTP ${connection.responseCode}")
                connection.inputStream.buffered().use { input ->
                    pending.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        var lastPercent = 0
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            total += read
                            if (total > asset.size) throw IOException("APK exceeds expected size")
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            val percent = (total * 100 / asset.size).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                        if (total != asset.size) throw IOException("Incomplete APK")
                    }
                }
            } finally {
                connection.disconnect()
            }
            val checksum = digest.digest().joinToString("") { "%02x".format(it) }
            if (checksum != asset.digest) throw IOException("APK checksum mismatch")
            validatePackage(context, pending, asset.versionCode)
            currentCoroutineContext().ensureActive()
            File(folder, "update.apk").also {
                if (!pending.renameTo(it)) throw IOException("Could not save update APK")
            }
        } finally {
            pending.delete()
        }
    }

    private fun validatePackage(context: Context, apk: File, expectedCode: Long) {
        val manager = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installed = manager.getPackageInfo(context.packageName, flags)
        val update = manager.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw IOException("Invalid APK")
        val installedSigners = installed.signingInfo?.apkContentsSigners.orEmpty().toSet()
        val updateSigners = update.signingInfo?.apkContentsSigners.orEmpty().toSet()
        if (update.packageName != context.packageName ||
            update.longVersionCode != expectedCode ||
            expectedCode <= installed.longVersionCode ||
            installedSigners.isEmpty() || updateSigners != installedSigners
        ) throw IOException("APK package, version or signer mismatch")
    }

    private fun getJson(url: String): JSONObject? {
        val connection = open(URI(url), setOf("api.github.com"), "application/vnd.github+json")
        try {
            if (connection.responseCode == 404) return null
            if (connection.responseCode != 200) throw IOException("GitHub HTTP ${connection.responseCode}")
            val bytes = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (bytes.size() + read > 2 * 1024 * 1024) throw IOException("Release metadata too large")
                    bytes.write(buffer, 0, read)
                }
            }
            return JSONObject(bytes.toString(Charsets.UTF_8.name()))
        } finally {
            connection.disconnect()
        }
    }

    private fun open(initial: URI, hosts: Set<String>, accept: String): HttpsURLConnection {
        var uri = initial
        repeat(5) {
            if (uri.scheme != "https" || uri.host !in hosts || uri.userInfo != null ||
                uri.port !in setOf(-1, 443)
            ) throw IOException("Unexpected update server")
            val connection = (uri.toURL().openConnection() as HttpsURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept", accept)
                setRequestProperty("User-Agent", "Dizzy-Desktop")
            }
            try {
                if (connection.responseCode !in setOf(301, 302, 303, 307, 308)) return connection
                val location = connection.getHeaderField("Location") ?: throw IOException("Missing redirect")
                uri = uri.resolve(location)
            } catch (error: Exception) {
                connection.disconnect()
                throw error
            }
            connection.disconnect()
        }
        throw IOException("Too many redirects")
    }
}
