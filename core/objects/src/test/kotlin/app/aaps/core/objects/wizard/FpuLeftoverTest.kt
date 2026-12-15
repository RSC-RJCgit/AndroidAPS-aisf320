package app.aaps.core.objects.wizard

import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** 2026-12-15: the protein/fat parts still waiting, which a newer entry with protein/fat takes on (see BolusWizard.FpuLeftover). */
class FpuLeftoverTest {

    private var saved = ""
    private val preferences: Preferences = mock<Preferences>().also { p ->
        whenever(p.get(StringNonKey.ApsAutoIsfPendingFollowUpDoses)).thenAnswer { saved }
        doAnswer { saved = it.arguments[1] as String }.whenever(p).put(eq(StringNonKey.ApsAutoIsfPendingFollowUpDoses), any<String>())
    }

    private fun part(token: Long, label: String, dose: Double, deliverAt: Long, kind: String = "fpu") =
        JSONObject().put("kind", kind).put("token", token).put("label", label).put("dose", dose).put("deliverAt", deliverAt).put("bolusTime", 100L)

    @Test
    fun findsOnlyTheWaitingFpuPartsOfThatSchedule() {
        // 15 Dec: fpu3 to fpu6 of the 15:40 meal (0.30 U each) were still waiting at 16:58
        PendingFollowUps.save(preferences, "7|fpu|fpu4", part(7, "fpu4 of 6", 0.30, 2000))
        PendingFollowUps.save(preferences, "7|fpu|fpu3", part(7, "fpu3 of 6", 0.30, 1000))
        PendingFollowUps.save(preferences, "7|fpu|fpu5", part(7, "fpu5 of 6", 0.30, 3000))
        PendingFollowUps.save(preferences, "7|fpu|fpu6", part(7, "fpu6 (last of 6)", 0.30, 4000))
        PendingFollowUps.save(preferences, "7|split", part(7, "", 0.8, 500, kind = "split"))
        PendingFollowUps.save(preferences, "6|fpu|fpu2", part(6, "fpu2 of 4", 0.5, 900))
        val parts = PendingFollowUps.waitingFpuParts(preferences, 7)
        assertThat(parts.map { it.optString("label") }).containsExactly("fpu3 of 6", "fpu4 of 6", "fpu5 of 6", "fpu6 (last of 6)").inOrder()
        assertThat(parts.sumOf { it.optDouble("dose") }).isWithin(0.001).of(1.20)

        PendingFollowUps.removeFpuParts(preferences, 7)
        assertThat(PendingFollowUps.waitingFpuParts(preferences, 7)).isEmpty()
        // The carb split and the other schedule stay
        val left = JSONObject(saved)
        assertThat(left.has("7|split")).isTrue()
        assertThat(left.has("6|fpu|fpu2")).isTrue()
    }
}
