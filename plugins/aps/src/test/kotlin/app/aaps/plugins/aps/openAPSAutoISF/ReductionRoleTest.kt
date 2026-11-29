package app.aaps.plugins.aps.openAPSAutoISF

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class ReductionRoleTest {

    @Test
    fun permanent100IsPlain() {
        // 30 Nov Live 01:55: Steroid190 at 100%, permanent - the role saved at 20:35 must not be used
        assertThat(plainPermanent100(100, 0L, 0L)).isTrue()
    }

    @Test
    fun anyReductionIsNotPlain() {
        assertThat(plainPermanent100(50, 0L, 0L)).isFalse()
        assertThat(plainPermanent100(110, 0L, 120_000L)).isFalse()
        assertThat(plainPermanent100(100, 0L, 1_800_000L)).isFalse()
        assertThat(plainPermanent100(100, 3_600_000L, 0L)).isFalse()
    }
}
