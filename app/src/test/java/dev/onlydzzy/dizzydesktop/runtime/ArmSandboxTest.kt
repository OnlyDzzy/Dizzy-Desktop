package dev.onlydzzy.dizzydesktop.runtime

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArmSandboxTest {
    @get:Rule val folder = TemporaryFolder()
    private val marker get() = folder.root.resolve("arm-helper")

    private fun helper(id: Int, role: String, filters: Int, children: String = "") {
        val proc = folder.newFolder(id.toString())
        proc.resolve("cmdline").writeText("steamwebhelper\u0000$role\u0000")
        proc.resolve("status").writeText("NoNewPrivs:\t1\nSeccomp:\t2\nSeccomp_filters:\t$filters\n")
        proc.resolve("task/$id").apply { mkdirs() }.resolve("children").writeText(children)
    }

    @Test fun inheritedAndroidFilterIsInsufficientAndExplicitDisableWins() {
        marker.writeText("101")
        helper(101, "-force-sandbox", 1, "102 103")
        helper(102, "--type=renderer", 1)
        helper(103, "--type=zygote", 1)
        assertEquals(ArmSandbox.UNKNOWN, armSandbox(marker, folder.root))
        val status = folder.root.resolve("102/status")
        status.writeText("NoNewPrivs:\t1\nSeccomp:\t2\nSeccomp_filters:\t2\n")
        assertEquals(ArmSandbox.FILTERED, armSandbox(marker, folder.root))
        folder.root.resolve("103/cmdline").appendText("--no-sandbox\u0000")
        assertEquals(ArmSandbox.DISABLED, armSandbox(marker, folder.root))
        marker.writeText("invalid")
        assertEquals(ArmSandbox.UNKNOWN, armSandbox(marker, folder.root))
    }

    @Test fun noApprovalForInstallerTimeoutOrMissingProc() {
        val guard = ArmSandboxGuard(folder.root) { ArmSandbox.UNKNOWN }
        assertFalse(guard.checkSession(0))
        assertFalse(guard.checkSession(120_000))
        marker.writeText("102")
        assertFalse(guard.checkSession(121_000))
        assertThrows(IllegalStateException::class.java) { guard.checkSession(211_000) }
    }

    @Test fun fallbackAndLaterRespawnsCannotInheritApproval() {
        var state = ArmSandbox.UNKNOWN
        val guard = ArmSandboxGuard(folder.root) { state }
        marker.writeText("101")
        assertFalse(guard.checkSession(0))
        marker.writeText("102")
        folder.newFile("arm-helper-cpu")
        state = ArmSandbox.DISABLED
        assertThrows(IllegalStateException::class.java) { guard.checkSession(1000) }
        val next = ArmSandboxGuard(folder.root) { ArmSandbox.FILTERED }
        assertTrue(next.checkSession(0))
        marker.writeText("103")
        assertThrows(IllegalStateException::class.java) { next.checkSession(5000) }
    }

    @Test fun explicitRefusalIsNotRetriedAsAGraphicsError() {
        for (name in listOf("arm-unsafe", "arm-restarts-exhausted")) {
            val flag = folder.newFile(name)
            val guard = ArmSandboxGuard(folder.root) { ArmSandbox.FILTERED }
            assertThrows(IllegalStateException::class.java) { guard.checkSession(0, exited = true) }
            flag.delete()
        }
    }

    @Test fun revealRechecksTheRendererEvenBetweenScheduledPolls() {
        marker.writeText("101")
        var state = ArmSandbox.FILTERED
        val guard = ArmSandboxGuard(folder.root) { state }
        assertTrue(guard.checkSession(0))
        state = ArmSandbox.UNKNOWN
        assertThrows(IllegalStateException::class.java) {
            guard.checkSession(1_000, beforeReveal = true)
        }
    }
}
