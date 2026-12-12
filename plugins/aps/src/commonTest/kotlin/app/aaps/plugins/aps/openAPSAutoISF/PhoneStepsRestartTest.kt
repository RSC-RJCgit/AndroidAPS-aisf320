package app.aaps.plugins.aps.openAPSAutoISF

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** 12 Dec 14:05-14:08: an install reset S60 from 1255 to 30. The bins are now saved and put back (2026-12-12). */
class PhoneStepsRestartTest {

    private val bin = 5 * 60_000L
    private val start = 1_000L * bin

    @AfterTest
    fun cleanUp() = PhoneSteps.reset()

    private fun walk() {
        PhoneSteps.onTotal(1000, start)
        PhoneSteps.onTotal(1300, start + 10_000L)
        PhoneSteps.onTotal(1700, start + bin + 10_000L)
        PhoneSteps.onTotal(2100, start + 2 * bin + 10_000L)
    }

    @Test
    fun stepsFromBeforeTheRestartStillCount() {
        walk()
        val saved = PhoneSteps.savedBins()
        PhoneSteps.reset() // the app restarts
        PhoneSteps.restoreBins(saved, start + 3 * bin)
        PhoneSteps.onTotal(2100, start + 3 * bin + 5_000L) // the sensor's first total after the start
        val row = PhoneSteps.row(start + 3 * bin + 10_000L)!!
        assertEquals(1100, row.steps30min)
        assertEquals(1100, row.steps60min)
        assertEquals(400, row.steps5min)
    }

    @Test
    fun oldBinsAreNotPutBack() {
        walk()
        val saved = PhoneSteps.savedBins()
        PhoneSteps.reset()
        PhoneSteps.restoreBins(saved, start + 40 * bin) // more than 180 min later
        PhoneSteps.onTotal(5000, start + 40 * bin + 5_000L)
        assertEquals(0, PhoneSteps.row(start + 40 * bin + 10_000L)!!.steps180min)
    }

    @Test
    fun brokenOrEmptyTextIsIgnored() {
        PhoneSteps.restoreBins("", start)
        PhoneSteps.restoreBins("x:1,1000:-5,abc", start)
        PhoneSteps.onTotal(1000, start)
        assertEquals(0, PhoneSteps.row(start + bin)!!.steps60min)
    }

    @Test
    fun aBinTheSensorFilledIsKept() {
        PhoneSteps.onTotal(1000, start)
        PhoneSteps.onTotal(1050, start + 10_000L)
        PhoneSteps.restoreBins("${start / bin}:999", start + 20_000L)
        assertEquals(50, PhoneSteps.row(start + bin)!!.steps5min)
    }
}
