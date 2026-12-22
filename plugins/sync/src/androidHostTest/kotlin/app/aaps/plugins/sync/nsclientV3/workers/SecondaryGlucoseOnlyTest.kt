package app.aaps.plugins.sync.nsclientV3.workers

import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.objects.workflow.WorkOutcome
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class SecondaryGlucoseOnlyTest {

    @Test
    fun fullRoundDoesNotFallBackToMealsWhenBothGlucoseSourcesAreOff() = runTest {
        val preferences = mock<Preferences>()
        whenever(preferences.get(BooleanKey.NsClientSecondaryEnabled)).thenReturn(true)
        whenever(preferences.get(BooleanKey.NsClientSecondaryGlucoseOnly)).thenReturn(true)
        val runner = LoadSecondaryTreatmentsRunner(
            mock(), mock(), preferences, mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock(), mock()
        )
        assertEquals(WorkOutcome.Skipped("Glucose is not taken from the secondary NS"), runner.run())
        verify(preferences, never()).get(StringKey.NsClientSecondaryUrl)
    }
}
