package app.aaps.ui.compose.overview.chips

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import app.aaps.core.interfaces.overview.graph.TbrState
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.ui.UiStrings

/**
 * Which way the last loop run moves insulin against the profile, shown on the IOB chip (2026-12-14, per explicit
 * request, after upstream's insulin-now chip `76788f1cfb`).
 */
enum class InsulinDirection { MORE, LESS, NONE }

/**
 * Which way the loop moves insulin now. The loop's insulin required says only "more": the algorithm sets it when the
 * loop wants more insulin than the profile gives and leaves it at 0 otherwise. So more comes from it or from an SMB of
 * the last loop run, also when the temp basal is 0 % at the same time. Otherwise the temp basal tells: below the
 * profile less, above it more, none no change. The same rule as upstream's `insulinDirection`.
 *
 * @param insulinReq the last loop run's insulin required, null when there is no recent run or it has none
 */
internal fun insulinDirection(insulinReq: Double?, smbGiven: Boolean, tbr: TbrState): InsulinDirection = when {
    smbGiven || (insulinReq ?: 0.0) > 0.0 -> InsulinDirection.MORE
    tbr == TbrState.LOW                  -> InsulinDirection.LESS
    tbr == TbrState.HIGH                 -> InsulinDirection.MORE
    else                                 -> InsulinDirection.NONE
}

/** What the icon means in words, for a screen reader. Exhaustive, so a new direction cannot go unspoken. */
internal fun InsulinDirection.toDescription(): TextRef = when (this) {
    InsulinDirection.MORE -> UiStrings.insulin_now_adds
    InsulinDirection.LESS -> UiStrings.insulin_now_removes
    InsulinDirection.NONE -> UiStrings.insulin_now_no_change
}

/**
 * A small IOB area with an arrow next to it. AAPS counts IOB against the profile basal, so the icon shows the
 * direction in which the loop moves IOB: the area rises and the arrow points up, the area falls and the arrow points
 * down, or the area is flat with an equals sign. The filled area makes it different from the BG trend arrow.
 */
internal fun InsulinDirection.icon(): ImageVector = when (this) {
    InsulinDirection.MORE -> IobUp
    InsulinDirection.LESS -> IobDown
    InsulinDirection.NONE -> IobSteady
}

/** The alpha of the icon when there is no change. A faint icon shows that there is nothing to look at. */
internal const val IOB_DIRECTION_QUIET_ALPHA = 0.55f

/** One icon in 24 units: the IOB area on the left and the arrow on the right, on the same base line. */
private fun iobIcon(name: String, shapes: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .path(fill = SolidColor(Color.Black), pathBuilder = shapes)
        .build()

private val IobUp: ImageVector by lazy {
    iobIcon("IobUp") {
        moveTo(2f, 21f)
        lineTo(2f, 17f)
        curveTo(4.5f, 17f, 6.5f, 15f, 8.5f, 13.5f)
        curveTo(10f, 12.4f, 11.5f, 12f, 13f, 12f)
        lineTo(13f, 21f)
        close()
        moveTo(18.5f, 3f)
        lineTo(23f, 9f)
        lineTo(20f, 9f)
        lineTo(20f, 21f)
        lineTo(17f, 21f)
        lineTo(17f, 9f)
        lineTo(14f, 9f)
        close()
    }
}

private val IobDown: ImageVector by lazy {
    iobIcon("IobDown") {
        moveTo(2f, 21f)
        lineTo(2f, 12f)
        curveTo(3.5f, 12f, 5f, 12.4f, 6.5f, 13.5f)
        curveTo(8.5f, 15f, 10.5f, 17f, 13f, 17f)
        lineTo(13f, 21f)
        close()
        moveTo(18.5f, 21f)
        lineTo(23f, 15f)
        lineTo(20f, 15f)
        lineTo(20f, 3f)
        lineTo(17f, 3f)
        lineTo(17f, 15f)
        lineTo(14f, 15f)
        close()
    }
}

private val IobSteady: ImageVector by lazy {
    iobIcon("IobSteady") {
        moveTo(2f, 21f)
        lineTo(2f, 15f)
        lineTo(13f, 15f)
        lineTo(13f, 21f)
        close()
        equalsBar(top = 11f)
        equalsBar(top = 16f)
    }
}

/** One bar of the equals sign: 8 units long, 2.6 units high, with round ends. */
private fun PathBuilder.equalsBar(top: Float) {
    val radius = 1.3f
    moveTo(15f + radius, top)
    lineTo(23f - radius, top)
    arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 23f - radius, y1 = top + 2 * radius)
    lineTo(15f + radius, top + 2 * radius)
    arcTo(radius, radius, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 15f + radius, y1 = top)
    close()
}
