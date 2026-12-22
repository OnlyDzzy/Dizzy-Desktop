package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Test

class DebianIndexTest {
    @Test fun versionOrdering() {
        for ((new,old) in listOf("1:1" to "9.9", "2.0" to "2.0~rc1",
            "1.1-10" to "1.1-9", "3+deb13u2" to "3+deb13u1")) {
            assertTrue(DebianIndex.compare(new,old)>0)
            assertTrue(DebianIndex.compare(old,new)<0)
        }
        assertEquals(0,DebianIndex.compare("1.0","1.0-0"))
    }

    @Test fun dpkgStateAndProtection() {
        val result = mutableListOf<DebianPackage>()
        DebianIndex.parse("""Package: apt
Status: install ok installed
Installed-Size: 123
Priority: required
Version: 1.0

Package: tree
Status: deinstall ok config-files
Version: 2""".reader(),true) { result.add(it) }
        assertTrue(result.single().protected)
        assertEquals(123L,result.single().sizeKiB)
        assertEquals("1.0",result.single().installed)
    }

    @Test fun repositorySectionsAndFinalRecord() {
        val result = mutableListOf<DebianPackage>()
        DebianIndex.parse("Package: editor\nVersion: 1\nSection: editors\nDescription: Text editor".reader(),false) { result.add(it) }
        assertEquals("Офис", result.single().category)
        assertEquals("Text editor", result.single().description)
        assertFalse(DebianIndex.valid("--allow-unauthenticated"))
    }
}
