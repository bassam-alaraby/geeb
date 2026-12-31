package dev.geeb.wallet.ui.motion

import kotlin.math.abs
import kotlin.math.roundToInt

const val CARD_LIFT_DURATION_MS = 260
const val CARD_FLIP_DURATION_MS = 380
const val CARD_FLIP_MIDPOINT_DEG = 90f
const val STACK_REORDER_DURATION_MS = 220
const val SETTINGS_TRANSITION_DURATION_MS = 260
const val THEME_COLOR_DURATION_MS = 220

enum class CardFace {
    FRONT,
    BLANK_BACK,
    REVEALED_BACK,
}

/**
 * Selects which side of the inspecting card may be composed.
 * Closing immediately removes the revealed back even when the card is still rotated past 90 degrees.
 */
fun resolveCardFace(
    flipAngleDeg: Float,
    hasRevealedDetails: Boolean,
    resumedFromBackground: Boolean,
    isClosing: Boolean,
): CardFace = when {
    isClosing -> if (flipAngleDeg > CARD_FLIP_MIDPOINT_DEG) CardFace.BLANK_BACK else CardFace.FRONT
    !hasRevealedDetails -> CardFace.FRONT
    resumedFromBackground || flipAngleDeg > CARD_FLIP_MIDPOINT_DEG -> CardFace.REVEALED_BACK
    else -> CardFace.FRONT
}

/**
 * Resolves the Y-axis rotation angle so dismissing a card can rotate back from its current angle
 * even after revealed payment details are immediately cleared.
 */
fun resolveCardRotationY(
    flipAngleDeg: Float,
    hasRevealedDetails: Boolean,
    resumedFromBackground: Boolean,
    isClosing: Boolean,
): Float = when {
    isClosing -> flipAngleDeg.coerceIn(0f, 180f)
    !hasRevealedDetails -> 0f
    resumedFromBackground -> 180f
    else -> flipAngleDeg.coerceIn(0f, 180f)
}

fun cardTransitionDurationMs(
    currentProgress: Float,
    targetProgress: Float,
    fullDurationMs: Int = CARD_LIFT_DURATION_MS,
    reduceMotion: Boolean = false,
): Int {
    if (reduceMotion) return 0
    val delta = abs(targetProgress - currentProgress).coerceIn(0f, 1f)
    if (delta <= 0.0001f) return 0
    return (fullDurationMs * delta).roundToInt().coerceAtLeast(1)
}

fun cardFlipDurationMs(
    currentAngleDeg: Float,
    targetAngleDeg: Float,
    fullDurationMs: Int = CARD_FLIP_DURATION_MS,
    reduceMotion: Boolean = false,
): Int {
    if (reduceMotion) return 0
    val deltaFraction = (abs(targetAngleDeg - currentAngleDeg) / 180f).coerceIn(0f, 1f)
    if (deltaFraction <= 0.0001f) return 0
    return (fullDurationMs * deltaFraction).roundToInt().coerceAtLeast(1)
}

data class CardFrameBounds(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val elevationDp: Float,
)

fun cardSlotElevationDp(index: Int): Float = (4 + index.coerceAtLeast(0) * 2).toFloat()

/**
 * Translates front neighbor cards downward out of the inspecting card's path while keeping
 * them visually in front so the inspecting card slides out from under and back under them.
 */
fun frontNeighborShiftPx(
    containerHeightPx: Float,
    firstNeighborStartTopPx: Float,
    progress: Float,
    clearancePx: Float = 0f,
): Float {
    val clamped = progress.coerceIn(0f, 1f)
    val fullShift = (containerHeightPx + clearancePx - firstNeighborStartTopPx).coerceAtLeast(0f)
    return fullShift * clamped
}

/**
 * Interpolates card position, size and shadow monotonically without overshoot or bounce.
 */
fun interpolateCardFrame(
    start: CardFrameBounds,
    target: CardFrameBounds,
    progress: Float,
): CardFrameBounds {
    val t = progress.coerceIn(0f, 1f)
    fun lerp(a: Float, b: Float): Float = a + (b - a) * t
    return CardFrameBounds(
        left = lerp(start.left, target.left),
        top = lerp(start.top, target.top),
        width = lerp(start.width, target.width),
        height = lerp(start.height, target.height),
        elevationDp = lerp(start.elevationDp, target.elevationDp),
    )
}
