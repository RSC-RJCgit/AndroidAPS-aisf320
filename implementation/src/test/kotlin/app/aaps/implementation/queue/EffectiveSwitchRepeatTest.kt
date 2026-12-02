package app.aaps.implementation.queue

import app.aaps.core.data.model.EPS
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.data.model.ICfg
import app.aaps.core.data.model.PS
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class EffectiveSwitchRepeatTest {

    private val now = 1_000_000_000L
    private val insulin = ICfg(insulinLabel = "Test", insulinEndTime = 5L * 3600 * 1000, peak = 75L * 60 * 1000)

    private fun requested(name: String = "Profile110", percentage: Int = 100, timeshift: Long = 0L, duration: Long = 0L) = PS(
        timestamp = now - 5_000L, basalBlocks = emptyList(), isfBlocks = emptyList(), icBlocks = emptyList(), targetBlocks = emptyList(),
        glucoseUnit = GlucoseUnit.MMOL, profileName = name, timeshift = timeshift, percentage = percentage, duration = duration, iCfg = insulin
    )

    private fun applied(at: Long, name: String = "Profile110", percentage: Int = 100, timeshift: Long = 0L, duration: Long = 0L) = EPS(
        timestamp = at, basalBlocks = emptyList(), isfBlocks = emptyList(), icBlocks = emptyList(), targetBlocks = emptyList(),
        glucoseUnit = GlucoseUnit.MMOL, originalProfileName = name, originalCustomizedName = name, originalTimeshift = timeshift,
        originalPercentage = percentage, originalDuration = duration, originalEnd = 0L, iCfg = insulin
    )

    @Test
    fun theSameSwitchAgainWithinAMinuteIsARepeat() {
        // 30 Nov Live 01:55: Profile110 applied at :07, the same again at :08
        assertThat(repeatsActiveEffectiveSwitch(applied(now - 1_000L), requested(), now)).isTrue()
        assertThat(repeatsActiveEffectiveSwitch(applied(now - EFFECTIVE_SWITCH_REPEAT_MS), requested(), now)).isTrue()
    }

    @Test
    fun aLaterOrDifferentSwitchIsWritten() {
        assertThat(repeatsActiveEffectiveSwitch(null, requested(), now)).isFalse()
        assertThat(repeatsActiveEffectiveSwitch(applied(now - EFFECTIVE_SWITCH_REPEAT_MS - 1L), requested(), now)).isFalse()
        assertThat(repeatsActiveEffectiveSwitch(applied(now - 1_000L, name = "Profile70"), requested(), now)).isFalse()
        assertThat(repeatsActiveEffectiveSwitch(applied(now - 1_000L, percentage = 50), requested(), now)).isFalse()
        assertThat(repeatsActiveEffectiveSwitch(applied(now - 1_000L, timeshift = 3_600_000L), requested(), now)).isFalse()
        // Profile70 for 30 min, then the same profile with no time limit: a new switch
        assertThat(repeatsActiveEffectiveSwitch(applied(now - 1_000L, duration = 1_800_000L), requested(), now)).isFalse()
        // An applied switch in the future (clock change) is not counted as a repeat
        assertThat(repeatsActiveEffectiveSwitch(applied(now + 1_000L), requested(), now)).isFalse()
    }
}
