package com.vivenotes.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * How a tablet's memory and CPU cores become UniMERNet-S's and UniMERNet-B's Download buttons.
 *
 * Each CPU is a real chip's core layout, as its `/proc/cpuinfo` and cpufreq report it.
 */
class ModelFitTest {
    private val eightGigabytes = 8L * 1024 * 1024 * 1024

    private fun arm(part: Int, ghz: Double) = CpuCore(0x41, part, (ghz * 1_000_000).toLong())
    private fun qualcomm(part: Int, ghz: Double) = CpuCore(0x51, part, (ghz * 1_000_000).toLong())
    private fun cpu(vararg clusters: Pair<Int, CpuCore>): List<CpuCore> =
        clusters.flatMap { (count, core) -> List(count) { core } }

    private val a55 = 0xD05
    private val a76 = 0xD0B
    private val a77 = 0xD0D
    private val a78 = 0xD41
    private val x1 = 0xD44
    private val a720 = 0xD81
    private val x4 = 0xD82
    private val a520 = 0xD80

    private val snapdragon8Gen3 = cpu(
        1 to arm(x4, 3.3), 3 to arm(a720, 3.15), 2 to arm(a720, 2.96), 2 to arm(a520, 2.27),
    )
    private val snapdragon8Elite = cpu(2 to qualcomm(0x001, 4.32), 6 to qualcomm(0x001, 3.53))
    private val snapdragon865 = cpu(1 to arm(a77, 2.84), 3 to arm(a77, 2.42), 4 to arm(a55, 1.8))
    private val snapdragon855 = cpu(1 to qualcomm(0x804, 2.84), 3 to qualcomm(0x804, 2.42), 4 to qualcomm(0x805, 1.78))
    private val tensorG1 = cpu(2 to arm(x1, 2.8), 2 to arm(a76, 2.25), 4 to arm(a55, 1.8))
    private val snapdragon778G = cpu(1 to arm(a78, 2.4192), 3 to arm(a78, 2.2080), 4 to arm(a55, 1.9))
    private val snapdragon6Gen1 = cpu(4 to arm(a78, 2.2), 4 to arm(a55, 1.8))
    private val dimensity7050 = cpu(2 to arm(a78, 2.6), 6 to arm(a55, 2.0))
    private val snapdragon662 = cpu(4 to qualcomm(0x800, 2.0), 4 to qualcomm(0x801, 1.8))
    private val helioG85 = cpu(2 to arm(0xD0A, 2.0), 6 to arm(a55, 1.8))

    private fun specs(cores: List<CpuCore>, memory: Long = eightGigabytes, lowRam: Boolean = false) =
        DeviceSpecs(memory, lowRam, cores)

    /** As a release build asks. */
    private fun fit(cores: List<CpuCore>, memory: Long = eightGigabytes, lowRam: Boolean = false): ModelFit? =
        smallModelFit(specs(cores, memory, lowRam), unknownCpu = ModelFit.Unsupported)

    private fun baseFit(cores: List<CpuCore>, memory: Long = eightGigabytes, lowRam: Boolean = false): ModelFit? =
        baseModelFit(specs(cores, memory, lowRam), unknownCpu = ModelFit.Unsupported)

    @Test
    fun newFlagshipsRunTheSmallModelSmoothly() {
        assertEquals(ModelFit.Smooth, fit(snapdragon8Gen3))
        assertEquals(ModelFit.Smooth, fit(snapdragon8Elite))
    }

    /** Four big cores of Cortex-A76 class or newer, the fastest at 2.4 GHz or so. */
    @Test
    fun olderFlagshipsAndUpperMidRangeChipsAreGood() {
        assertEquals(ModelFit.Good, fit(snapdragon865))
        assertEquals(ModelFit.Good, fit(snapdragon855))
        assertEquals(ModelFit.Good, fit(tensorG1))
        assertEquals(ModelFit.Good, fit(snapdragon778G))
    }

    /** Two big cores, or four that top out at 2.2 GHz. */
    @Test
    fun midRangeChipsAreWarned() {
        assertEquals(ModelFit.NotRecommended, fit(dimensity7050))
        assertEquals(ModelFit.NotRecommended, fit(snapdragon6Gen1))
    }

    /** Big cores no newer than Cortex-A75 do not count, so these have none. */
    @Test
    fun olderBigCoresAreNotEnough() {
        assertEquals(ModelFit.Unsupported, fit(snapdragon662))
        assertEquals(ModelFit.Unsupported, fit(helioG85))
    }

    /** A core of an unknown design is counted as no big core, never as a fast one. */
    @Test
    fun anUnknownCoreDoesNotCount() {
        val twoKnownTwoUnknown = cpu(2 to arm(a78, 2.6), 2 to arm(0xDFF, 3.0), 4 to arm(a55, 1.8))
        assertEquals(ModelFit.NotRecommended, fit(twoKnownTwoUnknown))
    }

    /** Without its clocks, four big cores cannot show they are fast enough for Good. */
    @Test
    fun unreadableClocksAreNotAssumedFast() {
        val noClocks = snapdragon865.map { it.copy(maxKhz = null) }
        assertEquals(ModelFit.NotRecommended, fit(noClocks))
    }

    /** A release refuses a CPU it cannot name; a debug build offers it, so the emulator can test. */
    @Test
    fun anUnknownCpuGetsTheBuildsAnswer() {
        val samsungMongoose = cpu(4 to CpuCore(0x53, 0x004, 2_730_000), 4 to CpuCore(0x53, 0x002, 2_000_000))
        assertEquals(ModelFit.Unsupported, fit(emptyList()))
        assertEquals(ModelFit.Unsupported, fit(samsungMongoose))
        assertNull(smallModelFit(specs(emptyList()), unknownCpu = null))
        assertNull(baseModelFit(specs(emptyList()), unknownCpu = null))
        // The memory floor still holds there.
        val threeGigabytes = 3L * 1024 * 1024 * 1024
        assertEquals(ModelFit.Unsupported, smallModelFit(specs(emptyList(), threeGigabytes), unknownCpu = null))
    }

    /** Memory is a floor alone: below it the CPU does not matter. */
    @Test
    fun tooLittleMemoryIsUnsupportedWhateverTheCpu() {
        val threeGigabytes = 3L * 1024 * 1024 * 1024
        assertEquals(ModelFit.Unsupported, fit(snapdragon8Gen3, memory = threeGigabytes))
        assertEquals(ModelFit.Unsupported, fit(snapdragon8Gen3, lowRam = true))
    }

    /** A tablet sold with 4 GB reports a little under 4 GiB, and still passes. */
    @Test
    fun aFourGigabyteTabletPassesTheFloor() {
        val reportedByFourGigabytes = 3_700L * 1024 * 1024
        assertEquals(ModelFit.Smooth, fit(snapdragon8Gen3, memory = reportedByFourGigabytes))
    }

    /** UniMERNet-B sits one tier below UniMERNet-S on every CPU. */
    @Test
    fun theBaseModelIsOneTierBelowTheSmallOne() {
        assertEquals(ModelFit.Good, baseFit(snapdragon8Gen3))
        assertEquals(ModelFit.NotRecommended, baseFit(snapdragon865))
        assertEquals(ModelFit.Unsupported, baseFit(dimensity7050))
        assertEquals(ModelFit.Unsupported, baseFit(snapdragon662))
    }

    /** No CPU runs UniMERNet-B smoothly, so no launch ever fetches it unasked. */
    @Test
    fun theBaseModelIsNeverSmooth() {
        assertEquals(ModelFit.Good, baseFit(snapdragon8Elite))
        assertEquals(ModelFit.Good, baseFit(snapdragon8Gen3))
    }

    /** Its memory floor is 6 GB, where UniMERNet-S's is 4 GB. */
    @Test
    fun theBaseModelNeedsASixGigabyteTablet() {
        val reportedByFourGigabytes = 3_700L * 1024 * 1024
        val reportedBySixGigabytes = 5_600L * 1024 * 1024
        assertEquals(ModelFit.Unsupported, baseFit(snapdragon8Gen3, memory = reportedByFourGigabytes))
        assertEquals(ModelFit.Good, baseFit(snapdragon8Gen3, memory = reportedBySixGigabytes))
        assertEquals(ModelFit.Unsupported, baseFit(snapdragon8Gen3, lowRam = true))
    }
}
