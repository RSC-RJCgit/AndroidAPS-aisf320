package app.aaps.core.interfaces.scenes

import app.aaps.core.data.model.RM
import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneAction
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.bolus.BatchAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReadOnlySceneTest {

    private val tt = SceneAction.TempTarget(TT.Reason.ACTIVITY, 140.0)
    private val ps = SceneAction.ProfileSwitch("Profile90", 80, 0)

    @Test fun temptargetAndProfileSwitchRunAsRecords() {
        val scene = Scene(id = "s", name = "Walk", defaultDurationMinutes = 60, actions = listOf(tt, ps))
        assertNull(readOnlySceneBlock(scene, null))
        assertEquals(
            listOf(BatchAction.TempTarget(TT.Reason.ACTIVITY.text, 140.0, 140.0, 45, 0), BatchAction.ProfileSwitch(80, 0, 45, "Profile90")),
            readOnlySceneBatch(scene, 45)
        )
    }

    @Test fun emptyProfileNameMeansTheRunningProfile() {
        val scene = Scene(id = "s", name = "Walk", actions = listOf(SceneAction.ProfileSwitch("", 70)))
        assertEquals(listOf(BatchAction.ProfileSwitch(70, 0, 60, null)), readOnlySceneBatch(scene, null))
    }

    @Test fun otherActionsNeedTheMaster() {
        val scene = Scene(id = "s", name = "Sport", actions = listOf(tt, SceneAction.SmbToggle(false)))
        assertEquals(ReadOnlySceneBlock.NEEDS_MASTER, readOnlySceneBlock(scene, null))
        assertNull(readOnlySceneBatch(scene, null))
        assertEquals(ReadOnlySceneBlock.NEEDS_MASTER, readOnlySceneBlock(Scene(id = "e", name = "Empty"), null))
        assertEquals(ReadOnlySceneBlock.NEEDS_MASTER, readOnlySceneBlock(Scene(id = "l", name = "L", actions = listOf(SceneAction.LoopModeChange(RM.Mode.CLOSED_LOOP))), null))
    }

    @Test fun noEndTimeIsBlocked() {
        val scene = Scene(id = "s", name = "Walk", defaultDurationMinutes = 0, actions = listOf(tt))
        assertEquals(ReadOnlySceneBlock.NEEDS_DURATION, readOnlySceneBlock(scene, null))
        assertNull(readOnlySceneBlock(scene, 30))
    }
}
