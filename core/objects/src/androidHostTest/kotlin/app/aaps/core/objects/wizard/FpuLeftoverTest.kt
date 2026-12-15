package app.aaps.core.objects.wizard

import app.aaps.core.keys.StringNonKey
import app.aaps.core.keys.interfaces.Preferences
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** 2026-12-15: the protein/fat doses still waiting, which a newer series takes on (see BolusWizard.scheduleWarsawDoses). */
class FpuLeftoverTest {

    private var saved = ""
    private val preferences: Preferences = mock<Preferences>().also { p ->
        whenever(p.get(StringNonKey.WizardPendingFollowUps)).thenAnswer { saved }
        doAnswer { saved = it.arguments[1] as String }.whenever(p).put(eq(StringNonKey.WizardPendingFollowUps), any<String>())
    }

    private fun part(token: Long, label: String, planned: Double, dueAt: Long, kind: String = "fpu"): JsonObject = buildJsonObject {
        put("kind", kind); put("token", token); put("label", label); put("planned", planned); put("dueAt", dueAt); put("bolusTime", 100L)
    }

    @Test
    fun findsOnlyTheWaitingDosesOfThatSeries() = runTest {
        // 3426 Live 15 Dec: fpu3 to fpu6 of the 15:40 meal (0.30 U each) were still waiting at 16:58
        PendingFollowUps.save(preferences, "7|fpu|2", part(7, "fpu4 of 6", 0.30, 2000))
        PendingFollowUps.save(preferences, "7|fpu|1", part(7, "fpu3 of 6", 0.30, 1000))
        PendingFollowUps.save(preferences, "7|fpu|3", part(7, "fpu5 of 6", 0.30, 3000))
        PendingFollowUps.save(preferences, "7|fpu|4", part(7, "fpu6 of 6", 0.30, 4000))
        PendingFollowUps.save(preferences, "3|split|5", part(3, "", 0.8, 500, kind = "split"))
        PendingFollowUps.save(preferences, "6|fpu|6", part(6, "fpu2 of 4", 0.5, 900))
        val parts = PendingFollowUps.waitingFpuParts(preferences, 7)
        assertThat(parts.map { it["label"]!!.jsonPrimitive.content }).containsExactly("fpu3 of 6", "fpu4 of 6", "fpu5 of 6", "fpu6 of 6").inOrder()
        assertThat(parts.sumOf { it["planned"]!!.jsonPrimitive.content.toDouble() }).isWithin(0.001).of(1.20)

        PendingFollowUps.removeFpuParts(preferences, 7)
        assertThat(PendingFollowUps.waitingFpuParts(preferences, 7)).isEmpty()
        // The carb split and the other series stay
        val left = Json.parseToJsonElement(saved).jsonObject
        assertThat(left.keys).containsExactly("3|split|5", "6|fpu|6")
    }
}
