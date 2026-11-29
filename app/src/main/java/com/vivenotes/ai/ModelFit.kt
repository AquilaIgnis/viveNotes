package com.vivenotes.ai

/**
 * How well this tablet would run UniMERNet-S or UniMERNet-B, which decides what that card offers.
 * UniMERNet-T and FormulaNet-S have none: every tablet the app installs on runs them.
 *
 * - [Smooth]: a launch on unmetered Wi-Fi fetches it unasked, and it takes over the Math button.
 *   Only UniMERNet-S is ever Smooth.
 * - [Good]: an ordinary Download button.
 * - [NotRecommended]: Download in the warning colour, with a line saying it may be slow.
 * - [Unsupported]: Download disabled, with a line saying the tablet is not up to it.
 *
 * Decided from the device's own hardware — its memory, and the design and clock of each CPU core
 * ([DeviceSpecs]) — not from a list of chips, so a tablet nobody has listed is judged by what it has.
 */
enum class ModelFit { Smooth, Good, NotRecommended, Unsupported }

/**
 * UniMERNet-S's fit for this device's hardware.
 *
 * A CPU whose cores the app cannot name — x86, which is the emulator, or designs [coreClass] does
 * not know — gets [unknownCpu]: [ModelFit.Unsupported] in a release, and null, an ordinary
 * Download, in a debug build so the emulator can still fetch the model to test it.
 *
 * Memory is a floor alone: below it nothing is fast enough, whatever the CPU.
 */
internal fun smallModelFit(specs: DeviceSpecs, unknownCpu: ModelFit?): ModelFit? {
    if (specs.lowRamDevice || specs.totalMemoryBytes < SMALL_MODEL_MIN_MEMORY_BYTES) return ModelFit.Unsupported
    return cpuFit(specs.cores) ?: unknownCpu
}

/**
 * UniMERNet-B's fit: UniMERNet-S's one step down, under a higher memory floor.
 *
 * One step because B costs 1.3–1.6× S's time per formula on the same CPU, about what S costs over
 * T (`simulations/formula-models`). So Smooth becomes Good, Good becomes NotRecommended, and
 * NotRecommended becomes Unsupported. That also means B is never Smooth, so no launch fetches it
 * unasked: it is the largest download, and it read fewer formulas exactly than any other model.
 */
internal fun baseModelFit(specs: DeviceSpecs, unknownCpu: ModelFit?): ModelFit? {
    if (specs.lowRamDevice || specs.totalMemoryBytes < BASE_MODEL_MIN_MEMORY_BYTES) return ModelFit.Unsupported
    return when (cpuFit(specs.cores)) {
        ModelFit.Smooth -> ModelFit.Good
        ModelFit.Good -> ModelFit.NotRecommended
        ModelFit.NotRecommended, ModelFit.Unsupported -> ModelFit.Unsupported
        null -> unknownCpu
    }
}

/**
 * UniMERNet-S's tier for a set of cores, or null when none of them is a design [coreClass] knows.
 *
 * By the CPU, because that is where the formula models run: ONNX Runtime on four threads, no GPU
 * or NPU. Four threads land on the four fastest cores, so what matters is how many big cores there
 * are and how new they are:
 *
 * - [ModelFit.Smooth]: four big cores, one of them a [CoreClass.Prime] — 2023 and newer flagships.
 * - [ModelFit.Good]: four big cores, the fastest at [GOOD_MIN_KHZ] or more — older flagships, and
 *   upper mid-range chips such as the Dimensity 1100 or Snapdragon 778G.
 * - [ModelFit.NotRecommended]: two big cores, as most mid-range chips have, or four slower ones.
 * - [ModelFit.Unsupported]: fewer than two — big cores no newer than Cortex-A75, or none.
 *
 * A core of a design [coreClass] does not know counts as no big core, so a tablet is never offered
 * more than its known cores earn. UniMERNet-S costs about 1.7× UniMERNet-T's time per formula
 * (`simulations/formula-models`); the tiers have not been timed chip by chip.
 * `OnnxRecognitionSmokeTest.uniMerNetTimingsAreLoggedWithTheChip` logs a device's timings, which is
 * how to check one.
 */
internal fun cpuFit(cores: List<CpuCore>): ModelFit? {
    if (cores.none { it.coreClass != null }) return null
    val big = cores.filter { (it.coreClass ?: CoreClass.Little) >= CoreClass.Big }
    if (big.size < 2) return ModelFit.Unsupported
    val fastestKhz = big.mapNotNull(CpuCore::maxKhz).maxOrNull() ?: 0L
    if (big.size < 4 || fastestKhz < GOOD_MIN_KHZ) return ModelFit.NotRecommended
    return if (big.any { it.coreClass == CoreClass.Prime }) ModelFit.Smooth else ModelFit.Good
}

private val CpuCore.coreClass: CoreClass?
    get() = coreClass(implementer, part)

/**
 * What a core design is worth to a formula model, oldest and smallest first, so the order compares.
 *
 * - [Little]: the efficiency cores, Cortex-A53 to A520 and C1-Nano.
 * - [OlderBig]: big cores no newer than Cortex-A75. Too slow to count.
 * - [Big]: Cortex-A76 and its successors, X1 and X2 included.
 * - [Prime]: Cortex-X3 and newer, and Qualcomm's Oryon.
 */
internal enum class CoreClass { Little, OlderBig, Big, Prime }

/**
 * The [CoreClass] of a core by the `CPU implementer` and `CPU part` the kernel prints for it, or
 * null for a design not listed here. Part numbers are the Linux kernel's,
 * `arch/arm64/include/asm/cputype.h`.
 *
 * MediaTek, Samsung's Exynos since 2021 and Google's Tensor use Arm's own cores, and report Arm as
 * implementer. Qualcomm reports itself for its semi-custom Kryo 2xx–4xx cores, Arm's numbers for
 * the Cortex-based Kryo cores since the Snapdragon 865, and itself again for Oryon. Oryon keeps part
 * `0x001` across generations and changes only the variant, so one entry covers the Snapdragon 8
 * Elite and its successors.
 */
internal fun coreClass(implementer: Int, part: Int): CoreClass? = when (implementer) {
    ARM_IMPLEMENTER -> ARM_CORES[part]
    QUALCOMM_IMPLEMENTER -> QUALCOMM_CORES[part]
    else -> null
}

private const val ARM_IMPLEMENTER = 0x41
private const val QUALCOMM_IMPLEMENTER = 0x51

private val ARM_CORES: Map<Int, CoreClass> = mapOf(
    0xD04 to CoreClass.Little, // Cortex-A35
    0xD03 to CoreClass.Little, // Cortex-A53
    0xD05 to CoreClass.Little, // Cortex-A55
    0xD46 to CoreClass.Little, // Cortex-A510
    0xD80 to CoreClass.Little, // Cortex-A520
    0xD88 to CoreClass.Little, // Cortex-A520AE
    0xD8A to CoreClass.Little, // C1-Nano
    0xD07 to CoreClass.OlderBig, // Cortex-A57
    0xD08 to CoreClass.OlderBig, // Cortex-A72
    0xD09 to CoreClass.OlderBig, // Cortex-A73
    0xD0A to CoreClass.OlderBig, // Cortex-A75
    0xD0B to CoreClass.Big, // Cortex-A76
    0xD0E to CoreClass.Big, // Cortex-A76AE
    0xD0D to CoreClass.Big, // Cortex-A77
    0xD41 to CoreClass.Big, // Cortex-A78
    0xD42 to CoreClass.Big, // Cortex-A78AE
    0xD4B to CoreClass.Big, // Cortex-A78C
    0xD44 to CoreClass.Big, // Cortex-X1
    0xD4C to CoreClass.Big, // Cortex-X1C
    0xD47 to CoreClass.Big, // Cortex-A710
    0xD48 to CoreClass.Big, // Cortex-X2
    0xD4D to CoreClass.Big, // Cortex-A715
    0xD81 to CoreClass.Big, // Cortex-A720
    0xD89 to CoreClass.Big, // Cortex-A720AE
    0xD87 to CoreClass.Big, // Cortex-A725
    0xD8B to CoreClass.Big, // C1-Pro
    0xD4E to CoreClass.Prime, // Cortex-X3
    0xD82 to CoreClass.Prime, // Cortex-X4
    0xD85 to CoreClass.Prime, // Cortex-X925
    0xD90 to CoreClass.Prime, // C1-Premium
    0xD8C to CoreClass.Prime, // C1-Ultra
)

private val QUALCOMM_CORES: Map<Int, CoreClass> = mapOf(
    0x801 to CoreClass.Little, // Kryo 2xx Silver, Cortex-A53 based
    0x803 to CoreClass.Little, // Kryo 3xx Silver, Cortex-A55 based
    0x805 to CoreClass.Little, // Kryo 4xx Silver, Cortex-A55 based
    0x200 to CoreClass.OlderBig, // Kryo, Snapdragon 820
    0x800 to CoreClass.OlderBig, // Kryo 2xx Gold, Cortex-A73 based
    0x802 to CoreClass.OlderBig, // Kryo 3xx Gold, Cortex-A75 based
    0x804 to CoreClass.Big, // Kryo 4xx Gold, Cortex-A76 based
    0x001 to CoreClass.Prime, // Oryon
)

/**
 * The fastest big core's clock that four big cores need for [ModelFit.Good]: 2.4 GHz chips in, 2.2
 * GHz ones out. Set between the two because a reported clock is rarely round — Qualcomm's 2.4 GHz
 * reads 2,419,200 kHz and its 2.2 GHz 2,208,000.
 */
private const val GOOD_MIN_KHZ = 2_300_000L

/**
 * UniMERNet-S peaks at about 440 MB loaded and running, against UniMERNet-T's 270 MB, measured on a
 * desktop. A tablet sold with 4 GB reports somewhat less than that to `ActivityManager`, so the
 * floor sits under it: 4 GB passes and 3 GB does not.
 */
private const val SMALL_MODEL_MIN_MEMORY_BYTES = 3_584L * 1024 * 1024

/**
 * UniMERNet-B peaked at 719 MiB of process memory reading one formula on a desktop, against
 * UniMERNet-S's 440 MB — about the share of a 6 GB tablet that S takes of a 4 GB one. A tablet sold
 * with 6 GB reports about 5.5 GiB, so the floor sits under that: 6 GB passes and 4 GB does not.
 */
private const val BASE_MODEL_MIN_MEMORY_BYTES = 5_120L * 1024 * 1024
