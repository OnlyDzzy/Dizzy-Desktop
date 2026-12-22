package dev.onlydzzy.dizzydesktop.runtime

import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileStorageTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun duplicateNamesKeepBothContents() {
        val files = ProfileStorage(temp.root)
        files.create(emptyList(), "Загрузки")
        val dir = listOf("Загрузки")
        for (text in listOf("one", "two")) files.save(dir, "note.txt", text.byteInputStream()) {}
        assertEquals("one", files.export(dir,"note.txt").bufferedReader().use { it.readText() })
        assertEquals("two", files.export(dir,"note (1).txt").bufferedReader().use { it.readText() })
    }

    @Test fun noTraversalOrLinks() {
        val home = temp.newFolder("dizzy")
        val outside = temp.newFolder("dizzy-other")
        Files.createSymbolicLink(home.resolve("link").toPath(), outside.toPath())
        val files = ProfileStorage(home)
        for (name in listOf("..", "../dizzy-other", "link", "/tmp", ".dizzy-profile")) {
            assertTrue(runCatching { files.list(listOf(name)) }.isFailure)
            assertTrue(runCatching { files.save(emptyList(), name, "data".byteInputStream()) {} }.isFailure)
        }
    }

    @Test fun cancellationRemovesIncompleteCopy() {
        val files = ProfileStorage(temp.root)
        var calls = 0
        try {
            files.save(emptyList(), "large", ByteArray(150000).inputStream()) {
                if (++calls == 2) throw CancellationException()
            }
            fail()
        } catch (_: CancellationException) {
            assertTrue(temp.root.listFiles()!!.isEmpty())
        }
    }
}
