package dev.onlydzzy.dizzydesktop.runtime

import java.io.*
import java.nio.ByteBuffer
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.security.SecureRandom
import javax.crypto.*
import javax.crypto.spec.*

/** Encrypted, versioned stream. Only regular files and directories are portable. */
internal class ProfileArchive(private val home: File) {
    private val stage = File(home.parentFile, ".dizzy-incoming")
    private val previous = File(home.parentFile, ".dizzy-previous")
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

    // Recover a process interruption between the two same-filesystem renames.
    fun recover() {
        if (!home.exists() && previous.exists()) check(previous.renameTo(home))
        clear(stage)
        if (home.isDirectory) clear(previous)
    }

    private fun validate(path: String) {
        require(path.length in 1..4096 && '\u0000' !in path && '\\' !in path)
        val parts = path.split('/')
        require(parts.size <= 96 && parts.none { it.isEmpty() || it == "." || it == ".." })
        require(parts.first() != ".cache")
    }

    fun write(stream: OutputStream, password: CharArray, tick: () -> Unit): Int {
        require(password.size >= 10)
        require(Files.isDirectory(home.toPath(), LinkOption.NOFOLLOW_LINKS))
        val out = DataOutputStream(stream.buffered())
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val records = Records(password, salt)
        out.write(magic)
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
        fun visit(dir: File) {
            for (file in dir.listFiles() ?: throw IOException()) {
                tick()
                if (dir == home && file.name == ".cache") continue
                val attr = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                if (!attr.isDirectory && !attr.isRegularFile) continue
                val path = file.relativeTo(home).invariantSeparatorsPath
                validate(path)
                require(++entries <= 200_000)
                if (attr.isDirectory) {
                    send("D$path".toByteArray())
                    visit(file)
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
        visit(home)
        check(File(home, ".dizzy-profile").isFile)
        send("END".toByteArray())
        out.flush()
        return count
    }

    fun restore(stream: InputStream, password: CharArray, tick: () -> Unit): Int {
        val input = DataInputStream(stream.buffered())
        require(ByteArray(magic.size).also(input::readFully).contentEquals(magic))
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
            while (true) {
                val header = read().decodeToString(throwOnInvalidSequence = true)
                if (header == "END") break
                require(++entries <= 200_000)
                val path = header.drop(1)
                validate(path)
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
            require(input.read() == -1 && File(stage, ".dizzy-profile").isFile)
            tick()
            check(home.renameTo(previous))
            if (!stage.renameTo(home)) {
                check(previous.renameTo(home))
                error("Could not activate profile")
            }
        } finally { clear(stage) }
        runCatching { clear(previous) }
        return count
    }
}
