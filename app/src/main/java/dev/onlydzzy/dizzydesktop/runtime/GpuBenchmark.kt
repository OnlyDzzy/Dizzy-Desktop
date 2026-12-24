package dev.onlydzzy.dizzydesktop.runtime

internal data class GpuBenchmarkResult(
    val passed: Boolean,
    val text: String,
    val fps: Float? = null,
    val frameMs: Float? = null,
)

internal fun parseGpuBenchmark(code: Int, output: String): GpuBenchmarkResult {
    val line = output.lineSequence().firstOrNull { it.startsWith("BENCHMARK ") }
    val fps = Regex("([0-9]+(?:\\.[0-9]+)?) FPS").find(line.orEmpty())?.groupValues?.get(1)?.toFloatOrNull()
    val ms = Regex("([0-9]+(?:\\.[0-9]+)?) ms/frame").find(line.orEmpty())?.groupValues?.get(1)?.toFloatOrNull()
    return GpuBenchmarkResult(code == 0 && line != null, line ?: "Графический тест не завершён", fps, ms)
}
