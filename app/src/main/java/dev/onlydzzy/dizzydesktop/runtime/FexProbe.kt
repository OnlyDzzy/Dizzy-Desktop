package dev.onlydzzy.dizzydesktop.runtime

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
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

private val winePackages = listOf(
    Package("libwine", "https://deb.debian.org/debian/pool/main/w/wine/libwine_10.0~repack-6_amd64.deb", 111365028L, "702c99d2fbaef2a4966667e0cdabd477ed1754c1b3b5d4476606eaf5fd6e1444"),
    Package("wine64", "https://deb.debian.org/debian/pool/main/w/wine/wine64_10.0~repack-6_amd64.deb", 272800L, "4cdf8319d873c13210815c1aac18859a56ea21b0b2d35a3388dab881464ed488"),
    Package("libc6", "https://deb.debian.org/debian/pool/main/g/glibc/libc6_2.41-12+deb13u5_amd64.deb", 2850108L, "b59b0625cd1a791375d40dab23a4d5d3d0641e3d0a773501becdc3725b7f99cf"),
    Package("libgcc-s1", "https://deb.debian.org/debian/pool/main/g/gcc-14/libgcc-s1_14.2.0-19_amd64.deb", 72772L, "3c71917b490d1a17aed43196a2787a256ecf060526cdb20216a74bedc061b150"),
    Package("libfreetype6", "https://deb.debian.org/debian/pool/main/f/freetype/libfreetype6_2.13.3+dfsg-1+deb13u2_amd64.deb", 452256L, "b57a449c874f2cc126a48149daa27b8d1a8935fbf1609ccfe28ca1610d00ee29"),
    Package("libbrotli1", "https://deb.debian.org/debian/pool/main/b/brotli/libbrotli1_1.1.0-2+deb13u1_amd64.deb", 303640L, "db46824c60fee46aff3cc0be3e5f736bc606cae669b1fb17516a41e8073251a9"),
    Package("libpng16-16t64", "https://deb.debian.org/debian/pool/main/libp/libpng1.6/libpng16-16t64_1.6.48-1+deb13u6_amd64.deb", 283368L, "0f8034d1c2547760430c81e8d87e5d6acd533a3493c80cf76dbecd0343b6773c"),
    Package("libbz2-1.0", "https://deb.debian.org/debian/pool/main/b/bzip2/libbz2-1.0_1.0.8-6_amd64.deb", 37912L, "cba4cda04244b5e481bb15524bc3c983a7d1b6f330013b9b381706a2fcb65310"),
    Package("zlib1g", "https://deb.debian.org/debian/pool/main/z/zlib/zlib1g_1.3.dfsg+really1.3.1-1+deb13u1_amd64.deb", 88720L, "8c27c342230503b73dfde629642c3b352e87b554e06d60cf58772f236a305ceb"),
    Package("libwayland-cursor0", "https://deb.debian.org/debian/pool/main/w/wayland/libwayland-cursor0_1.23.1-3_amd64.deb", 11880L, "26fccae2b1228744de0cad6c688550b8d13cd4e8d4ccf0cfdae015634ece673f"),
    Package("libfontconfig1", "https://deb.debian.org/debian/pool/main/f/fontconfig/libfontconfig1_2.15.0-2.3_amd64.deb", 391576L, "7ae91ec59857cc8e375eb2bdd371a4a69daea38f7787d06d474a847867d852b1"),
    Package("libexpat1", "https://deb.debian.org/debian/pool/main/e/expat/libexpat1_2.9.0-1~deb13u1_amd64.deb", 125744L, "feff874772cae904ae4d24e917b35664952bec4b4ae9100a4edda5a7fa746832"),
    Package("libz-mingw-w64", "https://deb.debian.org/debian/pool/main/libz/libz-mingw-w64/libz-mingw-w64_1.3.1+dfsg-2_all.deb", 158548L, "c4e6d6bfabe8b6d12c797736a3d762d83513b49f488d1aaf61d4526387a2dd3e"),
    Package("libwayland-egl1", "https://deb.debian.org/debian/pool/main/w/wayland/libwayland-egl1_1.23.1-3_amd64.deb", 5860L, "7c5c3429028b39b9432792db08cb218c43891df439ebc648b83ebee676a80ec5"),
    Package("libxkbregistry0", "https://deb.debian.org/debian/pool/main/libx/libxkbcommon/libxkbregistry0_1.7.0-2_amd64.deb", 15660L, "e9b5a7051efa2b299348b4f6b1ebc1416f2523c4224af495d9cca4adbb22183a"),
    Package("libxml2", "https://deb.debian.org/debian/pool/main/libx/libxml2/libxml2_2.12.7+dfsg+really2.9.14-2.1+deb13u3_amd64.deb", 699724L, "e0c6b63ce4602a036a526f60fe5e6c1586710688058d98fc1001b9b3147b7efd"),
    Package("liblzma5", "https://deb.debian.org/debian/pool/main/x/xz-utils/liblzma5_5.8.1-1+deb13u2_amd64.deb", 309696L, "b38acab30f295bf1066a6632e31cbd0a1980f2924b38040cda131d5dea5384ec"),
    Package("fonts-wine", "https://deb.debian.org/debian/pool/main/w/wine/fonts-wine_10.0~repack-6_all.deb", 194520L, "23ea26a992ed7b4577334441c14b2e4b0d95966fbcf87167adfb57f73b29d8d4"),
    Package("fonts-dejavu-core", "https://deb.debian.org/debian/pool/main/f/fonts-dejavu/fonts-dejavu-core_2.37-8_all.deb", 840460L, "86635b3d25b3655fc11cb3ecc3af59f0bf19643b02b94f2de48bd10253cdba12"),
    Package("libunwind8", "https://deb.debian.org/debian/pool/main/libu/libunwind/libunwind8_1.8.1-0.1_amd64.deb", 56252L, "db21a86dd05c93413f0ef36282a9c64d32410d240f332273a53be1408bec1f62"),
) + wevPackages.filter { it.name in setOf("libffi8", "libxkbcommon0", "libwayland-client0", "xkb-data") }

internal suspend fun prepareWine(context: Context, session: File, prefix: File,
    builder: (File, List<String>) -> ProcessBuilder): File {
    val runtime = File(context.filesDir, "linux/wine10-fex-v1")
    if (!runtime.isDirectory) {
        check(session.usableSpace > 1150L * 1024 * 1024) { "Для Wine нужно 1,2 ГБ свободного места" }
        prepareFex(context, session, builder)
        fexCacheLock.withLock { unpack(context, session, builder, winePackages, "/tmp/guest") }
        val usr = File(session, "guest/usr")
        File(usr, "x86_64-w64-mingw32/lib/zlib1.dll").copyTo(
            File(usr, "lib/x86_64-linux-gnu/wine/x86_64-windows/zlib1.dll"))
        check(File(usr, "lib/wine/wineserver64").copyTo(
            File(usr, "lib/wine/wineserver"), overwrite = true).setExecutable(true))
        // Publish both trees together, only after every package was verified.
        val stage = File(session, "runtime").apply { check(mkdir()) }
        for (name in listOf("usr", "guest")) check(File(session, name).renameTo(File(stage, name)))
        check(stage.renameTo(runtime)) { "Не удалось сохранить Wine" }
        winePackages.filterNot { it in wevPackages }.forEach { it.cache(context).delete() }
    }
    prepareWinePrefix(prefix, File(runtime, "guest/usr/x86_64-w64-mingw32/lib/zlib1.dll"))
    context.assets.open("wine-memory.so").use { input ->
        File(session, "wine-memory.so").outputStream().use { input.copyTo(it) }
    }
    for (name in listOf("usr", "guest", "prefix", "run")) File(session, name).mkdir()
    File(session, "fonts.conf").writeText("""<fontconfig><dir>/tmp/guest/usr/share/fonts</dir><dir>/usr/share/wine/fonts</dir><cachedir>/tmp/font-cache</cachedir></fontconfig>""")
    return runtime
}

private fun File.verified(pkg: Package): Boolean {
    if (length() != pkg.size) return false
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().buffered().use { input ->
        val buffer = ByteArray(65536)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    val hash = digest.digest()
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

private suspend fun download(pkg: Package, archive: File) {
    val connection = URI(pkg.url).toURL().openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 15000
        connection.readTimeout = 60000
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

private suspend fun unpack(context: Context, session: File, builder: (File, List<String>) -> ProcessBuilder,
                           packages: List<Package>, destination: String) = coroutineScope {
    val downloads = kotlinx.coroutines.sync.Semaphore(4)
    val archives = packages.map { pkg -> async {
        val cache = pkg.cache(context)
        val archive = File(session, "${pkg.name}.deb")
        if (cache.verified(pkg)) cache.copyTo(archive)
        else downloads.withPermit {
            try {
                download(pkg, archive)
            } catch (e: java.io.IOException) {
                currentCoroutineContext().ensureActive()
                kotlinx.coroutines.delay(1000)
                download(pkg, archive)
            }
        }
        check(archive.verified(pkg)) { "Не совпала контрольная сумма ${pkg.name}" }
        archive
    } }.awaitAll()
    if (packages === winePackages) File(session, "guest").mkdir()
    for ((pkg, archive) in packages.zip(archives)) {
        val selected = if (packages === winePackages && pkg.name == "libc6") emptyList() else when (pkg.name) {
            "coreutils" -> listOf("./usr/libexec/coreutils/libstdbuf.so")
            "libc6" -> listOf("./usr/lib/x86_64-linux-gnu/ld-linux-x86-64.so.2", "./usr/lib/x86_64-linux-gnu/libc.so.6")
            "xkb-data" -> listOf("keycodes", "compat", "types", "symbols", "rules").map { "./usr/share/X11/xkb/$it" }
            else -> emptyList()
        }
        val command = if (pkg.name == "libwine") {
            // Keep msvcp60 for portable editors. Skip larger graphics and media components.
            listOf("/bin/sh", "-ec",
                """dpkg-deb --fsys-tarfile "$1" | tar -b 256 -C "$2" -xf - --exclude='mshtml.dll' --exclude='wined3d.dll' --exclude='winedbg.exe' --exclude='msvc*1*.dll' --exclude='d3d*.dll' --exclude='msvcp[789]*.dll' --exclude='msxml*.dll' --exclude='opengl32.dll' --exclude='d2d1.dll' --exclude='dx*.dll' --exclude='vcomp*.dll' --exclude='mf*.dll' --exclude='wmv*.dll' """,
                "extract", "/tmp/libwine.deb", destination)
        } else if (selected.isEmpty()) {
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
    val seconds = if ("/tmp/libwine.deb" in args) 360 else 15
    val log = File(session, "output")
    val process = builder(session, listOf("/usr/bin/env", "HOME=/tmp", "TMPDIR=/tmp",
        "XDG_RUNTIME_DIR=/tmp", "FEX_ROOTFS=/", "/usr/bin/timeout", "-k", "2", seconds.toString()) + args)
        .redirectOutput(log).start()
    try {
        val deadline = SystemClock.elapsedRealtime() + seconds * 1000L + 10000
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
