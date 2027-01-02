package app.aaps.ui.compose.overview.graphs

import app.aaps.core.interfaces.overview.graph.AutoIsfGraphData
import app.aaps.core.interfaces.overview.graph.PillStatusRow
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

    private fun pillData() = AutoIsfGraphData(
        pillStatus = listOf(
            PillStatusRow(timestamp = 1_000_000L, isf = "f=0.70", steps = "MJ=MJ3 HP2=5.8", ratio = "TG=5.4 DR=0.50"),
            PillStatusRow(timestamp = 1_600_000L, isf = "f=0.90", steps = "MJ=NOM HP2=6.4", ratio = "TG=5.0 DR=0.80")
        )
    )

    // The pill rows are of the held reading, not of the newest loop, so two times give two different sets of values.
    @Test
    fun `the pill rows follow the held reading`() {
        assertThat(pillStatusLines(pillData(), 1_000_000L))
            .containsExactly("f=0.70", "MJ=MJ3 HP2=5.8", "TG=5.4 DR=0.50").inOrder()
        assertThat(pillStatusLines(pillData(), 1_600_000L))
            .containsExactly("f=0.90", "MJ=NOM HP2=6.4", "TG=5.0 DR=0.80").inOrder()
    }

    // Nothing is drawn rather than a row from another time, and the steps row follows the graph's own steps setting.
    @Test
    fun `a reading with no row near it gives nothing, and the steps row can be left out`() {
        assertThat(pillStatusLines(pillData(), 1_000_000L + 6 * 60_000L)).isEmpty()
        assertThat(pillStatusLines(pillData(), 1_000_000L, showSteps = false))
            .containsExactly("f=0.70", "TG=5.4 DR=0.50").inOrder()
    }

    // A row writes a blank where it has nothing to say, and a blank never becomes an empty line in the pill.
    @Test
    fun `a blank value leaves no empty row`() {
        val data = AutoIsfGraphData(
            pillStatus = listOf(PillStatusRow(timestamp = 1_000_000L, isf = "f=0.70", steps = "", ratio = "DR=0.50"))
        )
        assertThat(pillStatusLines(data, 1_000_000L)).containsExactly("f=0.70", "DR=0.50").inOrder()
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
