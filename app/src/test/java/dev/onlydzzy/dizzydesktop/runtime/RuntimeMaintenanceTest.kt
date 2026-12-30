package dev.onlydzzy.dizzydesktop.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RuntimeMaintenanceTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun bothDisplaysShareOneFirefoxUpgrade() = runBlocking {
        val phone = DebianFiles(tmp.root, false)
        val monitor = DebianFiles(tmp.root, false)
        phone.firefox.mkdirs()
        phone.firefox.resolve(".installed").writeText("old")
        val finish = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            phone.ensureFirefox("new") { partial ->
                partial.mkdirs()
                partial.resolve("browser").writeText("prepared")
                finish.await()
            }
        }
        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            monitor.ensureFirefox("new") { fail("Second display extracted Firefox again") }
        }
        assertFalse(second.isCompleted)
        assertEquals("old", monitor.firefox.resolve(".installed").readText())
        finish.complete(Unit)
        joinAll(first, second)
        assertEquals("new", monitor.firefox.resolve(".installed").readText())
        assertEquals("prepared", monitor.firefox.resolve("browser").readText())
        assertFalse(tmp.root.resolve("linux/firefox.partial").exists())
    }

    @Test fun interruptedUpgradeLeavesOldFirefoxAndAllowsAnotherDisplayToRetry() = runBlocking {
        val files = DebianFiles(tmp.root, false)
        files.ensureFirefox("old") { it.mkdirs() }
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
            files.ensureFirefox("new") {
                it.mkdirs()
                it.resolve("incomplete").createNewFile()
                awaitCancellation()
            }
        }
        cancelled.cancelAndJoin()
        assertEquals("old", files.firefox.resolve(".installed").readText())
        assertFalse(tmp.root.resolve("linux/firefox.partial").exists())
        DebianFiles(tmp.root, false).ensureFirefox("new") { it.mkdirs() }
        assertEquals("new", files.firefox.resolve(".installed").readText())
    }

    @Test fun reopeningSteamWaitsForCleanupWithoutBlockingOtherClients() = runBlocking {
        val access = RuntimeAccess()
        val cleanup = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            access.client(DesktopBackend.steamLinux) {
                try { awaitCancellation() }
                finally { withContext(NonCancellable) { cleanup.await() } }
            }
        }
        first.cancel()
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
            access.client(DesktopBackend.steamLinux) { fail("Closed window started a client") }
        }
        cancelled.cancelAndJoin()
        var started = false
        val next = launch(start = CoroutineStart.UNDISPATCHED) {
            access.client(DesktopBackend.steamLinux) { started = true }
        }
        assertFalse(started)
        access.client(DesktopBackend.steamArm) { assertFalse(started) }
        access.client { assertFalse(started) }
        cleanup.complete(Unit)
        joinAll(first, next)
        assertTrue(started)
        access.exclusive("remove") { Unit }
    }

    @Test fun cleanupNeverTraversesLinksEvenAfterReinstallation() {
        val files = DebianFiles(tmp.root, false)
        val home = tmp.newFolder("linux", "profile")
        val document = home.resolve("keep").apply { writeText("original") }
        repeat(2) {
            files.root.mkdirs()
            files.root.resolve(".dizzy-debian-installed").createNewFile()
            Files.createSymbolicLink(files.root.resolve("home").toPath(), home.toPath())
            Files.createSymbolicLink(files.firefox.toPath(), home.toPath())
            Files.createSymbolicLink(files.gpu.toPath(), home.resolve("absent").toPath())
            files.remove()
            assertFalse(files.pending)
            for (file in listOf(files.root, files.firefox, files.gpu))
                assertFalse(Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS))
            assertEquals("original", document.readText())
        }
    }

    @Test fun interruptedRemovalCanResumeWithFreshManager() {
        val files = DebianFiles(tmp.root, false)
        files.root.mkdirs()
        files.root.resolve("file").createNewFile()
        files.firefox.mkdirs()
        Files.move(files.root.toPath(), files.root.resolveSibling("rootfs.removing").toPath())
        val reopened = DebianFiles(tmp.root, false)
        assertTrue(reopened.pending)
        reopened.remove()
        assertFalse(reopened.pending)
        assertFalse(files.firefox.exists())
    }

    @Test fun rejectReplacedParentBeforeChangingAnyFiles() {
        val files = DebianFiles(tmp.root, false)
        val other = tmp.newFolder("other")
        val keep = other.resolve("debian/rootfs/important").apply { parentFile!!.mkdirs(); writeText("ok") }
        Files.createSymbolicLink(File(tmp.root, "linux").toPath(), other.toPath())
        assertThrows(IllegalStateException::class.java) { files.remove() }
        assertEquals("ok", keep.readText())
    }

    @Test fun maintenanceWaitsForClientTeardownAndReleasesOnFailure() = runBlocking {
        val access = RuntimeAccess()
        val stop = CompletableDeferred<Unit>()
        val client = launch(start = CoroutineStart.UNDISPATCHED) { access.client { stop.await() } }
        assertTrue(runCatching { access.exclusive("remove") {} }.isFailure)
        stop.complete(Unit)
        client.join()
        val result = runCatching {
            access.exclusive("remove") {
                assertEquals("remove", access.busy.value)
                assertTrue(runCatching { access.client {} }.isFailure)
                assertTrue(runCatching { access.exclusive("remove") {} }.isFailure)
                error("interrupted")
            }
        }
        assertEquals("interrupted", result.exceptionOrNull()?.message)
        assertNull(access.busy.value)
        access.client { access.client { Unit } }
    }
}
