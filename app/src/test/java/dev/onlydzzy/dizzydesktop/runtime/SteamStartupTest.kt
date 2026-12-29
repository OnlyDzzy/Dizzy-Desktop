package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class SteamStartupTest {
    @Test fun usesLastDownloadSampleAndIgnoresUnrelatedOutput() {
        val log = "Downloading update (20 of 4000 KB)\nDownloading update (2048 of 4000 KB)\n"
        assertEquals("Steam · 2 из 4 МиБ", steamDownloadLabel(log))
        assertEquals("Устанавливаем обновление Steam", steamDownloadLabel(log + "Installing update"))
        assertEquals("Загружаем Steam с серверов Valve", steamDownloadLabel("Downloading update (1 of 0 KB)"))
    }

    @Test fun onlyExpiredSupplementaryIndexesAllowFallback() {
        val stale = "E: Release file for https://deb.debian.org/debian/dists/trixie-updates/InRelease is expired"
        assertEquals(true, staleSteamMirrorsOnly(stale))
        assertEquals(false, staleSteamMirrorsOnly(stale.replace("trixie-updates", "trixie")))
        assertEquals(false, staleSteamMirrorsOnly(stale + "\nE: Invalid signature"))
        assertEquals(false, staleSteamMirrorsOnly("Connection failed"))
    }
}
