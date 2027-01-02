package app.aaps.ui.compose.overview.graphs

import app.aaps.core.interfaces.overview.graph.AutoIsfGraphData
import app.aaps.core.interfaces.overview.graph.GraphDataPoint
import app.aaps.core.interfaces.overview.graph.StepsGraphData
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class InspectStatusTest {

    @Test
    fun `empty status rows take no space`() {
        assertThat(inspectStatusLines(AutoIsfGraphData(statusIsf = " ", statusSteps = ""))).isEmpty()
        assertThat(inspectStatusLines(AutoIsfGraphData(statusIsf = "ISF=90", statusTarget = "Target=100")))
            .containsExactly("ISF=90", "Target=100").inOrder()
    }

    @Test
    fun `hiding step text keeps the other status rows`() {
        val data = AutoIsfGraphData(statusIsf = "ISF=90", statusSteps = "S5=12", statusRatio = "DR=0.5")
        assertThat(inspectStatusLines(data, showSteps = false)).containsExactly("ISF=90", "DR=0.5").inOrder()
        assertThat(inspectStatusLines(data, showSteps = true)).contains("S5=12")
    }

    // The pill draws st5 to st60 as its own tiles already, so its copy of the steps row keeps only what is not repeated.
    @Test
    fun `the pill rows drop the step counts and keep MJ and the prediction`() {
        val data = AutoIsfGraphData(statusIsf = "f=0.70", statusSteps = "S5=12 S15=40 S30=80 S60=300 MJ=MJ3 HP2=5.8")
        assertThat(pillStatusLines(data)).containsExactly("f=0.70", "MJ=MJ3 HP2=5.8").inOrder()
    }

    @Test
    fun `a steps row of nothing but counts goes altogether`() {
        val data = AutoIsfGraphData(statusIsf = "f=0.70", statusSteps = "S5=12 S15=40 S30=80 S60=300")
        assertThat(pillStatusLines(data)).containsExactly("f=0.70")
    }

    @Test
    fun `the other rows keep their own text, and a row of plain words is left alone`() {
        val data = AutoIsfGraphData(statusRatio = "DR=0.5 AW=1.0", statusTarget = "targetOffset= 5.4 Boost= On")
        assertThat(pillStatusLines(data)).containsExactly("DR=0.5 AW=1.0", "targetOffset= 5.4 Boost= On").inOrder()
        assertThat(withoutStepCounts("heartbeat at 12:00")).isEqualTo("heartbeat at 12:00")
    }

    // The notes are as BolusWizard writes them. Only the short form is checked here; the words come from the strings.
    @Test
    fun `a delayed dose note gives the action and the parts`() {
        assertThat(delayedDoseNote("C0.30 Protein/fat fpu3 of 8 of the 21:45 bolus: 0.30 U, cancelled: super heavy activity (steps)"))
            .isEqualTo(DelayedDoseNote(DelayedDoseAction.CANCELLED, "3 of 8"))
        assertThat(delayedDoseNote("D0.30 Protein/fat fpu3 of 8 of the 21:45 bolus: 0.30 U, waiting: BG too low"))
            .isEqualTo(DelayedDoseNote(DelayedDoseAction.WAITING, "3 of 8"))
    }

    @Test
    fun `the last part reads as a plain number and a moved range keeps both ends`() {
        assertThat(delayedDoseNote("C0.30 Protein/fat fpu8 (last of 8) of the 21:45 bolus: 0.30 U, cancelled: retry window expired"))
            .isEqualTo(DelayedDoseNote(DelayedDoseAction.CANCELLED, "8 of 8"))
        assertThat(delayedDoseNote("M1.20 Protein/fat fpu3 of 8 to fpu8 (last of 8) of the 21:45 bolus: 1.20 U, added to the parts of the 22:30 bolus"))
            .isEqualTo(DelayedDoseNote(DelayedDoseAction.MOVED, "3-8"))
    }

    @Test
    fun `a carb split has no parts, and any other note is left alone`() {
        assertThat(delayedDoseNote("C1.30 Carb split of the 21:45 bolus: all 1.30 U still to come, cancelled: bolus stopped"))
            .isEqualTo(DelayedDoseNote(DelayedDoseAction.CANCELLED, null))
        assertThat(delayedDoseNote("SetRole autoisf_standard105_profile_name=Standard 2")).isNull()
        assertThat(delayedDoseNote("sensor changed")).isNull()
    }

    @Test
    fun `steps keep their own times and do not fill gaps with old counts`() {
        val minute = 60_000L
        val near = GraphDataPoint(9 * minute, 12.0)
        val old = GraphDataPoint(1 * minute, 99.0)
        val data = StepsGraphData(steps = listOf(old, near), steps15 = listOf(old), steps60 = listOf(near))

        assertThat(inspectStepSamples(data, 10 * minute)).containsExactly(0 to near, 3 to near).inOrder()
        assertThat(inspectStepSamples(data, 20 * minute)).isEmpty()
    }
}
