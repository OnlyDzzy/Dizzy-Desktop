package dev.onlydzzy.dizzydesktop.device

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.StatFs

fun readDeviceSnapshot(context: Context): DeviceSnapshot {
    val memory = ActivityManager.MemoryInfo()
    context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
    val displayManager = context.getSystemService(DisplayManager::class.java)
    val inputManager = context.getSystemService(InputManager::class.java)
    val vulkanVersion = context.packageManager.systemAvailableFeatures
        .firstOrNull { it.name == PackageManager.FEATURE_VULKAN_HARDWARE_VERSION }
        ?.let { decodeVulkanVersion(it.version) }

    return DeviceSnapshot(
        model = "${Build.MANUFACTURER} ${Build.MODEL}",
        androidRelease = Build.VERSION.RELEASE,
        sdk = Build.VERSION.SDK_INT,
        abis = Build.SUPPORTED_ABIS.toList(),
        availableProcessors = Runtime.getRuntime().availableProcessors(),
        availableMemoryBytes = memory.availMem,
        totalMemoryBytes = memory.totalMem,
        availableStorageBytes = StatFs(context.filesDir.absolutePath).availableBytes,
        displayCount = displayManager.displays.size,
        externalInputCount = inputManager.inputDeviceIds.count { id ->
            inputManager.getInputDevice(id)?.let { it.isExternal && !it.isVirtual } == true
        },
        vulkanVersion = vulkanVersion,
    )
}
