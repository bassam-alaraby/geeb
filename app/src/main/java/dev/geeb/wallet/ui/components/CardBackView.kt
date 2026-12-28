package dev.geeb.wallet.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.geeb.wallet.R
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardPaymentDetails

/**
 * Displays decrypted card back payment details.
 * Must only be composed after authentication succeeds and the flip passes halfway.
 */
@Composable
fun CardBackView(
    card: CardFront,
    details: CardPaymentDetails,
    modifier: Modifier = Modifier,
) {
    val baseColor = Color(card.colorArgb)
    val isDarkCard = baseColor.luminance() < 0.45f
    val contentColor = if (isDarkCard) Color(0xFFF4F7F5) else Color(0xFF151C18)
    val mutedContentColor = contentColor.copy(alpha = if (isDarkCard) 0.72f else 0.68f)
    val borderColor = if (isDarkCard) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.12f)
    val stripeColor = if (isDarkCard) Color.Black.copy(alpha = 0.42f) else Color.Black.copy(alpha = 0.20f)

    val topShade = lerp(baseColor, Color.Black, if (isDarkCard) 0.18f else 0.06f)
    val bottomShade = lerp(baseColor, Color.Black, if (isDarkCard) 0.34f else 0.16f)
    val shape = RoundedCornerShape(CardCornerRadius)

    val formattedNumber = details.formattedNumber()
    val formattedExpiry = details.formattedExpiry()
    val accessibleDescription = stringResource(
        R.string.card_back_accessibility_description,
        card.label,
        formattedNumber,
        formattedExpiry,
    )

    Box(
        modifier = modifier
            .aspectRatio(CARD_ASPECT_RATIO)
            .clip(shape)
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(topShade, baseColor, bottomShade),
                    start = Offset.Zero,
                    end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
                ),
            )
            .border(width = 1.dp, color = borderColor, shape = shape)
            .testTag("revealed_card_back")
            .semantics(mergeDescendants = true) {
                contentDescription = accessibleDescription
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Spacer(Modifier.height(18.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(stripeColor),
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = card.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = mutedContentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.card_back_number_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = mutedContentColor,
                        )
                        Text(
                            text = formattedNumber,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.8.sp,
                                fontFeatureSettings = "tnum",
                            ),
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("card_back_number"),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.card_back_expiry_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = mutedContentColor,
                            )
                            Text(
                                text = formattedExpiry,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = contentColor,
                                modifier = Modifier.testTag("card_back_expiry"),
                            )
                        }
                    }
                }
            }
        }
    }
}
