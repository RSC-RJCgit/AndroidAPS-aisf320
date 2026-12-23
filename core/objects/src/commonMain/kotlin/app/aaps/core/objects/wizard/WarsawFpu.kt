package app.aaps.core.objects.wizard

import app.aaps.core.data.configuration.Constants
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.objects.profile.ProfileSealed
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.math.floor
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Protein and fat insulin, spread every 30 minutes by default, or every 60 minutes.
 *
 * The immediate wizard bolus does not include this insulin. Fat-protein units pick a length:
 * up to 1 gives 3 hours, up to 2 gives 4 hours, up to 3 gives 5 hours, and above 3 gives 8 hours.
 * On the 8 hour length, the duration cap removes its share of the total.
 * The selected interval divides that same total without changing the length or cap.
 */
data class WarsawFpuPlan(
    val fpu: Double,
    val durationMinutes: Int,
    val numDoses: Int,
    val perDoseInsulin: Double,
    val totalInsulin: Double,
    val fullTierInsulin: Double,
    val capped: Boolean,
    val intervalMinutes: Int = 30,
    /** 2026-11-28, per explicit request: the IC (at 100%) and profile the series was sized at, for its resize when a part is
     *  due on another profile (see ProfileIcResize). 0 / "" (the Tier 3 automation's series) never resizes. */
    val sizingIc: Double = 0.0,
    val sizingProfile: String = "",
)

fun warsawFpuPlan(proteinGrams: Int, fatGrams: Int, ic: Double, durationHoursCap: Double = 5.0, intervalMinutes: Int = 30): WarsawFpuPlan? {
    if (ic <= 0.0) return null
    val totalRequiredInsulin = (proteinGrams * 0.4 + fatGrams * 0.9) / ic
    if (totalRequiredInsulin <= 0.0) return null
    val fpu = (9.0 * fatGrams + 4.0 * proteinGrams) / 100.0
    val tierHours = when {
        fpu <= 1.0 -> 3
        fpu <= 2.0 -> 4
        fpu <= 3.0 -> 5
        else       -> 8
    }
    val interval = intervalMinutes.coerceIn(30, 60)
    val duration = if (tierHours == 8) floor(durationHoursCap.coerceIn(0.0, 8.0) * 2).toInt() * 30 else tierHours * 60
    if (duration <= 0) return null
    val numDoses = (duration + interval - 1) / interval
    val total = totalRequiredInsulin * duration / (tierHours * 60)
    return WarsawFpuPlan(
        fpu = fpu,
        durationMinutes = duration,
        numDoses = numDoses,
        perDoseInsulin = total / numDoses,
        totalInsulin = total,
        fullTierInsulin = totalRequiredInsulin,
        capped = duration < tierHours * 60,
        intervalMinutes = interval,
    )
}

/** Add [units] onto an existing plan, or start a 3 hour, 30-minute plan when there is none. */
fun warsawPlanPlusUnits(plan: WarsawFpuPlan?, units: Double): WarsawFpuPlan? {
    if (units <= 0.0) return plan
    if (plan == null) {
        val hours = 3
        return WarsawFpuPlan(
            fpu = 0.0,
            durationMinutes = hours * 60,
            numDoses = hours * 2,
            perDoseInsulin = units / (hours * 2),
            totalInsulin = units,
            fullTierInsulin = units,
            capped = false,
        )
    }
    val total = plan.totalInsulin + units
    val perDose = total / plan.numDoses
    return plan.copy(
        perDoseInsulin = perDose,
        totalInsulin = total,
        fullTierInsulin = plan.fullTierInsulin + units,
    )
}

/** Half an hour is the first delay for a normal plan. A single dose waits the whole length. */
fun warsawDoseDelayMinutes(index: Int, numDoses: Int, durationMinutes: Int, intervalMinutes: Int = 0, firstDelayMinutes: Int = 0): Int {
    val natural = naturalWarsawDelay(index, numDoses, durationMinutes, intervalMinutes)
    if (firstDelayMinutes <= 0) return natural
    // The whole series slides so part 1 lands at firstDelayMinutes; the spacing between parts does not change
    // (2026-12-20, per explicit request). A Tier 3 boost's series starts an hour out, not the usual half.
    val shift = (firstDelayMinutes - naturalWarsawDelay(1, numDoses, durationMinutes, intervalMinutes)).coerceAtLeast(0)
    return (natural + shift).coerceAtLeast(1)
}

private fun naturalWarsawDelay(index: Int, numDoses: Int, durationMinutes: Int, intervalMinutes: Int): Int {
    if (intervalMinutes > 0) return minOf(index * intervalMinutes, durationMinutes).coerceAtLeast(1)
    if (numDoses <= 1) return durationMinutes.coerceAtLeast(1)
    return (durationMinutes.toLong() * index / numDoses).toInt()
}

/** A dose that fails a check at its hour is checked again every 10 minutes. */
const val WARSAW_RETRY_MINUTES = 10

/** The last dose has no next dose, so it keeps trying for 30 minutes after its own hour. */
const val WARSAW_LAST_DOSE_WINDOW_MINUTES = 30

private const val MS_PER_MINUTE = 60_000L

/**
 * The latest time a re-check may still run. An earlier dose may be re-checked until 10 minutes before the next
 * dose is due. The last dose may be re-checked until 30 minutes after its own first due time.
 */
fun warsawRetryDeadlineMs(firstDueAt: Long, nextDueAt: Long?): Long =
    nextDueAt?.let { it - WARSAW_RETRY_MINUTES * MS_PER_MINUTE } ?: (firstDueAt + WARSAW_LAST_DOSE_WINDOW_MINUTES * MS_PER_MINUTE)

/** True when one more re-check, 10 minutes from [now], still falls inside the window. Otherwise the dose is dropped. */
fun warsawCanRetry(now: Long, firstDueAt: Long, nextDueAt: Long?): Boolean =
    now + WARSAW_RETRY_MINUTES * MS_PER_MINUTE <= warsawRetryDeadlineMs(firstDueAt, nextDueAt)

/**
 * The reason a part gives when there is no BG reading at all, or the newest one is too old. It is kept apart from
 * "glucose check failed" because a dead or missing sensor says nothing about whether the dose should be given, so the part
 * must not be cancelled for it (2026-12-24, per explicit request).
 */
const val WARSAW_NO_BG = "no BG or sensor"

/** How old the newest reading may be before a part counts it as missing. Three readings, so two may be lost. */
const val WARSAW_BG_MAX_AGE_MINUTES = 15

/** True when there is no usable reading: none at all, or one older than [WARSAW_BG_MAX_AGE_MINUTES]. */
fun warsawBgMissing(glucoseMgdl: Double?, ageMs: Long?): Boolean =
    glucoseMgdl == null || glucoseMgdl <= 0.0 || ageMs == null || ageMs < 0L || ageMs > WARSAW_BG_MAX_AGE_MINUTES * MS_PER_MINUTE

/**
 * How far a series has slid, in milliseconds, while a part waited on a missing sensor (2026-12-24, per explicit request).
 *
 * A part held only by a missing reading keeps its own units and pushes its due time out by one re-check at a time. The
 * parts behind it read the same slide, so the whole series moves together and the 30 minute spacing survives the gap.
 * Nothing is carried and no part grows. There is no limit on the slide: it ends when the sensor comes back, or when the
 * next meal's series takes the waiting parts over (see BolusWizard.scheduleWarsawDoses).
 *
 * In memory only, which is safe because each part also saves its own slid due time while it waits, so an app restart
 * during a gap resumes the parts where they had moved to rather than firing them all at once.
 */
internal object WarsawSeriesSlide {
    private val mutex = Mutex()
    private val slide = HashMap<Long, Long>()

    /** Moves the series to at least [ms]; an earlier part's larger slide is never undone by a later one. */
    suspend fun raiseTo(token: Long, ms: Long) {
        if (ms > 0L) mutex.withLock { if (ms > (slide[token] ?: 0L)) slide[token] = ms }
    }

    suspend fun get(token: Long): Long = mutex.withLock { slide[token] ?: 0L }

    suspend fun clear(token: Long) {
        mutex.withLock { slide.remove(token) }
    }
}

/**
 * The most a part may be grown by units an earlier part could not give: twice what it was planned to be
 * (2026-12-24, per explicit request). What is over that goes on to the part after it rather than being given now, so a
 * backlog spreads down the series instead of landing in one dose. insulinReq still caps what actually reaches the pump.
 */
fun warsawCarryAllowed(planned: Double, carried: Double): Double = carried.coerceAtMost(planned)

/** Amount as it is written in a care portal note: two decimals, for example 1.30. */
fun warsawNoteAmount(units: Double): String {
    val cents = kotlin.math.round(units * 100.0).toLong()
    return "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
}

fun profileSwitchPercent(profile: Profile): Int =
    if (profile is ProfileSealed.EPS) profile.value.originalPercentage else profile.percentage

/**
 * Profile percents at which the calculator's protein/fat series runs: 100% or more, and since 2026-11-17 (per explicit
 * request, as the 3426 app) also a 50% profile, where the series is sized at the Standard profile's carb ratio.
 */
fun warsawAllowedAt(percent: Int): Boolean = percent >= 100 || percent == 50

/**
 * Glucose must be above 5.5 mmol, and both delta and short delta at least 0.05 mmol (2026-10-18, per explicit request; was
 * above 0.2 mmol, which cancelled most doses on 17 Oct Live while BG was only slowly rising).
 *
 * Or glucose 7.0 mmol or more and not falling: neither delta -0.05 mmol or lower (2026-11-15, per explicit request; on 15 Nov
 * parts 8 and 9 were cancelled while BG sat flat at 7.5-8). The insulinReq cap still decides how much, if any.
 *
 * 2026-12-20, per explicit request: the short delta side of that second rule reaches to -0.20 mmol instead of -0.05, the same
 * floor the high-and-slowly-falling rule already uses. On 20 Dec part 7 of the 11:37 bolus was cancelled at BG 8.0 with delta
 * -0.03 and short delta -0.16: flat at that moment, having drifted down a little over the quarter hour, which is what the
 * short delta measures. Only the short delta moves. The 5 minute delta stays at -0.05, so "not falling now" still has to hold.
 */
fun warsawDoseBgAllows(glucoseMgdl: Double?, delta: Double?, shortDelta: Double?): Boolean {
    if (glucoseMgdl == null || delta == null || shortDelta == null) return false
    val toMmol = Constants.MGDL_TO_MMOLL
    val rising = glucoseMgdl * toMmol > 5.5 && delta * toMmol >= WARSAW_MIN_DELTA_MMOL && shortDelta * toMmol >= WARSAW_MIN_DELTA_MMOL
    val highNotFalling = glucoseMgdl * toMmol >= WARSAW_HIGH_MMOL &&
        delta * toMmol > -WARSAW_MIN_DELTA_MMOL && shortDelta * toMmol > -WARSAW_SHORT_DELTA_FLOOR_MMOL
    return rising || highNotFalling
}

/** From this glucose, in mmol, a flat (not falling) BG also lets a delayed protein/fat dose go. */
const val WARSAW_HIGH_MMOL = 7.0

/**
 * How far the short delta may be below zero and still count as not falling, in mmol (2026-12-20, per explicit request).
 *
 * Wider than the 5 minute delta's own floor because the short delta averages the last quarter hour: a BG that fell earlier in
 * that window and is flat now reads about -0.16 there while the 5 minute delta reads about zero. The same 0.2 the
 * high-and-slowly-falling rule uses, so the two rules do not disagree about what "slowly falling" means.
 */
const val WARSAW_SHORT_DELTA_FLOOR_MMOL = 0.20

/** Smallest rise per 5 min, in mmol, that still lets a delayed protein/fat dose go. */
const val WARSAW_MIN_DELTA_MMOL = 0.05

/**
 * A new wizard confirm replaces an older protein/fat series. The doses live only in this process.
 * If the app is killed, the remaining doses are not delivered.
 */
@OptIn(ExperimentalAtomicApi::class)
internal object WarsawScheduleGate {

    private val generation = AtomicLong(0)

    /** Told every new token, so it can be saved over a restart (2026-11-22, see PendingFollowUps). */
    @kotlin.concurrent.Volatile var onNext: ((Long) -> Unit)? = null

    fun next(): Long = generation.addAndFetch(1).also { onNext?.invoke(it) }

    fun isCurrent(token: Long): Boolean = generation.load() == token

    /** The newest token: the series of the last confirm (2026-12-15, see BolusWizard.scheduleWarsawDoses). */
    fun current(): Long = generation.load()

    /** At app start: carry on from the token saved before the restart. Does nothing once a token was handed out since. */
    fun restore(saved: Long): Boolean = saved > 0 && generation.compareAndSet(0, saved)
}

/**
 * 2026-11-28, per explicit request (same as 3426): protein/fat units a part held (walking cut and what the insulinReq cap left)
 * and could not give within its own window, by the meal's schedule token, in the units the series was sized at. The meal's next
 * part takes them on top of its own. In memory only: an app restart loses them.
 */
internal object WarsawCarryOver {
    private val mutex = kotlinx.coroutines.sync.Mutex()
    private val carry = HashMap<Long, Double>()

    suspend fun add(token: Long, units: Double) {
        if (units > 0.0) mutex.withLock { carry[token] = (carry[token] ?: 0.0) + units }
    }

    suspend fun take(token: Long): Double = mutex.withLock { carry.remove(token) ?: 0.0 }
}

/**
 * 2026-12-15, per explicit request (same as 3426): series whose waiting doses went to a newer series (see
 * BolusWizard.scheduleWarsawDoses). Their coroutines then stop with no "cancelled" note. In memory only.
 */
internal object WarsawMovedTokens {
    private val mutex = kotlinx.coroutines.sync.Mutex()
    private val moved = HashSet<Long>()

    suspend fun add(token: Long) = mutex.withLock { moved.add(token) }

    suspend fun contains(token: Long): Boolean = mutex.withLock { token in moved }
}
