package dev.onlydzzy.dizzydesktop.runtime

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameTransfersTest {
    @get:Rule val temp = TemporaryFolder()
    private val access = RuntimeAccess()
    private val profileLock = Mutex()
    private val root by lazy { temp.newFolder("staging") }
    private val home by lazy { temp.newFolder("home") }
    private val files by lazy { ProfileStorage(home).apply { games() } }
    private val installers = listOf("Games", "Installers")
    private fun transfers() = GameTransfers(root, access) { file ->
        profileLock.withLock { files.publishInstaller(file) }
    }

    private fun part(name: String, data: String) =
        InstallerPart(name, data.toByteArray().size.toLong()) { data.byteInputStream() }
    private val batch = listOf(part("Setup.exe", "program"), part("Setup-1.bin", "data"))

    @Test fun failedSecondPartNeverExposesExeAndRetryKeepsOriginalNames() = runBlocking {
        files.games()
        val broken = InstallerPart("Setup-1.bin", null) {
            assertTrue(files.list(installers).isEmpty())
            object : ByteArrayInputStream(ByteArray(120000)) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (pos > 0) throw IOException("read failed")
                    return super.read(b, off, len)
                }
            }
        }
        val error = runCatching { transfers().importGame(listOf(batch.first(), broken)) {} }.exceptionOrNull()
        assertEquals("read failed", error?.message)
        assertTrue(files.list(installers).isEmpty())
        assertTrue(root.list()!!.isEmpty())
        val progress = mutableListOf<InstallerProgress>()
        val saved = transfers().importGame(batch) { progress.add(it) }
        assertEquals(installers + "Setup", saved.path)
        assertEquals(listOf("Setup-1.bin", "Setup.exe"), files.list(saved.path).map { it.name })
        assertEquals("data", files.export(saved.path, "Setup-1.bin").bufferedReader().use { it.readText() })
        assertEquals(InstallerProgress(2, 2, "Setup-1.bin", 4, 4), progress.last())
        assertEquals("Setup (2)", transfers().importGame(batch) {}.name)
        assertTrue(root.list()!!.isEmpty())
    }

    @Test fun cancellationAfterLastWriteAndSizeMismatchLeaveNothingVisible() = runBlocking {
        val lastWrite = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val job = launch {
            transfers().importGame(batch) {
                if (it.index == 2 && it.bytes == it.size) {
                    lastWrite.complete(Unit)
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }
        }
        withTimeout(5000) { lastWrite.await() }
        job.cancel()
        release.countDown()
        job.join()
        assertTrue(root.list()!!.isEmpty())
        assertTrue(files.list(installers).isEmpty())
        for (size in listOf(1L, 10L)) {
            val wrong = batch.last().copy(size = size)
            assertTrue(runCatching { transfers().importGame(listOf(batch.first(), wrong)) {} }.isFailure)
            assertTrue(files.list(installers).isEmpty())
            assertTrue(root.list()!!.isEmpty())
        }
    }

    @Test fun publishFailureCleansPrivateStageAndDoesNotTouchNeighbours() = runBlocking {
        val previous = transfers().importGame(listOf(part("Keep.exe", "original"))) {}
        val full = GameTransfers(root, access) { ready ->
            assertTrue(ready.resolve("Setup-1.bin").isFile)
            throw IOException("ENOSPC")
        }
        assertEquals("ENOSPC", runCatching { full.importGame(batch) {} }.exceptionOrNull()?.message)
        assertEquals(listOf(previous.name), files.list(installers).map { it.name })
        assertTrue(root.list()!!.isEmpty())
        assertEquals("Setup", transfers().importGame(batch) {}.name)
    }

    @Test fun rejectsDuplicateAndUnsafeNamesBeforeOpeningAnyDocument() = runBlocking {
        for (name in listOf("SETUP.EXE", "../bin", ".hidden", "a\\b", "C:drive")) {
            var opened = false
            val first = InstallerPart("Setup.exe", null) { opened = true; "test".byteInputStream() }
            assertTrue(runCatching { transfers().importGame(listOf(first, part(name, "x"))) {} }.isFailure)
            assertFalse(opened)
            assertTrue(root.list()!!.isEmpty())
        }
    }

    private class Response(val body: String, val size: Long = -1) :
        HttpURLConnection(URL("https://example.invalid/Game.exe")) {
        var closed = false
        override fun connect() {}
        override fun usingProxy() = false
        override fun disconnect() { closed = true }
        override fun getResponseCode() = 200
        override fun getContentLengthLong() = size
        override fun getInputStream() = body.byteInputStream()
    }

    @Test fun slowDownloadAllowsListingAndOtherImportsButNotProfileReplacement() = runBlocking {
        val slow = Response("MZgame")
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val download = async {
            transfers().downloadGame(slow.url.toString(), { slow }) {
                assertNull(it.size)
                if (it.bytes == 0L) {
                    started.complete(Unit)
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }
        }
        try {
            withTimeout(5000) { started.await() }
            assertTrue(runCatching { access.exclusive("restore") {} }.isFailure)
            withTimeout(5000) {
                profileLock.withLock { assertTrue(files.list(installers).isEmpty()) }
                transfers().importGame(listOf(part("game.exe", "existing"))) {}
            }
        } finally { release.countDown() }
        val saved = download.await()
        assertEquals("Game (1).exe", saved.name)
        assertEquals(installers, saved.path)
        assertEquals("MZgame", files.export(saved.path, saved.name).bufferedReader().use { it.readText() })
        assertEquals("existing", files.export(saved.path, "game.exe").bufferedReader().use { it.readText() })
        assertTrue(slow.closed)
        assertTrue(root.list()!!.isEmpty())
        access.exclusive("restore") { Unit }
    }

    @Test fun downloadRejectsTruncationNonExeAndChangedDestination() = runBlocking {
        val outside = temp.newFolder("outside")
        for (response in listOf(Response("MZ", 5), Response("HTML"), Response("MZnew", 5))) {
            val result = runCatching {
                transfers().downloadGame(response.url.toString(), { response }) {
                    if (it.bytes == 5L) {
                        files.games()
                        val dir = home.resolve("Games/Installers").toPath()
                        Files.delete(dir)
                        Files.createSymbolicLink(dir, outside.toPath())
                    }
                }
            }
            assertTrue(result.isFailure)
            assertTrue(response.closed)
            assertTrue(root.list()!!.isEmpty())
            assertTrue(outside.list()!!.isEmpty())
        }
    }

    @Test fun processRestartRemovesOnlyAbandonedTransfersWithoutFollowingLinks() = runBlocking {
        val keep = temp.newFile("unrelated")
        val partial = File(root, "transfer-123").apply { mkdir() }
        Files.createSymbolicLink(partial.resolve("link").toPath(), keep.toPath())
        val other = File(root, "other").apply { createNewFile() }
        transfers().importGame(listOf(part("Setup.exe", "ok"))) {}
        assertFalse(partial.exists())
        assertTrue(keep.exists())
        assertTrue(other.exists())
    }
}
