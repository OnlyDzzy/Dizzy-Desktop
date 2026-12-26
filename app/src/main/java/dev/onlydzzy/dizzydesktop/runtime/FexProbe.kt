package dev.onlydzzy.dizzydesktop.runtime

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

private data class Package(val name: String, val url: String, val size: Long, val sha: String) {
    fun cache(context: Context) = File(context.cacheDir, if (name == "FEX") "fex-2612.1.deb" else if (name == "Box64") "box64-0.4.3.deb" else "amd64-$name.deb")
}

private val wevPackages = listOf(
    Package("coreutils", "https://deb.debian.org/debian/pool/main/c/coreutils/coreutils_9.7-3_amd64.deb",
        3023556L, "1299ab6f9389a288eb2f5f3dd222c26cc777b9a2d5ecb6ee4cbd340cebcdada2"),
    Package("libc6", "https://deb.debian.org/debian/pool/main/g/glibc/libc6_2.41-12+deb13u5_amd64.deb",
        2850108L, "b59b0625cd1a791375d40dab23a4d5d3d0641e3d0a773501becdc3725b7f99cf"),
    Package("libffi8", "https://deb.debian.org/debian/pool/main/libf/libffi/libffi8_3.4.8-2_amd64.deb",
        24144L, "0ebdc340de33333639c3c63874cd4b15ac2e83dfa1ef3053b7eefaf4919f4f68"),
    Package("libxkbcommon0", "https://deb.debian.org/debian/pool/main/libx/libxkbcommon/libxkbcommon0_1.7.0-2_amd64.deb",
        112700L, "f75ee544f55acc6a271debfab3ea4ae0458afc89d81cfe1a71137e07d4895b86"),
    Package("libwayland-client0", "https://deb.debian.org/debian/pool/main/w/wayland/libwayland-client0_1.23.1-3_amd64.deb",
        26816L, "d1607e1db1a7c5378a2e5c6ae7b20f64dc6acf134f953d84a7f5204b74339f33"),
    Package("xkb-data", "https://deb.debian.org/debian/pool/main/x/xkeyboard-config/xkb-data_2.42-1_all.deb",
        789736L, "196ff18533382f64e057ea49df2bb486bd4275a4cc0917361edb560b8756dada"),
    Package("wev", "https://deb.debian.org/debian/pool/main/w/wev/wev_1.0.0-3_amd64.deb",
        13168L, "580812a315b95943b02bacbfb844951d2aa346591c521b95e49afd4e137f877d"),
)

private fun File.verified(pkg: Package): Boolean {
    if (length() != pkg.size) return false
    val hash = MessageDigest.getInstance("SHA-256").digest(readBytes())
    return hash.joinToString("") { "%02x".format(it) } == pkg.sha
}

private val fexCacheLock = kotlinx.coroutines.sync.Mutex()

internal suspend fun prepareFex(context: Context, session: File, builder: (File, List<String>) -> ProcessBuilder) {
    val pkg = Package("FEX", PACKAGE, SIZE, SHA256)
    fexCacheLock.withLock { unpack(context, session, builder, listOf(pkg), "/tmp") }
}

internal suspend fun prepareBox64(context: Context, session: File, builder: (File, List<String>) -> ProcessBuilder) {
    val pkg = Package("Box64", "https://deb.debian.org/debian/pool/main/b/box64/box64_0.4.3-3+dfsg-1_arm64.deb",
        3620708L, "136cf47a54345d180cdcdb61ac320717d50047d6c0d13ca5e3f6335cd7e1bdbf")
    fexCacheLock.withLock { unpack(context, session, builder, listOf(pkg), "/tmp") }
}

internal suspend fun prepareWev(context: Context, session: File, builder: (File, List<String>) -> ProcessBuilder) {
    fexCacheLock.withLock { unpack(context, session, builder, wevPackages, "/tmp/guest") }
}

private suspend fun unpack(context: Context, session: File, builder: (File, List<String>) -> ProcessBuilder,
                           packages: List<Package>, destination: String) = coroutineScope {
    val archives = packages.map { pkg -> async {
        val cache = pkg.cache(context)
        val archive = File(session, "${pkg.name}.deb")
        if (cache.verified(pkg)) cache.copyTo(archive)
        else {
            val connection = URI(pkg.url).toURL().openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                check(connection.responseCode == 200) { "${pkg.name} · HTTP ${connection.responseCode}" }
                connection.inputStream.use { input -> archive.outputStream().use { out ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        check(total <= pkg.size) { "Неверный размер пакета ${pkg.name}" }
                        out.write(buffer, 0, n)
                    }
                } }
            } finally { connection.disconnect() }
        }
        check(archive.verified(pkg)) { "Не совпала контрольная сумма ${pkg.name}" }
        archive
    } }.awaitAll()
    for ((pkg, archive) in packages.zip(archives)) {
        val selected = when (pkg.name) {
            "coreutils" -> listOf("./usr/libexec/coreutils/libstdbuf.so")
            "libc6" -> listOf("./usr/lib/x86_64-linux-gnu/ld-linux-x86-64.so.2", "./usr/lib/x86_64-linux-gnu/libc.so.6")
            "xkb-data" -> listOf("keycodes", "compat", "types", "symbols").map { "./usr/share/X11/xkb/$it" }
            else -> emptyList()
        }
        val command = if (selected.isEmpty()) {
            listOf("/usr/bin/dpkg-deb", "-x", "/tmp/${archive.name}", destination)
        } else {
            // Pass paths as positional parameters. Keep unrelated CLI tools out of the guest.
            listOf("/bin/sh", "-ec",
                """mkdir -p "$2"; dpkg-deb --fsys-tarfile "$1" | (cd "$2"; shift 2; tar -xf - "$@")""",
                "extract", "/tmp/${archive.name}", destination) + selected
        }
        runFexStep(session, builder, "Распаковка ${pkg.name}", *command.toTypedArray())
        val cache = pkg.cache(context)
        if (!archive.renameTo(cache)) archive.delete()
    }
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
