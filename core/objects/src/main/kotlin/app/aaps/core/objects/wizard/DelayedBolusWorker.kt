package app.aaps.core.objects.wizard

import app.aaps.core.interfaces.queue.AutomaticBolusGate
import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.aaps.core.data.model.BCR
import app.aaps.core.data.model.TE
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.aps.GlucoseStatus
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.iob.GlucoseStatusProvider
import app.aaps.core.interfaces.iob.IobCobCalculator
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.queue.Callback
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.LongKey
import app.aaps.core.keys.LongNonKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.profile.ProfileSealed
import app.aaps.core.objects.workflow.LoggingWorker
import app.aaps.core.utils.MidnightUtils
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.TimeUnit
import app.aaps.core.objects.utils.StepCountSource
import javax.inject.Inject
import kotlin.math.max

/**
 * Delayed bolus (50%-profile wizard mechanism — NOT the equal-parts split bolus):
 * after a wizard bolus on the 50% profile, re-checks BG every 5 min from 5 through 80
 * minutes and delivers the remaining gap once glucose criteria confirm a rise.
 * Still moving now (S30>=200, S5 OR watch only): keep DELAYED_MOVING_PERCENT (80) of the
 * remaining gap. Seated: deliver the full remaining gap toward standing wiz%.
 * No elapsed-time 90/50 haircut.
 * Formerly named SplitBolusWorker; renamed to keep the two mechanisms unmistakable.
 *
 * Remainder is the wizard top-up that was promised, then scaled by leftover carbs:
 *   delayed = max(0, (fullRequired − originalDose) × cobFraction × seated/moving)
 * cobFraction = current COB ÷ the ORIGINAL carbs entered (from BolusWizard), clamped to [0,1].
 * 1.0 = nothing absorbed yet; 0.0 = fully absorbed (no further carb-side dose).
 *
 * 2026-09-15: do NOT subtract IOB growth since the original bolus. The 2026-08-26 iobDelta
 * term (current total IOB − IOB at the wizard) treated 30 min of SMBs/TBR as already covering
 * the delayed remainder. Real 14 Sep Db30: remainder collapsed to 0.1U while BGL 6.1, COB 8.5,
 * live Req 1.62, IOB had grown ~1.3U. That is the loop doing its job, not the delayed top-up
 * being finished. Last-5-min IOBd5 would still have crushed it. originalIob is still passed
 * through from the wizard for in-flight WorkManager jobs and is ignored in the dose math.
 *
 * 2026-09-15 (same day, follow-up): with no IOB term at all, a still-high cobFraction alone
 * could in principle hand back the full remainder even after the loop's own current view of
 * things has moved on from the ~80-min-old wizard-time fullRequired estimate. Capped rawDose
 * against liveInsulinReq (RT.insulinReq, mirrored every cycle by OpenAPSAutoISFPlugin into
 * LongKey.ApsAutoIsfLastCycleInsulinReqMilliU since this class can't see that plugin's own
 * private field) -- the loop's CURRENT assessment of how much more insulin is actually still
 * needed. This is the same 1.62U figure from the Db30 case above: a cap at that level would not
 * have crushed it (1.62 comfortably exceeds any correctly-scaled remainder), unlike the discarded
 * iobDelta/IOBd5 approaches. Only applied when the loop has run within the last 10 min
 * (APS.lastAPSRun); a stalled loop must not silently zero-cap every delayed dose.
 */
class DelayedBolusWorker(
    context: Context,
    params: WorkerParameters
) : LoggingWorker(context, params, Dispatchers.Default) {

    @Inject lateinit var stepCountSource: StepCountSource
    @Inject lateinit var glucoseStatusProvider: GlucoseStatusProvider
    @Inject lateinit var activePlugin: ActivePlugin
    @Inject lateinit var commandQueue: CommandQueue
    @Inject lateinit var dateUtil: DateUtil
    @Inject lateinit var uel: UserEntryLogger
    @Inject lateinit var rh: ResourceHelper
    @Inject lateinit var uiInteraction: UiInteraction
    @Inject lateinit var persistenceLayer: PersistenceLayer
    @Inject lateinit var profileFunction: ProfileFunction
    @Inject lateinit var preferences: Preferences
    @Inject lateinit var iobCobCalculator: IobCobCalculator

    // Release the SMB block set at scheduling time (terminal outcomes only)
    private fun unblockSmb(why: String) {
        preferences.put(LongKey.DelayedBolusBlockSmbUntil, 0L)
        aapsLogger.info(LTag.CORE, "Delayed bolus: SMBs unblocked ($why)")
    }

    // Careportal marker for each delayed-bolus check: Db5/Db10/Db15... (attempt × POLL_MINUTES, elapsed minutes)
    private fun addCheckNote(text: String) {
        persistenceLayer.insertPumpTherapyEventIfNewByTimestamp(
            therapyEvent = TE(
                timestamp = dateUtil.now(),
                type = TE.Type.NOTE,
                glucoseUnit = profileFunction.getUnits()
            ).also {
                it.note = text
                it.duration = T.mins(5).msecs()
            },
            action = Action.CAREPORTAL,
            source = Sources.WizardDialog,
            note = "Delayed bolus check",
            listValues = listOf()
        ).blockingGet()
    }

    // A delivered delayed dose is a new calculation made well after the original Wizard result.
    // Persist it as a real BolusCalculatorResult so Treatments shows a separate "Calc" row whose
    // details explain the remainder × COB scale and explicitly close the one-shot delayed sequence.
    // Shared trailer for both addDeliveredCalcTreatment and the "covered" note below: live InsReq (see
    // class doc comment) plus whatever BolusWizard's own carb-split and Warsaw-FPU series still have
    // outstanding, from LongKey.ApsAutoIsfPending{Split,Warsaw}RemainingMilliU. Shown unconditionally
    // (not just when InsReq actually caps the dose) -- these are ALL separate insulin sources DelayedBolusWorker's
    // own calc has no other visibility into, so surfacing them at every check, not only when one of them
    // happens to bind, is the point. Added 2026-09-16.
    private fun pendingSourcesLine(liveInsulinReqCap: Double?, pendingSplit: Double, pendingWarsaw: Double): String =
        "InsReq ${liveInsulinReqCap?.let { Round.roundTo(it, 0.01) } ?: "n/a"}U; " +
            "other pending: split ${Round.roundTo(pendingSplit, 0.01)}U, Warsaw ${Round.roundTo(pendingWarsaw, 0.01)}U"

    private fun addDeliveredCalcTreatment(
        gs: GlucoseStatus,
        delayedDose: Double,
        currentCob: Double,
        originalCarbs: Double,
        cobFraction: Double,
        rawDose: Double,
        liveInsulinReqCap: Double?,
        cappedRawDose: Double,
        pendingSplit: Double,
        pendingWarsaw: Double,
        multiplier: Double,
        dbLabel: String,
        insReqLimited: Boolean,
        residualAfter: Double,
        heldBack: String,
        neededText: String
    ) {
        val profile = profileFunction.getProfile()
        val multiplierPct = (multiplier * 100).toInt()
        val capNote = if (liveInsulinReqCap != null && cappedRawDose < rawDose)
            " (capped half-way to InsReq -> ${Round.roundTo(cappedRawDose, 0.01)}U)"
        else ""
        // insReqLimited (2026-09-30, per explicit request): InsReq is a this-cycle delivery-rate ceiling, not a
        // re-assessment of how much is really still owed -- unlike cobFraction/multiplier, which DO legitimately
        // shrink the true remaining need over time, InsReq capping a check must not discard the undelivered
        // portion. When InsReq was the binding constraint this check, the sequence continues (residualAfter carried
        // to the next attempt via deliveredSoFar) instead of declaring completion.
        val trailer = if (insReqLimited) "Still ${Round.roundTo(residualAfter, 0.01)}U pending (InsReq-limited or still moving this check) -- continuing"
            else "Delayed sequence complete; no residual pending"
        val note = "$dbLabel delayed bolus (held back by $heldBack): ${Round.roundTo(delayedDose, 0.01)}U delivered\n" +
            "Gate BG ${Round.roundTo(gs.glucose / 18.0182, 0.01)}, D ${Round.roundTo(gs.delta / 18.0182, 0.01)}, " +
            "SD ${Round.roundTo(gs.shortAvgDelta / 18.0182, 0.01)}, LD ${Round.roundTo(gs.longAvgDelta / 18.0182, 0.01)} mmol/L\n" +
            "$neededText\n" +
            "COB ${Round.roundTo(currentCob, 0.1)}/${Round.roundTo(originalCarbs, 0.1)}g " +
            "(x${Round.roundTo(cobFraction, 0.01)}) -> ${Round.roundTo(rawDose, 0.01)}U$capNote; " +
            "${if (multiplier < 1.0) "still moving" else "seated"} $multiplierPct%\n" +
            "${pendingSourcesLine(liveInsulinReqCap, pendingSplit, pendingWarsaw)}\n" +
            trailer
        persistenceLayer.insertOrUpdateBolusCalculatorResult(
            BCR(
                timestamp = dateUtil.now(),
                targetBGLow = profile?.getTargetLowMgdl() ?: 0.0,
                targetBGHigh = profile?.getTargetHighMgdl() ?: 0.0,
                isf = profile?.getIsfMgdl("DelayedBolusWorker") ?: 0.0,
                ic = profile?.getIc() ?: 0.0,
                bolusIOB = 0.0,
                wasBolusIOBUsed = false,
                basalIOB = 0.0,
                wasBasalIOBUsed = false,
                glucoseValue = gs.glucose,
                wasGlucoseUsed = true,
                glucoseDifference = gs.delta,
                glucoseInsulin = 0.0,
                glucoseTrend = 0.0,
                wasTrendUsed = false,
                trendInsulin = 0.0,
                cob = currentCob,
                wasCOBUsed = originalCarbs > 0.0,
                cobInsulin = 0.0,
                carbs = originalCarbs,
                wereCarbsUsed = originalCarbs > 0.0,
                carbsInsulin = 0.0,
                otherCorrection = delayedDose,
                wasSuperbolusUsed = false,
                superbolusInsulin = 0.0,
                wasTempTargetUsed = false,
                totalInsulin = delayedDose,
                percentageCorrection = multiplierPct,
                profileName = profileFunction.getProfileName(),
                note = note
            )
        ).blockingGet()
    }

    // Covered-case counterpart to addDeliveredCalcTreatment above: a real BCR "Calc" row (0U) so the
    // same breakdown -- including InsReq and the other-mechanism pending amounts -- is visible in
    // Treatments even when nothing was delivered, not just a short 5-char careportal code. Added
    // 2026-09-16, matching the user's explicit ask to show this at every trigger OR cancellation.
    private fun addCoveredCalcTreatment(
        gs: GlucoseStatus,
        currentCob: Double,
        originalCarbs: Double,
        cobFraction: Double,
        rawDose: Double,
        liveInsulinReqCap: Double?,
        pendingSplit: Double,
        pendingWarsaw: Double,
        dbLabel: String,
        heldBack: String,
        neededText: String
    ) {
        val profile = profileFunction.getProfile()
        val note = "$dbLabel delayed bolus (held back by $heldBack): covered, nothing delivered\n" +
            "Gate BG ${Round.roundTo(gs.glucose / 18.0182, 0.01)}, D ${Round.roundTo(gs.delta / 18.0182, 0.01)}, " +
            "SD ${Round.roundTo(gs.shortAvgDelta / 18.0182, 0.01)}, LD ${Round.roundTo(gs.longAvgDelta / 18.0182, 0.01)} mmol/L\n" +
            "$neededText\n" +
            "COB ${Round.roundTo(currentCob, 0.1)}/${Round.roundTo(originalCarbs, 0.1)}g " +
            "(x${Round.roundTo(cobFraction, 0.01)}) -> ${Round.roundTo(rawDose, 0.01)}U -> 0.00U after rounding/cap\n" +
            pendingSourcesLine(liveInsulinReqCap, pendingSplit, pendingWarsaw)
        persistenceLayer.insertOrUpdateBolusCalculatorResult(
            BCR(
                timestamp = dateUtil.now(),
                targetBGLow = profile?.getTargetLowMgdl() ?: 0.0,
                targetBGHigh = profile?.getTargetHighMgdl() ?: 0.0,
                isf = profile?.getIsfMgdl("DelayedBolusWorker") ?: 0.0,
                ic = profile?.getIc() ?: 0.0,
                bolusIOB = 0.0,
                wasBolusIOBUsed = false,
                basalIOB = 0.0,
                wasBasalIOBUsed = false,
                glucoseValue = gs.glucose,
                wasGlucoseUsed = true,
                glucoseDifference = gs.delta,
                glucoseInsulin = 0.0,
                glucoseTrend = 0.0,
                wasTrendUsed = false,
                trendInsulin = 0.0,
                cob = currentCob,
                wasCOBUsed = originalCarbs > 0.0,
                cobInsulin = 0.0,
                carbs = originalCarbs,
                wereCarbsUsed = originalCarbs > 0.0,
                carbsInsulin = 0.0,
                otherCorrection = 0.0,
                wasSuperbolusUsed = false,
                superbolusInsulin = 0.0,
                wasTempTargetUsed = false,
                totalInsulin = 0.0,
                percentageCorrection = 0,
                profileName = profileFunction.getProfileName(),
                note = note
            )
        ).blockingGet()
    }

    /** [profileIcResizeFactor] against the running profile's IC at 100% at the bolus's time of day, with its note (2026-11-28). */
    private fun icResize(sizingProfile: String, sizingIc: Double, upOnly: Boolean, bolusTime: Long): Pair<Double, String> {
        val profile = profileFunction.getProfile() ?: return 1.0 to ""
        val pct = if (profile is ProfileSealed.EPS) profile.value.originalPercentage else profile.percentage
        val runningIc = profile.getIcTimeFromMidnight(MidnightUtils.secondsFromMidnight(bolusTime)) * pct / 100.0
        val running = profileFunction.getOriginalProfileName()
        val factor = profileIcResizeFactor(sizingProfile, sizingIc, running, runningIc, upOnly)
        if (factor != 1.0) aapsLogger.info(LTag.CORE, "Delayed bolus resize x$factor: sized at IC $sizingIc on $sizingProfile, running $running IC $runningIc")
        return factor to profileIcResizeNote(factor, sizingProfile, running)
    }

    companion object {
        const val WORK_NAME = "DelayedBolusWork"
        const val KEY_ORIGINAL_DOSE = "originalDose"
        const val KEY_FULL_REQUIRED = "fullRequired"
        const val KEY_ATTEMPT = "attempt"
        const val KEY_NO_BG_MINUTES = "noBgMinutes"
        const val KEY_ORIGINAL_TIME = "originalTime"
        const val KEY_ORIGINAL_CARBS = "originalCarbs"
        const val KEY_ORIGINAL_IOB = "originalIob"
        // Added 2026-09-30: cumulative amount actually delivered via THIS delayed sequence so far (across
        // InsReq-limited re-checks). Subtracted from fullRequired-originalDose to get the true raw remainder --
        // never decremented by an InsReq-denied portion, only by what was physically delivered.
        const val KEY_DELIVERED_SO_FAR = "deliveredSoFar"
        // Added 2026-10-23, per explicit request: why the wizard held a part back (its trigger label), and the part of
        // the meal over MaxBolus, which the carb split gives. Both only change the notes and the split subtraction.
        const val KEY_HELD_BACK_BY = "heldBackBy"
        const val KEY_OVER_MAX_BOLUS = "overMaxBolus"
        // Added 2026-11-28, per explicit request: the IC (at 100%) and profile the held-back part was sized at, and whether a
        // weaker profile may shrink it (see ProfileIcResize). A check queued before this has none, so it is not resized.
        const val KEY_SIZING_IC = "sizingIc"
        const val KEY_SIZING_PROFILE = "sizingProfile"
        const val KEY_SIZING_UP_ONLY = "sizingUpOnly"
        const val POLL_MINUTES = 5

        /** Plain words for the wizard's trigger label (2026-10-23, per explicit request). */
        fun heldBackText(trigger: String): String = when (trigger) {
            "profile=50%"       -> "the 50% profile"
            "recent50Triggered" -> "the recent low BG rule"
            "walkingSoon"       -> "walking soon"
            "dropTrendCaution"  -> "the falling BG caution"
            else                -> "the wizard"
        }

        /**
         * The "how much is still owed" lines of a delayed bolus note (2026-10-23, per explicit request): the amount held back,
         * what the carb split gave or still holds of the part over MaxBolus (left out here), or that the split did not give it
         * (included here), earlier delayed doses, and what is left.
         */
        fun neededText(
            heldBack: String, fullRequired: Double, originalDose: Double, overMaxBolus: Double,
            splitHandled: Double, pendingSplit: Double, deliveredSoFar: Double, remainder: Double
        ): String {
            fun r(v: Double) = Round.roundTo(v, 0.01)
            val lines = mutableListOf("Needed without $heldBack ${r(fullRequired)}U - given ${r(originalDose)}U = ${r(max(0.0, fullRequired - originalDose))}U")
            val splitShare = splitHandled + pendingSplit
            if (overMaxBolus >= 0.01 || splitShare >= 0.01) {
                lines += when {
                    splitHandled >= 0.01 && pendingSplit >= 0.01 ->
                        "Less ${r(splitShare)}U over MaxBolus: the carb split covered ${r(splitHandled)}U and still holds ${r(pendingSplit)}U"
                    splitHandled >= 0.01 -> "Less ${r(splitHandled)}U over MaxBolus: the carb split covered it, so it is left out here"
                    pendingSplit >= 0.01 -> "Less ${r(pendingSplit)}U over MaxBolus: the carb split still holds it, so it is left out here"
                    else                 -> "This includes ${r(overMaxBolus)}U over MaxBolus: the carb split did not give it (cancelled or not used), so it is given here"
                }
            }
            if (deliveredSoFar >= 0.01) lines += "Less ${r(deliveredSoFar)}U from earlier delayed checks"
            if (lines.size > 1) lines += "Left to give ${r(remainder)}U"
            return lines.joinToString("\n")
        }
        const val MAX_ATTEMPTS = 16

        // 2026-12-24, per explicit request: the longest a hold may keep waiting when there is no BGL at all, or the newest
        // reading is stale. A missing or dead sensor says nothing about whether the held units should be given, so those
        // waits do not spend one of the MAX_ATTEMPTS ordinary checks; this caps them instead.
        const val NO_BG_MAX_WAIT_MINUTES = 120

        // Gate (changed 2026-09-19 at explicit request, after a real 16:37 check held a 5.3 mmol rising
        // BG for 10 more minutes because LD sat exactly on the old 0.05 limit): BG > 5.0, D > 0.10,
        // SD > 0.10, LD > 0 (all mmol). The old "SD >= 0.15 unless BG > 5.5" bypass is gone.
        private val DELAYED_BGL_MGDL   = 5.0  * 18.0182
        private val DELAYED_DELTA_MGDL = 0.1  * 18.0182
        private val DELAYED_SD_MGDL    = 0.1  * 18.0182
        private val DELAYED_LD_MGDL    = 0.0
        private val DELAYED_BGL_AGE_MS = T.mins(5).msecs()

        // Delayed dose while still moving: 80% of the remaining gap (was the shared 70% MOVING_PERCENT,
        // which still governs the wizard's immediate walking-soon cut; separated 2026-09-19 at explicit request).
        const val DELAYED_MOVING_PERCENT = 80.0

        // Flat 5-minute poll (was 10 min until 2026-09-19): each call (first attempt or retry) waits 5 min from
        // whenever it's made, for up to 16 attempts total (5 through 80 min), then gives up. The 85-min SMB block
        // in BolusWizard still covers the full window. originalTime is just carried along for logging
        // (total elapsed time since the original bolus), it doesn't affect the delay.
        // originalCarbs (added 2026-08-26): wizard carb input, carried through every retry so cobFraction
        // always compares against the true original amount. originalIob is still accepted for in-flight
        // WorkManager jobs and ignored in the dose math (2026-09-15).
        fun enqueue(
            context: Context,
            originalDose: Double,
            fullRequired: Double,
            attempt: Int,
            originalTime: Long = System.currentTimeMillis(),
            originalCarbs: Double = 0.0,
            originalIob: Double = 0.0,
            deliveredSoFar: Double = 0.0,
            heldBackBy: String = "",
            overMaxBolus: Double = 0.0,
            sizingIc: Double = 0.0,
            sizingProfile: String = "",
            sizingUpOnly: Boolean = false,
            noBgMinutes: Int = 0
        ) {
            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    OneTimeWorkRequest.Builder(DelayedBolusWorker::class.java)
                        .setInitialDelay(POLL_MINUTES.toLong(), TimeUnit.MINUTES)
                        .setInputData(workDataOf(
                            KEY_ORIGINAL_DOSE to originalDose,
                            KEY_FULL_REQUIRED to fullRequired,
                            KEY_ATTEMPT to attempt,
                            KEY_ORIGINAL_TIME to originalTime,
                            KEY_ORIGINAL_CARBS to originalCarbs,
                            KEY_ORIGINAL_IOB to originalIob,
                            KEY_DELIVERED_SO_FAR to deliveredSoFar,
                            KEY_HELD_BACK_BY to heldBackBy,
                            KEY_OVER_MAX_BOLUS to overMaxBolus,
                            KEY_SIZING_IC to sizingIc,
                            KEY_SIZING_PROFILE to sizingProfile,
                            KEY_SIZING_UP_ONLY to sizingUpOnly,
                            KEY_NO_BG_MINUTES to noBgMinutes
                        ))
                        .build()
                )
        }
    }

    override suspend fun doWorkAndLog(): Result {
        val originalDose = inputData.getDouble(KEY_ORIGINAL_DOSE, 0.0)
        val fullRequired = inputData.getDouble(KEY_FULL_REQUIRED, 0.0)
        val attempt = inputData.getInt(KEY_ATTEMPT, 1)
        val noBgMinutes = inputData.getInt(KEY_NO_BG_MINUTES, 0)
        val originalTime = inputData.getLong(KEY_ORIGINAL_TIME, dateUtil.now())
        val originalCarbs = inputData.getDouble(KEY_ORIGINAL_CARBS, 0.0)
        val originalIob = inputData.getDouble(KEY_ORIGINAL_IOB, 0.0)
        val deliveredSoFar = inputData.getDouble(KEY_DELIVERED_SO_FAR, 0.0)
        val heldBackBy = inputData.getString(KEY_HELD_BACK_BY) ?: ""
        val overMaxBolus = inputData.getDouble(KEY_OVER_MAX_BOLUS, 0.0)
        val sizingIc = inputData.getDouble(KEY_SIZING_IC, 0.0)
        val sizingProfile = inputData.getString(KEY_SIZING_PROFILE) ?: ""
        val sizingUpOnly = inputData.getBoolean(KEY_SIZING_UP_ONLY, false)
        val heldBack = heldBackText(heldBackBy)
        // 2026-10-23, per explicit request: an end or cancel note says what is not given and why it was held back. The
        // carb split's part (given, dropped or still pending) is not counted, it is the split's own.
        val splitNow = (preferences.get(LongKey.ApsAutoIsfSplitHandledMilliU) + preferences.get(LongKey.ApsAutoIsfPendingSplitRemainingMilliU)) / 1000.0
        val notGiven = "${Round.roundTo((fullRequired - originalDose - deliveredSoFar - splitNow).coerceAtLeast(0.0), 0.01)}U held back by $heldBack is not given"

        if (BolusProgressData.followUpBolusCancelled) {
            aapsLogger.info(LTag.CORE, "Delayed bolus attempt $attempt: cancelled by user")
            addCheckNote("Db${attempt * POLL_MINUTES} cancelled: the bolus was stopped; $notGiven")
            unblockSmb("cancelled")
            return Result.success()
        }

        val gate = AutomaticBolusGate.shared
        val cycle = gate.snapshot()
        val gs = glucoseStatusProvider.glucoseStatusData
        val now = dateUtil.now()
        val bglFresh = gs != null && (now - gs.date) <= DELAYED_BGL_AGE_MS
        val criteriaOk = gs != null &&
            gs.glucose > DELAYED_BGL_MGDL &&
            gs.delta > DELAYED_DELTA_MGDL &&
            gs.shortAvgDelta > DELAYED_SD_MGDL &&
            gs.longAvgDelta > DELAYED_LD_MGDL
        val bglStr = gs?.let { String.format("%.1f", it.glucose / 18.0182) } ?: "n/a"
        // 2026-11-26, per explicit request: wait while HP1 is below 4.0 mmol/L, or missing or stale, as the carb split does
        // (25 Nov: Db45 and Db50 gave 2.7 U while HP1 was 3.4-3.5 and the carb split waited on it; BG then fell to 3.9). Only ever holds a check; it never adds insulin.
        val hpAt = preferences.get(LongKey.ApsAutoIsfLastCycleHp1At)
        val hpValue = preferences.get(LongKey.ApsAutoIsfLastCycleHp1MilliMmol)
        val hpCheck = if (hpAt == preferences.get(LongKey.ApsAutoIsfLastCycleHp1At)) splitHpCheck(hpValue, hpAt, now) else SplitHpCheck.Wait

        val dbLabel = "Db${attempt * POLL_MINUTES}"

        if (criteriaOk && bglFresh && hpCheck == SplitHpCheck.Allow) {
            // Remainder is the wizard top-up, then COB scale. IOB growth since the original bolus
            // is not subtracted (14 Sep Db30: that term collapsed the delayed dose to 0.1U).
            val currentCob = iobCobCalculator.getCobInfo("DelayedBolusWorker").displayCob ?: 0.0
            // 2026-11-27, per explicit request: no carbs-on-board shrink. The amount held back is for carbs already entered with
            // this bolus, absorbed or not (27 Nov Db50: x0.41 dropped 0.49 U at BG 10.5 and rising). COB is still shown in the note.
            val cobFraction = 1.0

            // remainder is decremented ONLY by what has actually been delivered so far (deliveredSoFar) --
            // never by an InsReq-denied portion. cobFraction is applied fresh each check against this raw
            // figure, so a shrinking COB legitimately reduces the true remaining need over time; only InsReq
            // capping a check must not discard the undelivered rest (see insReqLimited below).
            // Other pending amounts from BolusWizard's own carb-split/Warsaw-FPU series -- see
            // LongKey.ApsAutoIsfPending{Split,Warsaw}RemainingMilliU's own doc comment.
            val pendingSplit = preferences.get(LongKey.ApsAutoIsfPendingSplitRemainingMilliU) / 1000.0
            val pendingWarsaw = preferences.get(LongKey.ApsAutoIsfPendingWarsawRemainingMilliU) / 1000.0
            // 2026-10-23, per explicit request: fullRequired includes the part over MaxBolus, which the carb split also gives.
            // What the split already dealt with or still holds is left out here, so that part is not given twice. A split that
            // was cancelled leaves both at 0, and then the delayed bolus gives that part, as before.
            val splitHandled = preferences.get(LongKey.ApsAutoIsfSplitHandledMilliU) / 1000.0
            val splitShare = splitHandled + pendingSplit
            // 2026-11-28, per explicit request: the held-back part (fullRequired - originalDose) was sized at sizingIc on
            // sizingProfile; on another profile it is resized here (see ProfileIcResize). The carb split's share and earlier
            // delayed doses are real units, taken off after the resize.
            val (icFactor, icNote) = icResize(sizingProfile, sizingIc, sizingUpOnly, originalTime)
            val heldBackSized = (fullRequired - originalDose) * icFactor
            val remainder = (heldBackSized - deliveredSoFar - splitShare).coerceAtLeast(0.0)
            val rawDose = remainder * cobFraction
            val neededLines = neededText(heldBack, fullRequired, originalDose, overMaxBolus, splitHandled, pendingSplit, deliveredSoFar, remainder) +
                icNote.takeIf { it.isNotEmpty() }?.let { "\n" + it.trim() }.orEmpty()

            // Live InsReq cap (see class doc comment): only trust it while the loop has actually run
            // recently -- a stalled loop's stale cached value must never silently zero-cap a dose.
            val liveInsulinReqAgeMs = now - activePlugin.activeAPS.lastAPSRun
            val liveInsulinReqCap: Double? =
                if (liveInsulinReqAgeMs in 0..T.mins(10).msecs())
                    preferences.get(LongKey.ApsAutoIsfLastCycleInsulinReqMilliU) / 1000.0
                else null
            // True when InsReq (not cobFraction/multiplier) is the reason this check's delivery falls short
            // of the raw remainder -- 2026-09-30, per explicit request: this is the ONLY case that should
            // keep the sequence alive for another check rather than ending it.
            // 2026-11-27, per explicit request: no insulinReq cap at BG 6.5 or more with HP1 6.0 or more (as the carb split), or at
            // the first check after the hypo wait with BG 6.0 or more and rising (the whole remainder at once).
            val capWaived = insReqCapWaived(gs.glucose, hpValue, hpAt, now) ||
                delayedFullRelease(gs.glucose, gs.delta, gs.shortAvgDelta, hpValue, hpAt, now)
            val insReqLimited = !capWaived && liveInsulinReqCap != null && max(0.0, liveInsulinReqCap) < rawDose
            // 2026-11-17, per explicit request: half the gap to InsReq, as the carb-split and Warsaw parts already were
            // (followUpInsulinCap), instead of InsReq itself. Rounded down to a pump step, so never above that half-way
            // point; an InsReq under one pump step still gives nothing. 17 Nov Db40 gave 0.05U on an InsReq of 0.03U.
            val bolusStep = activePlugin.activePump.pumpDescription.bolusStep
            val cappedRawDose = if (insReqLimited)
                followUpInsulinCap(rawDose, Math.round(max(0.0, liveInsulinReqCap!!) * 1000), now, now, bolusStep) ?: rawDose
            else rawDose

            val elapsedMin = attempt * POLL_MINUTES
            val movingNow = WizardActivitySteps.stillMovingNow(stepCountSource, now)
            if (movingNow == null) {
                aapsLogger.info(LTag.CORE, "Delayed bolus: Live steps unavailable; no automatic dose")
                addCheckNote("$dbLabel Live steps unavailable: nothing given; $notGiven")
                unblockSmb("Live steps unavailable")
                return Result.success()
            }
            // Seated: full remaining gap (already sized to standing wiz%). S30 still moving: 80%.
            // 2026-11-27, per explicit request: no steps cut during a high fast rise (see followUpHighFastRise)
            val multiplier = if (movingNow && !followUpHighFastRise(gs.glucose, gs.delta, gs.shortAvgDelta)) DELAYED_MOVING_PERCENT / 100.0 else 1.0
            val delayedDose = Round.roundTo(max(0.0, cappedRawDose * multiplier), activePlugin.activePump.pumpDescription.bolusStep)
            if (delayedDose <= 0.0) {
                // InsReq floored this check to zero (not cobFraction/multiplier) and there's still a real raw
                // remainder outstanding -- keep polling instead of declaring covered; nothing was delivered so
                // deliveredSoFar carries forward unchanged.
                if (insReqLimited && attempt < MAX_ATTEMPTS) {
                    aapsLogger.info(LTag.CORE, "Delayed bolus attempt $attempt (${elapsedMin}min): criteria met BGL=$bglStr but InsReq-limited to 0U this check — remainder=${Round.roundTo(remainder, 0.01)}U still pending, scheduling attempt ${attempt + 1} in $POLL_MINUTES min")
                    addCheckNote("$dbLabel InsReq-limited, wait")
                    enqueue(applicationContext, originalDose, fullRequired, attempt + 1, originalTime, originalCarbs, originalIob, deliveredSoFar, heldBackBy, overMaxBolus, sizingIc, sizingProfile, sizingUpOnly)
                    return Result.success()
                }
                aapsLogger.info(LTag.CORE, "Delayed bolus attempt $attempt (${elapsedMin}min): criteria met BGL=$bglStr but already covered — cobFraction=${Round.roundTo(cobFraction, 0.01)} liveInsReqCap=${liveInsulinReqCap?.let { Round.roundTo(it, 0.01) } ?: "n/a"} pendingSplit=${Round.roundTo(pendingSplit, 0.01)}U pendingWarsaw=${Round.roundTo(pendingWarsaw, 0.01)}U (fullRequired=${fullRequired}U given=${originalDose}U) — no delayed dose needed")
                addCheckNote("$dbLabel covered")
                addCoveredCalcTreatment(
                    gs = gs,
                    currentCob = currentCob,
                    originalCarbs = originalCarbs,
                    cobFraction = cobFraction,
                    rawDose = rawDose,
                    liveInsulinReqCap = liveInsulinReqCap,
                    pendingSplit = pendingSplit,
                    pendingWarsaw = pendingWarsaw,
                    dbLabel = dbLabel,
                    heldBack = heldBack,
                    neededText = neededLines
                )
                unblockSmb("covered by COB check")
                return Result.success()
            }
            // willContinue (2026-09-30): whether this check's delivery is InsReq-limited AND real remainder
            // is still outstanding after it AND attempts remain -- the only case where the sequence should
            // stay alive rather than end here. SMBs stay blocked (not unblocked yet) while it's true, since
            // the delayed top-up decision is still pending, not resolved.
            if (!gate.claim(cycle, persistenceLayer.getNewestBolus(), dateUtil.now(), commandQueue.bolusInQueue())) {
                if (attempt < MAX_ATTEMPTS) {
                    addCheckNote("$dbLabel wait: ${AutomaticBolusGate.WAIT}")
                    enqueue(applicationContext, originalDose, fullRequired, attempt + 1, originalTime, originalCarbs, originalIob, deliveredSoFar, heldBackBy, overMaxBolus, sizingIc, sizingProfile, sizingUpOnly)
                } else {
                    addCheckNote("$dbLabel end: ${AutomaticBolusGate.WAIT}; $notGiven")
                    unblockSmb("retry window ended")
                }
                return Result.success()
            }
            val newDeliveredSoFar = deliveredSoFar + delayedDose
            val residualAfter = (heldBackSized - splitShare - newDeliveredSoFar).coerceAtLeast(0.0)
            // 2026-11-28, per explicit request: the part "still moving" held back (the walking cut) also keeps the checks going,
            // as an InsReq-limited check does, instead of being dropped when the sequence ended here
            val walkingHeld = multiplier < 1.0
            val willContinue = (insReqLimited || walkingHeld) && attempt < MAX_ATTEMPTS &&
                residualAfter >= activePlugin.activePump.pumpDescription.bolusStep / 2.0
            aapsLogger.info(LTag.CORE, "Delayed bolus attempt $attempt (${elapsedMin}min): criteria met BGL=$bglStr — delivering ${delayedDose}U (fullRequired=${fullRequired}U given=${originalDose}U cobFraction=${Round.roundTo(cobFraction, 0.01)} remainder=${Round.roundTo(rawDose, 0.01)}U liveInsReqCap=${liveInsulinReqCap?.let { Round.roundTo(it, 0.01) } ?: "n/a"} capped=${Round.roundTo(cappedRawDose, 0.01)}U pendingSplit=${Round.roundTo(pendingSplit, 0.01)}U pendingWarsaw=${Round.roundTo(pendingWarsaw, 0.01)}U × ${(multiplier*100).toInt()}% ${if (movingNow) "still moving" else "seated"}${if (willContinue) " -- InsReq-limited, ${Round.roundTo(residualAfter, 0.01)}U will remain pending" else ""})")
            addCheckNote("$dbLabel ${delayedDose}U")
            if (!willContinue) unblockSmb("delivering")
            DetailedBolusInfo().apply {
                eventType = TE.Type.CORRECTION_BOLUS
                insulin = delayedDose
                notes = "Delayed bolus attempt $attempt (held back by $heldBack: needed ${Round.roundTo(fullRequired, 0.01)}U − given ${originalDose}U" +
                    (if (splitShare >= 0.01) " − carb split ${Round.roundTo(splitShare, 0.01)}U" else "") +
                    ", × cobFraction ${Round.roundTo(cobFraction, 0.01)}" +
                    (liveInsulinReqCap?.let { ", capped to live InsReq ${Round.roundTo(it, 0.01)}U" } ?: "") +
                    ", × ${(multiplier*100).toInt()}%; ${pendingSourcesLine(liveInsulinReqCap, pendingSplit, pendingWarsaw)})"
                uel.log(
                    action = Action.BOLUS,
                    source = Sources.WizardDialog,
                    note = notes,
                    listValues = listOf(ValueWithUnit.Insulin(delayedDose))
                )
                commandQueue.bolus(this, object : Callback() {
                    override fun run() {
                        gate.finished(cycle, result.bolusDelivered > 0.0 || result.success && result.enacted)
                        // Only pump-reported delivery qualifies, including a partial delivery.
                        // A request, waiting note, or failed zero-dose attempt must not arm slow-rise.
                        if (result.bolusDelivered > 0.0)
                            preferences.put(LongNonKey.LastDelayedBolusDeliveredAt, dateUtil.now())
                        if (!result.success) {
                            // willContinue deferred unblocking above on the assumption of success -- a failed
                            // delivery must not leave SMBs stuck blocked with no retry of this same check.
                            if (willContinue) unblockSmb("delivery failed")
                            uiInteraction.runAlarm(result.comment, rh.gs(app.aaps.core.ui.R.string.treatmentdeliveryerror), app.aaps.core.ui.R.raw.boluserror)
                        } else {
                            addDeliveredCalcTreatment(
                                gs = gs,
                                delayedDose = delayedDose,
                                currentCob = currentCob,
                                originalCarbs = originalCarbs,
                                cobFraction = cobFraction,
                                rawDose = rawDose,
                                liveInsulinReqCap = liveInsulinReqCap,
                                cappedRawDose = cappedRawDose,
                                pendingSplit = pendingSplit,
                                pendingWarsaw = pendingWarsaw,
                                multiplier = multiplier,
                                dbLabel = dbLabel,
                                insReqLimited = willContinue,
                                residualAfter = residualAfter,
                                heldBack = heldBack,
                                neededText = neededLines
                            )
                            if (willContinue)
                                enqueue(applicationContext, originalDose, fullRequired, attempt + 1, originalTime, originalCarbs, originalIob, newDeliveredSoFar, heldBackBy, overMaxBolus, sizingIc, sizingProfile, sizingUpOnly)
                        }
                    }
                })
            }
        } else {
            val reason = when {
                gs == null   -> "no BGL data"
                !bglFresh    -> "BGL stale (${(now - gs.date) / 60000} min old)"
                !criteriaOk  -> "glucose criteria not met (BGL=$bglStr)"
                hpCheck == SplitHpCheck.Hold -> "HP1 below 4.0 mmol/L"
                hpCheck == SplitHpCheck.Wait -> "HP1 missing or stale"
                else         -> "unknown"
            }
            // 2026-12-24, per explicit request: no BGL at all, or a stale reading, holds this check without spending one of
            // the ordinary attempts, so a sensor gap can no longer run the sequence out and drop what is still held. The
            // wait itself ends after NO_BG_MAX_WAIT_MINUTES.
            val sensorGap = gs == null || !bglFresh
            if (sensorGap) {
                val waited = noBgMinutes + POLL_MINUTES
                if (waited <= NO_BG_MAX_WAIT_MINUTES) {
                    aapsLogger.info(LTag.CORE, "Delayed bolus attempt $attempt: $reason — waited $waited min for a reading, checking again in $POLL_MINUTES min")
                    addCheckNote("$dbLabel wait: $reason")
                    enqueue(applicationContext, originalDose, fullRequired, attempt, originalTime, originalCarbs, originalIob, deliveredSoFar, heldBackBy, overMaxBolus, sizingIc, sizingProfile, sizingUpOnly, waited)
                } else {
                    aapsLogger.info(LTag.CORE, "Delayed bolus: $reason for $NO_BG_MAX_WAIT_MINUTES min — no delayed dose delivered")
                    addCheckNote("$dbLabel end: $reason for $NO_BG_MAX_WAIT_MINUTES min; $notGiven")
                    unblockSmb("gave up waiting for a reading")
                }
            } else if (attempt < MAX_ATTEMPTS) {
                aapsLogger.info(LTag.CORE, "Delayed bolus attempt $attempt: $reason — scheduling attempt ${attempt + 1} in $POLL_MINUTES min")
                addCheckNote(if (criteriaOk && bglFresh) "$dbLabel wait HP1" else "$dbLabel wait")
                enqueue(applicationContext, originalDose, fullRequired, attempt + 1, originalTime, originalCarbs, originalIob, deliveredSoFar, heldBackBy, overMaxBolus, sizingIc, sizingProfile, sizingUpOnly)
            } else {
                aapsLogger.info(LTag.CORE, "Delayed bolus: $reason at attempt $attempt — no delayed dose delivered")
                addCheckNote("$dbLabel end: $reason after ${attempt * POLL_MINUTES} min; $notGiven")
                unblockSmb("gave up after attempt $attempt")
            }
        }
        return Result.success()
    }
}
