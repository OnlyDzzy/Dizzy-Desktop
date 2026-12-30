package dev.onlydzzy.dizzydesktop.update

import android.content.Context
import android.content.pm.PackageManager
import dev.onlydzzy.dizzydesktop.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.SocketException
import java.net.SocketTimeoutException
import java.io.EOFException
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

private const val REPOSITORY = "https://api.github.com/repos/OnlyDzzy/Dizzy-Desktop"
private const val MAX_APK_BYTES = 512L * 1024 * 1024
private val apkName = Regex("""dizzy-desktop-([1-9][0-9]*)\.apk""")
private val digestFormat = Regex("sha256:[a-f0-9]{64}")
private val downloadHosts = setOf("github.com", "release-assets.githubusercontent.com", "objects.githubusercontent.com")

internal fun clearObsoleteUpdateCache(cacheDir: File, installedCode: Long) {
    cacheDir.listFiles()?.forEach { file ->
        if (file.isFile && file.name.startsWith("dizzy-download-") && file.extension == "apk") {
            file.delete()
        }
    }
    File(cacheDir, "updates").listFiles()?.forEach { file ->
        val code = apkName.matchEntire(file.name)?.groupValues?.get(1)?.toLongOrNull()
        if (file.isFile && (file.name == "update.apk" || code != null && code <= installedCode)) {
            file.delete()
        }
    }
}

internal class UpdateIntegrityException(message: String) : IOException(message)
private class TemporaryDownloadException(message: String) : IOException(message)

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

internal data class ReleaseFile(
    val tag: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val name: String,
    val state: String,
    val url: String,
    val size: Long,
    val digest: String
)

internal fun selectUpdate(uploads: Sequence<ReleaseFile>, installedCode: Long): UpdateCheck {
    val (code, file) = uploads
        .filter { !it.draft && !it.prerelease && it.state == "uploaded" }
        .mapNotNull { file ->
            val code = apkName.matchEntire(file.name)?.groupValues?.get(1)?.toLongOrNull()
            code?.let { it to file }
        }
        .maxByOrNull { it.first } ?: return UpdateCheck.NoApk
    if (code <= installedCode) return UpdateCheck.UpToDate

    val url = URI(file.url)
    val path = url.path.orEmpty()
    if (url.host != "github.com" ||
        !path.startsWith("/OnlyDzzy/Dizzy-Desktop/releases/download/") ||
        !path.endsWith("/${file.name}") ||
        file.size !in 1..MAX_APK_BYTES || !digestFormat.matches(file.digest)
    ) throw IOException("Invalid update metadata")
    return UpdateCheck.Available(UpdateAsset(code, file.tag, url, file.size, file.digest.removePrefix("sha256:")))
}

internal object GitHubUpdates {
    private val cacheLock = Mutex()

    suspend fun clearObsolete(context: Context) = cacheLock.withLock {
        withContext(Dispatchers.IO) {
            clearObsoleteUpdateCache(context.cacheDir, BuildConfig.VERSION_CODE.toLong())
        }
    }

    suspend fun check(context: Context): UpdateCheck = withContext(Dispatchers.IO) {
        // Do not rely on GitHub's single `latest` release. Older clients must
        // be able to jump over any number of intermediate versions, and a
        // manually published release may temporarily be newer by its tag date.
        val releases = getJsonArray("$REPOSITORY/releases?per_page=100") ?: run {
            if (getJson(REPOSITORY) == null) throw IOException("Update repository unavailable")
            return@withContext UpdateCheck.NoRelease
        }
        val uploads = sequence {
            for (releaseIndex in 0 until releases.length()) {
                val release = releases.optJSONObject(releaseIndex) ?: continue
                val assets = release.optJSONArray("assets") ?: continue
                for (assetIndex in 0 until assets.length()) {
                    val asset = assets.optJSONObject(assetIndex) ?: continue
                    yield(ReleaseFile(
                        tag = release.optString("tag_name"),
                        draft = release.optBoolean("draft"),
                        prerelease = release.optBoolean("prerelease"),
                        name = asset.optString("name"),
                        state = asset.optString("state"),
                        url = asset.optString("browser_download_url"),
                        size = asset.optLong("size", -1L),
                        digest = asset.optString("digest")
                    ))
                }
            }
        }
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        selectUpdate(uploads, installed)
    }

    suspend fun download(
        context: Context,
        asset: UpdateAsset,
        onProgress: suspend (Int) -> Unit,
    ): File = cacheLock.withLock {
        withContext(Dispatchers.IO) { downloadToCache(context, asset, onProgress) }
    }

    private suspend fun downloadToCache(
        context: Context,
        asset: UpdateAsset,
        onProgress: suspend (Int) -> Unit,
    ): File {
        val folder = File(context.cacheDir, "updates")
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create update cache")
        val pending = File.createTempFile("dizzy-download-", ".apk", context.cacheDir)
        try {
            try {
                transfer(asset, pending, onProgress)
            } catch (error: IOException) {
                if (error !is SocketTimeoutException && error !is SocketException &&
                    error !is EOFException && error !is TemporaryDownloadException
                ) throw error
                delay(700)
                onProgress(0)
                transfer(asset, pending, onProgress)
            }
            validatePackage(context, pending, asset.versionCode)
            currentCoroutineContext().ensureActive()
            return File(folder, "dizzy-desktop-${asset.versionCode}.apk").also {
                if (!pending.renameTo(it)) throw IOException("Could not save update APK")
                folder.listFiles()?.filter { file -> file != it && apkName.matches(file.name) }
                    ?.forEach { file -> file.delete() }
            }
        } finally {
            pending.delete()
        }
    }

    private suspend fun transfer(asset: UpdateAsset, pending: File, onProgress: suspend (Int) -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        val connection = open(asset.url, downloadHosts, "application/octet-stream")
        try {
            val status = connection.responseCode
            if (status in 500..599 || status == 408 || status == 429) {
                throw TemporaryDownloadException("APK HTTP $status")
            }
            if (status != 200) throw IOException("APK HTTP $status")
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
                        if (total > asset.size) throw UpdateIntegrityException("APK exceeds expected size")
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        val percent = (total * 100 / asset.size).toInt()
                        if (percent != lastPercent) {
                            lastPercent = percent
                            onProgress(percent)
                        }
                    }
                    if (total != asset.size) throw EOFException("Incomplete APK")
                }
            }
        } finally {
            connection.disconnect()
        }
        val checksum = digest.digest().joinToString("") { "%02x".format(it) }
        if (checksum != asset.digest) throw UpdateIntegrityException("APK checksum mismatch")
    }

    private fun validatePackage(context: Context, apk: File, expectedCode: Long) {
        val manager = context.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val installed = manager.getPackageInfo(context.packageName, flags)
        val update = manager.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: throw UpdateIntegrityException("Android could not read the APK")
        val installedSigners = installed.signingInfo?.apkContentsSigners.orEmpty().toSet()
        val updateSigners = update.signingInfo?.apkContentsSigners.orEmpty().toSet()
        if (update.packageName != context.packageName ||
            update.longVersionCode != expectedCode ||
            expectedCode <= installed.longVersionCode ||
            installedSigners.isEmpty() || updateSigners != installedSigners
        ) throw UpdateIntegrityException("APK package, version or signer mismatch")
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

    private fun getJsonArray(url: String): org.json.JSONArray? {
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
                    if (bytes.size() + read > 4 * 1024 * 1024) throw IOException("Release metadata too large")
                    bytes.write(buffer, 0, read)
                }
            }
            return org.json.JSONArray(bytes.toString(Charsets.UTF_8.name()))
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
