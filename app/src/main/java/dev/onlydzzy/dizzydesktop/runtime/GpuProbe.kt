package dev.onlydzzy.dizzydesktop.runtime

internal fun gpuProbePassed(code: Int, log: String, softwareTest: Boolean): Boolean {
    if (code != 0) return false
    val lines = log.lines()
    if ("ZINK_OK" !in lines || "probe=0" !in lines) return false
    val vk = lines.firstOrNull { it.startsWith("Vulkan ") } ?: return false
    val egl = lines.firstOrNull { it.startsWith("EGL zink", ignoreCase = true) } ?: return false
    return softwareTest || ("Adreno" in vk && "Adreno" in egl && "llvmpipe" !in egl)
}
