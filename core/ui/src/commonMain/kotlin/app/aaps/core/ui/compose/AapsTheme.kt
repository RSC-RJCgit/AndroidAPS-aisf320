package app.aaps.core.ui.compose

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.StringKey
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.UiMode
import app.aaps.core.ui.compose.navigation.DarkElementColors
import app.aaps.core.ui.compose.navigation.ElementColors
import app.aaps.core.ui.compose.navigation.LightElementColors
import app.aaps.core.ui.compose.navigation.LocalElementColors
import kotlin.math.min

/**
 * Smallest-screen-width threshold (in dp) above which the device is treated as a tablet.
 * Drives both typography scaling in [AapsTheme] and the tablet layout dispatch in OverviewScreen.
 * Single source of truth — keep both call sites in sync by referencing this constant.
 */
const val TABLET_MIN_SW_DP = 600

/**
 * Width one column of a phone layout needs, in dp. The overview shows two columns from twice this
 * width on, so a phone layout always has at least this much per column.
 */
const val PHONE_COLUMN_MIN_WIDTH_DP = 360

/** The scale moves in steps of 1/[SCALE_STEPS]: resizing a desktop window then does not build a new typography for every pixel. */
private const val SCALE_STEPS = 20

/** Largest text scale, for a tablet that has the room for it: 1.5. */
private const val TABLET_MAX_SCALE_STEPS = 30

/**
 * Text scale for a screen whose sides are [shortSideDp] and [longSideDp].
 *
 * Bigger text on a tablet, but only as far as the room allows: after scaling, every column must still
 * have the [PHONE_COLUMN_MIN_WIDTH_DP] a phone layout needs. In landscape the tablet layout splits the
 * long side into two columns, so the room is the short side or half of the long side, whichever is
 * smaller. It does not depend on the orientation, so the text does not jump when the device turns.
 *
 * It used to be a fixed 1.5 from 600 dp on. A folding phone opened up is just over 600 dp, and its
 * columns, after scaling, were narrower than any phone's: words broke in the middle and the status
 * rows were cut off. This rule asks the size, not the kind of device, so the next new shape of screen
 * gets an answer that fits.
 */
fun typographyScaleFor(shortSideDp: Int, longSideDp: Int): Float {
    if (shortSideDp < TABLET_MIN_SW_DP) return 1f
    val room = min(shortSideDp, longSideDp / 2)
    // Whole numbers, rounded down, so a column is never narrower than the rule asks.
    val steps = (room * SCALE_STEPS / PHONE_COLUMN_MIN_WIDTH_DP).coerceIn(SCALE_STEPS, TABLET_MAX_SCALE_STEPS)
    return steps.toFloat() / SCALE_STEPS
}

/**
 * CompositionLocal providing the tablet typography/dimension scale factor.
 * 1f on phones, up to 1.5f on tablets, see [typographyScaleFor]. Use to scale dp dimensions
 * (icon sizes, custom shapes) so they match the scaled typography.
 */
val LocalAapsScale = compositionLocalOf { 1f }

val LocalLargeQuickLaunchLandscape = compositionLocalOf { false }

/**
 * CompositionLocal providing access to user preferences for theme configuration.
 * Used to retrieve dark mode setting and react to preference changes.
 */
val LocalPreferences = compositionLocalOf<Preferences> { error("No Preferences provided") }

/**
 * CompositionLocal providing access to DateUtil for date/time formatting.
 * Avoids threading dateUtil through multiple composable layers.
 */
val LocalDateUtil = compositionLocalOf<DateUtil> { error("No DateUtil provided") }

/**
 * CompositionLocal providing access to app configuration (build flavors, feature flags).
 * Avoids threading config through multiple composable layers.
 */
val LocalConfig = compositionLocalOf<Config> { error("No Config provided") }

/**
 * CompositionLocal providing number formatting.
 *
 * Screens used to write `"%.1f".format(value)`, which is `java.util.Formatter` and therefore JVM
 * only - and which also ignored the user's locale, so a decimal comma came out as a point. This
 * formats through the same object the rest of the app uses, and reaches deep display helpers without
 * threading it through every composable in between.
 */
val LocalDecimalFormatter = compositionLocalOf<DecimalFormatter> { error("No DecimalFormatter provided") }

/**
 * Draws this build's own app icon.
 *
 * A slot rather than an id or an [androidx.compose.ui.graphics.vector.ImageVector], because the icon
 * differs per flavour - the clients each have their own owl - and those are bitmaps, not vectors.
 * The host knows how to paint its icon; a shared screen only needs to say where it goes.
 *
 * Defaults to drawing nothing, so a preview or a screen shown outside the app shell still renders.
 */
val LocalAppIcon = compositionLocalOf<@Composable (Modifier) -> Unit> { {} }

/**
 * CompositionLocal exposing whether the master phone is currently reachable (see
 * `NsClient.masterReachable`). Defaults to `true` so master, previews, and any non-client context
 * are never gated; the main activity provides the live value on a client. A paired client uses it
 * to disable bidirectional preference rows while the master is offline.
 */
val LocalMasterReachable = compositionLocalOf { true }

/**
 * Whether this phone is paired with a master. Always true on a master. On a client it is true only
 * after a pair is stored. Defaults to true so a screen that does not provide it keeps the old lock.
 */
val LocalClientPaired = compositionLocalOf { true }

/**
 * Whether the master currently allows remote control (its stop/allow switch, see
 * `NsClient.masterControlAllowed`). Defaults to `true` (master/previews/unpaired never show the
 * distinct wording). When `false` on a client the offline banner shows a "remote control disabled"
 * message instead of the generic "unreachable" one. Editing is already gated via [LocalMasterReachable]
 * (which folds this in); this local only selects the banner wording.
 */
val LocalMasterControlAllowed = compositionLocalOf { true }

/**
 * `true` on a client set to read-only (`BooleanKey.NsClientReadOnlyClient`): its master takes no remote
 * control, for example a 3.4-based master. Editing stays off; the banner only changes from an error to a
 * plain note. Defaults to `false` (master, previews).
 */
val LocalReadOnlyClient = compositionLocalOf { false }

/**
 * Whether the user may make changes that need the master *right now*. On a master always `true` (no
 * gating). On a client, `true` only while [LocalMasterReachable] is `true` — i.e. the master is
 * reachable for the signed Client-Control channel that carries both config edits and remote actions.
 * Single source for the per-screen offline gate (`!(AAPSCLIENT && !masterReachable)`). It gates
 * master-bound action buttons. Preference rows use [settingsEditingEnabled] instead.
 * Returns `true` in `@Preview`/inspection — [LocalConfig] has no default (it would throw), and previews
 * should render the enabled, un-gated state anyway (matching the `true` defaults of the other locals).
 */
@Composable
fun masterEditingEnabled(): Boolean =
    LocalInspectionMode.current || !(LocalConfig.current.AAPSCLIENT && !LocalMasterReachable.current) ||
        // Practice mode (2026-10-19): a read-only client can go through every editor; its saves end with the read-only message
        LocalReadOnlyClient.current

/**
 * Whether preference rows may be changed. A client that is not paired yet can still edit them: the
 * value stays on this phone. A paired client still waits until the master can be reached, because
 * that edit is sent to the master. A read-only client keeps its edits on this phone too, so it can
 * always edit (2026-10-16).
 */
@Composable
fun settingsEditingEnabled(): Boolean =
    LocalInspectionMode.current || !LocalConfig.current.AAPSCLIENT || !LocalClientPaired.current || LocalMasterReachable.current ||
        LocalReadOnlyClient.current

/**
 * This phone's role on the master ([ClientRole], see `NsClient.clientRole`). Defaults to [ClientRole.Admin]: a master,
 * previews and tests are never limited; the main activity provides the live value on a client.
 */
val LocalClientRole = compositionLocalOf { ClientRole.Admin }

/**
 * [masterEditingEnabled], and this phone's role allows [role]. For controls inside a screen that both uses and defines
 * presets: "activate" needs the screen's role, "edit" needs [ClientRole.Admin]. Always `true` on a master.
 * Also `true` on a "v3 style only" client (2026-10-23, per explicit request): it keeps automations, plugin choices and
 * the like on this phone, as a v3 client does, because its master takes none of them.
 */
@Composable
fun masterEditingEnabled(role: ClientRole): Boolean =
    masterEditingEnabled() && (LocalInspectionMode.current || LocalReadOnlyClient.current || LocalClientRole.current.allows(role))

/**
 * CompositionLocal providing access to ProfileUtil for glucose unit conversions.
 * Avoids threading profileUtil through multiple composable layers.
 */
val LocalProfileUtil = compositionLocalOf<ProfileUtil> { error("No ProfileUtil provided") }

/**
 * CompositionLocal providing access to SnackbarHostState for showing snackbars.
 * Provided by Scaffold hosts (MainScreen, PluginContent) so any descendant
 * composable can show snackbars without parameter threading.
 *
 * Throws if consumed outside a provider — this is intentional to prevent
 * silent snackbar drops. If your screen is outside a Scaffold tree, prefer
 * passing the state as a parameter or hoisting events via a ViewModel flow.
 */
val LocalSnackbarHostState = compositionLocalOf<SnackbarHostState> {
    error("No SnackbarHostState provided — wrap caller in a Scaffold that provides LocalSnackbarHostState, or pass the state as a parameter")
}

/**
 * AAPS theme object providing access to custom theme colors and extensions.
 * Supplements Material 3 theme with AAPS-specific color schemes.
 *
 * **Available Color Schemes:**
 * - profileHelperColors: Colors for profile viewer and comparison screens
 * - elementColors: Colors for treatment tab icons and elements
 * - generalColors: Colors for general UI elements (IOB, COB, etc.)
 *
 * **Usage:**
 * ```kotlin
 * @Composable
 * fun MyProfileGraph() {
 *     val colors = AapsTheme.profileHelperColors
 *     LineChart(color = colors.profile1)  // Use blue for primary profile
 * }
 *
 * @Composable
 * fun MyTreatmentTab() {
 *     val colors = AapsTheme.elementColors
 *     Icon(tint = colors.bolusCarbs)  // Use orange for bolus/carbs icon
 * }
 *
 * @Composable
 * fun MyOverviewScreen() {
 *     val colors = AapsTheme.generalColors
 *     Text(color = colors.activeInsulinText)  // Use IOB color for active insulin
 * }
 * ```
 */
object AapsTheme {

    /**
     * Color scheme for profile helper, profile viewer, and profile comparison screens.
     * Provides consistent blue/red color coding for distinguishing between two profiles.
     *
     * Automatically adapts to light/dark mode based on current theme.
     *
     * @see ProfileHelperColors for detailed color assignments
     */
    val profileHelperColors: ProfileHelperColors
        @Composable
        @ReadOnlyComposable
        get() = LocalProfileHelperColors.current

    /**
     * Color scheme for basic elements.
     *
     * Automatically adapts to light/dark mode based on current theme.
     *
     */
    val elementColors: ElementColors
        @Composable
        @ReadOnlyComposable
        get() = LocalElementColors.current

    /**
     * Color scheme for general UI elements.
     * Provides colors for common elements like IOB, COB, etc.
     *
     * Automatically adapts to light/dark mode based on current theme.
     *
     * @see GeneralColors for detailed color assignments
     */
    val generalColors: GeneralColors
        @Composable
        @ReadOnlyComposable
        get() = LocalGeneralColors.current

    /**
     * Color scheme for snackbar messages.
     * Provides colors for error, warning, info, and success messages.
     *
     * Automatically adapts to light/dark mode based on current theme.
     *
     * @see SnackbarColors for detailed color assignments
     */
    val snackbarColors: SnackbarColors
        @Composable
        @ReadOnlyComposable
        get() = LocalSnackbarColors.current

    /**
     * Custom typography scale for domain-specific text styles.
     * Provides styles for BG display, treatments, chips, and section headers.
     *
     * @see AapsTypography for available text styles
     */
    val typography: AapsTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalAapsTypography.current

    /**
     * Centralized spacing and dimension constants.
     * Provides generic spacing scale and domain-specific dimensions.
     *
     * @see AapsSpacing for available values
     */
    val spacing: AapsSpacing get() = AapsSpacing
}

/**
 * Main AAPS theme wrapper that applies Material 3 theming with custom extensions.
 * Wraps content with Material 3 ColorScheme and provides AAPS-specific theme values.
 *
 * **Features:**
 * - Material 3 color scheme (light/dark mode)
 * - User preference-based theme selection (Light, Dark, System)
 * - Reactive theme switching (listens to preference changes via Flow)
 * - Custom AAPS color schemes (ProfileHelperColors)
 *
 * **Theme Modes:**
 * - LIGHT: Always use light theme
 * - DARK: Always use dark theme
 * - SYSTEM: Follow system dark mode setting
 *
 * The theme automatically updates when user changes dark mode preference in settings.
 *
 * **Usage:**
 * ```kotlin
 * setContent {
 *     AapsTheme {
 *         MyScreen()
 *     }
 * }
 * ```
 *
 * @param content The composable content to wrap with the theme
 */
@Composable
fun AapsTheme(
    content: @Composable () -> Unit
) {
    val preferences = LocalPreferences.current
    val darkModeValue by preferences.observe(StringKey.GeneralDarkMode).collectAsState()
    val uiMode = UiMode.fromString(darkModeValue)

    val lightColors = lightColorScheme()
    val darkColors = darkColorScheme(
        secondaryContainer = Color(0xFF635F6A)
    )

    val isDark = when (uiMode) {
        UiMode.LIGHT  -> false
        UiMode.DARK   -> true
        UiMode.SYSTEM -> isSystemInDarkTheme()
    }

    // Keep system bar icon color in sync with the AAPS-effective theme so
    // status/nav bar icons stay legible against the bar scrims (which use
    // colorScheme.surface). Reactive — no activity recreate needed.
    SystemBarAppearance(isDark)

    val scheme = if (isDark) darkColors else lightColors
    val profileViewerColors = if (isDark) DarkProfileHelperColors else LightProfileHelperColors
    val treatmentIconColors = if (isDark) DarkElementColors else LightElementColors
    val largeMode by preferences.observe(BooleanNonKey.QuickLaunchLargeButtons).collectAsState()
    // 2026-12-06, per explicit request: dark theme in large mode shows the insulin text blue and the acce ISF blue as white
    val generalColors = when {
        !isDark   -> LightGeneralColors
        largeMode -> DarkGeneralColors.copy(activeInsulinText = Color.White, acceIsf = Color.White)
        else      -> DarkGeneralColors
    }
    val snackbarColors = if (isDark) DarkSnackbarColors else LightSnackbarColors

    // Scale typography up on tablets, as far as the room allows. Orientation-independent.
    val typographyScale = typographyScaleFor(smallestScreenWidthDp(), longestScreenSideDp())
    val scaledMaterialTypography = remember(typographyScale) { Typography().withoutFontPadding().scaled(typographyScale) }
    val largeQuickLaunch by preferences.observe(BooleanNonKey.QuickLaunchLargeButtons).collectAsState()
    val density = LocalDensity.current
    val windowSize = LocalWindowInfo.current.containerSize
    // 2026-12-03, per explicit request: large text in the wide landscape layout only. In the split (or tablet) layout the
    // sizes stay normal. Follows the overview's layout rule: "split" needs 640 dp, "auto" splits on a tablet only.
    val landscapeLayout by preferences.observe(StringKey.OverviewLandscapeLayout).collectAsState()
    val splitFits = windowSize.width >= with(density) { 640.dp.roundToPx() }
    val splitLayout = splitFits && (landscapeLayout == "split" || (landscapeLayout != "wide" && smallestScreenWidthDp() >= TABLET_MIN_SW_DP))
    val largeLandscape = largeQuickLaunch && windowSize.width > windowSize.height &&
        windowSize.width >= with(density) { 600.dp.roundToPx() } && !splitLayout
    val themeDensity = if (largeLandscape) Density(density.density, density.fontScale * 1.5625f) else density


    CompositionLocalProvider(
        LocalProfileHelperColors provides profileViewerColors,
        LocalElementColors provides treatmentIconColors,
        LocalGeneralColors provides generalColors,
        LocalSnackbarColors provides snackbarColors,
        LocalAapsScale provides typographyScale,
        LocalLargeQuickLaunchLandscape provides largeLandscape,
        LocalDensity provides themeDensity,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = scaledMaterialTypography,
        ) {
            CompositionLocalProvider(
                LocalAapsTypography provides aapsTypography(typographyScale),
                // Bare `Text()` (e.g. the overview chips) reads LocalTextStyle, not the typography,
                // so disable font padding here too — keeps the default size, just metric-centers glyphs.
                LocalTextStyle provides LocalTextStyle.current.copy(
                    platformStyle = noFontPaddingPlatformStyle(),
                    lineHeightStyle = LineHeightStyle(
                        alignment = LineHeightStyle.Alignment.Center,
                        trim = LineHeightStyle.Trim.None
                    )
                ),
                content = content
            )
        }
    }
}
