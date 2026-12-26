package dev.onlydzzy.dizzydesktop.runtime

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

private const val PACKAGE = "https://ppa.launchpadcontent.net/fex-emu/fex/ubuntu/pool/main/f/fex-emu-armv8.0/fex-emu-armv8.0_2612.1-1~n_arm64.deb"
private const val SIZE = 3388554L
private const val SHA256 = "30c2d1e2a3e22937b7003a002761c8c786a4b0d1069f12f4b3d7af9d2292b487"

internal fun fexPassed(exit: Int, output: String) =
    exit == 0 && output.lineSequence().any { it == "DIZZY_X86_64_OK" }

private fun File.verified(): Boolean {
    if (length() != SIZE) return false
    val hash = MessageDigest.getInstance("SHA-256").digest(readBytes())
    return hash.joinToString("") { "%02x".format(it) } == SHA256
}

private val fexCacheLock = kotlinx.coroutines.sync.Mutex()

internal suspend fun prepareFex(context: Context, session: File, builder: (File, List<String>) -> ProcessBuilder) {
    val cache = File(context.cacheDir, "fex-2612.1.deb")
    fexCacheLock.withLock {
        val archive = File(session, "runtime.deb")
        val cached = cache.verified()
        if (cached) cache.copyTo(archive)
        else {
            val connection = URI(PACKAGE).toURL().openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                check(connection.responseCode == 200) { "FEX · HTTP ${connection.responseCode}" }
                connection.inputStream.use { input -> archive.outputStream().use { out ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        check(total <= SIZE) { "Неверный размер пакета FEX" }
                        out.write(buffer, 0, n)
                    }
                } }
            } finally { connection.disconnect() }
        }
        check(archive.verified()) { "Не совпала контрольная сумма FEX" }
        if (!cached) archive.copyTo(cache, overwrite = true)
    }
    runFexStep(session, builder, "Распаковка", "/usr/bin/dpkg-deb", "-x", "/tmp/runtime.deb", "/tmp")
    File(session, "runtime.deb").delete()
}

private suspend fun runFexStep(session: File, builder: (File, List<String>) -> ProcessBuilder,
    stage: String, vararg args: String, requireMarker: Boolean = false) {
    val log = File(session, "output")
    val process = builder(session, listOf("/usr/bin/env", "HOME=/tmp", "TMPDIR=/tmp",
        "XDG_RUNTIME_DIR=/tmp", "FEX_ROOTFS=/", "/usr/bin/timeout", "-k", "2", "15") + args)
        .redirectOutput(log).start()
    try {
        val deadline = SystemClock.elapsedRealtime() + 25000
        while (!process.waitFor(100, TimeUnit.MILLISECONDS)) {
            currentCoroutineContext().ensureActive()
            check(SystemClock.elapsedRealtime() < deadline) { "$stage · превышено время ожидания" }
        }
        val output = log.bufferedReader().use { it.readText().trim() }
        check(process.exitValue() == 0) { "$stage · код ${process.exitValue()} · ${output.takeLast(250)}" }
        if (requireMarker) check(fexPassed(process.exitValue(), output)) {
            "FEX не вернул результат x86-64 · ${output.takeLast(180)}"
        }
    } finally {
        if (process.isAlive) process.destroyForcibly().waitFor(2, TimeUnit.SECONDS)
    }
}

internal suspend fun probeFex(context: Context, builder: (File, List<String>) -> ProcessBuilder): String {
    val session = File(context.cacheDir, "fex-test")
    session.deleteRecursively()
    check(session.mkdir()) { "Нет места для проверки FEX" }
    try {
        prepareFex(context, session, builder)
        val probe = File(session, "probe")
        context.assets.open("dizzy-x86-probe").use { input -> probe.outputStream().use { input.copyTo(it) } }
        check(probe.setExecutable(true, true))
        val start = SystemClock.elapsedRealtime()
        runFexStep(session, builder, "FEX", "/tmp/usr/bin/FEX", "/tmp/probe", requireMarker = true)
        return "Linux x86-64 выполнен · запуск и завершение за ${SystemClock.elapsedRealtime() - start} мс"
    } finally {
        session.deleteRecursively()
    }
}
