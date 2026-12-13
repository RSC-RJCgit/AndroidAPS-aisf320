package app.aaps.implementation.bolus

import app.aaps.core.interfaces.bolus.BatchAction
import app.aaps.core.interfaces.bolus.MasterActionExecutor
import app.aaps.core.interfaces.clientcontrol.ActionProgress
import app.aaps.core.interfaces.clientcontrol.ClientControlActionDispatcher
import app.aaps.core.interfaces.clientcontrol.FailureReason
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.watchOnlyClient
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventShowDialog
import app.aaps.core.interfaces.sync.NsClient
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.CoreUiStrings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The shared role branch for the two-step relayed execution path — extracted from [BatchExecutorImpl] and
 * [WizardExecutorImpl], which were structurally identical twins. On a paired CLIENT the request is routed to the
 * master over the signed round-trip (gated on `masterReachable` per the offline-block decision); on a MASTER it
 * runs against the local executor. The only per-path difference is the client [ClientControlActionDispatcher.Command]
 * to dispatch and the master executor call to make — both supplied by the caller — so the gate, the round-trip,
 * and the `PrepareResult`/`ConfirmResult` → [ActionProgress] mapping live exactly once here.
 *
 * A client set to read-only ([BooleanKey.NsClientReadOnlyClient], for a master that takes no remote control, such as
 * 3.4) sends no command. A batch made only of a profile switch, a temp target or a note runs on the LOCAL executor:
 * the record is saved here and the normal Nightscout upload carries it to the master, as a 3.4 client does.
 *
 * Every other action (2026-10-22, per explicit request) is worked out here as an EXAMPLE, so its normal confirmation
 * shows: the bolus calculator, QuickWizard, insulin, carbs, scenes, pump commands. Its confirm gives nothing and shows
 * "example only" once. Commit allows only the ids prepared as Nightscout records, so an example can never be given from
 * this phone. Since 2026-12-13 (per explicit request) carbs are records too: a carbs-only batch is saved here, and
 * the carbs of an example entry are stored when it is confirmed, its insulin never. An action that cannot be worked out on a client is refused at once with [FailureReason.ReadOnlyClient].
 */
@SingleIn(AppScope::class)
@Inject
class RoleBranch(
    private val dispatcher: ClientControlActionDispatcher,
    private val nsClient: NsClient,
    private val config: Config,
    private val preferences: Preferences,
    private val rxBus: RxBus,
    private val rh: TextResolver,
    private val aapsLogger: AAPSLogger,
    private val masterActionExecutor: MasterActionExecutor
) {

    // A read-only client's prepares: the Nightscout records it may commit, and the examples it may not
    private val idsLock = Mutex()
    private val recordOnlyIds = mutableSetOf<Long>()
    private val exampleIds = mutableSetOf<Long>()

    val readOnlyClient: Boolean
        get() = config.AAPSCLIENT && preferences.get(BooleanKey.NsClientReadOnlyClient)

    /** "Watch only" (2026-12-02, per explicit request): only a note is saved, and only here; see [isLocalNoteOnly]. */
    private val watchOnly: Boolean
        get() = preferences.watchOnlyClient(config)

    /**
     * Run a PREPARE: client → [clientCommand] over the round-trip (offline → [FailureReason.NotReachable]);
     * master → [masterPrepare] locally, mapping its [MasterActionExecutor.PrepareResult] to [ActionProgress].
     * [label] shows in the round-trip modal.
     */
    suspend fun prepare(
        label: String,
        clientCommand: ClientControlActionDispatcher.Command,
        masterPrepare: suspend () -> MasterActionExecutor.PrepareResult
    ): ActionProgress {
        if (readOnlyClient) {
            val recordOnly = if (watchOnly) isLocalNoteOnly(clientCommand) else isNightscoutRecordOnly(clientCommand)
            return when (val r = masterPrepare()) {
                is MasterActionExecutor.PrepareResult.Preview -> {
                    idsLock.withLock { if (recordOnly) recordOnlyIds += r.bolusId else exampleIds += r.bolusId }
                    ActionProgress.Prepared(r.bolusId, r.lines, r.advisorApplies, r.advisorLines, r.wizardDetail)
                }
                // An example that cannot be worked out on a client. The reason is shown and logged (2026-10-22, per explicit
                // request): only the general read-only message hid why an iPhone QuickWizard stopped before its confirmation.
                is MasterActionExecutor.PrepareResult.Error   -> {
                    aapsLogger.warn(LTag.CORE, "Read-only client: $label could not be worked out: ${r.message}")
                    if (recordOnly) ActionProgress.Rejected(FailureReason.ExecutionFailed, r.message)
                    else ActionProgress.Rejected(FailureReason.ReadOnlyClient, r.message)
                }
                MasterActionExecutor.PrepareResult.NoAction   -> ActionProgress.Rejected(FailureReason.NoAction)
            }
        } else if (config.AAPSCLIENT) {
            if (!nsClient.masterReachable.value) return ActionProgress.Rejected(clientBlockReason())
            return dispatcher.run(clientCommand, label)
        }
        // Master, or a read-only client with a record-only batch: prepare locally — NO app-level modal (the caller renders the returned lines as the confirmation).
        return when (val r = masterPrepare()) {
            is MasterActionExecutor.PrepareResult.Preview -> ActionProgress.Prepared(r.bolusId, r.lines, r.advisorApplies, r.advisorLines, r.wizardDetail)
            is MasterActionExecutor.PrepareResult.Error   -> ActionProgress.Rejected(FailureReason.ExecutionFailed, r.message)
            MasterActionExecutor.PrepareResult.NoAction   -> ActionProgress.Rejected(FailureReason.NoAction)
        }
    }

    /**
     * Run a COMMIT: client → [clientCommand] over the round-trip (offline → [FailureReason.NotReachable]);
     * master → [masterConfirm] locally. The async delivery failure is alarmed centrally by the executor, so the
     * [MasterActionExecutor.Failure] captured here only carries a synchronous rejection (it doesn't double-report).
     *
     * A command dropped from the queue on purpose fills that same comment, so
     * [MasterActionExecutor.ConfirmResult.Cancelled] is checked FIRST - it is not a delivery failure and must not
     * reach the caller as one. The return value is checked rather than `failure.cancelled` because a drop does not
     * always produce a failure at all: a drain that reports `success = true` (the "pump not configured" path in
     * `CommandExecutor`) never calls `onError`, and reading only the callback would report [ActionProgress.Applied]
     * for a command that never left the queue.
     */
    suspend fun commit(
        label: String,
        clientCommand: ClientControlActionDispatcher.Command,
        masterConfirm: suspend ((MasterActionExecutor.Failure) -> Unit) -> MasterActionExecutor.ConfirmResult
    ): ActionProgress {
        // A read-only client commits locally only an id it prepared as a Nightscout record. Anything else was an example:
        // it is never given from this phone, and the message is shown here once for every kind of action.
        if (readOnlyClient) {
            val id = commandId(clientCommand)
            val allowed = idsLock.withLock {
                val record = id != null && recordOnlyIds.remove(id)
                if (id != null) exampleIds.remove(id)
                record
            }
            if (!allowed) {
                // 2026-12-13, per explicit request: the carbs of a wizard, QuickWizard or treatment entry are stored and go to
                // Nightscout, as on a 3.4 client. Its insulin is never given from this phone.
                // "Correct now, eat later" stores no carbs, as on the master.
                val advisor = (clientCommand as? ClientControlActionDispatcher.Command.BolusCommit)?.asAdvisor == true
                if (!watchOnly && !advisor && id != null && masterActionExecutor.confirmCarbsOnly(id) { aapsLogger.warn(LTag.CORE, "Read-only client: carbs of $label not stored: ${it.comment}") }) {
                    rxBus.send(EventShowDialog.Ok(title = label, message = rh.gs(CoreUiStrings.clientcontrol_read_only_carbs_sent)))
                    return ActionProgress.Applied
                }
                // The entry was prepared on this phone: drop it and end its SMB pause
                if (id != null) masterActionExecutor.discard(id)
                val message = if (watchOnly) CoreUiStrings.clientcontrol_watch_only_not_sent else CoreUiStrings.clientcontrol_read_only_example
                rxBus.send(EventShowDialog.Ok(title = label, message = rh.gs(message)))
                return ActionProgress.Rejected(FailureReason.ReadOnlyExample)
            }
        }
        if (config.AAPSCLIENT && !readOnlyClient) {
            if (!nsClient.masterReachable.value) return ActionProgress.Rejected(clientBlockReason())
            return dispatcher.run(clientCommand, label)
        }
        // Master, or a read-only client: deliver the parked dose/bundle locally.
        var failure: MasterActionExecutor.Failure? = null
        val result = masterConfirm { failure = it }
        val err = failure?.comment
        return when {
            result is MasterActionExecutor.ConfirmResult.NoPending -> ActionProgress.Rejected(FailureReason.NoPendingBolus)
            result is MasterActionExecutor.ConfirmResult.Cancelled -> ActionProgress.Rejected(FailureReason.Cancelled, err)
            err != null                                           -> ActionProgress.Rejected(FailureReason.ExecutionFailed, err)
            else                                                  -> ActionProgress.Applied
        }
    }

    /**
     * Drop a prepared entry the user cancelled: [masterDiscard] on a master. A client sends nothing - the master's
     * entry and its SMB pause run out by themselves. A read-only client prepared the entry on this phone, so it drops
     * its own entry and ends its own SMB pause (2026-11-12, per explicit request).
     */
    fun discard(masterDiscard: () -> Unit) {
        if (!config.AAPSCLIENT || readOnlyClient) masterDiscard()
    }

    /**
     * Why a client request is blocked, when [NsClient.masterReachable] is false. [NsClient.masterControlAllowed]
     * folds into masterReachable, so here it is the discriminator: the master is reachable but has remote control
     * turned OFF ([FailureReason.ControlDisabled]) vs. simply unreachable/unpaired ([FailureReason.NotReachable]).
     * The caller maps the reason to the correct user-facing message (offline vs. control disabled).
     */
    /**
     * True for a batch that a read-only client may save itself and send through Nightscout: a profile switch, a temp
     * target, therapy events (notes, sensor change, ...) and, since 2026-12-13 (per explicit request), carbs with no
     * insulin, as a 3.4 client sends them. No insulin, nothing for the pump.
     */
    private fun isNightscoutRecordOnly(command: ClientControlActionDispatcher.Command): Boolean =
        command is ClientControlActionDispatcher.Command.BatchPrepare &&
            command.actions.isNotEmpty() &&
            command.actions.all {
                it is BatchAction.ProfileSwitch || it is BatchAction.TempTarget ||
                    it is BatchAction.TherapyEvent || it is BatchAction.TherapyEventEdit ||
                    it is BatchAction.RemoveStartEvents ||
                    (it is BatchAction.Bolus && it.insulin == 0.0) ||
                    (it is BatchAction.Remove && it.kind in CLIENT_REMOVABLE)
            }

    /**
     * True for a batch a "Watch only" client may save itself: notes and other therapy events, their edits and removal. It
     * stays on this device, because a Watch only client uploads nothing. A profile switch or temp target is an example only.
     */
    private fun isLocalNoteOnly(command: ClientControlActionDispatcher.Command): Boolean =
        command is ClientControlActionDispatcher.Command.BatchPrepare &&
            command.actions.isNotEmpty() &&
            command.actions.all {
                it is BatchAction.TherapyEvent || it is BatchAction.TherapyEventEdit ||
                    (it is BatchAction.Remove && it.kind == BatchAction.Remove.Kind.THERAPY_EVENT)
            }

    companion object {

        /**
         * What a read-only ("v3 style only") client deletes itself, like a 3.4 client (2026-10-23, per explicit request): its
         * own kinds of record (notes, temp targets, profile switches) and BG and calibrations. The delete is saved here and
         * goes to Nightscout. Insulin, carbs, temp basals, extended boluses and running modes stay the master's: a delete
         * the master does not take would leave Nightscout without a dose the loop still counts, so other followers would
         * show too little IOB or COB.
         */
        val CLIENT_REMOVABLE = setOf(
            BatchAction.Remove.Kind.THERAPY_EVENT,
            BatchAction.Remove.Kind.TEMPORARY_TARGET,
            BatchAction.Remove.Kind.PROFILE_SWITCH,
            BatchAction.Remove.Kind.GLUCOSE_VALUE,
            BatchAction.Remove.Kind.CALIBRATION
        )
    }

    /** The prepared id a commit refers to. Null for a command that carries none. */
    private fun commandId(command: ClientControlActionDispatcher.Command): Long? = when (command) {
        is ClientControlActionDispatcher.Command.BolusCommit -> command.bolusId
        is ClientControlActionDispatcher.Command.SceneCommit -> command.bolusId
        else                                                 -> null
    }

    private fun clientBlockReason(): FailureReason =
        if (!nsClient.masterControlAllowed.value) FailureReason.ControlDisabled else FailureReason.NotReachable
}
