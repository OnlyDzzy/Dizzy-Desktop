package dev.onlydzzy.dizzydesktop.device

data class DeviceSnapshot(
    val model: String,
    val androidRelease: String,
    val sdk: Int,
    val abis: List<String>,
    val availableProcessors: Int,
    val availableMemoryBytes: Long,
    val totalMemoryBytes: Long,
    val availableStorageBytes: Long,
    val displayCount: Int,
    val externalInputCount: Int,
    val vulkanVersion: VulkanVersion?,
)

data class VulkanVersion(val major: Int, val minor: Int, val patch: Int) {
    override fun toString(): String = "$major.$minor.$patch"
}

internal fun decodeVulkanVersion(version: Int): VulkanVersion? {
    if (version <= 0) return null
    val major = (version ushr 22) and 0x7f
    if (major == 0) return null
    return VulkanVersion(major, (version ushr 12) and 0x3ff, version and 0xfff)
}
