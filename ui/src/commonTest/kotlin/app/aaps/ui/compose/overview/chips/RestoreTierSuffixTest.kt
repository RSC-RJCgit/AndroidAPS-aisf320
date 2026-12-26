package app.aaps.ui.compose.overview.chips

import app.aaps.core.keys.StringKey
import kotlin.test.Test
import kotlin.test.assertEquals

class RestoreTierSuffixTest {

    // A whole set of roles: the running profile is Low tier A, and the current Low role is Low tier B
    private val roles = mapOf(
        StringKey.ApsAutoIsfStandardTierAProfileName to "Std100",
        StringKey.ApsAutoIsfStandardTierBProfileName to "Std105",
        StringKey.ApsAutoIsfStandardTierCProfileName to "Std110",
        StringKey.ApsAutoIsfLowTierAProfileName to "Low70",
        StringKey.ApsAutoIsfLowTierBProfileName to "Low80",
        StringKey.ApsAutoIsfLowTierCProfileName to "Low90",
        StringKey.ApsAutoIsfLowProfileName to "Low80",
        StringKey.ApsAutoIsfStandardProfileName to "Std105",
    )

    private fun role(overrides: Map<StringKey, String> = emptyMap()): (StringKey) -> String =
        { key -> overrides[key] ?: roles[key] ?: "" }

    @Test
    fun `the running ladder decides which role's tier is shown`() {
        // On a Low ladder profile the Low role decides: Low80 is tier B
        assertEquals("-B", restoreTierSuffix("Low70", reductionRuns = true, role = role()))
        // On a Standard ladder profile the Standard role decides: Std105 is tier B
        assertEquals("-B", restoreTierSuffix("Std110", reductionRuns = true, role = role()))
        // A different Low role moves the letter with it
        assertEquals("-C", restoreTierSuffix("Low70", reductionRuns = true, role = role(mapOf(StringKey.ApsAutoIsfLowProfileName to "Low90"))))
    }

    @Test
    fun `nothing is shown without a reduction or a ladder or a tier`() {
        assertEquals("", restoreTierSuffix("Low70", reductionRuns = false, role = role()))
        // In no ladder at all
        assertEquals("", restoreTierSuffix("Something else", reductionRuns = true, role = role()))
        assertEquals("", restoreTierSuffix("", reductionRuns = true, role = role()))
        // The role names a profile that is on no rung, so it has no tier to show
        assertEquals("", restoreTierSuffix("Low70", reductionRuns = true, role = role(mapOf(StringKey.ApsAutoIsfLowProfileName to "Handmade"))))
        // The role is not set
        assertEquals("", restoreTierSuffix("Low70", reductionRuns = true, role = role(mapOf(StringKey.ApsAutoIsfLowProfileName to ""))))
    }
}
