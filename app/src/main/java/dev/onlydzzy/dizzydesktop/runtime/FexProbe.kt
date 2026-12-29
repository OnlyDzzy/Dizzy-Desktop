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

private val tlsPackages = listOf(
    Package("libgnutls30t64", "https://deb.debian.org/debian/pool/main/g/gnutls28/libgnutls30t64_3.8.9-3+deb13u4_amd64.deb", 1469024L, "18a8bdfd91c7e3bcb01719d55a2b56849c7160b34f1f52b1c4fdfdd41bf1352b"),
    Package("libgmp10", "https://deb.debian.org/debian/pool/main/g/gmp/libgmp10_6.3.0+dfsg-3_amd64.deb", 560220L, "d0d0265eb01770f17afd0f7c8c0622f80479dcfbbe13653a0debeec61464e622"),
    Package("libhogweed6t64", "https://deb.debian.org/debian/pool/main/n/nettle/libhogweed6t64_3.10.1-1_amd64.deb", 335240L, "b059ed155115ac09da295322de48ee1ed58ef5fa45edcc9e12ff0e94636ef25f"),
    Package("libnettle8t64", "https://deb.debian.org/debian/pool/main/n/nettle/libnettle8t64_3.10.1-1_amd64.deb", 305436L, "1b03d4a9cd9c8143ba50fe6396f36937e901a317d492d179f4596862c1731cfe"),
    Package("libp11-kit0", "https://deb.debian.org/debian/pool/main/p/p11-kit/libp11-kit0_0.25.5-3_amd64.deb", 425240L, "784bf2063e166c8bc851a32623b74ebd85c499043a9d57c5bbd64fa63447f45a"),
    Package("libtasn1-6", "https://deb.debian.org/debian/pool/main/libt/libtasn1-6/libtasn1-6_4.20.0-2+deb13u1_amd64.deb", 50112L, "23fec6e06583ce2bad9b2c04c9b485e90440e259b1abf8677cd80d3ce60831ad"),
    Package("libunistring5", "https://deb.debian.org/debian/pool/main/libu/libunistring/libunistring5_1.3-2_amd64.deb", 476768L, "6dd3490bef06ea1096f32d10766b7e016cf579bfae8451d1b7df15ce05b8aa46"),
    Package("libidn2-0", "https://deb.debian.org/debian/pool/main/libi/libidn2/libidn2-0_2.3.8-2_amd64.deb", 109096L, "90b039bcdc4578f8e1c4935adf8dbb525e36a164deefdbbb8c45bac347d48278"),
)

internal suspend fun prepareTls(context: Context, session: File,
    builder: (File, List<String>) -> ProcessBuilder): File = fexCacheLock.withLock {
    val runtime = File(context.filesDir, "linux/wine-tls-v1")
    val stage = File(session, "tls").apply { mkdir() }
    if (!runtime.isDirectory) {
        unpack(context, session, builder, tlsPackages, "/tmp/tls")
        check(stage.renameTo(runtime))
        stage.mkdir()
        tlsPackages.forEach { it.cache(context).delete() }
    }
    runtime
}

private val gameLibraries = listOf("opengl32", "d3d9", "d3d11", "d3dcompiler_47", "dxgi", "dxva2",
    "wined3d", "d2d1", "msvcp140", "msvcr120", "msvcp120", "mfplat", "msxml6", "d3d10core", "d3d10", "d3d10_1", "d3d12")

internal suspend fun prepareGameLibraries(context: Context, session: File, prefix: File, runtime: File,
    builder: (File, List<String>) -> ProcessBuilder) = fexCacheLock.withLock {
    val system = File(prefix, "drive_c/windows/system32")
    val builtins = File(runtime, "guest/usr/lib/x86_64-linux-gnu/wine/x86_64-windows")
    val missing = gameLibraries.map { "$it.dll" }.filterNot {
        File(builtins, it).isFile
    }
    if (missing.isNotEmpty()) {
        val pkg = winePackages.first { it.name == "libwine" }.copy(name = "game-libs")
        unpack(context, session, builder, listOf(pkg), "/tmp/extra")
        val dir = File(session, "extra/usr/lib/x86_64-linux-gnu/wine/x86_64-windows")
        for (name in missing) {
            val builtin = File(builtins, name)
            java.nio.file.Files.move(File(dir,name).toPath(), builtin.toPath())
            val dest = File(system, name)
            if (!java.nio.file.Files.exists(dest.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) builtin.copyTo(dest)
        }
        pkg.cache(context).delete()
    }
}

private val wowPackage = Package("wine32", "https://deb.debian.org/debian/pool/main/w/wine/libwine_10.0~repack-6_i386.deb",
    104122956L, "fef4802a6553a17eaa40003333a86fc697440d1d21c5824f2dbd1c444f01527b")

internal suspend fun prepareWow(context: Context, session: File, runtime: File, prefix: File,
    builder: (File, List<String>) -> ProcessBuilder) = fexCacheLock.withLock {
    val usr = File(runtime, "guest/usr")
    val destination = File(usr, "lib/x86_64-linux-gnu/wine/i386-windows")
    if (!File(destination, "kernel32.dll").isFile) {
        check(session.usableSpace > 1450L * 1024 * 1024) { "Для Wine x86 нужно ещё 1,5 ГБ свободного места" }
        unpack(context, session, builder, listOf(wowPackage), "/tmp/wow")
        val src = File(session, "wow/usr/lib/i386-linux-gnu/wine/i386-windows")
        File(usr, "i686-w64-mingw32/lib/zlib1.dll").copyTo(File(src, "zlib1.dll"), overwrite = true)
        check(File(src, "ntdll.dll").isFile && src.renameTo(destination)) { "Не удалось подключить Wine x86" }
        wowPackage.cache(context).delete()
    }
    val sys = File(prefix, "drive_c/windows/syswow64")
    if (!sys.exists()) check(sys.mkdir()) { "Не удалось создать SysWOW64" }
    check(java.nio.file.Files.isDirectory(sys.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) { "Недоступна папка SysWOW64" }
    val marker = File(sys, ".dizzy-wow10")
    if (!marker.exists()) {
        for (dll in destination.listFiles().orEmpty()) {
            val target = File(sys, dll.name)
            if (dll.isFile && !java.nio.file.Files.exists(target.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                val temp = File.createTempFile(".wow", ".tmp", sys)
                try {
                    dll.copyTo(temp, overwrite = true)
                    java.nio.file.Files.move(temp.toPath(), target.toPath())
                } finally { temp.delete() }
            }
        }
        check(File(sys, "kernel32.dll").isFile) { "Не удалось установить kernel32.dll для x86" }
        marker.createNewFile()
    }
}

internal suspend fun fetchSteam(files: ProfileStorage): String {
    val pkg = Package("Steam", "https://client-update.akamai.steamstatic.com/steam_win64.zip.a25cd2e3913570e97c65d198cb7712ee3b465cc4",
        3416767L, "5deec57ef44849911e38ac2fb68e43e5bba13ac1c808ea163636699d38ea9692")
    val parts = listOf("Games", "Steam")
    files.games()
    if (files.list(listOf("Games")).none { it.directory && it.name == "Steam" }) files.create(listOf("Games"),"Steam")
    val exe = Package("steam.exe", "", 8328344L, "d6af931b0289e8c7e818a08c8a0dbbe45c96fc945e9b89a6c13d36d1bce0266d")
    return files.verifiedInstaller(parts, exe.name, { target ->
        val zip = File.createTempFile(".steam", ".zip", target.parentFile)
        try {
            download(pkg, zip)
            check(zip.verified(pkg)) { "Изменился архив Steam" }
            // The pinned Valve package starts with a 20-byte header.
            zip.inputStream().buffered().use { input ->
                check(input.skip(20) == 20L)
                java.util.zip.ZipInputStream(input).use { archive ->
                    val entry = requireNotNull(archive.nextEntry)
                    check(entry.name == exe.name && entry.size == exe.size)
                    target.outputStream().use { archive.copyTo(it) }
                }
            }
        } finally { zip.delete() }
    }, { it.verified(exe) })
}

private val graphicsPackages = listOf(
    Package("dxvk", "https://github.com/doitsujin/dxvk/releases/download/v1.10.3/dxvk-1.10.3.tar.gz", 8509003L, "8d1a3c912761b450c879f98478ae64f6f6639e40ce6848170a0f6b8596fd53c6"),
    Package("libvulkan1", "https://deb.debian.org/debian/pool/main/v/vulkan-loader/libvulkan1_1.4.309.0-1_amd64.deb", 130128L, "f47da79cd140264fe21cceb08bc87a71bc7fec05819e4a421f3f518d21101a37"),
    Package("mesa-vulkan-drivers", "https://deb.debian.org/debian/pool/main/m/mesa/mesa-vulkan-drivers_25.0.7-2+deb13u1_amd64.deb", 14185752L, "caf2f7d296b7522efe74e40a74bce762a3ce84c33b53b5e54e1248ac2e0a13a5"),
    Package("libllvm19", "https://deb.debian.org/debian/pool/main/l/llvm-toolchain-19/libllvm19_19.1.7-3+b1_amd64.deb", 25978316L, "db0d614d61345ca710fb73e75105f1ec6e38898fa7b3aa99fa7eb7d8b0a11d57"),
    Package("libstdc++6", "https://deb.debian.org/debian/pool/main/g/gcc-14/libstdc++6_14.2.0-19_amd64.deb", 713628L, "ab1fa05837aa7a92aae748fd07a18a35f7d18bb4a71c4724fe2bbf0e32089de0"),
    Package("libdrm2", "https://deb.debian.org/debian/pool/main/libd/libdrm/libdrm2_2.4.124-2_amd64.deb", 39032L, "fe2276901c7cd7b8079de63072d37fe1cbeb4eb001a3bc1f1d662ad89aa0890e"),
    Package("libxcb1", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb1_1.17.0-2+b1_amd64.deb", 144340L, "5c222a72d11b866447da31693254f738430726e3e065a384e82687b2fd2f978b"),
    Package("libx11-xcb1", "https://deb.debian.org/debian/pool/main/libx/libx11/libx11-xcb1_1.8.12-1_amd64.deb", 247128L, "e05f94d21a932fba5b09b9b13d99df776b155d3bc792c0e294451df9ffe1ba25"),
    Package("libxcb-dri3-0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-dri3-0_1.17.0-2+b1_amd64.deb", 106892L, "f446d42fb5fcebbb3e347368ba83616769fdb271d85b2f49048e337f3163d267"),
    Package("libxcb-present0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-present0_1.17.0-2+b1_amd64.deb", 105612L, "db95ea4630c55bd7f3281cb60ccf75b1627ef2f4399e1939f8f6161e584a92fb"),
    Package("libxcb-randr0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-randr0_1.17.0-2+b1_amd64.deb", 116736L, "f5d9fe5fdf797918f81f0abf6cfd4270bd54659540cddb4da709ab7154523214"),
    Package("libxcb-shm0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-shm0_1.17.0-2+b1_amd64.deb", 105284L, "d1777a813f484e89f3dcaadd1d5f2b1a13e9313b6bf70eded16d8ce743208fef"),
    Package("libxcb-sync1", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-sync1_1.17.0-2+b1_amd64.deb", 108688L, "0ce4770ed1505be9ddc6473045e4662d062aff2f3077ee684265f01cfb543559"),
    Package("libxcb-xfixes0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-xfixes0_1.17.0-2+b1_amd64.deb", 109288L, "f9c1aafc18bf9e4662e34bbaf3bb00f1f4e8c2fc1dd786fdfb6cb9cb6c64fae7"),
    Package("libxshmfence1", "https://deb.debian.org/debian/pool/main/libx/libxshmfence/libxshmfence1_1.3.3-1_amd64.deb", 10884L, "7b339e9e5b2349723d35af4df89bcc7aa456bbdf8ba1754358f9b44c3fe1f964"),
    Package("libzstd1", "https://deb.debian.org/debian/pool/main/libz/libzstd/libzstd1_1.5.7+dfsg-1_amd64.deb", 303836L, "2f6a2aeacfc925eba8b00ac9139bc4bfccf8cacb09eb93de067074b26948eef9"),
    Package("libxau6", "https://deb.debian.org/debian/pool/main/libx/libxau/libxau6_1.0.11-1_amd64.deb", 20392L, "689a9f0e0ba3e2c65431f864871e303ee904de69dd28abfc462663fae030227f"),
    Package("libxdmcp6", "https://deb.debian.org/debian/pool/main/libx/libxdmcp/libxdmcp6_1.1.5-1_amd64.deb", 27756L, "0740dc760916b2008b45417a42a8fd7dd5de370fb57d31373f15034cda8acf0b"),
    Package("libbsd0", "https://deb.debian.org/debian/pool/main/libb/libbsd/libbsd0_0.12.2-2_amd64.deb", 130968L, "e5a85986fa6bec3307ab1bc860736b478b331882bc45e17675a7bdf88eecb43a"),
    Package("libmd0", "https://deb.debian.org/debian/pool/main/libm/libmd/libmd0_1.1.0-2+b1_amd64.deb", 36272L, "7244ec3839b61fac0c1884fe08aaa040f26e8f1f35f1f5d3482eacefd30d1b44"),
    Package("libedit2", "https://deb.debian.org/debian/pool/main/libe/libedit/libedit2_3.1-20250104-1_amd64.deb", 93832L, "b002ea172b9c1e34a67bc497c523c67bb74c3f0a4e98113cb083990a1f1d3bfe"),
    Package("libtinfo6", "https://deb.debian.org/debian/pool/main/n/ncurses/libtinfo6_6.5+20250216-2_amd64.deb", 348380L, "8b9f6a7983e9418564e48a627518de4c03917b56efe68d7f3e93bd8fffa1cc10"),
    Package("libz3-4", "https://deb.debian.org/debian/pool/main/z/z3/libz3-4_4.13.3-1_amd64.deb", 8560036L, "71383373523ef62d47eccf660cf6535c3febcbb3f88e54cb7a43124014b57359"),
    Package("libelf1t64", "https://deb.debian.org/debian/pool/main/e/elfutils/libelf1t64_0.192-4_amd64.deb", 189408L, "94497b7e17b6f574a0605b380d454e20d3f01a9c63b70c2a2263f679d30053e1"),
    Package("libxcb-render0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-render0_1.17.0-2+b1_amd64.deb", 115100L, "7f6e36978e0f70a590fbad4042a692c70b50ca7cbcdc53fa7e9d9ab87933acc6"),
    Package("libx11-6", "https://deb.debian.org/debian/pool/main/libx/libx11/libx11-6_1.8.12-1_amd64.deb", 815292L, "b5a3fd3bf8c8fd0364bfb9bea00dcba7fc301229bd02dded084632d31f5b0fb3"),
)

internal suspend fun prepareDxvk(context: Context, session: File,
    builder: (File, List<String>) -> ProcessBuilder): File = fexCacheLock.withLock {
    val runtime = File(context.filesDir, "linux/wine-vulkan-v1")
    val stage = File(session, "vk").apply { mkdir() }
    if (!runtime.isDirectory) {
        check(session.usableSpace > 500L * 1024 * 1024) { "Для DXVK нужно 500 МБ свободного места" }
        unpack(context, session, builder, graphicsPackages, "/tmp/vk")
        File(stage, "lvp.json").writeText("""{"file_format_version":"1.0.0","ICD":{"api_version":"1.4.305","library_path":"/tmp/vk/usr/lib/x86_64-linux-gnu/libvulkan_lvp.so"}}""")
        check(stage.renameTo(runtime)) { "Не удалось сохранить DXVK" }
        stage.mkdir()
        graphicsPackages.forEach { it.cache(context).delete() }
    }
    File(runtime, "d3d9.dll").copyTo(File(session, "d3d9.dll"))
    context.assets.open("star.exe").use { input ->
        File(session, "star.exe").outputStream().use { input.copyTo(it) }
    }
    runtime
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

internal suspend fun fetchSteamArm(item: ArmArchive, zip: File, progress: (Long) -> Unit) {
    val pkg = Package(item.name.substringBefore('.'), "https://client-update.akamai.steamstatic.com/${item.name}", item.size, item.sha)
    if (zip.verified(pkg)) return
    download(pkg, zip, progress)
    check(zip.verified(pkg)) { "Не совпала сумма ${pkg.name}" }
}

private suspend fun download(pkg: Package, archive: File, progress: ((Long) -> Unit)? = null) {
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
                val previous = total
                total += n
                if (previous / 1048576 != total / 1048576 || total == pkg.size) progress?.invoke(total)
                check(total <= pkg.size) { "Неверный размер пакета ${pkg.name}" }
                out.write(buffer, 0, n)
            }
        } }
    } finally { connection.disconnect() }
}

private suspend fun unpack(context: Context, session: File, builder: (File, List<String>) -> ProcessBuilder,
                           packages: List<Package>, destination: String,
                           progress: SteamPackageProgress? = null) = coroutineScope {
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
        progress?.verifiedPackage()
        archive
    } }.awaitAll()
    if (packages === winePackages) File(session, "guest").mkdir()
    progress?.extractedPackages(0)
    for (index in packages.indices) {
        val pkg = packages[index]
        val archive = archives[index]
        val selected = if ((packages === winePackages || packages === steamLibraries) && pkg.name == "libc6") emptyList() else when (pkg.name) {
            "game-libs" -> gameLibraries.map { "./usr/lib/x86_64-linux-gnu/wine/x86_64-windows/$it.dll" }
            "wine32" -> listOf("./usr/lib/i386-linux-gnu/wine/i386-windows")
            "mesa-vulkan-drivers" -> listOf("./usr/lib/x86_64-linux-gnu/libvulkan_lvp.so")
            "coreutils" -> listOf("./usr/libexec/coreutils/libstdbuf.so")
            "libc6" -> listOf("./usr/lib/x86_64-linux-gnu/ld-linux-x86-64.so.2", "./usr/lib/x86_64-linux-gnu/libc.so.6")
            "xkb-data" -> listOf("keycodes", "compat", "types", "symbols", "geometry", "rules").map { "./usr/share/X11/xkb/$it" }
            else -> emptyList()
        }
        val command = if (pkg.name == "dxvk") {
            listOf("/bin/tar", "-xzf", "/tmp/dxvk.deb", "-C", destination, "--strip-components=2", "dxvk-1.10.3/x64/d3d9.dll")
        } else if (pkg.name == "libwine") {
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
        progress?.extractedPackages(index + 1)
    }
}

private suspend fun runFexStep(session: File, builder: (File, List<String>) -> ProcessBuilder,
    stage: String, vararg args: String, requireMarker: Boolean = false) {
    val seconds = if ("/tmp/game-libs.deb" in args || "/tmp/libwine.deb" in args || "/tmp/wine32.deb" in args) 360 else if ("/tmp/vk" in args || args.any { it.startsWith("/tmp/i386-") }) 120 else 15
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

private val protonPython = listOf(
    Package("python3.13-minimal", "https://deb.debian.org/debian/pool/main/p/python3.13/python3.13-minimal_3.13.5-2+deb13u5_amd64.deb", 2224552L, "c1fda9e7b1bf15b2fa75a238d8a8710e142fe14c722fc650c5fc614f078c9073"),
    Package("libpython3.13-minimal", "https://deb.debian.org/debian/pool/main/p/python3.13/libpython3.13-minimal_3.13.5-2+deb13u5_amd64.deb", 863168L, "a4aa6a9a8c77f87bfe545e1d14ec42c001d189ace90e3aa75deec882b39dee49"),
    Package("libpython3.13-stdlib", "https://deb.debian.org/debian/pool/main/p/python3.13/libpython3.13-stdlib_3.13.5-2+deb13u5_amd64.deb", 1958624L, "db161322a3481d2c0c3b9a3b9a03c3ab0e2b1718f54b88755fb4a3f939165b84"),
    Package("python3-filelock", "https://deb.debian.org/debian/pool/main/p/python-filelock/python3-filelock_3.18.0-1+deb13u1_all.deb", 13440L, "809dc431ac61c4b12ee4f399a510fb5aaea4e6e5f90dd44190a14d96ad40604f"),
    Package("libexpat1", "https://deb.debian.org/debian/pool/main/e/expat/libexpat1_2.9.0-1~deb13u1_amd64.deb", 125744L, "feff874772cae904ae4d24e917b35664952bec4b4ae9100a4edda5a7fa746832"),
    Package("zlib1g", "https://deb.debian.org/debian/pool/main/z/zlib/zlib1g_1.3.dfsg+really1.3.1-1+deb13u1_amd64.deb", 88720L, "8c27c342230503b73dfde629642c3b352e87b554e06d60cf58772f236a305ceb"),
    Package("libuuid1", "https://deb.debian.org/debian/pool/main/u/util-linux/libuuid1_2.41.5-0+deb13u1_amd64.deb", 37848L, "c1bf4c4c3ff48c57fabf93307dfb56996b60cfa33927afc4158b5db36fb2721e"),
    Package("libbz2-1.0", "https://deb.debian.org/debian/pool/main/b/bzip2/libbz2-1.0_1.0.8-6_amd64.deb", 37912L, "cba4cda04244b5e481bb15524bc3c983a7d1b6f330013b9b381706a2fcb65310"),
    Package("liblzma5", "https://deb.debian.org/debian/pool/main/x/xz-utils/liblzma5_5.8.1-1+deb13u2_amd64.deb", 309696L, "b38acab30f295bf1066a6632e31cbd0a1980f2924b38040cda131d5dea5384ec"),
) + wevPackages.filter { it.name == "libffi8" }

private val steamLibraries = listOf(
    Package("web-libsensors5", "https://deb.debian.org/debian/pool/main/l/lm-sensors/libsensors5_3.6.2-2_amd64.deb", 37492L, "f0a994a6d7cfa695dea5343d0d1ba7eed796c0ad920c7282998b95f60049c4f6"),
    Package("web-libxxf86vm1", "https://deb.debian.org/debian/pool/main/libx/libxxf86vm/libxxf86vm1_1.1.4-1+b4_amd64.deb", 19320L, "f9f8487e536293e7ecf91fe7feb14e97e02a3aa652e207c661442dce775d3b14"),
    Package("web-libxcb-glx0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-glx0_1.17.0-2+b1_amd64.deb", 122380L, "cc59a3fa1c4ce376c3a32798179950810bd7b9be9a35bc76de1f5b5e7cc3925e"),
    Package("web-libxml2", "https://deb.debian.org/debian/pool/main/libx/libxml2/libxml2_2.12.7+dfsg+really2.9.14-2.1+deb13u3_amd64.deb", 699724L, "e0c6b63ce4602a036a526f60fe5e6c1586710688058d98fc1001b9b3147b7efd"),
    Package("web-libatomic1", "https://deb.debian.org/debian/pool/main/g/gcc-14/libatomic1_14.2.0-19_amd64.deb", 9308L, "212b399aae2f7299203d261a57e49372e09565a9a5ea971905f94a3960366c05"),
    Package("web-libgl1-mesa-dri", "https://deb.debian.org/debian/pool/main/m/mesa/libgl1-mesa-dri_25.0.7-2+deb13u1_amd64.deb", 46240L, "722fad9944bdfd29eb6421576331a2697f83bc4b3551d693edb7aefdde6bb198"),
    Package("web-mesa-libgallium", "https://deb.debian.org/debian/pool/main/m/mesa/mesa-libgallium_25.0.7-2+deb13u1_amd64.deb", 9630224L, "3e610f29321cdcc61337c86e6b4031ff60f0c9915fe19e6a862ac06480620ff4"),
    Package("web-libglx-mesa0", "https://deb.debian.org/debian/pool/main/m/mesa/libglx-mesa0_25.0.7-2+deb13u1_amd64.deb", 143408L, "2e6ab57de9931e890621d3ade04213b06e7142a4ae8a72a1756c44d0271aaeb7"),
    Package("web-libva-drm2", "https://deb.debian.org/debian/pool/main/libv/libva/libva-drm2_2.22.0-3_amd64.deb", 18324L, "5dce5007ddc0ce87a61db4d71476ce1a5a135737b5185ce2e8b7067342fcafc6"),
    Package("web-libva-x11-2", "https://deb.debian.org/debian/pool/main/libv/libva/libva-x11-2_2.22.0-3_amd64.deb", 23136L, "97baabc9ae8dfbe718ca80543dc7337d330dd17e2a59138bf42a66a35d59309b"),
    Package("web-libva2", "https://deb.debian.org/debian/pool/main/libv/libva/libva2_2.22.0-3_amd64.deb", 79372L, "b76bdd330de47a826698aaed10f53435b703e9a7d4415dd68269c97709f46a9b"),
    Package("web-libp11-kit0", "https://deb.debian.org/debian/pool/main/p/p11-kit/libp11-kit0_0.25.5-3_amd64.deb", 425240L, "784bf2063e166c8bc851a32623b74ebd85c499043a9d57c5bbd64fa63447f45a"),
    Package("web-libssl3t64", "https://deb.debian.org/debian/pool/main/o/openssl/libssl3t64_3.5.9-1~deb13u1_amd64.deb", 2464736L, "ffefb9af363e0e4592251b2533eb06453c8e470f7772e40263c4b2129251a6d5"),
    Package("web-libnettle8t64", "https://deb.debian.org/debian/pool/main/n/nettle/libnettle8t64_3.10.1-1_amd64.deb", 305436L, "1b03d4a9cd9c8143ba50fe6396f36937e901a317d492d179f4596862c1731cfe"),
    Package("web-libhogweed6t64", "https://deb.debian.org/debian/pool/main/n/nettle/libhogweed6t64_3.10.1-1_amd64.deb", 335240L, "b059ed155115ac09da295322de48ee1ed58ef5fa45edcc9e12ff0e94636ef25f"),
    Package("web-libunistring5", "https://deb.debian.org/debian/pool/main/libu/libunistring/libunistring5_1.3-2_amd64.deb", 476768L, "6dd3490bef06ea1096f32d10766b7e016cf579bfae8451d1b7df15ce05b8aa46"),
    Package("web-libtasn1-6", "https://deb.debian.org/debian/pool/main/libt/libtasn1-6/libtasn1-6_4.20.0-2+deb13u1_amd64.deb", 50112L, "23fec6e06583ce2bad9b2c04c9b485e90440e259b1abf8677cd80d3ce60831ad"),
    Package("web-libidn2-0", "https://deb.debian.org/debian/pool/main/libi/libidn2/libidn2-0_2.3.8-2_amd64.deb", 109096L, "90b039bcdc4578f8e1c4935adf8dbb525e36a164deefdbbb8c45bac347d48278"),
    Package("web-libkrb5support0", "https://deb.debian.org/debian/pool/main/k/krb5/libkrb5support0_1.21.3-5+deb13u1_amd64.deb", 33124L, "3a0acd8b37955c0e102c756b52c97df2a31f67b96453c35dab70df218d309117"),
    Package("web-libkrb5-3", "https://deb.debian.org/debian/pool/main/k/krb5/libkrb5-3_1.21.3-5+deb13u1_amd64.deb", 326056L, "47d71d6a7f2e59b9bae5f89602397594805113b95889ad18fa703cd53abafc97"),
    Package("web-libk5crypto3", "https://deb.debian.org/debian/pool/main/k/krb5/libk5crypto3_1.21.3-5+deb13u1_amd64.deb", 81152L, "7da07ee674b47f1f0be7cc89317c25310086a1f1761217d0f72e6ae2c5a69b84"),
    Package("web-libgssapi-krb5-2", "https://deb.debian.org/debian/pool/main/k/krb5/libgssapi-krb5-2_1.21.3-5+deb13u1_amd64.deb", 138356L, "30847c1fde4240567d7ed3aeab4f655dd591203758b857e85e824045aae70299"),
    Package("web-libkeyutils1", "https://deb.debian.org/debian/pool/main/k/keyutils/libkeyutils1_1.6.3-6_amd64.deb", 9456L, "0b11ad17be0300b63ad4eeb4c6450fed24d34b7b740f23e5363dcb29ee6d5eba"),
    Package("web-libgnutls30t64", "https://deb.debian.org/debian/pool/main/g/gnutls28/libgnutls30t64_3.8.9-3+deb13u4_amd64.deb", 1469024L, "18a8bdfd91c7e3bcb01719d55a2b56849c7160b34f1f52b1c4fdfdd41bf1352b"),
    Package("web-libgmp10", "https://deb.debian.org/debian/pool/main/g/gmp/libgmp10_6.3.0+dfsg-3_amd64.deb", 560220L, "d0d0265eb01770f17afd0f7c8c0622f80479dcfbbe13653a0debeec61464e622"),
    Package("web-libcom-err2", "https://deb.debian.org/debian/pool/main/e/e2fsprogs/libcom-err2_1.47.2-3+b12_amd64.deb", 25036L, "bd43e020b8fed399db3eebf098111f10fba4c436fff99ccad72cc7e27c9764ec"),
    Package("web-libcups2t64", "https://deb.debian.org/debian/pool/main/c/cups/libcups2t64_2.4.10-3+deb13u2_amd64.deb", 251548L, "278c57da32afceec1f406869e790b29f40c75b02bb8e512dd903d5a5264df9d2"),
    Package("web-libavahi-common3", "https://deb.debian.org/debian/pool/main/a/avahi/libavahi-common3_0.8-16_amd64.deb", 44224L, "fb092fc55f1c7f3db0ac64467f30ebae8145543570b8e99f17ce84cf1dd28bb6"),
    Package("web-libavahi-client3", "https://deb.debian.org/debian/pool/main/a/avahi/libavahi-client3_0.8-16_amd64.deb", 48384L, "27df3f1c0190d13ec6d014c5515c2ec8e9a49d0983f48fc9e5756ee4e62d7e37"),
    Package("web-libxft2", "https://deb.debian.org/debian/pool/main/x/xft/libxft2_2.3.6-1+b4_amd64.deb", 54516L, "0226da7b9186ab7a9f78efcbbefa7ce3b3b398745e1909e124a3d58471fa0edc"),
    Package("web-libwayland-egl1", "https://deb.debian.org/debian/pool/main/w/wayland/libwayland-egl1_1.23.1-3_amd64.deb", 5860L, "7c5c3429028b39b9432792db08cb218c43891df439ebc648b83ebee676a80ec5"),
    Package("web-libwayland-cursor0", "https://deb.debian.org/debian/pool/main/w/wayland/libwayland-cursor0_1.23.1-3_amd64.deb", 11880L, "26fccae2b1228744de0cad6c688550b8d13cd4e8d4ccf0cfdae015634ece673f"),
    Package("web-libwayland-client0", "https://deb.debian.org/debian/pool/main/w/wayland/libwayland-client0_1.23.1-3_amd64.deb", 26816L, "d1607e1db1a7c5378a2e5c6ae7b20f64dc6acf134f953d84a7f5204b74339f33"),
    Package("web-libuuid1", "https://deb.debian.org/debian/pool/main/u/util-linux/libuuid1_2.41.5-0+deb13u1_amd64.deb", 37848L, "c1bf4c4c3ff48c57fabf93307dfb56996b60cfa33927afc4158b5db36fb2721e"),
    Package("web-libopus0", "https://deb.debian.org/debian/pool/main/o/opus/libopus0_1.5.2-2_amd64.deb", 2851932L, "794056db33d71b2ac4bd8b5a4eb23b627bcb8a49d123c33b6e841a996253a067"),
    Package("web-libxv1", "https://deb.debian.org/debian/pool/main/libx/libxv/libxv1_1.0.11-1.1+b3_amd64.deb", 23356L, "e19f6bdcd20c1c28fefea29f0a95c33232dd5f0d26e0079675ac8ba4af4eda07"),
    Package("web-libxshmfence1", "https://deb.debian.org/debian/pool/main/libx/libxshmfence/libxshmfence1_1.3.3-1_amd64.deb", 10884L, "7b339e9e5b2349723d35af4df89bcc7aa456bbdf8ba1754358f9b44c3fe1f964"),
    Package("web-libxkbfile1", "https://deb.debian.org/debian/pool/main/libx/libxkbfile/libxkbfile1_1.1.0-1+b4_amd64.deb", 76516L, "989b61e0eb7f1f99d0e969a5957e9a857a95941d5c0e86d5e2b502008b4ac28e"),
    Package("web-libxkbcommon-x11-0", "https://deb.debian.org/debian/pool/main/libx/libxkbcommon/libxkbcommon-x11-0_1.7.0-2_amd64.deb", 16184L, "b5cff6287d0d90b66224edfb7208709c5d35511215d87d2836919e4f7d367653"),
    Package("web-libxcb-xkb1", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-xkb1_1.17.0-2+b1_amd64.deb", 129972L, "a46b8d860fbff32c8021dac6036d83859c24ad8700cd1b977cda116d37a2dd35"),
    Package("web-libxcb-dri2-0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-dri2-0_1.17.0-2+b1_amd64.deb", 106688L, "9ea1d6b678eeb3ecad1c5f713dbd5d17ff3b46dcc916c8610910a446017b8fcb"),
    Package("web-libxau6", "https://deb.debian.org/debian/pool/main/libx/libxau/libxau6_1.0.11-1_amd64.deb", 20392L, "689a9f0e0ba3e2c65431f864871e303ee904de69dd28abfc462663fae030227f"),
    Package("web-libpciaccess0", "https://deb.debian.org/debian/pool/main/libp/libpciaccess/libpciaccess0_0.17-3+b3_amd64.deb", 51920L, "d9a0091071635a84e837051e4813005ac445071731becea28fba4d9806df5252"),
    Package("web-libegl1", "https://deb.debian.org/debian/pool/main/libg/libglvnd/libegl1_1.7.0-1+b2_amd64.deb", 34588L, "62e7bc8ccd47a60e55aad17f83d8d474310d782eb8589bbce2ab714c31712406"),
    Package("web-libepoxy0", "https://deb.debian.org/debian/pool/main/libe/libepoxy/libepoxy0_1.5.10-2_amd64.deb", 192728L, "4c4c8024f2175086de65bca9fdc3fbb967f2863ebf249d489c66d0c8103dd3a3"),
    Package("web-libdrm-intel1", "https://deb.debian.org/debian/pool/main/libd/libdrm/libdrm-intel1_2.4.124-2_amd64.deb", 64104L, "188ab1fd74c838b3c8055d62107351e16a4bb7a25d39c30bbb9aac30ddd37238"),
    Package("web-libdrm-amdgpu1", "https://deb.debian.org/debian/pool/main/libd/libdrm/libdrm-amdgpu1_2.4.124-2_amd64.deb", 22632L, "c1d97a5e32e2bc68e833b8abeae026b6306198e87ee4396a7ffecd4779caefbf"),
    Package("web-libibus-1.0-5", "https://deb.debian.org/debian/pool/main/i/ibus/libibus-1.0-5_1.5.32-2_amd64.deb", 464272L, "68bdb1d1f4ef76b865025754c4205dd8dd1e759606f1eda1859a3aa9c0271ad0"),
    Package("web-libatspi2.0-0t64", "https://deb.debian.org/debian/pool/main/a/at-spi2-core/libatspi2.0-0t64_2.56.2-1+deb13u2_amd64.deb", 81056L, "65e9c9ecbd820fba2d04104cddd0bad33d256cbdfe0d1cb5365f10e363df2315"),
    Package("web-libatk1.0-0t64", "https://deb.debian.org/debian/pool/main/a/at-spi2-core/libatk1.0-0t64_2.56.2-1+deb13u2_amd64.deb", 51996L, "24786bc90e3ff80c4d1d8bdb5ec18bb5f06df9081a5233eb080f3202fcf6a1c3"),
    Package("web-libatk-bridge2.0-0t64", "https://deb.debian.org/debian/pool/main/a/at-spi2-core/libatk-bridge2.0-0t64_2.56.2-1+deb13u2_amd64.deb", 68516L, "c0fe87ea1bdca2f938eaa8286af5ad38ecd15cf18c6cfb5961d7d46ac3192325"),
    Package("web-libselinux1", "https://deb.debian.org/debian/pool/main/libs/libselinux/libselinux1_3.8.1-1_amd64.deb", 84680L, "68bb8d32bd8d6d7d2f5952a169db03d1484b46ae1e52abccdec42a19dccea5d5"),
    Package("web-libx11-xcb1", "https://deb.debian.org/debian/pool/main/libx/libx11/libx11-xcb1_1.8.12-1_amd64.deb", 247128L, "e05f94d21a932fba5b09b9b13d99df776b155d3bc792c0e294451df9ffe1ba25"),
    Package("web-libxcb-randr0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-randr0_1.17.0-2+b1_amd64.deb", 116736L, "f5d9fe5fdf797918f81f0abf6cfd4270bd54659540cddb4da709ab7154523214"),
    Package("web-libxcb-xfixes0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-xfixes0_1.17.0-2+b1_amd64.deb", 109288L, "f9c1aafc18bf9e4662e34bbaf3bb00f1f4e8c2fc1dd786fdfb6cb9cb6c64fae7"),
    Package("web-libsqlite3-0", "https://deb.debian.org/debian/pool/main/s/sqlite3/libsqlite3-0_3.46.1-7+deb13u2_amd64.deb", 914584L, "0a459adaffd901109f7811ab65f58e7a957b4907d05539cf3d1184efdcde0468"),
    Package("web-libgl1", "https://deb.debian.org/debian/pool/main/libg/libglvnd/libgl1_1.7.0-1+b2_amd64.deb", 89504L, "87fa2f6e5abaed4ed385fac879c8dd735af719ee2300222d901793c66e041678"),
    Package("web-libglx0", "https://deb.debian.org/debian/pool/main/libg/libglvnd/libglx0_1.7.0-1+b2_amd64.deb", 34892L, "2721fdca0fe3bd963cb39482eabc253af52b88f4a7f6dbb69e475549daf5af3b"),
    Package("web-libglvnd0", "https://deb.debian.org/debian/pool/main/libg/libglvnd/libglvnd0_1.7.0-1+b2_amd64.deb", 51960L, "887f74008166549ce9e100c906aa937e95d6e5ce1c8d86efe8c95fd953359b9c"),
    Package("web-libxrandr2", "https://deb.debian.org/debian/pool/main/libx/libxrandr/libxrandr2_1.5.4-1+b3_amd64.deb", 36312L, "11e3490de93a8bbee3daba719cb8e1325a26fb3c125525c34bdcb7deb05eb9b2"),
    Package("web-libxext6", "https://deb.debian.org/debian/pool/main/libx/libxext/libxext6_1.3.4-1+b3_amd64.deb", 50448L, "fc618ec40465e5ce48622606299cb47833efc3fb235ba15543b81f850722f443"),
    Package("web-libxrender1", "https://deb.debian.org/debian/pool/main/libx/libxrender/libxrender1_0.9.12-1_amd64.deb", 27896L, "9d042dfd5e613be1e02e6ddd0c5c4adef19c5eb08f6db838c2eba672c496dca4"),
    Package("web-libxfixes3", "https://deb.debian.org/debian/pool/main/libx/libxfixes/libxfixes3_6.0.0-2+b4_amd64.deb", 20228L, "3fdd95d86d8e9d63e11f52070935c8f9f912c36aa3b17338d969f7685f3ed4fb"),
    Package("web-libxi6", "https://deb.debian.org/debian/pool/main/libx/libxi/libxi6_1.8.2-1_amd64.deb", 78896L, "093d0903f35bb7a9f6815180ee040e6951fecf9b66c128cd72f064710210606e"),
    Package("web-libxss1", "https://deb.debian.org/debian/pool/main/libx/libxss/libxss1_1.2.3-1+b3_amd64.deb", 16984L, "302d4a97800429fa0d67ae2e0e8e3adc1228b12d25d3d3cca6c9d24eeff40a6c"),
    Package("web-libxcursor1", "https://deb.debian.org/debian/pool/main/libx/libxcursor/libxcursor1_1.2.3-1_amd64.deb", 39732L, "bb0dbf58b804faaa74ed9efdae61c4b14bb0b4855680798f63e5ca6a4954976b"),
    Package("web-libxinerama1", "https://deb.debian.org/debian/pool/main/libx/libxinerama/libxinerama1_1.1.4-3+b4_amd64.deb", 15992L, "49d4e1628960407b8be2880a42428e7629801715a8a5697d42c0b0ca0a479911"),
    Package("web-zlib1g", "https://deb.debian.org/debian/pool/main/z/zlib/zlib1g_1.3.dfsg+really1.3.1-1+deb13u1_amd64.deb", 88720L, "8c27c342230503b73dfde629642c3b352e87b554e06d60cf58772f236a305ceb"),
    Package("web-libdbus-1-3", "https://deb.debian.org/debian/pool/main/d/dbus/libdbus-1-3_1.16.2-2_amd64.deb", 177904L, "bbcb711daff7e104b5f80f9b05475b6142674bfe65518a36a56e96a91068a3f5"),
    Package("web-libsystemd0", "https://deb.debian.org/debian/pool/main/s/systemd/libsystemd0_257.13-1~deb13u1_amd64.deb", 454648L, "ab0d4127b5e46e6f8c015a1db15a62ba9ae274cdefa150083adf90ada0600ea1"),
    Package("web-libcap2", "https://deb.debian.org/debian/pool/main/libc/libcap2/libcap2_2.75-10+deb13u1+b3_amd64.deb", 28988L, "89fc4d34fc7a28ad6f0fcd0c561ab253b9dedf6f77f5a000b47c276c8295bf67"),
    Package("web-liblzma5", "https://deb.debian.org/debian/pool/main/x/xz-utils/liblzma5_5.8.1-1+deb13u2_amd64.deb", 309696L, "b38acab30f295bf1066a6632e31cbd0a1980f2924b38040cda131d5dea5384ec"),
    Package("web-libzstd1", "https://deb.debian.org/debian/pool/main/libz/libzstd/libzstd1_1.5.7+dfsg-1_amd64.deb", 303836L, "2f6a2aeacfc925eba8b00ac9139bc4bfccf8cacb09eb93de067074b26948eef9"),
    Package("web-libasound2t64", "https://deb.debian.org/debian/pool/main/a/alsa-lib/libasound2t64_1.2.14-1+deb13u1_amd64.deb", 380896L, "5495496142d57e5ad6d581ac5456ec3c87f872c109a2bfb815d154b673eebc67"),
    Package("web-libudev1", "https://deb.debian.org/debian/pool/main/s/systemd/libudev1_257.13-1~deb13u1_amd64.deb", 152300L, "5d41c284f5a93b05bc7d648b61a02dd2bb9ff05b2261ad1a8b7d96044a0cfa88"),
    Package("web-libxtst6", "https://deb.debian.org/debian/pool/main/libx/libxtst/libxtst6_1.2.5-1_amd64.deb", 25756L, "4f254f80b8984203474745d6428e8c2de2148f19b37aa01a601dbe9ac03196eb"),
    Package("web-libglib2.0-0t64", "https://deb.debian.org/debian/pool/main/g/glib2.0/libglib2.0-0t64_2.84.4-3~deb13u5_amd64.deb", 1521120L, "e2baf92c57d1db1753e5781a61450d9a01e7833c7bd2dfe87776a6811c11ecc2"),
    Package("web-libpcre2-8-0", "https://deb.debian.org/debian/pool/main/p/pcre2/libpcre2-8-0_10.46-1~deb13u3_amd64.deb", 299148L, "e226f661d918f04daf38cdbc4806b7ed7d6ef95c7eb0ade692fc350e31970040"),
    Package("web-libffi8", "https://deb.debian.org/debian/pool/main/libf/libffi/libffi8_3.4.8-2_amd64.deb", 24144L, "0ebdc340de33333639c3c63874cd4b15ac2e83dfa1ef3053b7eefaf4919f4f68"),
    Package("web-libdrm2", "https://deb.debian.org/debian/pool/main/libd/libdrm/libdrm2_2.4.124-2_amd64.deb", 39032L, "fe2276901c7cd7b8079de63072d37fe1cbeb4eb001a3bc1f1d662ad89aa0890e"),
    Package("web-libnss3", "https://deb.debian.org/debian/pool/main/n/nss/libnss3_3.110-1+deb13u5_amd64.deb", 1392784L, "7059839165c39e734ff59c712fde83ef5ea01328872819dfbabd1c08e75f3116"),
    Package("web-libnspr4", "https://deb.debian.org/debian/pool/main/n/nspr/libnspr4_4.36-1_amd64.deb", 109800L, "87fc2039ee89cff2b8010fa9535706b1def40031acfc52bf12197dcb3cb7b064"),
    Package("web-libgbm1", "https://deb.debian.org/debian/pool/main/m/mesa/libgbm1_25.0.7-2+deb13u1_amd64.deb", 44592L, "31fb6d76b9ceaf13848fa617df53f85f62626b4fe7464a93811c720af6d5f2dd"),
    Package("web-libxcb-shm0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-shm0_1.17.0-2+b1_amd64.deb", 105284L, "d1777a813f484e89f3dcaadd1d5f2b1a13e9313b6bf70eded16d8ce743208fef"),
    Package("web-libxcb-dri3-0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-dri3-0_1.17.0-2+b1_amd64.deb", 106892L, "f446d42fb5fcebbb3e347368ba83616769fdb271d85b2f49048e337f3163d267"),
    Package("web-libwayland-server0", "https://deb.debian.org/debian/pool/main/w/wayland/libwayland-server0_1.23.1-3_amd64.deb", 34432L, "2967212bd582e0dffca443fdc44f4c660e7368d41f7ee3a7f6314e0c3abfe9ea"),
    Package("web-libexpat1", "https://deb.debian.org/debian/pool/main/e/expat/libexpat1_2.9.0-1~deb13u1_amd64.deb", 125744L, "feff874772cae904ae4d24e917b35664952bec4b4ae9100a4edda5a7fa746832"),
    Package("web-libxcomposite1", "https://deb.debian.org/debian/pool/main/libx/libxcomposite/libxcomposite1_0.4.6-1_amd64.deb", 16348L, "20e3c1d9b2135f0c8c4246a9fd26a51a57d5850c3b36ecc173c45d6be7328af3"),
    Package("web-libxdamage1", "https://deb.debian.org/debian/pool/main/libx/libxdamage/libxdamage1_1.1.6-1+b2_amd64.deb", 15460L, "e51e43f23f3befbc1f9408271f4df6773d37caece9ce7e1f38abade382f7fbf7"),
    Package("web-libxkbcommon0", "https://deb.debian.org/debian/pool/main/libx/libxkbcommon/libxkbcommon0_1.7.0-2_amd64.deb", 112700L, "f75ee544f55acc6a271debfab3ea4ae0458afc89d81cfe1a71137e07d4895b86"),
    Package("web-libmount1", "https://deb.debian.org/debian/pool/main/u/util-linux/libmount1_2.41.5-0+deb13u1_amd64.deb", 210408L, "6d00f45f2e80e078e906e3eedecd3ba6913e39fef49bff361ee583f17f00ec05"),
    Package("web-libblkid1", "https://deb.debian.org/debian/pool/main/u/util-linux/libblkid1_2.41.5-0+deb13u1_amd64.deb", 171612L, "81535f3c2c0efc732965907c8749103a0a26377c761622c9ce39b4c92dcde52f"),
    Package("i386-libatomic1", "https://deb.debian.org/debian/pool/main/g/gcc-14/libatomic1_14.2.0-19_i386.deb", 7648L, "99b97383f7b8c768e04b5bed83b3854c5a4d9eaed2558632508fde8ef2ec7906"),
    Package("i386-libedit2", "https://deb.debian.org/debian/pool/main/libe/libedit/libedit2_3.1-20250104-1_i386.deb", 98100L, "484df5a0249534e8a1378733f33058a616ff4b9d3349c7830d1b14548e9759c3"),
    Package("i386-libtinfo6", "https://deb.debian.org/debian/pool/main/n/ncurses/libtinfo6_6.5+20250216-2_i386.deb", 349776L, "3488ab080c07056b2ddef81f3d75fac7358ebfd63ac04a224fa87571152f39b7"),
    Package("i386-libxml2", "https://deb.debian.org/debian/pool/main/libx/libxml2/libxml2_2.12.7+dfsg+really2.9.14-2.1+deb13u3_i386.deb", 734672L, "361ae44454c7bbdb0a01a3564a9838a0fc5d32b563e4a7f03bcae8d4b484588b"),
    Package("i386-libxcb-glx0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-glx0_1.17.0-2+b1_i386.deb", 123664L, "eec799cf9a756f8b8ec5357d21ae973e526ce2ccce8be2e141695f7337df0902"),
    Package("i386-libxcb-shm0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-shm0_1.17.0-2+b1_i386.deb", 105372L, "c96eb689f88d25e284328eff50f2faf334c13648ef5ea66fe7e1a3ef5849b0b5"),
    Package("i386-libxxf86vm1", "https://deb.debian.org/debian/pool/main/libx/libxxf86vm/libxxf86vm1_1.1.4-1+b4_i386.deb", 20136L, "b3f612262c335fde6536d4fa62df37640a5e376c29e8e484bfce70f7ee6eabd0"),
    Package("i386-libdrm-amdgpu1", "https://deb.debian.org/debian/pool/main/libd/libdrm/libdrm-amdgpu1_2.4.124-2_i386.deb", 25376L, "e4f8efca9d0214ffe890165ed87a8a5675ace48713a4d53f979df68c32ae4ccb"),
    Package("i386-libdrm-intel1", "https://deb.debian.org/debian/pool/main/libd/libdrm/libdrm-intel1_2.4.124-2_i386.deb", 67300L, "a7e30963f22af48d68d78f6400ea43d25d5452d108f651886ebe962504ce3469"),
    Package("i386-libpciaccess0", "https://deb.debian.org/debian/pool/main/libp/libpciaccess/libpciaccess0_0.17-3+b3_i386.deb", 53820L, "d16fddaa98f1f1016b70ea6bb15e24e5fc2a837c8c1107e0c6e02cdbf8d3c999"),
    Package("i386-libelf1t64", "https://deb.debian.org/debian/pool/main/e/elfutils/libelf1t64_0.192-4_i386.deb", 195368L, "857d2cfe946eea39d9c670522d61675a0fc546f65e7fb33ae5088626c7293468"),
    Package("i386-libexpat1", "https://deb.debian.org/debian/pool/main/e/expat/libexpat1_2.9.0-1~deb13u1_i386.deb", 134248L, "dacea4f5745522893556052bf5f387fbab019e1547b8dd4a120fa593d9d1f15d"),
    Package("i386-libsensors5", "https://deb.debian.org/debian/pool/main/l/lm-sensors/libsensors5_3.6.2-2_i386.deb", 38160L, "b999b735f40d17cc274f80fe98194e1a1edfd134de772168d34acd19ce587ca2"),
    Package("i386-libxcb-randr0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-randr0_1.17.0-2+b1_i386.deb", 117940L, "e31b2b6b7d0937a4052f143ccd4c639c2afae28a22c32a6c083d07c5bce025a9"),
    Package("i386-libmount1", "https://deb.debian.org/debian/pool/main/u/util-linux/libmount1_2.41.5-0+deb13u1_i386.deb", 226056L, "d93e3014d2af147b4a5e6324ce28dd83f12d0375c7398c6d5f9e185eb6304577"),
    Package("i386-libblkid1", "https://deb.debian.org/debian/pool/main/u/util-linux/libblkid1_2.41.5-0+deb13u1_i386.deb", 187684L, "541f172e77a6e8148ae0171f7dabd11545cf3dc4a3b53e4d1782c9538a388f9a"),
    Package("i386-libselinux1", "https://deb.debian.org/debian/pool/main/libs/libselinux/libselinux1_3.8.1-1_i386.deb", 88288L, "9d5628efff228a00a804638409e3c265ada5cf5ccc6eb25cf37865179c945f74"),
    Package("i386-libuuid1", "https://deb.debian.org/debian/pool/main/u/util-linux/libuuid1_2.41.5-0+deb13u1_i386.deb", 39104L, "44241a22bd0939e46e9f43ad96159c8154fdb6c440a15841ea77e834788958e4"),
    Package("i386-libdrm2", "https://deb.debian.org/debian/pool/main/libd/libdrm/libdrm2_2.4.124-2_i386.deb", 41948L, "366cf26a5c5f1003225ef57b442b3dce8a5dd555487633bd2de5278edca9e854"),
    Package("i386-libva2", "https://deb.debian.org/debian/pool/main/libv/libva/libva2_2.22.0-3_i386.deb", 83572L, "d79110da58668e93b6728d51130db75cc0010f4fbd9a73daf43a0cdd4be3deff"),
    Package("i386-libva-x11-2", "https://deb.debian.org/debian/pool/main/libv/libva/libva-x11-2_2.22.0-3_i386.deb", 23716L, "ed03673aac6d305bf766287c385b346e4c97b9c45ce78abf8e2b4ab57092802c"),
    Package("i386-libva-drm2", "https://deb.debian.org/debian/pool/main/libv/libva/libva-drm2_2.22.0-3_i386.deb", 18568L, "ac3d78a88be35f242ca9cd490b5272250401e99e0f501255f0a981e533c26247"),
    Package("i386-libx11-xcb1", "https://deb.debian.org/debian/pool/main/libx/libx11/libx11-xcb1_1.8.12-1_i386.deb", 247136L, "c17ba14a5a1c8b5733eef8eb54e640df27816d5fa6636c512d75374ca5305029"),
    Package("i386-libxcb-dri3-0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-dri3-0_1.17.0-2+b1_i386.deb", 107196L, "8ec62578b10cdf0b85e5298563ac16fe69bfdc1c1a87c5be35140343f3dc8927"),
    Package("i386-libxcb-present0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-present0_1.17.0-2+b1_i386.deb", 105712L, "d3453767790b2ef25a546e3c3ecd4545945a588c9dd95221fd0ecd9fded054f1"),
    Package("i386-libxcb-sync1", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-sync1_1.17.0-2+b1_i386.deb", 108924L, "5d18a7856f73baaa192d51ef6e8b3f03b4268837c9769a508a04067274446aff"),
    Package("i386-libxcb-xfixes0", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb-xfixes0_1.17.0-2+b1_i386.deb", 109700L, "b715b1a5d5f41632b5c5592f1c413401cf1538d9788f8e8ab91448522f26b123"),
    Package("i386-libxshmfence1", "https://deb.debian.org/debian/pool/main/libx/libxshmfence/libxshmfence1_1.3.3-1_i386.deb", 11068L, "4ec808885b3d94846ed2fa7039b1388e21828ed083630b50f74a338c2075654b"),
    Package("i386-libvulkan1", "https://deb.debian.org/debian/pool/main/v/vulkan-loader/libvulkan1_1.4.309.0-1_i386.deb", 139820L, "5561b8b95bfd4123dc6f7c73e332591840d3e116e5d067e9e813843a630e1230"),
    Package("i386-libgbm1", "https://deb.debian.org/debian/pool/main/m/mesa/libgbm1_25.0.7-2+deb13u1_i386.deb", 45680L, "2912458ba1037c30e9116efccfa0977507b2a0eb6ef904ce1ae14ffd20e81331"),
    Package("i386-libwayland-client0", "https://deb.debian.org/debian/pool/main/w/wayland/libwayland-client0_1.23.1-3_i386.deb", 27448L, "90b8eead79f4d4b11497752e58a848a3684e4a922b14bdd6445aab1f17573461"),
    Package("i386-libwayland-server0", "https://deb.debian.org/debian/pool/main/w/wayland/libwayland-server0_1.23.1-3_i386.deb", 36076L, "44d52ef7b5ce89bee25133e3eaafa2cac130e7c2b31d3862f97bfeadc8ad76cb"),
    Package("i386-libegl1", "https://deb.debian.org/debian/pool/main/libg/libglvnd/libegl1_1.7.0-1+b2_i386.deb", 36352L, "e0bd13aab1c9a83944f5133570366ab7c876df7a35f1ba2d97354363efa273ab"),
    Package("i386-libgl1", "https://deb.debian.org/debian/pool/main/libg/libglvnd/libgl1_1.7.0-1+b2_i386.deb", 82748L, "2d61aa7c7b39a07e3bc691239b524fee99a2fc92da2b6706b518db7b0e315554"),
    Package("i386-libglx0", "https://deb.debian.org/debian/pool/main/libg/libglvnd/libglx0_1.7.0-1+b2_i386.deb", 36812L, "94b2d3e10d5fa4aac9fd98bbdff7d7285f70051276225b67ac8017d0516d5830"),
    Package("i386-libglvnd0", "https://deb.debian.org/debian/pool/main/libg/libglvnd/libglvnd0_1.7.0-1+b2_i386.deb", 44068L, "756fce6f41fae7c61ce16cdb80815083833f78e382819b93d2b65d63f6dd71a0"),
    Package("i386-libxext6", "https://deb.debian.org/debian/pool/main/libx/libxext/libxext6_1.3.4-1+b3_i386.deb", 52480L, "9e15d0b7f325c70081acb33e21bf019a1bb7c9f0df262ece49bef91d072705a1"),
    Package("i386-libxrandr2", "https://deb.debian.org/debian/pool/main/libx/libxrandr/libxrandr2_1.5.4-1+b3_i386.deb", 37888L, "b3940d28cd51c5fb295737085bcca24064f3288a3b98cea3f9f92a4dfa757c72"),
    Package("i386-libxrender1", "https://deb.debian.org/debian/pool/main/libx/libxrender/libxrender1_0.9.12-1_i386.deb", 28996L, "c1666fddcb0ded151fbe3a2569264761b4e8a18e862bcc2bce156aa0f06d3473"),
    Package("i386-libxfixes3", "https://deb.debian.org/debian/pool/main/libx/libxfixes/libxfixes3_6.0.0-2+b4_i386.deb", 20652L, "5ab7a33e21647a5398d422eff7426595c1bcbb8a58574c0cc8aa1a4f0a44c6cc"),
    Package("i386-libxi6", "https://deb.debian.org/debian/pool/main/libx/libxi/libxi6_1.8.2-1_i386.deb", 81176L, "5a423e684387b8595cd9de0496279cef5a2bf54afd6a5c165d92b6e692e5a0fe"),
    Package("i386-libxss1", "https://deb.debian.org/debian/pool/main/libx/libxss/libxss1_1.2.3-1+b3_i386.deb", 17308L, "6ed6fe056094d5267460c8af77400e6a743e7a3dd88c1931623094f97aaf98d3"),
    Package("i386-libxcursor1", "https://deb.debian.org/debian/pool/main/libx/libxcursor/libxcursor1_1.2.3-1_i386.deb", 41240L, "730d69855b63ad950143bd3b1a4629b25633eaa691148e9fde1dfe38495da809"),
    Package("i386-libxinerama1", "https://deb.debian.org/debian/pool/main/libx/libxinerama/libxinerama1_1.1.4-3+b4_i386.deb", 16240L, "53618c19fc1f95d814e57a67b81d079ef6afef35f9fdc017193b3834b602ed00"),
    Package("i386-zlib1g", "https://deb.debian.org/debian/pool/main/z/zlib/zlib1g_1.3.dfsg+really1.3.1-1+deb13u1_i386.deb", 84544L, "afae7e13993b441bcedf77b1497d81483ed0cec29c2ed90abbc03a46edb93754"),
    Package("i386-libdbus-1-3", "https://deb.debian.org/debian/pool/main/d/dbus/libdbus-1-3_1.16.2-2_i386.deb", 190764L, "2a6491a71245ea6863b5873743ee3f57b89dc9b3698441a94704b9360050652e"),
    Package("i386-libsystemd0", "https://deb.debian.org/debian/pool/main/s/systemd/libsystemd0_257.13-1~deb13u1_i386.deb", 486216L, "e034259827e162c4c01ef4412bc6a2c4b4c3e2744767e5c08338132a0e2cf0ad"),
    Package("i386-libcap2", "https://deb.debian.org/debian/pool/main/libc/libcap2/libcap2_2.75-10+deb13u1+b3_i386.deb", 30108L, "15cdfa6ca972c7c81e48e0c030a2b3ae16acb146cca45659bf72919f4af94aeb"),
    Package("i386-liblzma5", "https://deb.debian.org/debian/pool/main/x/xz-utils/liblzma5_5.8.1-1+deb13u2_i386.deb", 320024L, "d37759a38fe8814b9b2cc5c8083064cd290ffaa85408968643be5b6f11903b96"),
    Package("i386-libzstd1", "https://deb.debian.org/debian/pool/main/libz/libzstd/libzstd1_1.5.7+dfsg-1_i386.deb", 309160L, "305f0ab5f16552c44906b3f3f6e9ad3eb33f6f857c3347fdf3bd987abd6989a9"),
    Package("i386-libasound2t64", "https://deb.debian.org/debian/pool/main/a/alsa-lib/libasound2t64_1.2.14-1+deb13u1_i386.deb", 411232L, "8e5c56690975924768c32ad126034e5888de0df3d6beced709da08566d77350d"),
    Package("i386-libpulse0", "https://deb.debian.org/debian/pool/main/p/pulseaudio/libpulse0_17.0+dfsg1-2+b1_i386.deb", 276164L, "ec7887ebe910ea46f6c0fd9f813e1338608361ce6d50582d7e2474fd753d582e"),
    Package("i386-libudev1", "https://deb.debian.org/debian/pool/main/s/systemd/libudev1_257.13-1~deb13u1_i386.deb", 156212L, "ba085b6e9587a9e5f5aec062ae493b35901ee0e07aebe3aec4261c85e87812f6"),
    Package("i386-libxtst6", "https://deb.debian.org/debian/pool/main/libx/libxtst/libxtst6_1.2.5-1_i386.deb", 26352L, "39e3e4c8ddd520f3b09b3cb66d5c37e3ec9dcf3f3cdbd2f74abd40361af7b737"),
    Package("i386-libglib2.0-0t64", "https://deb.debian.org/debian/pool/main/g/glib2.0/libglib2.0-0t64_2.84.4-3~deb13u5_i386.deb", 1590280L, "e773e9c94f3c833ffa75fe8531cb16c8e9f4717cc76201badffeb45c1b4bf56c"),
    Package("i386-libpcre2-8-0", "https://deb.debian.org/debian/pool/main/p/pcre2/libpcre2-8-0_10.46-1~deb13u3_i386.deb", 295836L, "7a80279bab807488dd0ef63e068b136cb862bcbda73f853451fd2e65e443ebce"),
    Package("i386-libffi8", "https://deb.debian.org/debian/pool/main/libf/libffi/libffi8_3.4.8-2_i386.deb", 21556L, "8bafefb38c320ca27796070c881595ce04d900c3b534ac142a494daf1fe1db13"),
    Package("i386-libc6", "https://deb.debian.org/debian/pool/main/g/glibc/libc6_2.41-12+deb13u5_i386.deb", 2720280L, "8b29b5d68814a9dd4cbc37e2ddbae7cef608e54083a369e6545d7fcca76e813b"),
    Package("i386-libgcc-s1", "https://deb.debian.org/debian/pool/main/g/gcc-14/libgcc-s1_14.2.0-19_i386.deb", 88164L, "a4c71fd856d2a48a7505a087b4186e3cca23f94603c05e3fb7c799b27e72f761"),
    Package("i386-libstdc++6", "https://deb.debian.org/debian/pool/main/g/gcc-14/libstdc++6_14.2.0-19_i386.deb", 765444L, "b6020260b92a97ac33ae58a73b16f3ab31fed7632e9b861f7cd5fc393facd6ed"),
    Package("i386-libx11-6", "https://deb.debian.org/debian/pool/main/libx/libx11/libx11-6_1.8.12-1_i386.deb", 838484L, "0a4ee67fffb3299953a9bd298c33e4f66d1b7f2f112eb83eb32c8e4351927741"),
    Package("i386-libxcb1", "https://deb.debian.org/debian/pool/main/libx/libxcb/libxcb1_1.17.0-2+b1_i386.deb", 148068L, "a4c421cf27ef4f66b32f650e3ac8bbd12bc8ec28b70a3be5dcc56dc3453e8d3e"),
    Package("i386-libxau6", "https://deb.debian.org/debian/pool/main/libx/libxau/libxau6_1.0.11-1_i386.deb", 20744L, "1645415b2ea8b64268f87944b733b9f9a2f243f89eb73555120eaf459fa06a57"),
    Package("i386-libxdmcp6", "https://deb.debian.org/debian/pool/main/libx/libxdmcp/libxdmcp6_1.1.5-1_i386.deb", 28200L, "06b3a5d82fd69b1ff66e4e68fd4cf55f616864a29f456609a1f92b275b6126f7"),
    Package("i386-libbsd0", "https://deb.debian.org/debian/pool/main/libb/libbsd/libbsd0_0.12.2-2_i386.deb", 134068L, "72dccfe87335f7c5efde97345b3ddf3157fdc5b0c441a8cb413722928ddcd510"),
    Package("i386-libmd0", "https://deb.debian.org/debian/pool/main/libm/libmd/libmd0_1.1.0-2+b1_i386.deb", 38444L, "42e150e95df064f5e9704cca46fc6d5755416681c96811cfa468e5a638dd425d"),
) + wevPackages.filter { it.name == "xkb-data" } + winePackages.filter { it.name in setOf("libc6", "libgcc-s1") } +
    graphicsPackages.filter { it.name in setOf("libllvm19", "libz3-4", "libelf1t64", "libedit2", "libtinfo6", "libxcb-present0", "libxcb-sync1", "libstdc++6", "libx11-6", "libxcb1", "libxau6", "libxdmcp6", "libbsd0", "libmd0") }

internal suspend fun prepareLinuxSteam(context: Context, session: File, home: File,
    builder: (File, List<String>) -> ProcessBuilder, proton: Boolean, onStage: (SteamProgress) -> Unit): File = fexCacheLock.withLock {
    val stage = File(session, "guest")
    if (proton) {
        unpack(context, session, builder, steamLibraries, "/tmp/guest")
        unpack(context, session, builder, protonPython, "/tmp/guest")
        return@withLock stage
    }
    val guest = File(context.filesDir, "linux/steam-libraries")
    val libraries = SteamLibraries(guest, steamLibraries.joinToString("\n") { it.sha })
    val reason = libraries.rebuildReason()
    if (reason != null) {
        onStage(SteamProgress("Готовим пакеты Steam"))
        unpack(context, session, builder, steamLibraries, "/tmp/guest",
            SteamPackageProgress(steamLibraries.size, reason, onStage))
        onStage(SteamProgress("Проверяем загрузчик Steam"))
        val loader = "/tmp/guest/usr/lib/i386-linux-gnu/ld-linux.so.2"
        runFexStep(session, builder, "FEX i386", "/tmp/usr/bin/FEX", loader, "--version")
        libraries.publish(stage)
        val shared = wevPackages + winePackages + graphicsPackages + tlsPackages
        steamLibraries.filterNot { it in shared }.forEach { it.cache(context).delete() }
    }
    onStage(SteamProgress("Подключаем библиотеки Steam"))
    val steam = File(home, ".local/share/Steam")
    check(steam.canonicalFile == File(home.canonicalFile, ".local/share/Steam")) { "Путь Steam недоступен" }
    if (!File(steam, "ubuntu12_32/steam").isFile) {
        val pkg = Package("Steam Linux", "https://client-update.akamai.steamstatic.com/steam_ubuntu12.zip.2d79dcdc2ac3b644f2663cb2607964d537ee7f13",
            4552071L, "12fb90991a1ec79e3912cec1c06a23959cec21a18ccdab652a716048bce991a7")
        val zip = File(session, "steam.zip")
        download(pkg, zip)
        check(zip.verified(pkg)) { "Изменился архив Steam Linux" }
        zip.inputStream().buffered().use { input ->
            check(input.skip(20) == 20L)
            java.util.zip.ZipInputStream(input).use { archive ->
                while (true) {
                    val entry = archive.nextEntry ?: break
                    val dest = File(steam, entry.name)
                    check(dest.canonicalFile == File(steam.canonicalFile, entry.name) && ".." !in entry.name.split("/")) { "Путь архива Steam" }
                    dest.parentFile!!.mkdirs()
                    val tmp = File.createTempFile(".install", null, dest.parentFile)
                    try {
                        tmp.outputStream().use { archive.copyTo(it) }
                        check(tmp.setExecutable(true, true) && tmp.renameTo(dest)) { "Распаковка Steam" }
                    } finally { tmp.delete() }
                }
            }
        }
        check(File(steam, "ubuntu12_32/steam").isFile)
    }
    guest
}
