package app.aaps.core.interfaces.aps

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * A stored loop result must still load after a field is added to [OapsProfileAutoIsf] (2026-12-31, per explicit
 * request).
 *
 * The class is @Serializable and a stored profile is decoded with strict Json, so a field with no default makes every
 * row written before that field fail with MissingFieldException. On 30 December `profile_target_bg` was added in the
 * morning and its default taken away in the evening, and the live phone then restarted 21 times in one hour, because
 * every result stored before that morning was unreadable.
 *
 * The test reads the serializer's own description of the class instead of decoding a row. Decoding one would need a
 * JSON with every field that has no default, around sixty of them, which would itself have to be kept up to date and
 * would fail for reasons that have nothing to do with the rule under test.
 */
class OapsProfileAutoIsfDefaultsTest {

    @Test fun theProfileTargetKeepsItsDefaultSoOlderRowsStillLoad() {
        val descriptor = OapsProfileAutoIsf.serializer().descriptor
        val index = descriptor.getElementIndex("profile_target_bg")
        assertThat(index).isAtLeast(0)
        assertThat(descriptor.isElementOptional(index)).isTrue()
    }
}
