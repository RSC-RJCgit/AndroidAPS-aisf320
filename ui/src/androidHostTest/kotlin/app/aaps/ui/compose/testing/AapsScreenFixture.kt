package app.aaps.ui.compose.testing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import app.aaps.core.data.model.GlucoseUnit
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.resources.TextRefIdRegistry
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.BooleanNonPreferenceKey
import app.aaps.core.keys.interfaces.BooleanPreferenceKey
import app.aaps.core.keys.interfaces.DoubleNonPreferenceKey
import app.aaps.core.keys.interfaces.DoublePreferenceKey
import app.aaps.core.keys.interfaces.IntNonPreferenceKey
import app.aaps.core.keys.interfaces.IntPreferenceKey
import app.aaps.core.keys.interfaces.LongNonPreferenceKey
import app.aaps.core.keys.interfaces.LongPreferenceKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.StringNonPreferenceKey
import app.aaps.core.keys.interfaces.StringPreferenceKey
import app.aaps.core.ui.compose.AapsTheme
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.LocalDateUtil
import app.aaps.core.ui.compose.LocalDecimalFormatter
import app.aaps.core.ui.compose.LocalMasterReachable
import app.aaps.core.ui.compose.LocalPreferences
import app.aaps.core.ui.compose.LocalProfileUtil
import app.aaps.shared.tests.stubTextRefResolution
import app.aaps.ui.UiStringIds
import kotlin.math.pow
import kotlin.math.round
import kotlinx.coroutines.flow.MutableStateFlow
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RuntimeEnvironment

/**
 * The ambient environment a `:ui` screen needs before it will render in a Robolectric test.
 *
 * This is deliberately only the *environment* - the string owner registration and the
 * CompositionLocals that `AapsTheme` and the shared widgets read. It builds no ViewModel: each
 * screen has its own small builder next to it (see `TempTargetManagementViewModelFixture` and
 * `QuickLaunchConfigViewModelFixture`) so a screen only pays for the dependencies it really uses.
 *
 * Three things are needed together and each fails in a way that does not point at itself:
 *  - `TextRefIdRegistry.register("ui")`. `MainApp` does this in production. Without it every
 *    `TextRef.Named` from this module renders as its raw name, and the assertion reads
 *    "the component ... is not displayed".
 *  - a `Preferences` that answers `observe(GeneralDarkMode)`. `AapsTheme` collects it, and
 *    `LocalPreferences` has no default, so the composition throws "No Preferences provided".
 *  - a `Config`. `masterEditingEnabled()` reads `LocalConfig`, which also has no default.
 *
 * The mocks are exposed so a test can add its own stubs, and [masterReachable] lets a test render
 * the client-offline state without touching the screen.
 */
class AapsScreenFixture(
    val preferences: Preferences = mock(),
    val config: Config = mock(),
    val dateUtil: DateUtil = mock(),
    val profileUtil: ProfileUtil = mock(),
    val decimalFormatter: DecimalFormatter = mock()
) {

    /** Mirrors `NsClient.masterReachable`. Only gates anything when [config] says AAPSCLIENT. */
    var masterReachable: Boolean = true

    init {
        TextRefIdRegistry.register("ui") { name -> UiStringIds.idOf(name) }
        // Every string key answers with its own default, so a screen that reads a new one (the graph heights of
        // 3 and 4 December, say) does not fail with an NPE until somebody remembers to stub it here. These go
        // first: the stubs below name single keys, and Mockito lets a later, narrower stub win.
        whenever(preferences.get(any<StringNonPreferenceKey>())).thenAnswer { it.getArgument<StringNonPreferenceKey>(0).defaultValue }
        whenever(preferences.observe(any<StringNonPreferenceKey>())).thenAnswer { MutableStateFlow(it.getArgument<StringNonPreferenceKey>(0).defaultValue) }
        whenever(preferences.get(any<IntNonPreferenceKey>())).thenAnswer { it.getArgument<IntNonPreferenceKey>(0).defaultValue }
        whenever(preferences.observe(any<IntNonPreferenceKey>())).thenAnswer { MutableStateFlow(it.getArgument<IntNonPreferenceKey>(0).defaultValue) }
        whenever(preferences.get(any<DoubleNonPreferenceKey>())).thenAnswer { it.getArgument<DoubleNonPreferenceKey>(0).defaultValue }
        whenever(preferences.observe(any<DoubleNonPreferenceKey>())).thenAnswer { MutableStateFlow(it.getArgument<DoubleNonPreferenceKey>(0).defaultValue) }
        whenever(preferences.get(any<LongNonPreferenceKey>())).thenAnswer { it.getArgument<LongNonPreferenceKey>(0).defaultValue }
        whenever(preferences.observe(any<LongNonPreferenceKey>())).thenAnswer { MutableStateFlow(it.getArgument<LongNonPreferenceKey>(0).defaultValue) }
        whenever(preferences.get(any<BooleanNonPreferenceKey>())).thenAnswer { it.getArgument<BooleanNonPreferenceKey>(0).defaultValue }
        // get() has a separate overload per *PreferenceKey, and Kotlin picks it at the call site, so the
        // stubs above do not cover a plain StringKey / IntKey / BooleanKey read.
        whenever(preferences.get(any<StringPreferenceKey>())).thenAnswer { it.getArgument<StringPreferenceKey>(0).defaultValue }
        whenever(preferences.get(any<IntPreferenceKey>())).thenAnswer { it.getArgument<IntPreferenceKey>(0).defaultValue }
        whenever(preferences.get(any<DoublePreferenceKey>())).thenAnswer { it.getArgument<DoublePreferenceKey>(0).defaultValue }
        whenever(preferences.get(any<LongPreferenceKey>())).thenAnswer { it.getArgument<LongPreferenceKey>(0).defaultValue }
        whenever(preferences.get(any<BooleanPreferenceKey>())).thenAnswer { it.getArgument<BooleanPreferenceKey>(0).defaultValue }
        whenever(preferences.observe(any<BooleanNonPreferenceKey>())).thenAnswer { MutableStateFlow(it.getArgument<BooleanNonPreferenceKey>(0).defaultValue) }
        whenever(preferences.observe(StringKey.GeneralDarkMode)).thenReturn(MutableStateFlow("light"))
        whenever(preferences.observe(BooleanNonKey.QuickLaunchLargeButtons)).thenReturn(MutableStateFlow(false))
        whenever(preferences.observe(StringKey.OverviewLandscapeLayout)).thenReturn(MutableStateFlow("auto"))
        whenever(config.AAPSCLIENT).thenReturn(false)
        // ProfileUtil.units is non-null in the contract, so nothing guards against a mock's null.
        // The spoken description of the BG graph reads it to decide how many decimals a reading
        // takes, and an unstubbed mock put an NPE in every screen that draws a graph.
        whenever(profileUtil.units).thenReturn(GlucoseUnit.MGDL)
        // Graph axis labels go through this, and a mock's null lands as an NPE inside the chart.
        whenever(decimalFormatter.to0Decimal(any())).thenAnswer { fixed(it.arguments[0] as Double, 0) }
        whenever(decimalFormatter.to1Decimal(any())).thenAnswer { fixed(it.arguments[0] as Double, 1) }
        whenever(decimalFormatter.to2Decimal(any())).thenAnswer { fixed(it.arguments[0] as Double, 2) }
        whenever(decimalFormatter.to3Decimal(any())).thenAnswer { fixed(it.arguments[0] as Double, 3) }
        whenever(decimalFormatter.to0Decimal(any(), any())).thenAnswer { fixed(it.arguments[0] as Double, 0) + it.arguments[1] }
        whenever(decimalFormatter.to1Decimal(any(), any())).thenAnswer { fixed(it.arguments[0] as Double, 1) + it.arguments[1] }
        whenever(decimalFormatter.to2Decimal(any(), any())).thenAnswer { fixed(it.arguments[0] as Double, 2) + it.arguments[1] }
        whenever(decimalFormatter.to3Decimal(any(), any())).thenAnswer { fixed(it.arguments[0] as Double, 3) + it.arguments[1] }
    }

    private fun fixed(value: Double, decimals: Int): String {
        val rounded = round(value * 10.0.pow(decimals)) / 10.0.pow(decimals)
        return if (decimals == 0) rounded.toInt().toString() else rounded.toString()
    }

    /** Renders as a client whose master cannot be reached - the state that disables master-bound actions. */
    fun asOfflineClient() {
        whenever(config.AAPSCLIENT).thenReturn(true)
        masterReachable = false
    }

    /** Wraps [content] in the locals and the real theme, exactly as the app shell does. */
    @Composable
    fun Content(content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalPreferences provides preferences,
            LocalConfig provides config,
            LocalDateUtil provides dateUtil,
            LocalProfileUtil provides profileUtil,
            LocalDecimalFormatter provides decimalFormatter,
            LocalMasterReachable provides masterReachable
        ) {
            AapsTheme { content() }
        }
    }
}

/** Sets [content] inside the fixture's environment. Keeps the two lines out of every test. */
fun ComposeContentTestRule.setAapsContent(fixture: AapsScreenFixture, content: @Composable () -> Unit) {
    setContent { fixture.Content(content) }
}

/**
 * Makes a mocked [ResourceHelper] answer from the real Android resources.
 *
 * A ViewModel that formats text through `rh` would otherwise get `null` from an unstubbed mock, and
 * the null lands far from its cause. Answering from the resources also means a test can compare
 * against `context.getString(...)` instead of a hard coded word, so a translation edit cannot make
 * the test lie.
 */
fun stubResourcesFromRobolectric(rh: ResourceHelper) {
    val context = RuntimeEnvironment.getApplication()
    whenever(rh.gs(any<Int>())).thenAnswer { invocation ->
        context.getString(invocation.getArgument<Int>(0))
    }
    whenever(rh.gs(any<Int>(), anyVararg())).thenAnswer { invocation ->
        context.getString(invocation.getArgument<Int>(0), *invocation.arguments.drop(1).toTypedArray())
    }
    // Routes the TextRef forms the screens use back to the id stubs above.
    stubTextRefResolution(rh)
}
