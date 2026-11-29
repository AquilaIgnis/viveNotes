package com.vivenotes.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Reading a device's cores from the kernel's text, and keeping the reading. */
class DeviceSpecsTest {
    /** Two cores of an arm64 `/proc/cpuinfo`, as a Dimensity prints it. */
    private val arm64CpuInfo = """
        processor	: 0
        BogoMIPS	: 26.00
        Features	: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp
        CPU implementer	: 0x41
        CPU architecture: 8
        CPU variant	: 0x2
        CPU part	: 0xd05
        CPU revision	: 0

        processor	: 6
        BogoMIPS	: 26.00
        Features	: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp
        CPU implementer	: 0x41
        CPU architecture: 8
        CPU variant	: 0x1
        CPU part	: 0xd41
        CPU revision	: 0

        Hardware	: MT6877V/TTZA
    """.trimIndent()

    @Test
    fun eachArmCoreGivesItsDesign() {
        assertEquals(
            listOf(CoreDesign(0, 0x41, 0xD05), CoreDesign(6, 0x41, 0xD41)),
            parseCpuInfo(arm64CpuInfo),
        )
    }

    /** x86 — the emulator — names no designs, which is what makes its CPU unknown. */
    @Test
    fun x86NamesNoDesigns() {
        val x86 = """
            processor	: 0
            vendor_id	: AuthenticAMD
            model name	: Android virtual processor

            processor	: 1
            vendor_id	: AuthenticAMD
            model name	: Android virtual processor
        """.trimIndent()
        assertEquals(emptyList<CoreDesign>(), parseCpuInfo(x86))
    }

    @Test
    fun cpuListsAreCounted() {
        assertEquals(8, cpuCount("0-7\n"))
        assertEquals(1, cpuCount("0"))
        assertEquals(6, cpuCount("0-3,6-7"))
        assertNull(cpuCount("garbage"))
    }

    private val specs = DeviceSpecs(
        totalMemoryBytes = 7_700_000_000L,
        lowRamDevice = false,
        cores = listOf(CpuCore(0x41, 0xD41, 2_600_000), CpuCore(0x41, 0xD05, null)),
    )

    @Test
    fun aKeptReadingComesBackOnTheSameBuild() {
        assertEquals(specs, decodeDeviceSpecs(specs.encode("lenovo/TB370FU/1"), "lenovo/TB370FU/1"))
    }

    /** An Android update, or a backup restored onto another tablet, reads the hardware again. */
    @Test
    fun aKeptReadingIsDroppedOnAnotherBuild() {
        assertNull(decodeDeviceSpecs(specs.encode("lenovo/TB370FU/1"), "lenovo/TB370FU/2"))
        assertNull(decodeDeviceSpecs("not specs", "lenovo/TB370FU/1"))
    }
}
