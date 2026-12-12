package app.aaps.implementation.scenes

import app.aaps.core.data.model.Scene
import app.aaps.core.data.ue.Sources
import app.aaps.core.interfaces.bolus.BatchExecutor
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.ClientControlActionDispatcher
import app.aaps.core.interfaces.clientcontrol.FailureReason
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.scenes.ActiveSceneSync
import app.aaps.core.interfaces.scenes.SceneActions
import app.aaps.core.interfaces.scenes.SceneAutomationApi
import app.aaps.core.interfaces.scenes.SceneAutomationResult
import app.aaps.core.interfaces.scenes.SceneChange
import app.aaps.core.interfaces.scenes.ReadOnlySceneBlock
import app.aaps.core.interfaces.scenes.readOnlySceneBatch
import app.aaps.core.interfaces.scenes.readOnlySceneBlock
import app.aaps.core.ui.CoreUiStrings
import app.aaps.implementation.bolus.RoleBranch
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [SceneActions] implementation. Scene START is the two-step master-controlled flow (the master authors the
 * confirmation) routed through the shared [RoleBranch] (client = round-trip, master = local) — reusing the same
 * prepare/commit plumbing as bolus/batch. Scene STOP stays single-step via [ClientControlActionDispatcher.execute]
 * (already master-authoritative — no preview to review). [validateActivation] is a pure query, untouched.
 */
@ContributesBinding(AppScope::class)
@SingleIn(AppScope::class)
@Inject
class SceneActionsImpl(
    private val dispatcher: ClientControlActionDispatcher,
    private val roleBranch: RoleBranch,
    private val sceneApi: SceneAutomationApi,
    private val sceneExecutor: SceneExecutor,
    private val rh: TextResolver,
    private val activeSceneSync: ActiveSceneSync,
    private val batchExecutor: BatchExecutor
) : SceneActions {

    // Ids of scenes a read-only client prepared as a plain temp target / profile switch batch (see readOnlySceneBatch)
    private val batchIdsLock = Mutex()
    private val readOnlyBatchIds = mutableSetOf<Long>()

    override suspend fun validateActivation(scene: Scene): String? = sceneExecutor.validateActivation(scene)

    override suspend fun prepareStart(sceneId: String, durationMinutes: Int?): ActionProgress {
        val label = rh.gs(CoreUiStrings.clientcontrol_action_activate_scene, sceneApi.getScene(sceneId)?.name ?: "")
        // 2026-12-13, per explicit request: a read-only client runs a temp target / profile switch scene as those records
        if (roleBranch.readOnlyClient) {
            val scene = sceneApi.getScene(sceneId) ?: return ActionProgress.Rejected(FailureReason.NoAction)
            readOnlySceneBlock(scene, durationMinutes)?.let { return ActionProgress.Rejected(FailureReason.ReadOnlyClient, rh.gs(it.textId())) }
            val actions = readOnlySceneBatch(scene, durationMinutes) ?: return ActionProgress.Rejected(FailureReason.NoAction)
            val prepared = batchExecutor.prepare(actions, Sources.Scene, label)
            if (prepared is ActionProgress.Prepared) batchIdsLock.withLock { readOnlyBatchIds += prepared.id }
            return prepared
        }
        return roleBranch.prepare(
            label,
            ClientControlActionDispatcher.Command.ScenePrepare(sceneId, durationMinutes)
        ) { sceneApi.prepareScene(sceneId, durationMinutes) }
    }

    override suspend fun commitStart(id: Long): ActionProgress {
        if (batchIdsLock.withLock { readOnlyBatchIds.remove(id) }) return batchExecutor.commit(id, Sources.Scene, rh.gs(CoreUiStrings.scene))
        return roleBranch.commit(
            rh.gs(CoreUiStrings.scene),
            ClientControlActionDispatcher.Command.SceneCommit(id)
        ) { onError -> sceneApi.commitScene(id, onError) }
    }

    override suspend fun prepareChange(change: SceneChange): ActionProgress =
        roleBranch.prepare(
            rh.gs(CoreUiStrings.clientcontrol_action_change_scene, activeSceneSync.getActiveState()?.scene?.name.orEmpty()),
            ClientControlActionDispatcher.Command.SceneChangePrepare(change)
        ) { sceneApi.prepareSceneChange(change) }

    override suspend fun commitChange(id: Long): ActionProgress =
        roleBranch.commit(
            rh.gs(CoreUiStrings.scene),
            ClientControlActionDispatcher.Command.SceneChangeCommit(id)
        ) { onError -> sceneApi.commitSceneChange(id, onError) }

    override suspend fun stop(triggerChain: Boolean): ActionProgress =
        dispatcher.execute(
            ClientControlActionDispatcher.Command.SceneStop(triggerChain),
            rh.gs(CoreUiStrings.clientcontrol_action_deactivate_scene)
        ) { (if (triggerChain) sceneApi.stopActiveSceneAndChain() else sceneApi.stopActiveScene()).toProgress() }

    // Master-side mapping only (the client path's terminal comes from the master's ACK).
    private fun SceneAutomationResult.toProgress(): ActionProgress = when (this) {
        SceneAutomationResult.Success,
        is SceneAutomationResult.ChainCompleted -> ActionProgress.Applied

        SceneAutomationResult.SceneNotFound     -> ActionProgress.Rejected(FailureReason.SceneNotFound)
        SceneAutomationResult.SceneDisabled     -> ActionProgress.Rejected(FailureReason.SceneDisabled)
        is SceneAutomationResult.Failed         -> ActionProgress.Rejected(FailureReason.ExecutionFailed, message)
    }
}

/** The text shown for a [ReadOnlySceneBlock]. */
fun ReadOnlySceneBlock.textId() = when (this) {
    ReadOnlySceneBlock.NEEDS_MASTER   -> CoreUiStrings.scene_read_only_needs_master
    ReadOnlySceneBlock.NEEDS_DURATION -> CoreUiStrings.scene_read_only_needs_duration
}
