package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.*
import java.nio.file.Files

class ProfileArchiveTest {
    @get:Rule val temp = TemporaryFolder()
    private val password = "test password".toCharArray()

    @Test fun roundTripAndFailures() {
        val home = temp.newFolder("dizzy")
        val archive = ProfileArchive(home)
        File(home, ".dizzy-profile").writeText("v1")
        File(home, ".config").mkdir()
        File(home, ".config/ключ").writeText("private value")
        File(home, "Empty").mkdir()
        val data = ByteArray(700000) { it.toByte() }
        File(home, "large").writeBytes(data)
        File(home, ".cache").mkdir()
        File(home, ".cache/cache").writeText("ignore")
        val outside = temp.newFile("outside").apply { writeText("untouched") }
        Files.createSymbolicLink(File(home, "link").toPath(), outside.toPath())
        val output = ByteArrayOutputStream()
        assertEquals(3, archive.write(output, password) {})
        val bytes = output.toByteArray()
        assertFalse(bytes.decodeToString().contains("private value"))
        val newer = File(home, "new").apply { writeText("new") }
        File(home, "large").delete()
        fun reject(input: ByteArray, key: CharArray = password) {
            assertTrue(runCatching { archive.restore(input.inputStream(), key) {} }.isFailure)
            assertEquals("new", newer.readText())
            assertFalse(File(home.parentFile, ".dizzy-incoming").exists())
        }
        reject(bytes, "wrong password".toCharArray())
        reject(bytes.copyOf(bytes.size - 1))
        reject(bytes.clone().apply { this[100] = (this[100].toInt() xor 1).toByte() })
        reject(bytes + 1.toByte())
        assertEquals(3, archive.restore(bytes.inputStream(), password) {})
        assertFalse(newer.exists())
        assertArrayEquals(data, File(home, "large").readBytes())
        assertEquals("private value", File(home, ".config/ключ").readText())
        assertTrue(File(home, "Empty").isDirectory)
        assertFalse(File(home, ".cache").exists())
        assertFalse(File(home, "link").exists())
        assertEquals("untouched", outside.readText())
    }

    @Test fun interruptedSwap() {
        val home = File(temp.root, "dizzy")
        val old = temp.newFolder(".dizzy-previous")
        File(old, "document").writeText("original")
        temp.newFolder(".dizzy-incoming")
        ProfileArchive(home).recover()
        assertEquals("original", File(home, "document").readText())
        assertEquals(listOf("dizzy"), temp.root.list()!!.toList())
    }
}
