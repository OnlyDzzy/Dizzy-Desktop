package dev.onlydzzy.dizzydesktop.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UpdateCacheTest {
    @get:Rule val cache = TemporaryFolder()

    @Test fun removesPartialsAndInstalledUpdatesButPreservesNewerAndUnrelatedFiles() {
        val updates = cache.newFolder("updates")
        val partial = cache.newFile("dizzy-download-orphan.apk")
        val unrelated = cache.newFile("other-cache.dat")
        val legacy = File(updates, "update.apk").apply { createNewFile() }
        val older = File(updates, "dizzy-desktop-2.apk").apply { createNewFile() }
        val installed = File(updates, "dizzy-desktop-3.apk").apply { createNewFile() }
        val newer = File(updates, "dizzy-desktop-4.apk").apply { createNewFile() }

        clearObsoleteUpdateCache(cache.root, installedCode = 3)

        for (file in listOf(partial, legacy, older, installed)) assertFalse(file.exists())
        for (file in listOf(newer, unrelated)) assertTrue(file.isFile)
    }
}
