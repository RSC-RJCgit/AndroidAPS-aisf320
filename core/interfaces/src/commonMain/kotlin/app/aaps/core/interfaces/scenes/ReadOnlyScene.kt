package app.aaps.core.interfaces.scenes

import app.aaps.core.data.model.Scene
import app.aaps.core.data.model.SceneAction
import app.aaps.core.data.model.TT
import app.aaps.core.interfaces.bolus.BatchAction

/** Why a read-only client cannot run a scene by itself (see [readOnlySceneBatch]). */
enum class ReadOnlySceneBlock {

    /** The scene has an action only the master can do (SMB, running mode, careportal event, AutoISF settings). */
    NEEDS_MASTER,

    /** The scene has no end time: a temp target sent as a Nightscout record needs a duration. */
    NEEDS_DURATION,
}

/**
 * 2026-12-13, per explicit request: a read-only client (v3 only) can run a scene whose actions are only temp targets
 * and profile switches. They are sent as the same Nightscout records the client's temp target and profile screens
 * send. The master then sees a plain temp target and profile switch, not a scene; both end at their own duration.
 * Returns the block reason, or null when the scene can run this way.
 */
fun readOnlySceneBlock(scene: Scene, durationMinutes: Int?): ReadOnlySceneBlock? {
    val actions = scene.actions
    if (actions.isEmpty() || actions.any { it !is SceneAction.TempTarget && it !is SceneAction.ProfileSwitch }) return ReadOnlySceneBlock.NEEDS_MASTER
    if ((durationMinutes ?: scene.defaultDurationMinutes) <= 0) return ReadOnlySceneBlock.NEEDS_DURATION
    return null
}

/** The scene's actions as a batch for a read-only client, or null when [readOnlySceneBlock] blocks it. */
fun readOnlySceneBatch(scene: Scene, durationMinutes: Int?): List<BatchAction>? {
    if (readOnlySceneBlock(scene, durationMinutes) != null) return null
    val minutes = durationMinutes ?: scene.defaultDurationMinutes
    return scene.actions.mapNotNull { action ->
        when (action) {
            is SceneAction.TempTarget    -> BatchAction.TempTarget(TT.Reason.CUSTOM.text, action.targetMgdl, action.targetMgdl, minutes, 0)
            // An empty name means the profile that runs now, as in the master's scene
            is SceneAction.ProfileSwitch -> BatchAction.ProfileSwitch(action.percentage, action.timeShiftHours, minutes, action.profileName.ifEmpty { null })
            else                         -> null
        }
    }
}
