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
import androidx.compose.ui.graphics.Color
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
    val palette = cardPaletteFor(card.colorArgb)
    val contentColor = palette.contentColor
    val mutedContentColor = palette.mutedContentColor
    val borderColor = palette.borderColor
    val stripeColor = if (palette.isDarkCard) Color.Black.copy(alpha = 0.42f) else Color.Black.copy(alpha = 0.20f)
    val shape = RoundedCornerShape(CardCornerRadius)

    val formattedNumber = details.formattedNumber()
    val formattedExpiry = details.formattedExpiry()
    val cardholderName = details.cardholderName?.takeIf { it.isNotBlank() }
    val cvv = details.cvv?.takeIf { it.isNotBlank() }
    val accessibleDescription = buildList {
        add(
            stringResource(
                R.string.card_back_accessibility_description,
                card.label,
                formattedNumber,
                formattedExpiry,
            ),
        )
        cardholderName?.let {
            add(stringResource(R.string.card_back_accessibility_cardholder, it))
        }
        cvv?.let {
            add(stringResource(R.string.card_back_accessibility_cvv, it))
        }
    }.joinToString(separator = " ")

    Box(
        modifier = modifier
            .aspectRatio(CARD_ASPECT_RATIO)
            .clip(shape)
            .background(brush = palette.backgroundBrush)
            .border(width = 1.dp, color = borderColor, shape = shape)
            .testTag("revealed_card_back")
            .semantics(mergeDescendants = true) {
                contentDescription = accessibleDescription
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .background(stripeColor),
            )
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = card.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = mutedContentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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

                        if (cvv != null) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                horizontalAlignment = Alignment.End,
                            ) {
                                Text(
                                    text = stringResource(R.string.card_back_cvv_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = mutedContentColor,
                                )
                                Text(
                                    text = cvv,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = contentColor,
                                    modifier = Modifier.testTag("card_back_cvv"),
                                )
                            }
                        }
                    }

                    if (cardholderName != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.card_back_cardholder_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = mutedContentColor,
                            )
                            Text(
                                text = cardholderName,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = contentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("card_back_cardholder_name"),
                            )
                        }
                    }
                }
            }
        }
    }
}
