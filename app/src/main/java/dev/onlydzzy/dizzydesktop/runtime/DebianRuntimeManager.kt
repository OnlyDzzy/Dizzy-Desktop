package dev.onlydzzy.dizzydesktop.runtime

import android.content.Context
import androidx.core.content.edit
import dev.onlydzzy.dizzydesktop.BuildConfig
import kotlinx.coroutines.sync.withLock
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.Inet4Address
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class DebianRuntimeStatus(val installed: Boolean, val sizeBytes: Long, val cleanupPending: Boolean = false)
private val gpuGate = Any()
private val audioGate = Any()
private val profileGate = Any()
private var copyingProfile = false
private val aptLock = kotlinx.coroutines.sync.Mutex()
data class DebianApp(val id: String, val name: String, val exec: List<String>, val category: String, val packageName: String?)
data class DizzyFile(val name: String, val directory: Boolean, val size: Long)
internal class RuntimeIntegrityException(message: String) : IOException(message)
private const val DIGEST = "9ecb652be573c707bd41b8b97f2597c2edd52a5ca421b966f5c8fc8a118ba6ed"
private const val SIZE = 30_284_291L
private const val REPO = "library/debian"

class DebianRuntimeManager(private val context: Context) {
    private val environmentFiles = DebianFiles(context.filesDir, BuildConfig.TEST_LVP)
    private val rootfs = environmentFiles.root
    private val firefoxDir = environmentFiles.firefox
    private val gpuDir = environmentFiles.gpu
    private val userHome = File(context.filesDir, "linux/profile/home/dizzy")
    private val profileMarker = File(userHome, ".dizzy-profile")
    fun profileReady() = profileMarker.isFile
    private val archive = ProfileArchive(userHome, File(context.noBackupFilesDir, "firefox"))

    internal fun pendingSettings() = synchronized(profileGate) {
        if (copyingProfile) null else {
            archive.recover()
            archive.pendingSettings()
        }
    }

    internal fun settingsApplied() = archive.settingsApplied()

    internal suspend fun savedApps() = withContext(Dispatchers.IO) {
        aptLock.withLock {
            val names = archive.savedExtras()?.packages.orEmpty()
            val local = if (installed()) DebianIndex.installed(rootfs).keys else emptySet()
            names.associateWith { it in local }
        }
    }
    fun ensureProfile() = synchronized(profileGate) {
        check(!copyingProfile) { "Профиль занят" }
        archive.recover()
        prepareHome()
    }

    private fun prepareHome() {
        userHome.mkdirs()
        listOf("Downloads", "Documents", "Pictures", "Videos", "Desktop", ".config", ".local/share").forEach { File(userHome, it).mkdirs() }
        if (!profileMarker.exists()) profileMarker.writeText("Dizzy user profile\n")
    }
    internal suspend fun transferProfile(uri: android.net.Uri, password: CharArray, restore: Boolean, screens: ProfileExtras): Pair<Int, ProfileExtras?> =
        runtimeAccess.exclusive(if (restore) "Восстанавливаем профиль…" else "Создаём копию профиля…") {
            transferLocked(uri, password, restore, screens)
        }

    private suspend fun transferLocked(uri: android.net.Uri, password: CharArray, restore: Boolean, screens: ProfileExtras) =
        withContext(Dispatchers.IO) {
            aptLock.withLock {
                synchronized(profileGate) {
                    check(!copyingProfile)
                    archive.recover()
                    prepareHome()
                    copyingProfile = true
                }
                try {
                    val resolver = context.contentResolver
                    val job = coroutineContext
                    if (restore) {
                        var restored: ProfileExtras? = null
                        val count = requireNotNull(resolver.openInputStream(uri)).use { input ->
                            archive.restore(input, password, { restored = it }) { job.ensureActive() }
                        }
                        count to restored
                    } else {
                        val ids = if (installed()) desktopApplications().map { it.id }.toSet() else emptySet()
                        val extras = screens.copy(packages = ProfileExtras.owners(rootfs, ids))
                        val count = requireNotNull(resolver.openOutputStream(uri, "wt")).use {
                            archive.write(it, password, extras) { job.ensureActive() }
                        }
                        count to extras
                    }
                } finally {
                    synchronized(profileGate) { copyingProfile = false }
                }
            }
        }

    fun quickStatus() = DebianRuntimeStatus(installed(), 0, environmentFiles.pending)

    fun status() = quickStatus().copy(sizeBytes = rootfs.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }.filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }.sumOf { it.length() })

    suspend fun install(progress: suspend (Int) -> Unit): DebianRuntimeStatus =
        runtimeAccess.exclusive("Устанавливаем Debian…") {
            withContext(Dispatchers.IO) {
                aptLock.withLock {
                    environmentFiles.checkParents()
                    check(!installed() && !environmentFiles.pending) { "Проверьте состояние среды Debian" }
                    installDebian(progress).also { ensureProfile() }
                }
            }
        }

    private suspend fun installDebian(progress: suspend (Int) -> Unit): DebianRuntimeStatus {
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
            deleteTreeNoFollow(temp)
            temp.mkdirs()
            extract(archive, temp)
            File(temp, ".dizzy-debian-installed").writeText("sha256:" + DIGEST)
            deleteTreeNoFollow(rootfs)
            check(temp.renameTo(rootfs)) { "Cannot finalize Debian rootfs" }
            return status()
        } finally {
            archive.delete()
            deleteTreeNoFollow(temp)
        }
    }

    suspend fun remove() = runtimeAccess.exclusive("Удаляем Debian…") {
        withContext(Dispatchers.IO) {
            aptLock.withLock { environmentFiles.remove() }
        }
    }


    private fun commandBuilder(command: List<String>, bindings: List<String> = emptyList(), binary: String = "libdizzyproot.so", user: Boolean = false, home: File = userHome): ProcessBuilder {
        check(File(rootfs, ".dizzy-debian-installed").isFile) { "Debian is not installed" }
        ensureProfile()
        val proot = File(context.applicationInfo.nativeLibraryDir, binary)
        check(proot.canExecute()) { "Embedded PRoot is unavailable" }
        val temp = File(context.cacheDir, "proot-tmp").apply { mkdirs() }
        return ProcessBuilder(
            proot.absolutePath,
            *(if (user) arrayOf("--link2symlink", "-i", "1000:1000") else arrayOf("-0")),
            "-R", rootfs.absolutePath,
            "-b", "${home.absolutePath}:/root",
            "-b", "${home.absolutePath}:/home/dizzy",
            *bindings.toTypedArray(),
            *command.toTypedArray(),
        ).apply {
            environment()["HOME"] = "/root"
            environment()["USER"] = "dizzy"
            environment()["LOGNAME"] = "dizzy"
            environment()["PATH"] = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
            environment()["PROOT_TMP_DIR"] = temp.absolutePath
            environment()["PROOT_NO_SECCOMP"] = "1"
            environment()["PROOT_LOADER"] = File(context.applicationInfo.nativeLibraryDir, "libproot_loader.so").absolutePath
        }.redirectErrorStream(true)
    }

    internal suspend fun testFex() = withContext(Dispatchers.IO) {
        aptLock.withLock {
            check(installed()) { "Сначала установите Debian через док" }
            probeFex(context) { directory, args ->
                commandBuilder(args, listOf("-b", "${directory.absolutePath}:/tmp"), "libfoxproot.so")
            }
        }
    }

    fun installed() = File(rootfs, ".dizzy-debian-installed").isFile

    fun desktopApplications(): List<DebianApp> {
        val entries = File(rootfs, "usr/share/applications").listFiles().orEmpty()
        val result = entries.filter { it.extension == "desktop" && it.length() < 131072 }.mapNotNull { file ->
            val fields = file.readLines().dropWhile { it.trim() != "[Desktop Entry]" }.drop(1)
                .takeWhile { !it.startsWith("[") }.filter { '=' in it }
                .associate { it.substringBefore('=') to it.substringAfter('=') }
            if (fields["Type"] != "Application" || listOf("Hidden","NoDisplay","Terminal").any { fields[it] == "true" }) return@mapNotNull null
            val name = fields["Name[ru]"] ?: fields["Name"] ?: return@mapNotNull null
            val tokens = Regex("""(?:[^\s"]+|"[^"]*")+""").findAll(fields["Exec"].orEmpty())
                .map { it.value.replace("\"", "") }.filterNot { it in listOf("%f","%F","%u","%U","%i") }
                .map { it.replace("%c",name).replace("%%","%") }.toList()
            if (tokens.isEmpty()) null else DebianApp(file.nameWithoutExtension, name, tokens, category(fields["Categories"]), null)
        }.toMutableList()
        return result
    }

    fun desktopApps(): Map<String, List<String>> = desktopApplications().associate { it.name to it.exec }

    private fun ensureBackportsSource() {
        val directory = File(rootfs, "etc/apt/sources.list.d").apply { mkdirs() }
        val debian = File(directory, "debian.sources")
        if (debian.isFile && debian.canonicalFile == File(rootfs.canonicalFile, "etc/apt/sources.list.d/debian.sources")) {
            val current = debian.readText()
            val secure = current.replace("http://deb.debian.org/", "https://deb.debian.org/")
                .replace("http://security.debian.org/", "https://security.debian.org/")
            if (secure != current) {
                val temp = File.createTempFile(".sources-", ".tmp", directory)
                try {
                    temp.writeText(secure)
                    check(temp.renameTo(debian)) { "Не удалось обновить источники Debian" }
                } finally { temp.delete() }
            }
        }
        val source = File(directory, "dizzy-backports.sources")
        val contents = """Types: deb
URIs: https://deb.debian.org/debian
Suites: trixie-backports
Components: main
Signed-By: /usr/share/keyrings/debian-archive-keyring.pgp
"""
        if (!source.exists() || source.readText() != contents) source.writeText(contents)
    }

    private fun indexes() = File(rootfs, "var/lib/apt/lists").listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith("_binary-arm64_Packages") }

    private fun apt(args: List<String>, online: Boolean = true, bootstrapSteam: Boolean = false) = packageCommand(listOf(
        "/usr/bin/apt-get","-o","APT::Sandbox::User=root","-o","Acquire::GzipIndexes=false",
        "-o","Acquire::Languages=none","-o","Acquire::EnableSrvRecords=false",
        "-o","Acquire::ForceIPv4=true", "-o","Acquire::https::No-Cache=true", "-o","Acquire::https::CaInfo=/tmp/ca-certificates.crt",
        "-o","APT::Update::Error-Mode=any","-o","Acquire::Retries=1",
        "-o","Acquire::http::Timeout=30") + args, online, bootstrapSteam)

    private fun inspectPackages(): PackageHealth {
        check(installed()) { "Debian не установлен" }
        val audit = packageCommand(listOf("/usr/bin/dpkg", "--audit"), false)
        val pending = PackageRecovery.pending(File(rootfs, "var/lib/dpkg/status").bufferedReader())
        return PackageHealth(pending, audit.trim().take(1200))
    }

    internal suspend fun packageHealth() = withContext(Dispatchers.IO) {
        aptLock.withLock { inspectPackages() }
    }

    internal suspend fun configurePending(expected: List<String>) = withContext(Dispatchers.IO) {
        aptLock.withLock {
            check(expected.isNotEmpty() && inspectPackages().pending == expected) {
                "Список пакетов изменился. Повторите проверку."
            }
            packageCommand(listOf("/usr/bin/dpkg", "--configure", "-a"), false)
            inspectPackages()
        }
    }

    private fun packageCommand(command: List<String>, online: Boolean, bootstrapSteam: Boolean = false): String {
        val temp = File(context.cacheDir,"apt-tmp").apply { mkdirs() }
        val hosts = File(temp,"hosts")
        if (online) {
            val names = listOf("deb.debian.org", "security.debian.org")
            val lines = names.flatMap { name ->
                java.net.InetAddress.getAllByName(name).filterIsInstance<Inet4Address>()
                    .map { "${it.hostAddress} $name" }
            }
            hosts.writeText("127.0.0.1 localhost\n" + lines.joinToString("\n") + "\n")
        }
        val mounts = mutableListOf("--link2symlink","-b", "${temp.absolutePath}:/tmp")
        if (online) {
            mounts.addAll(listOf("-b","${hosts.absolutePath}:/etc/hosts"))
            bindNetwork(temp, mounts)
        }
        val log = File.createTempFile("apt-", ".log",context.cacheDir)
        try {
            // Android's inherited TMPDIR is outside the guest. Package maintainer
            // scripts (e.g. ca-certificates) must create files in the bound /tmp.
            val process = commandBuilder(listOf("/usr/bin/env", "LC_ALL=C", "DEBIAN_FRONTEND=noninteractive",
                "TMPDIR=/tmp") + command, mounts, "libfoxproot.so")
                .redirectOutput(log).start()
            if (!process.waitFor(15,TimeUnit.MINUTES)) {
                process.destroyForcibly()
                error("Истекло время операции с пакетами Debian")
            }
            val result = log.readText()
            // APT still validates signatures and expiry. During initial Steam setup,
            // use only indexes accepted by APT if auxiliary mirrors are stale.
            if (bootstrapSteam && process.exitValue() != 0 && staleSteamMirrorsOnly(result) &&
                indexes().any { it.name.endsWith("_dists_trixie_main_binary-arm64_Packages") }) {
                android.util.Log.w("DizzySteam", "Дополнительные индексы Debian устарели, используется основной")
                return result
            }
            check(process.exitValue() == 0) {
                result.lines().filter { it.startsWith("E:") || it.contains("error",true) }
                    .takeLast(3).joinToString(" ").ifBlank { result.trim().takeLast(450) }.take(600)
            }
            return result
        } finally { log.delete() }
    }

    private fun aptCandidates(names: List<String>): Map<String, String?> = buildMap {
        require(names.all(DebianIndex::valid))
        for (batch in names.chunked(2048)) {
            val command = listOf("/usr/bin/apt-cache", "-o", "Acquire::GzipIndexes=false",
                "-o", "Acquire::Languages=none", "policy", "--") + batch
            putAll(AptPolicy.candidates(packageCommand(command, online = false)))
        }
    }

    suspend fun packageCatalog(refresh: Boolean = false) = withContext(Dispatchers.IO) {
        aptLock.withLock {
            ensureBackportsSource()
            if (refresh || indexes().none { it.name.contains("_dists_trixie_main_") } || indexes().none { it.name.contains("_dists_trixie-backports_") }) apt(listOf("update"))
            DebianIndex.read(indexes(), DebianIndex.installed(rootfs), ::aptCandidates)
        }
    }

    suspend fun removePackage(name: String, progress: suspend (String) -> Unit = {}) = withContext(Dispatchers.IO) {
        require(DebianIndex.valid(name))
        aptLock.withLock {
            val local = DebianIndex.installed(rootfs)[name] ?: error("Пакет не установлен")
            check(!local.protected) { "Системный пакет защищён" }
            progress("Проверка зависимостей…")
            val plan = apt(listOf("--simulate","remove",name),false)
            val removed = plan.lineSequence().filter { it.startsWith("Remv ") }.map { it.split(' ')[1] }.toList()
            check(removed == listOf(name)) { "Удаление затрагивает другие пакеты. Операция отменена." }
            progress("Удаление $name…")
            apt(listOf("remove","-y",name),false)
            check(name !in DebianIndex.installed(rootfs)) { "Пакет остался установлен" }
        }
    }

    private fun installOptions(name: String): List<String> {
        require(DebianIndex.valid(name) && !name.endsWith("-")) { "Проверьте имя пакета Debian" }
        val options = listOf("install","--no-remove","--no-install-recommends","-y","--")
        // Keep the real install to one apt transaction. Simulating the full dependency
        // graph inside PRoot before every install made large desktop packages very slow.
        val extras = buildList {
            if (DesktopBackend.needsX11(name)) addAll(DesktopBackend.support.filterNot { it == name })
            add("dbus-x11")
        }
        return options + (extras + name).distinct()
    }

    suspend fun previewInstall(item: DebianPackage) = withContext(Dispatchers.IO) {
        aptLock.withLock {
            val name = item.id
            val options = installOptions(name)
            val installed = DebianIndex.installed(rootfs)[name]?.version
            AptPolicy.checkSelection(name, item.version, aptCandidates(listOf(name))[name], installed)
            if (installed == item.version) return@withLock null
            AptPolicy.summary(apt(listOf("--print-uris") + options, false))
        }
    }

    suspend fun installPackage(name: String, bootstrapSteam: Boolean = false, expectedVersion: String? = null,
                               progress: (suspend (String) -> Unit)? = null) = withContext(Dispatchers.IO) {
        aptLock.withLock {
            ensureBackportsSource()
            if (indexes().isEmpty()) {
                progress?.invoke("Обновление списка пакетов…")
                apt(listOf("update"), bootstrapSteam = bootstrapSteam)
            }
            progress?.invoke("Проверка зависимостей $name…")
            val options = installOptions(name)
            val previous = DebianIndex.installed(rootfs)[name]?.version
            if (expectedVersion != null) {
                // Another window may have refreshed APT or installed the package
                // while the confirmation screen was open.
                AptPolicy.checkSelection(name, expectedVersion, aptCandidates(listOf(name))[name], previous)
                if (previous == expectedVersion) return@withLock
            }
            progress?.invoke("Установка $name и зависимостей…")
            apt(options)
            val actual = DebianIndex.installed(rootfs)[name]?.version
            check(actual != null && (expectedVersion == null || actual == expectedVersion) &&
                (previous == null || DebianIndex.compare(actual, previous) >= 0)) { "Установка не подтверждена dpkg" }
        }
    }

    private fun category(value: String?): String = when {
        value.orEmpty().contains("Network") -> "Интернет"
        value.orEmpty().contains("Office") -> "Офис"
        value.orEmpty().contains("Graphics") -> "Графика"
        value.orEmpty().contains("AudioVideo") -> "Мультимедиа"
        value.orEmpty().contains("Game") -> "Игры"
        value.orEmpty().contains("Development") -> "Разработка"
        else -> "Система"
    }

    private val files = ProfileStorage(userHome)

    internal val gameTransfers = GameTransfers(File(context.noBackupFilesDir, "installer-transfers"), runtimeAccess) { staged ->
        withProfileFiles {
            coroutineContext.ensureActive()
            it.publishInstaller(staged)
        }
    }

    internal suspend fun <T> withProfileFiles(action: suspend (ProfileStorage) -> T): T =
        withContext(Dispatchers.IO) {
            aptLock.withLock {
                ensureProfile()
                action(files)
            }
        }

    internal fun startAudio(directory: File): LinuxAudio? = runCatching {
        val prefix = File(context.filesDir, "linux/audio-1")
        synchronized(audioGate) {
            if (!prefix.isDirectory) {
                val partial = File(prefix.parentFile, "audio.partial")
                deleteTreeNoFollow(partial)
                context.assets.open("audio.tgz").use { extractStream(it, partial) }
                check(partial.renameTo(prefix))
            }
        }
        val lib = "/opt/audio/usr/lib"
        val arch = "$lib/aarch64-linux-gnu"
        val modules = "$lib/pulse-17.0+dfsg1/modules"
        val server = commandBuilder(listOf("/usr/bin/env", "HOME=/tmp", "PULSE_RUNTIME_PATH=/tmp",
            "PULSE_STATE_PATH=/tmp", "XDG_RUNTIME_DIR=/tmp", "TMPDIR=/tmp",
            "LD_LIBRARY_PATH=$arch:$arch/pulseaudio:$modules",
            "/opt/audio/usr/bin/pulseaudio", "-n", "--daemonize=no", "--use-pid-file=no",
            "--log-target=stderr", "--exit-idle-time=-1", "--disable-shm=yes",
            "--realtime=no", "--high-priority=no", "--dl-search-path=$modules",
            "-L", "module-pipe-sink file=/tmp/pcm sink_name=android format=s16le rate=48000 channels=2",
            "-L", "module-suspend-on-idle timeout=1",
            "-L", "module-native-protocol-unix socket=/tmp/pulse.sock auth-anonymous=1"),
            listOf("-b", "${directory.absolutePath}:/tmp", "-b", "${prefix.absolutePath}:/opt/audio"),
            "libfoxproot.so", user = true).redirectOutput(File(directory, "pulse.log")).start()
        val bridge = LinuxAudio(server, directory)
        val socket = File(directory, "pulse.sock")
        val deadline = android.os.SystemClock.elapsedRealtime() + 5000
        while (server.isAlive && !socket.exists() && android.os.SystemClock.elapsedRealtime() < deadline)
            Thread.sleep(25)
        bridge
    }.onFailure { android.util.Log.w("DizzyAudio", "PulseAudio unavailable", it) }.getOrNull()

    private fun bindNetwork(directory: File, mounts: MutableList<String>) {
        val roots = java.security.KeyStore.getInstance("AndroidCAStore").apply { load(null) }
        val bundle = File(directory, "ca-certificates.crt")
        bundle.bufferedWriter().use { out ->
            for (alias in roots.aliases()) {
                if (!alias.startsWith("system:")) continue
                val cert = roots.getCertificate(alias) ?: continue
                out.write("-----BEGIN CERTIFICATE-----\n")
                out.write(android.util.Base64.encodeToString(cert.encoded, android.util.Base64.DEFAULT))
                out.write("-----END CERTIFICATE-----\n")
            }
        }
        check(bundle.length() > 0) { "Не удалось получить системные сертификаты" }
        mounts += listOf("-b", "$bundle:/etc/ssl/certs/ca-certificates.crt")
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val dns = cm?.getLinkProperties(cm.activeNetwork)?.dnsServers.orEmpty()
        if (dns.isNotEmpty()) {
            val resolv = File(directory, "resolv.conf")
            resolv.writeText(dns.joinToString("") { "nameserver ${it.hostAddress}\n" })
            mounts += listOf("-b", "$resolv:/etc/resolv.conf")
        }
    }

    internal fun gameCommand(parts: List<String>, name: String) = protonCommand(userHome, parts, name)

    internal suspend fun launchDesktop(directory: File, args: List<String>, width: Int = 1024, height: Int = 576, onStage: (SteamProgress) -> Unit = {}, allowGpu: Boolean = true): Process {
        val wine = DesktopBackend.isWine(args)
        var wow = false
        if (wine && args != DesktopBackend.wineArgs && args != DesktopBackend.orbitArgs) {
            val parts = args.last().removePrefix(WINE_HOME).split('/')
            check(files.wineCommand(parts.dropLast(1), parts.last()) == args)
            wow = files.windows32(parts.dropLast(1), parts.last())
        }
        val mounts = mutableListOf<String>()
        val steam = args == DesktopBackend.steamLinux
        val arm = args == DesktopBackend.steamArm
        // Restored windows can bypass the launcher. Check before installing X11 packages.
        if (arm) steamArmStartupError()?.let { error(it) }
        val proton = DesktopBackend.isProton(args)
        if (proton) {
            val parts = args.last().removePrefix(WINE_HOME).split('/')
            check(gameCommand(parts.dropLast(1), parts.last()) == args)
        }
        val fex = steam || proton || wine || args == DesktopBackend.x86GameArgs || args == DesktopBackend.wevArgs
        if (DesktopBackend.isGame(args)) {
            val client = File(directory, args.last().substringAfterLast('/'))
            context.assets.open(client.name).use { input -> client.outputStream().use { input.copyTo(it) } }
            check(client.setExecutable(true, true)) { "Не удалось подготовить игру" }
        }
        val x11 = arm || steam || proton || DesktopBackend.needsX11(args.first())
        val env = mutableListOf("/usr/bin/env", "GSETTINGS_BACKEND=memory", "NO_AT_BRIDGE=1",
            "PULSE_SERVER=unix:/tmp/pulse.sock", "XDG_RUNTIME_DIR=/tmp", "TMPDIR=/tmp", "WAYLAND_DISPLAY=wayland-0", "LANG=C.UTF-8")
        if (args == DesktopBackend.boxGameArgs) {
            prepareBox64(context, directory) { session, command ->
                commandBuilder(command, listOf("-b", "${session.absolutePath}:/tmp"), "libfoxproot.so")
            }
            env += listOf("HOME=/tmp", "BOX64_DYNAREC=1", "BOX64_LOG=1")
        }
        if (fex) {
            val builder = { session: File, command: List<String> ->
                commandBuilder(command, listOf("-b", "${session.absolutePath}:/tmp"), "libfoxproot.so")
            }
            if (!wine) prepareFex(context, directory, builder)
            if (wine) {
                val gaming = args.last().startsWith(WINE_HOME + "Games/") || wow
                val prefix = File(context.filesDir, if (gaming) "linux/wine-games-v2" else "linux/wine-prefix")
                val runtime = prepareWine(context, directory, prefix, builder)
                files.games()
                linkGames(prefix)
                if (gaming) {
                    prepareGameLibraries(context, directory, prefix, runtime, builder)
                    val tls = prepareTls(context, directory, builder)
                    mounts += listOf("-b", "$tls:/tmp/tls")
                    env += "LD_LIBRARY_PATH=/tmp/tls/usr/lib/x86_64-linux-gnu:/usr/lib/x86_64-linux-gnu/wine/x86_64-unix"
                    bindNetwork(directory, mounts)
                }
                if (wow) prepareWow(context, directory, runtime, prefix, builder)
                val game = args == DesktopBackend.orbitArgs
                if (game) {
                    val vk = prepareDxvk(context, directory, builder)
                    mounts += listOf("-b", "$vk:/tmp/vk")
                    env += listOf("LD_LIBRARY_PATH=/tmp/vk/usr/lib/x86_64-linux-gnu",
                        "VK_DRIVER_FILES=/tmp/vk/lvp.json", "LP_NUM_THREADS=1",
                        "DXVK_LOG_PATH=Z:\\tmp", "DXVK_LOG_LEVEL=info")
                }
                mounts += listOf("-b", "$runtime/usr:/tmp/usr", "-b", "$runtime/guest:/tmp/guest", "-b", "$prefix:/tmp/prefix")
                for (path in listOf("/usr/lib/x86_64-linux-gnu", "/usr/lib/wine", "/usr/share/wine", "/usr/share/X11/xkb")) {
                    mounts += listOf("-b", "$runtime/guest$path:$path")
                }
                mounts += listOf("-b", "$runtime/guest/usr/lib64:/lib64", "-b", "$directory/run:/run/user/0")
                env += listOf("FEX_ENV=LD_PRELOAD=/tmp/wine-memory.so", "WINEPREFIX=/tmp/prefix", "WINEDEBUG=-all,err+all",
                    "WINESERVER=/usr/lib/wine/wineserver64", "WINELOADER=/usr/lib/wine/wine64",
                    "WINEDLLOVERRIDES=mscoree,mshtml,winemenubuilder.exe=" + if (game) ";d3d9=n" else "", "FONTCONFIG_FILE=/tmp/fonts.conf",
                    "XKB_CONFIG_ROOT=/tmp/guest/usr/share/X11/xkb")
            }
            if (args == DesktopBackend.wevArgs) {
                prepareWev(context, directory, builder)
                env += listOf("_STDBUF_O=L", "XKB_CONFIG_ROOT=/tmp/guest/usr/share/X11/xkb")
            }
            if (steam || proton) {
                bindNetwork(directory, mounts)
                env += "SSL_CERT_FILE=/tmp/ca-certificates.crt"
                if (steam) onStage(SteamProgress("Проверяем библиотеки Steam"))
                val guest = prepareLinuxSteam(context, directory, userHome, builder, proton, onStage)
                val passwd = File(directory, "passwd")
                passwd.writeText(File(rootfs, "etc/passwd").readLines().filterNot { it.split(":").getOrNull(2) == "1000" }.joinToString("\n") + "\ndizzy:x:1000:1000:Dizzy:/home/dizzy:/bin/sh\n")
                mounts += listOf("-b", "$passwd:/etc/passwd")
                if (steam) {
                    val hosts = File(directory, "hosts")
                    hosts.writeText("127.0.0.1 localhost localhost.localdomain\n")
                    mounts += listOf("-b", "$hosts:/etc/hosts")
                    // Android blocks /proc/net/tcp. Only expose live loopback sockets from this session.
                    check(File(directory, "loopback").mkdir())
                    fun steamTool(name: String) = File(directory, name).apply {
                        context.assets.open("$name.sh").use { src -> outputStream().use { src.copyTo(it) } }
                        check(setExecutable(true, true))
                    }
                    val lookup = steamTool("steam-lsof")
                    val shell = steamTool("steam-shell")
                    steamTool("steam-x64-helper")
                    mounts += listOf("-b", "${File(rootfs, "usr/bin/lsof")}:/usr/bin/dizzy-lsof", "-b", "$lookup:/usr/bin/lsof")
                    // Keep the real dash available for normal commands.
                    mounts += listOf("-b", "$shell:/usr/bin/sh!", "-b", "$shell:/bin/sh!")
                    val report = File(directory, "crash_reporter.cfg").apply { writeText("[Config]\nProductName=SteamWebHelper\nProductVersion=1.0\n") }
                    mounts += listOf("-b", "$report:/home/dizzy/.local/share/Steam/steamrt64/crash_reporter.cfg", "-b", "$report:/root/.local/share/Steam/steamrt64/crash_reporter.cfg")
                    val pci = File(directory, "pci-devices").apply { createNewFile() }
                    mounts += listOf("-b", "$pci:/proc/bus/pci/devices")
                    context.assets.open("steam-threads.so").use { src -> File(directory, "steam-threads.so").outputStream().use { src.copyTo(it) } }
                    context.assets.open("steam-ipc.so").use { src -> File(directory, "steam-ipc.so").outputStream().use { src.copyTo(it) } }
                    env += "FEX_ENV=LD_PRELOAD=/tmp/steam-ipc.so"
                    val config = File(userHome, ".steam").apply { mkdirs() }
                    check(config.canonicalFile == File(userHome.canonicalFile, ".steam"))
                    for (name in listOf("steam", "root")) {
                        val link = File(config, name).toPath()
                        if (!java.nio.file.Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                            java.nio.file.Files.createSymbolicLink(link, java.nio.file.Paths.get("../.local/share/Steam"))
                        }
                    }
                }
                val amd = "usr/lib/x86_64-linux-gnu"
                mounts += listOf("-b", "$guest/usr/share/X11/xkb:/usr/share/X11/xkb")
                mounts += listOf("-b", "$guest/$amd:/$amd", "-b", "$guest/usr/lib64:/lib64")
                if (proton) {
                    val id = java.security.MessageDigest.getInstance("SHA-256").digest(args.last().toByteArray())
                        .take(12).joinToString("") { "%02x".format(it) }
                    val data = File(context.filesDir, "linux/proton/$id").apply { mkdirs() }
                    mounts += listOf("-b", "$data:/tmp/compat")
                    env += listOf("STEAM_COMPAT_DATA_PATH=/tmp/compat",
                        "STEAM_COMPAT_CLIENT_INSTALL_PATH=/home/dizzy/.local/share/Steam",
                        "PYTHONHOME=/tmp/guest/usr", "PYTHONPATH=/tmp/guest/usr/lib/python3/dist-packages",
                        "PROTON_NO_ESYNC=1", "PROTON_NO_FSYNC=1")
                }
                val libs = "usr/lib/i386-linux-gnu"
                mounts += listOf("-b", "$guest/$libs:/$libs", "-b", "$guest/$libs/ld-linux.so.2:/lib/ld-linux.so.2")
                env += listOf("HOME=/home/dizzy", "FEX_ROOTFS=/", "STEAM_RUNTIME=1")
            } else env += listOf("HOME=/tmp", "FEX_ROOTFS=/")
        }
        val shm = File(directory, "shm").apply { mkdir() }
        if (x11) {
            if (steam || arm || proton) {
                if (steam || arm) onStage(SteamProgress("Подготавливаем графические компоненты Debian"))
                val installed = DebianIndex.installed(rootfs)
                if ("xkb-data" !in installed) installPackage("xkb-data", bootstrapSteam = steam || arm)
                if (steam && "xz-utils" !in installed) installPackage("xz-utils")
                if ((steam || arm) && "lsof" !in installed) installPackage("lsof")
                if ("x11-xkb-utils" !in installed) installPackage("x11-xkb-utils")
                if (!DesktopBackend.support.take(4).all { it in installed }) {
                    if ("xwayland" in installed) aptLock.withLock { apt(installOptions("xwayland")) }
                    else installPackage("xwayland")
                }
            }
            check(DesktopBackend.support.take(4).all { it in DebianIndex.installed(rootfs) }) {
                "Откройте каталог Debian и установите xwayland с компонентами запуска"
            }
            if (arm) prepareArmSession(directory, mounts, env, onStage, allowGpu)
            if (!proton && !arm && !wine && allowGpu) {
                prepareX11Graphics(directory, steam, mounts, env)
            }
            val script = File(directory, "xsession.sh")
            context.assets.open("xsession.sh").use { input -> script.outputStream().use { input.copyTo(it) } }
            env += "DISPLAY=:" + java.security.SecureRandom().nextInt(50000).plus(1000)
            val (w, h) = if (steam || arm) clientViewport(width, height, false)
                else width.coerceIn(320, 2048) to height.coerceIn(180, 1536)
            env += "XWAYLAND_GEOMETRY=${w}x$h"
            env += listOf("/bin/sh", "/tmp/xsession.sh")
        } else {
            env += listOf("GDK_BACKEND=wayland", "QT_QPA_PLATFORM=wayland")
        }
        val process = commandBuilder(env + args,
            listOf("-b", "${directory.absolutePath}:/tmp", "-b", "${shm.absolutePath}:/dev/shm") + mounts,
            "libfoxproot.so", user = x11, home = if (arm) armHome else userHome)
        if (args != DesktopBackend.wevArgs) process.redirectOutput(File(directory, "client.log"))
        return process.start()
    }

    private val armHome = File(context.noBackupFilesDir, "steam-arm64")
    private val graphics = context.getSharedPreferences("graphics", Context.MODE_PRIVATE)
    private val gpuLib = "/opt/gpu/usr/lib/aarch64-linux-gnu"
    private val browserLibs = "/opt/dizzy/usr/lib/aarch64-linux-gnu:/opt/dizzy/usr/lib/firefox-esr:/opt/audio/usr/lib/aarch64-linux-gnu:/opt/audio/usr/lib/aarch64-linux-gnu/pulseaudio"

    internal fun x11Graphics(directory: File, steam: Boolean): X11Graphics? {
        val abi = if (steam) "x64" else "arm64"
        if (!directory.resolve("gpu-window-$abi").isFile) return null
        return X11Graphics(directory, steam, if (BuildConfig.TEST_LVP) "Lavapipe" else "Turnip",
            driverLoaded = { steamVulkanLoaded(it, BuildConfig.TEST_LVP) }) {
            graphics.edit { putString("x11Status-$abi", it) }
        }
    }

    internal fun reportSteamGpuFailure() {
        graphics.edit { putString("x11Status-x64", "CPU · не удалось запустить WebHelper с Vulkan") }
    }

    private fun prepareX11Graphics(directory: File, steam: Boolean,
                                   mounts: MutableList<String>, env: MutableList<String>) {
        val abi = if (steam) "x64" else "arm64"
        val status = "x11Status-$abi"
        if (!graphics.getBoolean("x11Gpu-$abi", BuildConfig.TEST_LVP)) return
        if (!BuildConfig.TEST_LVP && !File("/dev/kgsl-3d0").exists()) {
            graphics.edit { putString(status, "CPU · нет доступа к KGSL") }
            return
        }
        try {
            ensureGpuFiles()
            for (name in listOf("gpu-x11.sh", "gpu-window-$abi")) {
                val file = File(directory, name)
                context.assets.open(name).use { src -> file.outputStream().use { src.copyTo(it) } }
                check(file.setExecutable(true, true))
            }
            mounts += listOf("-b", "$gpuDir:/opt/gpu")
            env += "DIZZY_X11_ABI=$abi"
            env += "DIZZY_X11_DRIVER=" + if (BuildConfig.TEST_LVP) "software" else "turnip"
            graphics.edit { putString(status, "Проверяем вывод Vulkan в X11") }
        } catch (_: Exception) {
            directory.resolve("gpu-window-$abi").delete()
            graphics.edit { putString(status, "CPU · графические компоненты недоступны") }
        }
    }

    private fun ensureGpuFiles() = synchronized(gpuGate) {
        if (!gpuDir.isDirectory) {
            val partial = File(gpuDir.parentFile, "gpu.partial")
            deleteTreeNoFollow(partial)
            try {
                context.assets.open("gpu.tgz").use { extractStream(it, partial) }
                check(partial.renameTo(gpuDir))
            } finally { deleteTreeNoFollow(partial) }
        }
    }

    private suspend fun prepareArmSession(directory: File, mounts: MutableList<String>, env: MutableList<String>,
        report: (SteamProgress) -> Unit, allowGpu: Boolean) {
        val home = armHome
        check(home.isDirectory || home.mkdirs())
        bindNetwork(directory, mounts)
        env += listOf("HOME=/home/dizzy", "SSL_CERT_FILE=/tmp/ca-certificates.crt")
        report(SteamProgress("Steam ARM64 · проверяем Turnip и Vulkan"))
        ensureGpuFiles()
        mounts += listOf("-b", "$gpuDir:/opt/gpu")
        val softwareTest = BuildConfig.TEST_LVP
        val icd = if (softwareTest) "lvp_icd.json" else "freedreno_icd.aarch64.json"
        val gpuEnv = listOf("VK_DRIVER_FILES=$gpuLib/$icd",
            "VK_ICD_FILENAMES=$gpuLib/$icd",
            "__EGL_VENDOR_LIBRARY_FILENAMES=/opt/gpu/usr/share/glvnd/egl_vendor.d/50_mesa.json",
            "LIBGL_DRIVERS_PATH=$gpuLib/dri", "MESA_LOADER_DRIVER_OVERRIDE=zink", "GALLIUM_DRIVER=zink")
        val probeLog = File(directory, "arm-probe.log")
        val testEnv = if (softwareTest) listOf("LIBGL_ALWAYS_SOFTWARE=true", "LP_NUM_THREADS=2") else emptyList()
        val automatic = graphics.getBoolean("armUseGpu", true)
        val kgsl = File("/dev/kgsl-3d0").exists()
        var reason = if (!allowGpu) "сбой запуска с GPU" else if (!automatic) "выбран вручную" else "нет KGSL"
        val gpu = allowGpu && automatic && (kgsl || softwareTest) && run {
            val probe = commandBuilder(env + gpuEnv + testEnv + listOf("LD_LIBRARY_PATH=$gpuLib:/usr/lib/aarch64-linux-gnu:/home/dizzy/runtime-1/arm-libs", "/opt/gpu/probe", if (softwareTest) "software" else "turnip"),
                listOf("-b", "$directory:/tmp") + mounts, "libfoxproot.so", user = true, home = home)
                .redirectOutput(probeLog).start()
            if (!probe.waitFor(35, TimeUnit.SECONDS)) {
                probe.destroyForcibly()
                reason = "тайм-аут проверки GPU"
                false
            } else {
                reason = "тест Vulkan/EGL · код ${probe.exitValue()}"
                gpuProbePassed(probe.exitValue(), probeLog.readText(), softwareTest)
            }
        }
        val mode = when {
            !gpu -> "CPU · $reason"
            softwareTest -> "Тест · программный Vulkan"
            else -> "Turnip · тест пройден, WebHelper не подтверждён"
        }
        graphics.edit().putString("steamArmStatus", mode).apply()
        android.util.Log.i("DizzyArm", mode)
        if (gpu) {
            // Do not change Xwayland or the launcher GLX visual selection.
            // Apply Mesa overrides only when spawning Chromium.
            env += "DIZZY_ARM_ICD=$gpuLib/$icd"
            directory.resolve("arm-gpu").createNewFile()
            if (!softwareTest) directory.resolve("arm-turnip").createNewFile()
        }
        env += "DIZZY_ARM_GPU=" + if (gpu) "1" else "0"
        val manifest = context.assets.open("steam-arm64.manifest").bufferedReader().use { it.readText() }
        installSteamArm(home, manifest, report)
        report(SteamProgress("Steam ARM64 · $mode"))
        val passwd = File(directory, "passwd")
        passwd.writeText(File(rootfs, "etc/passwd").readLines().filterNot { it.split(":").getOrNull(2) == "1000" }.joinToString("\n") + "\ndizzy:x:1000:1000:Dizzy:/home/dizzy:/bin/sh\n")
        val hosts = File(directory, "hosts").apply { writeText("127.0.0.1 localhost localhost.localdomain\n") }
        mounts += listOf("-b", "$passwd:/etc/passwd", "-b", "$hosts:/etc/hosts")
        check(File(directory,"loopback").mkdir())
        for (name in listOf("steam-arm.sh", "steam-arm.so", "steam-arm-helper.sh", "steam-lsof.sh", "steam-shell.sh")) {
            val file = File(directory, name)
            context.assets.open(name).use { input -> file.outputStream().use { input.copyTo(it) } }
            check(file.setExecutable(true, true))
        }
        mounts += listOf("-b", "${File(rootfs, "usr/bin/lsof")}:/usr/bin/dizzy-lsof",
            "-b", "$directory/steam-lsof.sh:/usr/bin/lsof")
        // The native client probes the same legacy PCI path as steamrt64.
        directory.resolve("pci-devices").createNewFile()
        mounts += listOf("-b", "$directory/pci-devices:/proc/bus/pci/devices")
        if (home.resolve(".local/share/Steam/steamrtarm64/steamwebhelper.sh").isFile) {
            directory.resolve("crash_reporter.cfg").writeText("[Config]\nProductName=SteamWebHelper\nProductVersion=1.0\n")
            mounts += listOf("-b", "$directory/crash_reporter.cfg:/home/dizzy/.local/share/Steam/steamrtarm64/crash_reporter.cfg",
                "-b", "$directory/crash_reporter.cfg:/root/.local/share/Steam/steamrtarm64/crash_reporter.cfg")
            mounts += listOf("-b", "$directory/steam-shell.sh:/usr/bin/sh!", "-b", "$directory/steam-shell.sh:/bin/sh!")
        } else env += "DIZZY_ARM_INSTALL=1"
    }

    private fun prepareGpu(directory: File, profileId: String): Boolean = synchronized(gpuGate) {
        fun report(message: String): Boolean {
            graphics.edit().putString("status-$profileId", message).apply()
            android.util.Log.i("DizzyGPU", message)
            return false
        }
        if (!BuildConfig.TEST_LVP) deleteTreeNoFollow(File(context.filesDir, "linux/gpu-test"))
        if (!graphics.getBoolean("turnip", BuildConfig.TEST_LVP)) return false
        if (!BuildConfig.TEST_LVP && !File("/dev/kgsl-3d0").exists()) return report("KGSL недоступен · обычный режим")
        val key = "start-$profileId"
        if (graphics.getBoolean(key, false)) {
            graphics.edit().putBoolean("turnip", false).remove(key).commit()
            return report("Прошлый запуск не завершён · обычный режим")
        }
        try {
            ensureGpuFiles()
            val log = File(directory, "probe.log")
            fun probe(software: Boolean): Boolean {
                val process = firefoxCommand(directory, firefoxDir,
                    listOf("/opt/gpu/probe", if (software) "software" else "turnip"),
                    gpu = true, software = software).redirectOutput(log).start()
                if (!process.waitFor(35, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    error("Тест GPU превысил 35 с")
                }
                val output = java.io.RandomAccessFile(log, "r").use { reader ->
                    val bytes = ByteArray(minOf(4096L, reader.length()).toInt())
                    reader.seek(reader.length() - bytes.size)
                    reader.readFully(bytes)
                    bytes.decodeToString()
                }
                android.util.Log.i("DizzyGPU", "exit=${process.exitValue()} $output")
                if (!gpuProbePassed(process.exitValue(), output, software)) {
                    return report("Тест Vulkan/EGL · код ${process.exitValue()} · обычный режим")
                }
                report(output.lineSequence().firstOrNull { it.startsWith("Vulkan ") }.orEmpty() + " · Zink OK")
                return true
            }
            val hardware = probe(false)
            val ready = if (BuildConfig.TEST_LVP) probe(true) else hardware
            if (ready) graphics.edit().putBoolean(key, true).commit()
            ready
        } catch (e: Exception) {
            android.util.Log.w("DizzyGPU", "Probe failed", e)
            report("Графический модуль недоступен · обычный режим")
        }
    }

    internal fun reportArmHelperFallback() {
        graphics.edit().putString("steamArmStatus", "CPU · повторные запуски WebHelper").apply()
        android.util.Log.i("DizzyArm", "CPU · повторные запуски WebHelper")
    }

    internal fun reportArmGpu() {
        graphics.edit().putString("steamArmStatus", "Turnip · WebHelper открыл KGSL").apply()
    }

    internal fun graphicsStatus(profileId: String) = graphics.getString("status-$profileId", "нет данных") ?: "нет данных"

    internal suspend fun runGraphicsBenchmark(profileId: String): String = runtimeAccess.client {
        benchmark(profileId)
    }

    private suspend fun benchmark(profileId: String): String = withContext(Dispatchers.IO) {
        synchronized(gpuGate) {
            if (!BuildConfig.TEST_LVP && !File("/dev/kgsl-3d0").exists()) {
                return@withContext "Turnip недоступен: Android не предоставил /dev/kgsl-3d0"
            }
            runCatching {
                ensureGpuFiles()
                val directory = sessionDirectoryForGpu()
                try {
                    val log = File(directory, "benchmark.log")
                    val process = firefoxCommand(directory, firefoxDir,
                        listOf("/opt/gpu/probe", "benchmark"), gpu = true)
                        .redirectOutput(log).start()
                    check(process.waitFor(45, TimeUnit.SECONDS)) { "Графический тест превысил 45 с" }
                    val output = log.readText()
                    val result = parseGpuBenchmark(process.exitValue(), output)
                    val text = if (result.passed) "${result.fps} FPS · ${result.frameMs} мс/кадр" else result.text
                    graphics.edit().putString("benchmark-$profileId", text).apply()
                    text
                } finally { deleteTreeNoFollow(directory) }
            }.getOrElse { "Ошибка графического теста: ${it.message ?: "неизвестная ошибка"}" }
        }
    }

    private fun sessionDirectoryForGpu(): File = File.createTempFile("gpu-bench-", "", context.cacheDir).apply {
        delete()
        mkdirs()
    }

    internal fun startingGpu(profileId: String) = graphics.getBoolean("start-$profileId", false)

    internal fun disableFailedGpu(profileId: String) {
        android.util.Log.w("DizzyGPU", "Firefox failed before first frame, restarting without Zink")
        graphics.edit().remove("start-$profileId").putBoolean("turnip", false)
            .putString("status-$profileId", "Firefox не вывел кадр · ускорение отключено").commit()
    }

    internal fun firefoxPresented(profileId: String) {
        graphics.edit().remove("start-$profileId").apply()
    }

    private fun firefoxCommand(directory: File, prefix: File, args: List<String>, profile: File? = null, gpu: Boolean = false, software: Boolean = false): ProcessBuilder {
        val session = "/tmp/dizzy-runtime"
        val fonts = File(prefix, "usr/share/fonts").absolutePath
        val env = listOf(
            "/usr/bin/env", "HOME=$session", "TMPDIR=$session", "XDG_RUNTIME_DIR=$session",
            "PULSE_SERVER=unix:$session/pulse.sock",
            "XDG_DATA_DIRS=/opt/dizzy/usr/share", "XKB_CONFIG_ROOT=/opt/dizzy/usr/share/X11/xkb",
            "GDK_BACKEND=wayland", "MOZ_ENABLE_WAYLAND=1", "WAYLAND_DISPLAY=wayland-0",
            "MOZ_CRASHREPORTER_DISABLE=1", "GSETTINGS_BACKEND=memory", "FONTCONFIG_FILE=$session/fonts.conf",
            "LD_LIBRARY_PATH=" + (if (gpu) "$gpuLib:" else "") + browserLibs,
        ) + if (gpu) {
            val icd = if (software) "lvp_icd.json" else "freedreno_icd.aarch64.json"
            listOf("VK_DRIVER_FILES=$gpuLib/$icd", "VK_ICD_FILENAMES=$gpuLib/$icd",
                "__EGL_VENDOR_LIBRARY_FILENAMES=/opt/gpu/usr/share/glvnd/egl_vendor.d/50_mesa.json",
                "LIBGL_DRIVERS_PATH=$gpuLib/dri", "MESA_LOADER_DRIVER_OVERRIDE=zink",
                "GALLIUM_DRIVER=zink", "MESA_SHADER_CACHE_DIR=$session/mesa", "MESA_SHADER_CACHE_MAX_SIZE=32M",
                "MOZ_WEBRENDER=1") + if (software) listOf("LIBGL_ALWAYS_SOFTWARE=true", "LP_NUM_THREADS=2") else emptyList()
        } else emptyList()
        return commandBuilder(env + args, listOf(
            *(if (gpu) arrayOf("-b", "${gpuDir.absolutePath}:/opt/gpu") else emptyArray()),
            "-b", "${prefix.absolutePath}:/opt/dizzy",
            "-b", "${context.filesDir}/linux/audio-1:/opt/audio", "-b", "${directory.absolutePath}:$session",
            "-b", "${directory.absolutePath}/shm:/dev/shm", "-b", fonts,
            *(if (profile == null) emptyArray() else arrayOf("-b", "${profile.absolutePath}:/tmp/dizzy-runtime/profile")),
        ), "libfoxproot.so")
    }

    internal suspend fun launchFirefox(directory: File, profileId: String, allowGpu: Boolean): Process {
        File(directory, "shm").mkdir()
        ensureProfile()
        File(directory, "profile").mkdir()
        require(profileId == "phone" || profileId == "monitor")
        val profile = File(context.noBackupFilesDir, "firefox/$profileId")
        check(profile.isDirectory || profile.mkdirs()) { "Не удалось создать профиль Firefox" }
        environmentFiles.ensureFirefox("153.5.1-1") { partial ->
            context.assets.open("firefox.tgz").use { extractStream(it, partial) }
            for (command in listOf(
                listOf("/opt/dizzy/usr/bin/update-mime-database", "/opt/dizzy/usr/share/mime"),
                listOf("/opt/dizzy/usr/bin/glib-compile-schemas", "/opt/dizzy/usr/share/glib-2.0/schemas"),
            )) {
                coroutineContext.ensureActive()
                val process = firefoxCommand(directory, partial, command).redirectOutput(File(directory, "setup.log")).start()
                if (!process.waitFor(180, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(3, TimeUnit.SECONDS)
                    error("Firefox: превышено время подготовки " + command.first().substringAfterLast('/'))
                }
                check(!process.isAlive && process.exitValue() == 0) { "Firefox: " + File(directory, "setup.log").readText().take(500) }
            }
        }
        coroutineContext.ensureActive()
        val fonts = File(firefoxDir, "usr/share/fonts").absolutePath
        val useGpu = allowGpu && prepareGpu(directory, profileId)
        File(profile, "fontconfig-cache").mkdirs()
        File(directory, "fonts.conf").writeText("<fontconfig><dir>$fonts</dir><cachedir>/tmp/dizzy-runtime/profile/fontconfig-cache</cachedir></fontconfig>")
        File(profile, "user.js").writeText("""
            user_pref("gfx.e10s.font-list.shared", false);
            user_pref("gfx.webrender.all", $useGpu);
            user_pref("general.smoothScroll.mouseWheel", false);
            user_pref("general.smoothScroll.other", false);
            user_pref("browser.aboutwelcome.enabled", false);
            user_pref("browser.startup.homepage_override.mstone", "ignore");
            user_pref("browser.shell.checkDefaultBrowser", false);
            user_pref("browser.startup.page", 3);
            user_pref("browser.startup.homepage", "file:///tmp/dizzy-runtime/home.html");
            user_pref("browser.sessionstore.resume_from_crash", true);
            user_pref("browser.sessionstore.max_resumed_crashes", -1);
            user_pref("browser.sessionstore.interval", 2000);
            user_pref("browser.sessionstore.interval.idle", 5000);
            user_pref("datareporting.healthreport.uploadEnabled", false);
            user_pref("datareporting.policy.dataSubmissionEnabled", false);
            user_pref("security.sandbox.content.read_path_whitelist","$fonts/");
        """.trimIndent())
        context.assets.open("firefox.html").use { input ->
            File(directory, "home.html").outputStream().use { input.copyTo(it) }
        }
        return firefoxCommand(directory, firefoxDir, listOf(
            "/opt/dizzy/usr/lib/firefox-esr/firefox-esr", "--no-remote", "--profile",
            "/tmp/dizzy-runtime/profile",
        ), profile, gpu = useGpu, software = BuildConfig.TEST_LVP).redirectOutput(File(directory, "client.log")).start()
    }

    internal fun launchWaylandClient(directory: File): Process {
        for (folder in listOf("browser", "pages")) {
            for (name in context.assets.list(folder).orEmpty().filterNot { it.endsWith(".copyright") }) {
                context.assets.open("$folder/$name").use { input ->
                    File(directory, name).outputStream().use { input.copyTo(it) }
                }
            }
        }
        File(directory, ".links2").mkdir()
        check(File(directory, "links").setExecutable(true, true))
        val client = File(directory, "dizzy-window")
        context.assets.open("dizzy-window").use { input -> client.outputStream().use { input.copyTo(it) } }
        check(client.setExecutable(true, true)) { "Cannot prepare Debian client" }
        return commandBuilder(
            listOf("/tmp/dizzy-runtime/dizzy-window"),
            listOf("-b", "${directory.absolutePath}:/tmp/dizzy-runtime"),
        ).apply {
            environment()["XDG_RUNTIME_DIR"] = "/tmp/dizzy-runtime"
            environment()["WAYLAND_DISPLAY"] = "wayland-0"
        }.redirectOutput(File(directory, "client.log")).start()
    }

    suspend fun runCommand(command: List<String>, timeoutSeconds: Long = 120): String = runtimeAccess.client {
        execute(command, timeoutSeconds)
    }

    private suspend fun execute(command: List<String>, timeoutSeconds: Long): String = withContext(Dispatchers.IO) {
        val process = commandBuilder(command).start()
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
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
        archive.inputStream().use { extractStream(it, destination) }
    }

    private fun extractStream(stream: java.io.InputStream, destination: File) {
        GZIPInputStream(stream.buffered(131072), 65536).use { input ->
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


internal fun staleSteamMirrorsOnly(output: String): Boolean {
    val errors = output.lineSequence().filter { it.startsWith("E:") }.toList()
    return errors.isNotEmpty() && errors.all { line ->
        line.startsWith("E: Release file for https://deb.debian.org/") &&
            listOf("trixie-updates", "trixie-security").any { "/dists/$it/InRelease is expired" in line }
    }
}
