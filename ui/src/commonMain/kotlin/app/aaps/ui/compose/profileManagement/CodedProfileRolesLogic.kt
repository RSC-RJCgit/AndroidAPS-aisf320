package app.aaps.ui.compose.profileManagement

import app.aaps.core.interfaces.profile.SingleProfile
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.StringKey

/**
 * One coded profile role. [key] is the preference name.
 * [optional] roles may be left empty. [steroidsOff] roles are Standard and Low, not the steroid tiers.
 */
data class CodedProfileSlot(
    val key: String,
    val optional: Boolean,
    val steroidsOff: Boolean,
)

data class CodedProfileSave(
    val writes: Map<String, String>,
    val blocked: Int,
    val steroidsOff: Boolean,
)

fun stringKeyForCodedRole(key: String): StringKey = when (key) {
    StringKey.ApsAutoIsfStandardProfileName.key -> StringKey.ApsAutoIsfStandardProfileName
    StringKey.ApsAutoIsfLowProfileName.key -> StringKey.ApsAutoIsfLowProfileName
    StringKey.ApsAutoIsfStandardTierAProfileName.key -> StringKey.ApsAutoIsfStandardTierAProfileName
    StringKey.ApsAutoIsfStandardTierBProfileName.key -> StringKey.ApsAutoIsfStandardTierBProfileName
    StringKey.ApsAutoIsfStandardTierCProfileName.key -> StringKey.ApsAutoIsfStandardTierCProfileName
    StringKey.ApsAutoIsfLowTierAProfileName.key -> StringKey.ApsAutoIsfLowTierAProfileName
    StringKey.ApsAutoIsfLowTierBProfileName.key -> StringKey.ApsAutoIsfLowTierBProfileName
    StringKey.ApsAutoIsfLowTierCProfileName.key -> StringKey.ApsAutoIsfLowTierCProfileName
    StringKey.ApsAutoIsfMjTierAProfileName.key -> StringKey.ApsAutoIsfMjTierAProfileName
    StringKey.ApsAutoIsfSteroid100ProfileName.key -> StringKey.ApsAutoIsfSteroid100ProfileName
    StringKey.ApsAutoIsfSteroid110ProfileName.key -> StringKey.ApsAutoIsfSteroid110ProfileName
    StringKey.ApsAutoIsfSteroid130ProfileName.key -> StringKey.ApsAutoIsfSteroid130ProfileName
    StringKey.ApsAutoIsfSteroid150ProfileName.key -> StringKey.ApsAutoIsfSteroid150ProfileName
    StringKey.ApsAutoIsfSteroid190ProfileName.key -> StringKey.ApsAutoIsfSteroid190ProfileName
    StringKey.ApsAutoIsfSteroid250ProfileName.key -> StringKey.ApsAutoIsfSteroid250ProfileName
    StringKey.ApsAutoIsfSteroid300ProfileName.key -> StringKey.ApsAutoIsfSteroid300ProfileName
    else -> error("Unknown coded profile role: $key")
}

fun codedProfileSlots(): List<CodedProfileSlot> = listOf(
    CodedProfileSlot("autoisf_standard_profile_name", optional = false, steroidsOff = true),
    CodedProfileSlot("autoisf_low_profile_name", optional = false, steroidsOff = true),
    CodedProfileSlot("autoisf_standard100_profile_name", optional = true, steroidsOff = true),
    CodedProfileSlot("autoisf_standard105_profile_name", optional = true, steroidsOff = true),
    CodedProfileSlot("autoisf_standard110_profile_name", optional = true, steroidsOff = true),
    CodedProfileSlot("autoisf_low70_profile_name", optional = true, steroidsOff = true),
    CodedProfileSlot("autoisf_low80_profile_name", optional = true, steroidsOff = true),
    CodedProfileSlot("autoisf_low90_profile_name", optional = true, steroidsOff = true),
    // steroidsOff stays false: this slot holds a plain name, and marking steroids off every time it is edited would be a
    // side effect nobody asked for. See CodedProfileSlot.
    CodedProfileSlot("autoisf_mj_tier_a_profile_name", optional = true, steroidsOff = false),
    CodedProfileSlot("autoisf_steroid_100_profile_name", optional = false, steroidsOff = false),
    CodedProfileSlot("autoisf_steroid_110_profile_name", optional = false, steroidsOff = false),
    CodedProfileSlot("autoisf_steroid_130_profile_name", optional = false, steroidsOff = false),
    CodedProfileSlot("autoisf_steroid_150_profile_name", optional = false, steroidsOff = false),
    CodedProfileSlot("autoisf_steroid_190_profile_name", optional = false, steroidsOff = false),
    CodedProfileSlot("autoisf_steroid_250_profile_name", optional = false, steroidsOff = false),
    CodedProfileSlot("autoisf_steroid_300_profile_name", optional = true, steroidsOff = false),
)

/** A name that contains "steroid" or "%" is a steroid profile, not a Standard or Low one. */
fun isSteroidMarkedProfileName(name: String): Boolean =
    name.contains("steroid", ignoreCase = true) || name.contains("%")

/**
 * When a profile switch name itself says which steroid tier it is, that tier wins.
 * A name without the marker returns null, and the user's chosen role is used.
 */
fun steroidSlotKeyForName(name: String): String? {
    if (!isSteroidMarkedProfileName(name)) return null
    fun has(number: Int) = Regex("(?<!\\d)$number(?!\\d)").containsMatchIn(name)
    return when {
        has(250) -> "autoisf_steroid_250_profile_name"
        has(300) -> "autoisf_steroid_300_profile_name"
        has(190) -> "autoisf_steroid_190_profile_name"
        has(150) -> "autoisf_steroid_150_profile_name"
        has(130) -> "autoisf_steroid_130_profile_name"
        has(110) -> "autoisf_steroid_110_profile_name"
        has(100) -> "autoisf_steroid_100_profile_name"
        else -> null
    }
}

/**
 * Plan the writes for the full role list.
 * A steroid-marked name is refused for a Standard or Low slot and left as it was.
 */
fun planCodedProfileSave(
    slots: List<CodedProfileSlot>,
    selected: List<String>,
    previous: Map<String, String>,
): CodedProfileSave {
    val writes = linkedMapOf<String, String>()
    var blocked = 0
    var steroidsOff = false
    slots.forEachIndexed { index, slot ->
        val value = selected.getOrElse(index) { "" }
        if (slot.steroidsOff && value.isNotEmpty() && isSteroidMarkedProfileName(value)) {
            if (previous[slot.key].orEmpty() != value) blocked++
            return@forEachIndexed
        }
        writes[slot.key] = value
        if (slot.steroidsOff && previous[slot.key].orEmpty() != value) steroidsOff = true
    }
    return CodedProfileSave(writes, blocked, steroidsOff)
}

/**
 * Plan the role written from the profile switch screen, and its partner.
 * A steroid-marked name is stored on its steroid tier even if another role was picked.
 * [chosenKey] null means no role change, unless the name itself picks a steroid tier.
 *
 * Standard current and Low current belong on the same rung: every automation moves the two together, and the tier in
 * force is read from the pair. A pick that moved only one left the app reading the higher of the two as the tier (see
 * sharedRoleLadderIndex), so a half moved pair looked like a finished tier change. The partner now follows the picked
 * role to its own rung (2026-12-24, per explicit request). v3 has done this in ProfileSwitchDialog all along.
 *
 * [standardRungs] and [lowRungs] are the resolved rung names, tier A first. Empty lists leave the partner alone.
 */
fun planSwitchRole(
    profileName: String,
    chosenKey: String?,
    standardRungs: List<String> = emptyList(),
    lowRungs: List<String> = emptyList()
): CodedProfileSave {
    val routed = steroidSlotKeyForName(profileName)
    val key = routed ?: chosenKey ?: return CodedProfileSave(emptyMap(), 0, false)
    val slot = codedProfileSlots().firstOrNull { it.key == key } ?: return CodedProfileSave(emptyMap(), 0, false)
    val steroidsOff = routed == null && slot.steroidsOff
    val writes = linkedMapOf(key to profileName)
    partnerCurrentRole(key, profileName, standardRungs, lowRungs)?.let { (partnerKey, partnerName) -> writes[partnerKey] = partnerName }
    return CodedProfileSave(writes, blocked = 0, steroidsOff = steroidsOff)
}

/**
 * The other current role and the name it takes, when [key] is a current role and [profileName] sits on its own ladder.
 * Null for any other slot, for a name on no rung, and when the partner's rung is empty: then the pick stands alone,
 * as it did before.
 */
internal fun partnerCurrentRole(
    key: String,
    profileName: String,
    standardRungs: List<String>,
    lowRungs: List<String>
): Pair<String, String>? {
    val ownRungs: List<String>
    val partnerKey: String
    val partnerRungs: List<String>
    when (key) {
        "autoisf_standard_profile_name" -> {
            ownRungs = standardRungs; partnerKey = "autoisf_low_profile_name"; partnerRungs = lowRungs
        }

        "autoisf_low_profile_name"      -> {
            ownRungs = lowRungs; partnerKey = "autoisf_standard_profile_name"; partnerRungs = standardRungs
        }

        else                            -> return null
    }
    val index = ownRungs.indexOfFirst { it.isNotBlank() && it == profileName }
    if (index < 0) return null
    val partner = partnerRungs.getOrNull(index).orEmpty()
    return if (partner.isBlank()) null else partnerKey to partner
}

/**
 * The current-role slot a ladder profile belongs to, used when a switch names no role (2026-10-07). A Standard rung is
 * Standard current, a Low rung is Low current. Null for a name on neither ladder, or a steroid-marked name.
 */
fun ladderCurrentRoleKey(profileName: String, standardRungs: List<String>, lowRungs: List<String>): String? {
    val name = profileName.trim()
    if (name.isEmpty() || isSteroidMarkedProfileName(name)) return null
    return when {
        standardRungs.any { it.trim() == name } -> "autoisf_standard_profile_name"
        lowRungs.any { it.trim() == name }      -> "autoisf_low_profile_name"
        else                                    -> null
    }
}

/**
 * What to write when a plain profile is activated and Standard tier A is empty.
 * [currentStandard] is set only when that role is also empty. Null means leave it.
 */
data class StandardTierAClaim(
    val tierA: String,
    val currentStandard: String?,
)

/** 105 and 110 are checked before 100, then the Low numbers. A steroid name matches none. */
fun tierNumberInName(name: String): Int? {
    if (isSteroidMarkedProfileName(name)) return null
    fun has(number: Int) = Regex("(?<!\\d)$number(?!\\d)").containsMatchIn(name)
    return listOf(105, 110, 70, 80, 90, 100).firstOrNull { has(it) }
}

fun rolePointsAtStoredProfile(storedName: String, profileNames: Set<String>): Boolean {
    val name = storedName.trim()
    return name.isNotEmpty() && name in profileNames
}

/**
 * A plain activated name can become Standard tier A when no role was chosen and tier A is empty.
 * A name that already says 70, 80, 90, 100, 105, 110, or steroid, is left to that rule.
 */
fun claimStandardTierA(
    profileName: String,
    chosenKey: String?,
    tierAName: String,
    currentStandardName: String,
    profileNames: Set<String>,
): StandardTierAClaim? {
    val name = profileName.trim()
    if (name.isEmpty() || chosenKey != null) return null
    if (steroidSlotKeyForName(name) != null || tierNumberInName(name) != null) return null
    if (rolePointsAtStoredProfile(tierAName, profileNames)) return null
    val current = if (rolePointsAtStoredProfile(currentStandardName, profileNames)) null else name
    return StandardTierAClaim(tierA = name, currentStandard = current)
}

/** Preference that holds the profile every other tier is scaled from. */
const val STANDARD_TIER_A_KEY = "autoisf_standard100_profile_name"

/**
 * One tier copied from Standard tier A.
 * [percent] is applied to that profile as it is stored: basal rises, insulin sensitivity and the carb ratio fall, targets stay.
 * [defaultName] is used only when the role is empty.
 */
data class TierProfileSpec(
    val key: String,
    val percent: Int,
    val defaultName: String,
)

/**
 * One profile to write.
 * [replaceInPlace] overwrites the profile that already has [name]. Otherwise [name] is a new profile.
 */
data class TierWrite(
    val key: String,
    val percent: Int,
    val name: String,
    val replaceInPlace: Boolean,
)

data class TierFillPlan(
    val sourceMissing: Boolean,
    val sourceName: String,
    val creates: List<TierWrite>,
    val replaces: List<TierWrite>,
)

fun tierProfileSpecs(): List<TierProfileSpec> = listOf(
    TierProfileSpec(StringKey.ApsAutoIsfStandardTierBProfileName.key, 130, "Standard tier B"),
    TierProfileSpec(StringKey.ApsAutoIsfStandardTierCProfileName.key, 150, "Standard tier C"),
    TierProfileSpec(StringKey.ApsAutoIsfLowTierAProfileName.key, 80, "Low tier A"),
    TierProfileSpec(StringKey.ApsAutoIsfLowTierBProfileName.key, 90, "Low tier B"),
    TierProfileSpec(StringKey.ApsAutoIsfLowTierCProfileName.key, 95, "Low tier C"),
    TierProfileSpec(StringKey.ApsAutoIsfSteroid100ProfileName.key, 100, "Steroid tier A"),
    TierProfileSpec(StringKey.ApsAutoIsfSteroid110ProfileName.key, 110, "Steroid Profile110"),
    TierProfileSpec(StringKey.ApsAutoIsfSteroid130ProfileName.key, 130, "Steroid Profile130"),
    TierProfileSpec(StringKey.ApsAutoIsfSteroid150ProfileName.key, 150, "Steroid Profile150"),
    TierProfileSpec(StringKey.ApsAutoIsfSteroid190ProfileName.key, 190, "Steroid190"),
    TierProfileSpec(StringKey.ApsAutoIsfSteroid250ProfileName.key, 250, "Steroid250"),
)

/**
 * Decide which tiers to add and which already have a profile.
 * A role that points at the Standard tier A profile is not overwritten in place. A new copy is offered instead.
 */
fun planTierFill(roleValues: Map<String, String>, profileNames: Set<String>): TierFillPlan {
    val sourceName = roleValues[STANDARD_TIER_A_KEY].orEmpty().trim()
    if (sourceName.isEmpty() || sourceName !in profileNames) {
        return TierFillPlan(sourceMissing = true, sourceName = sourceName, creates = emptyList(), replaces = emptyList())
    }
    val taken = profileNames.toMutableSet()
    val creates = mutableListOf<TierWrite>()
    val replaces = mutableListOf<TierWrite>()
    tierProfileSpecs().forEach { spec ->
        val current = roleValues[spec.key].orEmpty().trim()
        val hasProfile = current.isNotEmpty() && current in profileNames
        if (hasProfile && current != sourceName) {
            replaces += TierWrite(spec.key, spec.percent, current, replaceInPlace = true)
        } else if (hasProfile) {
            val name = freeProfileName(spec.defaultName, taken)
            taken += name
            replaces += TierWrite(spec.key, spec.percent, name, replaceInPlace = false)
        } else {
            val name = freeProfileName(current.ifEmpty { spec.defaultName }, taken)
            taken += name
            creates += TierWrite(spec.key, spec.percent, name, replaceInPlace = false)
        }
    }
    return TierFillPlan(sourceMissing = false, sourceName = sourceName, creates = creates, replaces = replaces)
}

/**
 * Basal is multiplied by the percent, then rounded to 0.05 U/h.
 * A Low tier uses 0.10 U/h instead.
 * Sensitivity and the carb ratio are divided by the percent.
 * Those, and both targets, are rounded to one decimal place.
 */
fun scaledTierProfile(source: SingleProfile, percent: Int, name: String, roleKey: String = ""): SingleProfile {
    val up = percent / 100.0
    val down = 100.0 / percent
    val basalStep = if (roleKey.startsWith("autoisf_low")) 0.10 else 0.05
    return source.copy(
        name = name,
        basal = source.basal.map { it.copy(amount = Round.roundTo(it.amount * up, basalStep)) },
        isf = source.isf.map { it.copy(amount = Round.roundTo(it.amount * down, 0.1)) },
        ic = source.ic.map { it.copy(amount = Round.roundTo(it.amount * down, 0.1)) },
        target = source.target.map {
            it.copy(
                lowTarget = Round.roundTo(it.lowTarget, 0.1),
                highTarget = Round.roundTo(it.highTarget, 0.1),
            )
        },
    )
}

private fun freeProfileName(preferred: String, taken: Set<String>): String {
    if (preferred !in taken) return preferred
    var n = 2
    while ("$preferred $n" in taken) n++
    return "$preferred $n"
}
