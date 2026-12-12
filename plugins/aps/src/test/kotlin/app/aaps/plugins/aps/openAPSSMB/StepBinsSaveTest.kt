package app.aaps.plugins.aps.openAPSSMB

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** 12 Dec 14:05-14:08: an install reset S60 from 1255 to 30. The step bins are now saved and put back (2026-12-12). */
class StepBinsSaveTest {

    @Test fun `saved bins read back the same`() {
        val bins = mapOf(1000L to 300, 1001L to 400, 1002L to 400)
        assertThat(decodeStepBins(encodeStepBins(bins), 1003L, 20)).isEqualTo(bins)
    }

    @Test fun `bins older than the kept window are dropped`() {
        assertThat(decodeStepBins("970:50,985:60,1000:70", 1003L, 20)).isEqualTo(mapOf(985L to 60, 1000L to 70))
    }

    @Test fun `future, negative and broken parts are dropped`() {
        assertThat(decodeStepBins("1010:5,1000:-1,x:3,1001", 1003L, 20)).isEmpty()
        assertThat(decodeStepBins("", 1003L, 20)).isEmpty()
    }
}
