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
            "game-libs" -> gameLibraries.map { "./usr/lib/x86_64-linux-gnu/wine/x86_64-windows/$it.dll" }
            "wine32" -> listOf("./usr/lib/i386-linux-gnu/wine/i386-windows")
            "mesa-vulkan-drivers" -> listOf("./usr/lib/x86_64-linux-gnu/libvulkan_lvp.so")
            "coreutils" -> listOf("./usr/libexec/coreutils/libstdbuf.so")
            "libc6" -> listOf("./usr/lib/x86_64-linux-gnu/ld-linux-x86-64.so.2", "./usr/lib/x86_64-linux-gnu/libc.so.6")
            "xkb-data" -> listOf("keycodes", "compat", "types", "symbols", "rules").map { "./usr/share/X11/xkb/$it" }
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
    }
}

private suspend fun runFexStep(session: File, builder: (File, List<String>) -> ProcessBuilder,
    stage: String, vararg args: String, requireMarker: Boolean = false) {
    val seconds = if ("/tmp/game-libs.deb" in args || "/tmp/libwine.deb" in args || "/tmp/wine32.deb" in args) 360 else if ("/tmp/vk" in args) 120 else 15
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
