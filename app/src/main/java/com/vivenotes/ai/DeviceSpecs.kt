package com.vivenotes.ai

import android.app.ActivityManager
import android.content.Context
import java.io.File

/**
 * One CPU core as the kernel describes it: its designer and design, as `/proc/cpuinfo` prints
 * them, and its top clock from cpufreq. [maxKhz] is null where cpufreq could not be read.
 */
data class CpuCore(val implementer: Int, val part: Int, val maxKhz: Long?)

/**
 * The hardware [ModelFit] is decided from: memory, and every CPU core.
 *
 * [cores] is empty where the kernel names no core designs, as on x86 — the emulator — and the fit
 * then treats the CPU as unknown.
 */
data class DeviceSpecs(
    val totalMemoryBytes: Long,
    val lowRamDevice: Boolean,
    val cores: List<CpuCore>,
)

/**
 * A reading of this device. [complete] is whether the kernel described every core it has: it lists
 * only the cores online at the moment, and one taken offline to save power would be missing.
 */
internal class DeviceSpecReading(val specs: DeviceSpecs, val complete: Boolean)

/** Reads memory from `ActivityManager` and the cores from `/proc/cpuinfo` and cpufreq. */
internal fun readDeviceSpecs(context: Context): DeviceSpecReading {
    val activity = context.getSystemService(ActivityManager::class.java)
    val memory = ActivityManager.MemoryInfo().also { activity?.getMemoryInfo(it) }
    val designs = readText(CPU_INFO)?.let(::parseCpuInfo).orEmpty()
    val cores = designs.map { design ->
        CpuCore(
            implementer = design.implementer,
            part = design.part,
            maxKhz = readText("$CPU_DIRECTORY/cpu${design.processor}/cpufreq/cpuinfo_max_freq")
                ?.trim()?.toLongOrNull(),
        )
    }
    val possible = readText("$CPU_DIRECTORY/possible")?.let(::cpuCount)
    return DeviceSpecReading(
        specs = DeviceSpecs(memory.totalMem, activity?.isLowRamDevice == true, cores),
        complete = possible != null && cores.size == possible,
    )
}

/** One `processor` block of `/proc/cpuinfo` that names its design. */
internal data class CoreDesign(val processor: Int, val implementer: Int, val part: Int)

/**
 * Each core's design from `/proc/cpuinfo`. On ARM every online core is a block of `key : value`
 * lines, blocks apart by a blank line; a block without `CPU implementer` and `CPU part` — x86's,
 * or the trailing `Hardware` block some kernels print — names nothing and is skipped.
 */
internal fun parseCpuInfo(text: String): List<CoreDesign> =
    text.split(BLANK_LINE).mapNotNull { block ->
        val fields = block.lines().associate { line ->
            line.substringBefore(':').trim() to line.substringAfter(':', "").trim()
        }
        CoreDesign(
            processor = fields["processor"]?.toIntOrNull() ?: return@mapNotNull null,
            implementer = fields["CPU implementer"]?.hexOrNull() ?: return@mapNotNull null,
            part = fields["CPU part"]?.hexOrNull() ?: return@mapNotNull null,
        )
    }

/** How many cores a sysfs CPU list such as `0-7` or `0-3,6` names. */
internal fun cpuCount(list: String): Int? = list.trim().split(',').sumOf { range ->
    val bounds = range.split('-').map { it.trim().toIntOrNull() ?: return null }
    when (bounds.size) {
        1 -> 1
        2 -> bounds[1] - bounds[0] + 1
        else -> return null
    }
}

/**
 * The specs as one preference string, under the build [fingerprint] they were read on.
 *
 * Line by line: a format version, the fingerprint, total memory, the low-RAM flag, then one core
 * per line as implementer, part and kHz, with -1 for a clock that could not be read.
 */
internal fun DeviceSpecs.encode(fingerprint: String): String = buildString {
    appendLine(SPECS_FORMAT)
    appendLine(fingerprint)
    appendLine(totalMemoryBytes)
    appendLine(lowRamDevice)
    cores.forEach { appendLine("${it.implementer} ${it.part} ${it.maxKhz ?: -1}") }
}

/**
 * The specs [encode] wrote, or null if they were written in another format or under another build
 * [fingerprint] — an Android update, or a backup restored onto a different tablet — which is the
 * signal to read the hardware again.
 */
internal fun decodeDeviceSpecs(text: String, fingerprint: String): DeviceSpecs? {
    val lines = text.lines().filter(String::isNotEmpty)
    if (lines.size < 4 || lines[0] != SPECS_FORMAT || lines[1] != fingerprint) return null
    val cores = lines.drop(4).map { line ->
        val (implementer, part, khz) = line.split(' ').map { it.toLongOrNull() ?: return null }
            .takeIf { it.size == 3 } ?: return null
        CpuCore(implementer.toInt(), part.toInt(), khz.takeIf { it >= 0 })
    }
    return DeviceSpecs(
        totalMemoryBytes = lines[2].toLongOrNull() ?: return null,
        lowRamDevice = lines[3].toBooleanStrictOrNull() ?: return null,
        cores = cores,
    )
}

private fun String.hexOrNull(): Int? = removePrefix("0x").toIntOrNull(16)

private fun readText(path: String): String? = runCatching { File(path).readText() }.getOrNull()

private const val CPU_INFO = "/proc/cpuinfo"
private const val CPU_DIRECTORY = "/sys/devices/system/cpu"
private const val SPECS_FORMAT = "device-specs 1"
private val BLANK_LINE = Regex("\\n\\s*\\n")
