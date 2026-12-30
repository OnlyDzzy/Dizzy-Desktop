package dev.onlydzzy.dizzydesktop.update

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.URI

class UpdateSelectionTest {
    private val hash = "ab".repeat(32)
    private fun file(code: String, tag: String = "v$code", name: String = "dizzy-desktop-$code.apk") =
        ReleaseFile(tag, draft = false, prerelease = false, name, "uploaded",
            "https://github.com/OnlyDzzy/Dizzy-Desktop/releases/download/$tag/$name", 250_000_000L, "sha256:$hash")

    @Test fun choosesHighestNumericCodeRegardlessOfReleaseOrder() {
        val latest = file("100", "v0.2.0")
        val files = listOf(
            file("99"), file("128").copy(prerelease = true), latest,
            file("130").copy(draft = true), file("101").copy(state = "starter"), file("72")
        )
        val expected = UpdateCheck.Available(UpdateAsset(100, latest.tag, URI(latest.url), latest.size, hash))
        assertEquals(expected, selectUpdate(files.asSequence(), 58))
        assertEquals(expected, selectUpdate(files.asReversed().asSequence(), 58))
    }

    @Test fun olderClientsNeedTheCanonicalNameAlongsideTheSuffixedBuild() {
        val suffix = file("58", "v0.1.56", "dizzy-desktop-58-arm64.apk")
        val canonical = file("58", "v0.1.56")
        assertEquals(UpdateCheck.NoApk, selectUpdate(sequenceOf(suffix), 57))
        assertEquals(UpdateCheck.UpToDate, selectUpdate(sequenceOf(suffix, file("57")), 57))
        val update = selectUpdate(sequenceOf(suffix, canonical, file("57")), 57) as UpdateCheck.Available
        assertEquals(58L, update.asset.versionCode)
        assertEquals(URI(canonical.url), update.asset.url)
    }

    @Test fun excludesMissingAndMalformedApks() {
        assertEquals(UpdateCheck.NoApk, selectUpdate(emptySequence(), 57))
        val invalid = sequenceOf("0", "059", "-1", "60-debug", "9223372036854775808").map { file(it) }
        assertEquals(UpdateCheck.NoApk, selectUpdate(invalid + sequenceOf(
            file("60", name = "other-dizzy-desktop-60.apk"),
            file("61", name = "dizzy-desktop-61.apk.sha256"),
            file("62").copy(state = "deleted")
        ), 57))
    }

    @Test fun neverOffersAnInstalledOrOlderVersion() {
        for (installed in listOf(59L, 63L)) {
            assertEquals(UpdateCheck.UpToDate, selectUpdate(sequenceOf(file("59"), file("58")), installed))
        }
    }

    @Test fun invalidMetadataOnNewestApkFailsWithoutFallingBack() {
        val newest = file("60")
        for (bad in listOf(
            newest.copy(url = newest.url.replace("github.com", "example.org")),
            newest.copy(url = file("59").url),
            newest.copy(url = newest.url.replace("OnlyDzzy", "Other")),
            newest.copy(size = 0), newest.copy(size = 512L * 1024 * 1024 + 1),
            newest.copy(digest = "sha256:abc")
        )) {
            assertThrows(IOException::class.java) { selectUpdate(sequenceOf(file("59"), bad), 58) }
        }
    }
}
