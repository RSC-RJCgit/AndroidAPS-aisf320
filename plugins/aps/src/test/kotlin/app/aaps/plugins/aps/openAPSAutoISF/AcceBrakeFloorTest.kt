package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** 12 Dec 09:25-09:30 Live: a short BG dip drove acce_ISF below zero and the forecast ISF to 15.7 mmol/U. */
class AcceBrakeFloorTest {

    private val mgdl = 18.0

    @Test fun `negative acce_ISF from a short dip is raised to the floor`() {
        assertThat(flooredAcceIsf(-0.72)).isEqualTo(ACCE_ISF_MIN)
        assertThat(flooredAcceIsf(-0.47)).isEqualTo(ACCE_ISF_MIN)
        assertThat(flooredAcceIsf(0.25)).isEqualTo(ACCE_ISF_MIN)
    }

    @Test fun `normal brake and boost are not changed`() {
        assertThat(flooredAcceIsf(0.77)).isEqualTo(0.77)
        assertThat(flooredAcceIsf(1.0)).isEqualTo(1.0)
        assertThat(flooredAcceIsf(5.59)).isEqualTo(5.59)
    }

    @Test fun `forecast never uses a weaker ISF than the profile`() {
        assertThat(cappedPredSens(15.7 * mgdl, 4.7 * mgdl)).isEqualTo(4.7 * mgdl)
        assertThat(cappedPredSens(8.4 * mgdl, 4.7 * mgdl)).isEqualTo(4.7 * mgdl)
    }

    @Test fun `forecast keeps a stronger AutoISF ISF`() {
        assertThat(cappedPredSens(2.2 * mgdl, 4.7 * mgdl)).isEqualTo(2.2 * mgdl)
    }
}
