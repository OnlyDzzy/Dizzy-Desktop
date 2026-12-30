package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AptPolicyTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun entry(id: String, version: String, size: Int) =
        "Package: $id\nVersion: $version\nDescription: $id $version\nInstalled-Size: $size\n\n"

    @Test fun readsOnlyExplicitCandidatesIncludingEpochAndMultiarch() {
        val result = AptPolicy.candidates("""
            editor:
              Installed: 1.0-1
              Candidate: 1.0-1
              Version table:
                 2.0~bpo13+1 100
             *** 1.0-1 500
            libx++:arm64:
              Installed: (none)
              Candidate: 2:1.0+deb13u1-1
            unavailable:
              Candidate: (none)
            invalid:
              Candidate: not a version
        """.trimIndent())
        assertEquals(mapOf("editor" to "1.0-1", "libx++" to "2:1.0+deb13u1-1", "unavailable" to null), result)
    }

    @Test fun stableWinsEvenWhenBackportsIsNewerAndItsMetadataAppearsFirst() {
        val stable = tmp.newFile().apply { writeText(entry("editor", "1.0-1", 100)) }
        val backports = tmp.newFile().apply {
            writeText(entry("editor", "2.0~bpo13+1", 200) + entry("chat", "3~bpo13+1", 80))
        }
        val local = DebianPackage("editor", "Офис", "Old", "1.0-1", 90, "1.0-1", true)
        for (indexes in listOf(listOf(stable, backports), listOf(backports, stable))) {
            val catalog = DebianIndex.read(indexes, mapOf("editor" to local)) { ids ->
                assertEquals(listOf("editor"), ids)
                mapOf("editor" to "1.0-1")
            }
            val editor = catalog.single { it.id == "editor" }
            assertFalse(editor.update)
            assertTrue(editor.protected)
            assertEquals(100L, editor.sizeKiB)
            assertEquals("editor 1.0-1", editor.description)
            assertEquals("3~bpo13+1", catalog.single { it.id == "chat" }.version)
        }
    }

    @Test fun installedBackportCanUpdateButMissingCandidateCannotTriggerAnUpdate() {
        val index = tmp.newFile().apply {
            writeText(entry("editor", "1", 10) + entry("editor", "3~bpo13+1", 30) +
                entry("held", "5", 50) + entry("local", "2", 20))
        }
        val installed = listOf("editor", "held", "local").associateWith {
            DebianPackage(it, "Система", it, "2~bpo13+1", 15, "2~bpo13+1")
        }
        val catalog = DebianIndex.read(listOf(index), installed) {
            mapOf("editor" to "3~bpo13+1", "held" to null, "local" to "2~bpo13+1")
        }
        assertEquals("editor", catalog.single { it.update }.id)
        assertEquals(30L, catalog.single { it.id == "editor" }.sizeKiB)
        assertEquals(installed["held"], catalog.single { it.id == "held" })
        assertEquals(installed["local"], catalog.single { it.id == "local" })
    }

    @Test fun uninstalledPackagesFollowPolicyAndUseOneLookupForMultipleConflicts() {
        val stable = tmp.newFile().apply { writeText(entry("tldextract", "5.1.2-1", 20) + entry("absent", "1", 12)) }
        val backports = tmp.newFile().apply {
            writeText(entry("tldextract", "5.3.1-1~bpo13+1", 25) + entry("absent", "2", 16))
        }
        var calls = 0
        val catalog = DebianIndex.read(listOf(backports, stable), emptyMap()) { ids ->
            calls++
            assertEquals(setOf("tldextract", "absent"), ids.toSet())
            AptPolicy.candidates("tldextract:\n  Installed: (none)\n  Candidate: 5.1.2-1\nabsent:\n  Candidate: (none)")
        }
        assertEquals(1, calls)
        assertEquals("5.1.2-1", catalog.single().version)
        assertNull(catalog.single().installed)
        assertEquals(20L, catalog.single().sizeKiB)
    }

    @Test fun staleConfirmationMissingCandidateAndDowngradeAreRejected() {
        AptPolicy.checkSelection("editor", "2", "2", null)
        AptPolicy.checkSelection("editor", "2", "2", "1")
        AptPolicy.checkSelection("editor", "2", "2", "2")
        for ((candidate, installed) in listOf("3" to "1", null to "1", "2" to "3")) {
            assertThrows(IllegalStateException::class.java) {
                AptPolicy.checkSelection("editor", "2", candidate, installed)
            }
        }
    }

    @Test fun onlyExplicitZeroMeansNoDownload() {
        assertEquals("Загрузка 57.9 kB · На диске 173 kB", AptPolicy.summary(
            "Need to get 57.9 kB of archives.\nAfter this operation, 173 kB of additional disk space will be used."))
        assertEquals("Загрузка 0 B · На диске 12 MB", AptPolicy.summary(
            "  Download size: 0 B/4,890 kB\n  Space needed: 12 MB / 3,200 MB available"))
        for (plan in listOf("", "Need to get unknown of archives.", "Download size: ?")) {
            assertEquals("Загрузка — объём неизвестен · Место на диске — объём неизвестен", AptPolicy.summary(plan))
        }
    }
}
