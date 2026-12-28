package dev.geeb.wallet.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp

/**
 * Theme-adaptive, text-free wallet glyph with two cards peeking out,
 * matching the Geeb adaptive launcher icon geometry.
 */
@Composable
fun WalletMark(
    modifier: Modifier = Modifier,
    walletColor: Color = MaterialTheme.colorScheme.primary,
    frontCardColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    backCardColor: Color = MaterialTheme.colorScheme.primaryContainer,
    claspColor: Color = lerp(walletColor, Color.Black, 0.24f),
) {
    Canvas(modifier = modifier) {
        val scale = minOf(size.width / 108f, size.height / 108f)
        val offsetX = (size.width - 108f * scale) / 2f
        val offsetY = (size.height - 108f * scale) / 2f

        fun pt(x: Float, y: Float) = Offset(offsetX + x * scale, offsetY + y * scale)
        fun sz(w: Float, h: Float) = Size(w * scale, h * scale)
        fun cr(r: Float) = CornerRadius(r * scale, r * scale)

        // Back card peeking upper right
        rotate(degrees = 9f, pivot = pt(56f, 50f)) {
            drawRoundRect(
                color = backCardColor,
                topLeft = pt(35f, 28f),
                size = sz(42f, 32f),
                cornerRadius = cr(4f),
            )
        }

        // Front card peeking upper left
        rotate(degrees = -6f, pivot = pt(49f, 52f)) {
            drawRoundRect(
                color = frontCardColor,
                topLeft = pt(28f, 33f),
                size = sz(42f, 32f),
                cornerRadius = cr(4f),
            )
            drawRoundRect(
                color = claspColor.copy(alpha = 0.25f),
                topLeft = pt(28f, 33f),
                size = sz(42f, 32f),
                cornerRadius = cr(4f),
                style = Stroke(width = 1.5f * scale),
            )
        }

        // Wallet body
        drawRoundRect(
            color = walletColor,
            topLeft = pt(25f, 46f),
            size = sz(58f, 34f),
            cornerRadius = cr(6f),
        )

        // Clasp strap on right edge
        drawRoundRect(
            color = claspColor,
            topLeft = pt(62f, 57f),
            size = sz(21f, 12f),
            cornerRadius = cr(6f),
        )

        // Snap button dot
        drawCircle(
            color = frontCardColor,
            radius = 2.4f * scale,
            center = pt(68.5f, 63f),
        )
    }
}
