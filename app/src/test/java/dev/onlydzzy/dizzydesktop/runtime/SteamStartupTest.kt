package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class SteamStartupTest {
    @get:org.junit.Rule val tmp = org.junit.rules.TemporaryFolder()

    @Test fun packageProgressCountsVerifiedAndExtractedArchivesSeparately() {
        val events = mutableListOf<SteamProgress>()
        val progress = SteamPackageProgress(4, "Нет сохранённых библиотек") { events.add(it) }
        val workers = List(4) { kotlin.concurrent.thread { progress.verifiedPackage() } }
        workers.forEach { it.join() }
        for (i in 0..4) progress.extractedPackages(i)
        assertEquals(listOf(25, 50, 75, 100, 0, 25, 50, 75, 100), events.map { it.percent })
        assertEquals("Пакеты · 4 из 4", events[3].amount)
        assertEquals("Распаковываем библиотеки Steam\nНет сохранённых библиотек", events[4].label)
        assertEquals("Пакеты · 0 из 4", events[4].amount)
    }

    @Test fun installedClientShowsActualProgressAndReturnsToStartup() {
        val log = tmp.newFile("app.log")
        val updater = SteamUpdater()
        log.writeText("Using update UI: xwin\nShow window\nDownloading update (20 of 4000 KB)\nDownloading update (2,048 of ")
        assertEquals(0, updater.read(tmp.root, "client").percent)
        log.appendText("4,096 KB)...\n")
        val current = updater.read(tmp.root, "client")
        assertEquals(50, current.percent)
        assertEquals("2,0 из 4,0 МиБ", current.amount)
        assertEquals(true, current.nativeWindow)
        assertEquals(current, updater.read(tmp.root, "client"))
        log.appendText("Installing update...\n")
        assertEquals(null, updater.read(tmp.root, "client").percent)
        log.appendText("Set percent complete: 75\n")
        assertEquals(75, updater.read(tmp.root, "client").percent)
        log.appendText("Destroy window\nUpdate complete, launching...\n")
        assertEquals(SteamProgress("Запускаем Steam"), updater.read(tmp.root, "client"))
    }

    @Test fun consoleAndUnknownSizesUseFallback() {
        val log = tmp.newFile("app.log")
        val updater = SteamUpdater()
        log.writeText("Using update UI: console\nShow window\nDownloading update (1 of 0 KB)\n")
        val result = updater.read(tmp.root, "download")
        assertEquals(null, result.percent)
        assertEquals(false, result.nativeWindow)
        log.appendText("Downloading update (1024 of 1024 KB)\n")
        assertEquals(100, updater.read(tmp.root, "download").percent)
        log.writeText("Set percent complete: -1\n")
        assertEquals(null, updater.read(tmp.root, "download").percent)
        assertEquals(false, updater.read(tmp.root, "browser").nativeWindow)
    }

    @Test fun onlyExpiredSupplementaryIndexesAllowFallback() {
        val stale = "E: Release file for https://deb.debian.org/debian/dists/trixie-updates/InRelease is expired"
        assertEquals(true, staleSteamMirrorsOnly(stale))
        assertEquals(false, staleSteamMirrorsOnly(stale.replace("trixie-updates", "trixie")))
        assertEquals(false, staleSteamMirrorsOnly(stale + "\nE: Invalid signature"))
        assertEquals(false, staleSteamMirrorsOnly("Connection failed"))
    }
}
