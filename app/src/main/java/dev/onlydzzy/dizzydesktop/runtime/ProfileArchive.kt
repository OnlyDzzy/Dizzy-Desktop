package dev.onlydzzy.dizzydesktop.runtime

import java.io.*
import java.nio.ByteBuffer
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.security.SecureRandom
import javax.crypto.*
import javax.crypto.spec.*

/** Encrypted, versioned stream. Only regular files and directories are portable. */
internal class ProfileArchive(private val home: File, private val firefox: File = File(home.parentFile, "firefox")) {
    private val stage = File(home.parentFile, ".dizzy-incoming")
    private val previous = File(home.parentFile, ".dizzy-previous")
    private val meta = File(home.parentFile, ".dizzy-meta")
    private val transaction = File(home.parentFile, ".dizzy-restoring")
    private val targets = listOf(home, firefox, meta)
    private fun old(index: Int) = File(home.parentFile, ".dizzy-old-$index")
    private val magic2 = "DIZZY-PROFILE-2".toByteArray()
    private val magic = "DIZZY-PROFILE-1".toByteArray()
    private val block = 256 * 1024

    // A new salt derives a separate key per archive. Authenticate each bounded
    // record in order, including the end marker, before using its contents.
    private class Records(password: CharArray, salt: ByteArray) {
        private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        private val key: SecretKeySpec
        private var sequence = 0L
        init {
            val spec = PBEKeySpec(password, salt, 600_000, 256)
            try {
                val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
                key = SecretKeySpec(raw, "AES")
                raw.fill(0)
            } finally { spec.clearPassword() }
        }
        fun process(mode: Int, bytes: ByteArray, length: Int): ByteArray {
            val nonce = ByteBuffer.allocate(12).putInt(1).putLong(sequence++).array()
            cipher.init(mode, key, GCMParameterSpec(128, nonce))
            return cipher.doFinal(bytes, 0, length)
        }
    }

    private fun clear(dir: File) {
        if (!Files.exists(dir.toPath(), LinkOption.NOFOLLOW_LINKS)) return
        Files.walkFileTree(dir.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.delete(file)
                return FileVisitResult.CONTINUE
            }
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                if (exc != null) throw exc
                Files.delete(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    // A marker stays present until every new directory has been activated.
    // Previously absent targets are represented by empty directories.
    fun savedExtras(): ProfileExtras? = File(meta, "settings").takeIf { it.isFile }?.let {
        ProfileExtras.parse(it.readText())
    }

    private val pending = File(meta, "pending")
    fun pendingSettings() = if (pending.isFile) savedExtras() else null
    fun settingsApplied() { pending.delete() }

    fun recover() {
        if (!home.exists() && previous.exists()) check(previous.renameTo(home))
        if (transaction.exists()) {
            targets.forEachIndexed { index, target ->
                if (old(index).exists()) {
                    clear(target)
                    check(old(index).renameTo(target))
                }
            }
            check(transaction.delete())
        }
        targets.indices.forEach { clear(old(it)) }
        clear(stage)
        if (home.isDirectory) clear(previous)
    }

    private fun validate(path: String) {
        require(path.length in 1..4096 && '\u0000' !in path && '\\' !in path)
        val parts = path.split('/')
        require(parts.size <= 96 && parts.none { it.isEmpty() || it == "." || it == ".." })
        require(parts.first() != ".cache")
    }

    fun write(stream: OutputStream, password: CharArray, extras: ProfileExtras? = null, tick: () -> Unit): Int {
        require(password.size >= 10)
        require(Files.isDirectory(home.toPath(), LinkOption.NOFOLLOW_LINKS))
        val out = DataOutputStream(stream.buffered())
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val records = Records(password, salt)
        out.write(if (extras == null) magic else magic2)
        out.write(salt)
        fun send(data: ByteArray, length: Int = data.size) {
            tick()
            val encrypted = records.process(Cipher.ENCRYPT_MODE, data, length)
            out.writeInt(encrypted.size)
            out.write(encrypted)
        }
        val buffer = ByteArray(block)
        var count = 0
        var entries = 0
        fun visit(dir: File, root: File, prefix: String) {
            for (file in dir.listFiles() ?: throw IOException()) {
                tick()
                if (dir == home && file.name == ".cache") continue
                val attr = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                if (!attr.isDirectory && !attr.isRegularFile) continue
                val local = file.relativeTo(root).invariantSeparatorsPath
                if (root == firefox && local.substringBefore('/') !in setOf("phone", "monitor")) continue
                if (root == firefox && local.substringAfter('/') in setOf("cache2", "fontconfig-cache", "startupCache", "shader-cache", "lock", ".parentlock", "parent.lock")) continue
                val path = prefix + local
                validate(path)
                require(++entries <= 200_000)
                if (attr.isDirectory) {
                    send("D$path".toByteArray())
                    visit(file, root, prefix)
                } else {
                    send((if (file.canExecute()) "X$path" else "F$path").toByteArray())
                    Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            send(buffer, n)
                        }
                    }
                    send(byteArrayOf())
                    count++
                }
            }
        }
        if (extras != null) {
            val manifest = extras.encode().toByteArray()
            require(manifest.size <= block)
            send(manifest)
            if (firefox.exists()) {
                require(Files.isDirectory(firefox.toPath(), LinkOption.NOFOLLOW_LINKS))
                visit(firefox, firefox, "firefox/")
            }
        }
        visit(home, home, if (extras == null) "" else "home/")
        check(File(home, ".dizzy-profile").isFile)
        send("END".toByteArray())
        out.flush()
        return count
    }

    fun restore(stream: InputStream, password: CharArray, onRestored: (ProfileExtras?) -> Unit = {}, tick: () -> Unit): Int {
        val input = DataInputStream(stream.buffered())
        val version = ByteArray(magic.size).also(input::readFully)
        val extended = version.contentEquals(magic2)
        require(extended || version.contentEquals(magic))
        val records = Records(password, ByteArray(16).also(input::readFully))
        fun read(): ByteArray {
            tick()
            val size = input.readInt()
            require(size in 16..block + 16)
            return records.process(Cipher.DECRYPT_MODE, ByteArray(size).also(input::readFully), size)
        }
        recover()
        check(stage.mkdir())
        var count = 0
        var entries = 0
        try {
            val incoming = if (extended) File(stage, "home") else stage
            val extras = if (extended) ProfileExtras.parse(read().decodeToString(throwOnInvalidSequence = true)) else null
            if (extras != null) {
                for (dir in listOf("home", "firefox", "meta")) check(File(stage, dir).mkdir())
                File(stage, "meta/settings").writeText(extras.encode())
                File(stage, "meta/pending").createNewFile()
            }
            while (true) {
                val header = read().decodeToString(throwOnInvalidSequence = true)
                if (header == "END") break
                require(++entries <= 200_000)
                val path = header.drop(1)
                validate(path)
                if (extended) {
                    require(path.startsWith("home/") || path.startsWith("firefox/phone/") ||
                        path.startsWith("firefox/monitor/") || (header.first() == 'D' &&
                        path in setOf("firefox/phone", "firefox/monitor")))
                    validate(path.substringAfter('/'))
                }
                val file = File(stage, path)
                when (header.first()) {
                    'D' -> check(file.mkdir())
                    'F', 'X' -> {
                        Files.newOutputStream(file.toPath(), StandardOpenOption.CREATE_NEW).buffered().use { out ->
                            while (true) {
                                val data = read()
                                if (data.isEmpty()) break
                                out.write(data)
                            }
                        }
                        if (header.first() == 'X') check(file.setExecutable(true, true))
                        count++
                    }
                    else -> error("Invalid entry")
                }
            }
            require(input.read() == -1 && File(incoming, ".dizzy-profile").isFile)
            tick()
            val sources = if (extended) listOf(incoming, File(stage, "firefox"), File(stage, "meta"))
                else listOf(incoming)
            check(transaction.createNewFile())
            try {
                sources.forEachIndexed { index, source ->
                    val target = targets[index]
                    check(target.isDirectory || target.mkdirs())
                    check(target.renameTo(old(index)))
                    check(source.renameTo(target))
                }
                check(transaction.delete())
            } catch (failure: Exception) {
                recover()
                throw failure
            }
            onRestored(extras)
        } finally { clear(stage) }
        targets.indices.forEach { runCatching { clear(old(it)) } }
        return count
    }
}
