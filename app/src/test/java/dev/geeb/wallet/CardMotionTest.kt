package dev.geeb.wallet

import dev.geeb.wallet.ui.motion.CARD_FLIP_DURATION_MS
import dev.geeb.wallet.ui.motion.CARD_LIFT_DURATION_MS
import dev.geeb.wallet.ui.motion.CardFace
import dev.geeb.wallet.ui.motion.CardFrameBounds
import dev.geeb.wallet.ui.motion.cardFlipDurationMs
import dev.geeb.wallet.ui.motion.cardSlotElevationDp
import dev.geeb.wallet.ui.motion.cardTransitionDurationMs
import dev.geeb.wallet.ui.motion.frontNeighborShiftPx
import dev.geeb.wallet.ui.motion.interpolateCardFrame
import dev.geeb.wallet.ui.motion.resolveCardFace
import dev.geeb.wallet.ui.motion.resolveCardRotationY
import org.junit.Assert.assertEquals
import org.junit.Test

class CardMotionTest {

    @Test
    fun closingNeverShowsRevealedBackAndUsesBlankBackPastMidpoint() {
        assertEquals(
            CardFace.BLANK_BACK,
            resolveCardFace(
                flipAngleDeg = 180f,
                hasRevealedDetails = false,
                resumedFromBackground = false,
                isClosing = true,
            ),
        )
        assertEquals(
            CardFace.BLANK_BACK,
            resolveCardFace(
                flipAngleDeg = 90.1f,
                hasRevealedDetails = true,
                resumedFromBackground = true,
                isClosing = true,
            ),
        )
        assertEquals(
            CardFace.FRONT,
            resolveCardFace(
                flipAngleDeg = 90f,
                hasRevealedDetails = true,
                resumedFromBackground = false,
                isClosing = true,
            ),
        )
        assertEquals(
            CardFace.FRONT,
            resolveCardFace(
                flipAngleDeg = 45f,
                hasRevealedDetails = false,
                resumedFromBackground = false,
                isClosing = true,
            ),
        )
        assertEquals(
            CardFace.REVEALED_BACK,
            resolveCardFace(
                flipAngleDeg = 90.1f,
                hasRevealedDetails = true,
                resumedFromBackground = false,
                isClosing = false,
            ),
        )
        assertEquals(
            CardFace.REVEALED_BACK,
            resolveCardFace(
                flipAngleDeg = 0f,
                hasRevealedDetails = true,
                resumedFromBackground = true,
                isClosing = false,
            ),
        )
        assertEquals(
            CardFace.FRONT,
            resolveCardFace(
                flipAngleDeg = 150f,
                hasRevealedDetails = false,
                resumedFromBackground = false,
                isClosing = false,
            ),
        )
        assertEquals(
            CardFace.FRONT,
            resolveCardFace(
                flipAngleDeg = 90f,
                hasRevealedDetails = true,
                resumedFromBackground = false,
                isClosing = false,
            ),
        )
    }

    @Test
    fun closingPreservesCurrentFlipAngleForReverseRotation() {
        assertEquals(
            135f,
            resolveCardRotationY(
                flipAngleDeg = 135f,
                hasRevealedDetails = false,
                resumedFromBackground = false,
                isClosing = true,
            ),
            0.001f,
        )
        assertEquals(
            180f,
            resolveCardRotationY(
                flipAngleDeg = 200f,
                hasRevealedDetails = false,
                resumedFromBackground = false,
                isClosing = true,
            ),
            0.001f,
        )
        assertEquals(
            0f,
            resolveCardRotationY(
                flipAngleDeg = 140f,
                hasRevealedDetails = false,
                resumedFromBackground = false,
                isClosing = false,
            ),
            0.001f,
        )
        assertEquals(
            180f,
            resolveCardRotationY(
                flipAngleDeg = 0f,
                hasRevealedDetails = true,
                resumedFromBackground = true,
                isClosing = false,
            ),
            0.001f,
        )
        assertEquals(
            62f,
            resolveCardRotationY(
                flipAngleDeg = 62f,
                hasRevealedDetails = true,
                resumedFromBackground = false,
                isClosing = false,
            ),
            0.001f,
        )
    }

    @Test
    fun flipStartsAt380MsScalesProportionallyAndSnapsWhenMotionDisabled() {
        assertEquals(380, CARD_FLIP_DURATION_MS)
        assertEquals(380, cardFlipDurationMs(currentAngleDeg = 0f, targetAngleDeg = 180f))
        assertEquals(190, cardFlipDurationMs(currentAngleDeg = 90f, targetAngleDeg = 0f))
        assertEquals(95, cardFlipDurationMs(currentAngleDeg = 45f, targetAngleDeg = 0f))
        assertEquals(0, cardFlipDurationMs(currentAngleDeg = 180f, targetAngleDeg = 180f))
        assertEquals(0, cardFlipDurationMs(currentAngleDeg = 180f, targetAngleDeg = 0f, reduceMotion = true))

        assertEquals(CARD_LIFT_DURATION_MS, cardTransitionDurationMs(currentProgress = 0f, targetProgress = 1f))
        assertEquals(CARD_LIFT_DURATION_MS / 2, cardTransitionDurationMs(currentProgress = 0.5f, targetProgress = 0f))
        assertEquals(0, cardTransitionDurationMs(currentProgress = 1f, targetProgress = 1f))
        assertEquals(0, cardTransitionDurationMs(currentProgress = 0.7f, targetProgress = 0f, reduceMotion = true))
    }

    @Test
    fun neighborShiftAndCardFrameInterpolateContinuouslyWithoutBounce() {
        assertEquals(
            0f,
            frontNeighborShiftPx(containerHeightPx = 900f, firstNeighborStartTopPx = 200f, progress = 0f),
            0.001f,
        )
        assertEquals(
            364f,
            frontNeighborShiftPx(
                containerHeightPx = 900f,
                firstNeighborStartTopPx = 200f,
                progress = 0.5f,
                clearancePx = 28f,
            ),
            0.001f,
        )
        assertEquals(
            728f,
            frontNeighborShiftPx(
                containerHeightPx = 900f,
                firstNeighborStartTopPx = 200f,
                progress = 1.4f,
                clearancePx = 28f,
            ),
            0.001f,
        )
        assertEquals(
            0f,
            frontNeighborShiftPx(
                containerHeightPx = 900f,
                firstNeighborStartTopPx = 950f,
                progress = 1f,
                clearancePx = 28f,
            ),
            0.001f,
        )

        assertEquals(4f, cardSlotElevationDp(0), 0.001f)
        assertEquals(6f, cardSlotElevationDp(1), 0.001f)
        assertEquals(10f, cardSlotElevationDp(3), 0.001f)

        val start = CardFrameBounds(left = 20f, top = 120f, width = 372f, height = 234f, elevationDp = 4f)
        val target = CardFrameBounds(left = 20f, top = 280f, width = 372f, height = 234f, elevationDp = 24f)
        assertEquals(start, interpolateCardFrame(start, target, progress = -0.2f))
        assertEquals(target, interpolateCardFrame(start, target, progress = 1.3f))

        val mid = interpolateCardFrame(start, target, progress = 0.5f)
        assertEquals(20f, mid.left, 0.001f)
        assertEquals(200f, mid.top, 0.001f)
        assertEquals(372f, mid.width, 0.001f)
        assertEquals(234f, mid.height, 0.001f)
        assertEquals(14f, mid.elevationDp, 0.001f)
    }
}
