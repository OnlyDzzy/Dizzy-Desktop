package dev.onlydzzy.dizzydesktop.runtime

import android.content.Context
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class DebianRuntimeStatus(val installed: Boolean, val sizeBytes: Long)
data class WaylandSessionStatus(val prepared: Boolean, val socketPath: String?)
internal class RuntimeIntegrityException(message: String) : IOException(message)
private const val DIGEST = "9ecb652be573c707bd41b8b97f2597c2edd52a5ca421b966f5c8fc8a118ba6ed"
private const val SIZE = 30_284_291L
private const val REPO = "library/debian"

class DebianRuntimeManager(private val context: Context) {
    private val rootfs = File(context.filesDir, "linux/debian/rootfs")
    private val waylandRuntime = File(context.cacheDir, "dizzy-wayland")
    fun status() = DebianRuntimeStatus(File(rootfs, ".dizzy-debian-installed").isFile, rootfs.walkTopDown().filter { it.isFile }.sumOf { it.length() })

    suspend fun install(progress: suspend (Int) -> Unit): DebianRuntimeStatus = withContext(Dispatchers.IO) {
        val parent = rootfs.parentFile!!
        parent.mkdirs()
        val archive = File(context.cacheDir, "debian-layer.tar.gz")
        val temp = File(parent, "rootfs.partial")
        try {
            val tokenConn = open(URI("https://auth.docker.io/token?service=registry.docker.io&scope=repository:" + REPO + ":pull"), null)
            val token = tokenConn.inputStream.bufferedReader().use { JSONObject(it.readText()).getString("token") }
            tokenConn.disconnect()
            val conn = open(URI("https://registry-1.docker.io/v2/" + REPO + "/blobs/sha256:" + DIGEST), "Bearer " + token)
            val hash = MessageDigest.getInstance("SHA-256")
            try {
                if (conn.responseCode != 200) error("Debian layer HTTP " + conn.responseCode)
                conn.inputStream.use { input -> archive.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    var last = -1
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > SIZE) throw RuntimeIntegrityException("Layer too large")
                        hash.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                        val value = (total * 100 / SIZE).toInt()
                        if (value != last) { last = value; progress(value) }
                    }
                    if (total != SIZE) throw RuntimeIntegrityException("Layer incomplete")
                } }
            } finally { conn.disconnect() }
            val actual = hash.digest().joinToString("") { "%02x".format(it) }
            if (actual != DIGEST) throw RuntimeIntegrityException("Layer checksum mismatch")
            if (temp.exists()) temp.deleteRecursively()
            temp.mkdirs()
            extract(archive, temp)
            File(temp, ".dizzy-debian-installed").writeText("sha256:" + DIGEST)
            if (rootfs.exists()) rootfs.deleteRecursively()
            check(temp.renameTo(rootfs)) { "Cannot finalize Debian rootfs" }
            status()
        } finally {
            archive.delete()
            if (temp.exists()) temp.deleteRecursively()
        }
    }

    suspend fun remove() = withContext(Dispatchers.IO) { if (rootfs.exists()) rootfs.deleteRecursively() }

    suspend fun prepareWayland(): WaylandSessionStatus = withContext(Dispatchers.IO) {
        check(status().installed) { "Debian is not installed" }
        waylandRuntime.mkdirs()
        val socket = File(waylandRuntime, "wayland-0")
        WaylandSessionStatus(prepared = waylandRuntime.isDirectory, socketPath = socket.absolutePath)
    }

    fun waylandStatus(): WaylandSessionStatus {
        val socket = File(waylandRuntime, "wayland-0")
        return WaylandSessionStatus(waylandRuntime.isDirectory, socket.takeIf { it.exists() }?.absolutePath)
    }

    suspend fun runCommand(command: List<String>): String = withContext(Dispatchers.IO) {
        check(status().installed) { "Debian is not installed" }
        val proot = File(context.applicationInfo.nativeLibraryDir, "libdizzyproot.so")
        check(proot.canExecute()) { "Embedded PRoot is unavailable" }
        val temp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        val process = ProcessBuilder(
            proot.absolutePath,
            "-0",
            "-R", rootfs.absolutePath,
            *command.toTypedArray(),
        ).apply {
            environment()["HOME"] = "/root"
            environment()["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
            environment()["PROOT_TMP_DIR"] = temp.absolutePath
            environment()["PROOT_NO_SECCOMP"] = "1"
            environment()["PROOT_LOADER"] = File(context.applicationInfo.nativeLibraryDir, "libproot_loader.so").absolutePath
            environment()["XDG_RUNTIME_DIR"] = "/tmp"
            environment()["WAYLAND_DISPLAY"] = "wayland-0"
        }.redirectErrorStream(true).start()
        if (!process.waitFor(15, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            error("Linux command timed out")
        }
        val output = process.inputStream.bufferedReader().use { it.readText().trim() }
        check(process.exitValue() == 0) { output.ifBlank { "Linux command failed" } }
        output
    }

    private fun open(uri: URI, auth: String?): HttpsURLConnection {
        return (uri.toURL().openConnection() as HttpsURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
            setRequestProperty("User-Agent", "Dizzy-Desktop")
            if (auth != null) setRequestProperty("Authorization", auth)
        }
    }

    private fun extract(archive: File, destination: File) {
        GZIPInputStream(archive.inputStream().buffered()).use { input ->
            val header = ByteArray(512)
            while (true) {
                readFully(input, header)
                if (header.all { it == 0.toByte() }) break
                val name = text(header, 0, 100)
                val mode = number(header, 100, 8).toInt()
                val size = number(header, 124, 12)
                val type = header[156].toInt().toChar()
                val target = File(destination, name)
                val base = destination.toPath().normalize()
                check(target.toPath().normalize().startsWith(base)) { "Archive path escapes rootfs" }
                when (type) {
                    '5' -> { target.mkdirs(); Os.chmod(target.path, mode and 0xFFF) }
                    '2' -> {
                        target.parentFile?.mkdirs()
                        Os.symlink(text(header, 157, 100), target.path)
                    }
                    '1' -> {
                        target.parentFile?.mkdirs()
                        val linkTarget = File(destination, text(header, 157, 100))
                        if (linkTarget.isFile) {
                            linkTarget.inputStream().use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                            Os.chmod(target.path, mode and 0xFFF)
                        } else {
                            Os.symlink(text(header, 157, 100), target.path)
                        }
                    }
                    else -> {
                        target.parentFile?.mkdirs()
                        target.outputStream().use { copy(input, it, size) }
                        Os.chmod(target.path, mode and 0xFFF)
                    }
                }
                skip(input, (512 - size % 512) % 512)
            }
        }
    }
    private fun readFully(input: java.io.InputStream, b: ByteArray) { var p = 0; while (p < b.size) { val n = input.read(b, p, b.size - p); if (n < 0) error("Archive incomplete"); p += n } }
    private fun copy(input: java.io.InputStream, output: java.io.OutputStream, size: Long) { var left = size; val b = ByteArray(65536); while (left > 0) { val n = input.read(b, 0, minOf(left, b.size.toLong()).toInt()); if (n < 0) error("Archive incomplete"); output.write(b, 0, n); left -= n } }
    private fun skip(input: java.io.InputStream, count: Long) { var left = count; while (left > 0) { val n = input.skip(left); if (n <= 0) error("Archive padding incomplete"); left -= n } }
    private fun text(b: ByteArray, o: Int, n: Int) = b.copyOfRange(o, o + n).takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8)
    private fun number(b: ByteArray, o: Int, n: Int): Long { val s = text(b, o, n).trim().trimStart('0'); return if (s.isEmpty()) 0 else s.toLong(8) }
}
