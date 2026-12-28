package dev.geeb.wallet.ui.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import dev.geeb.wallet.R
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.ui.components.CARD_ASPECT_RATIO
import dev.geeb.wallet.ui.components.CardCornerRadius
import dev.geeb.wallet.ui.components.CardFrontView
import dev.geeb.wallet.ui.components.WalletMark
import kotlin.math.roundToInt

private const val TRANSITION_DURATION_MS = 260
private val HorizontalScreenPadding = 20.dp
private val CardPeekHeight = 80.dp
private val CenteredHintSpacing = 24.dp
private val CenteredHintReservedHeight = 56.dp

private data class CardInspectionState(
    val cardId: String,
    val startSlotRect: Rect? = null,
    val isClosing: Boolean = false,
)

/**
 * Main offline wallet screen.
 *
 * The owner's wallet starts empty and is never seeded with sample cards.
 * Demo mode is strictly transient and shows fictitious cards provided by the caller.
 */
@Composable
fun WalletScreen(
    ownerCards: List<CardFront>,
    demoCards: List<CardFront>,
    visibility: CardFrontVisibility = CardFrontVisibility(),
    modifier: Modifier = Modifier,
) {
    var isDemoMode by remember { mutableStateOf(false) }
    var inspection by remember { mutableStateOf<CardInspectionState?>(null) }
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    val slotRectsInRoot = remember { mutableStateMapOf<String, Rect>() }
    val transition = remember { Animatable(0f) }

    val displayedCards = if (isDemoMode) demoCards else ownerCards
    val activeCard = inspection?.let { state -> displayedCards.firstOrNull { it.id == state.cardId } }

    fun closeActiveCard() {
        val current = inspection ?: return
        if (current.isClosing) return
        inspection = current.copy(
            startSlotRect = slotRectsInRoot[current.cardId] ?: current.startSlotRect,
            isClosing = true,
        )
    }

    LaunchedEffect(inspection?.cardId, inspection?.isClosing) {
        val current = inspection ?: run {
            transition.snapTo(0f)
            return@LaunchedEffect
        }
        val target = if (current.isClosing) 0f else 1f
        transition.animateTo(
            targetValue = target,
            animationSpec = tween(
                durationMillis = TRANSITION_DURATION_MS,
                easing = FastOutSlowInEasing,
            ),
        )
        if (current.isClosing) {
            inspection = null
        }
    }

    BackHandler(enabled = activeCard != null && inspection?.isClosing == false) {
        closeActiveCard()
    }

    val progress = transition.value
    val density = LocalDensity.current

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .onGloballyPositioned { rootOrigin = it.positionInRoot() },
        ) {
            val containerWidth = maxWidth
            val containerHeight = maxHeight
            val maxCardWidth = (containerWidth - HorizontalScreenPadding * 2).coerceAtLeast(160.dp)
            val maxCardHeight = (containerHeight - CenteredHintReservedHeight - 32.dp).coerceAtLeast(100.dp)
            val centeredCardWidth = minOf(maxCardWidth, maxCardHeight * CARD_ASPECT_RATIO)
            val centeredCardHeight = centeredCardWidth / CARD_ASPECT_RATIO

            val backgroundSemanticsModifier = if (activeCard != null) {
                Modifier.clearAndSetSemantics {}
            } else {
                Modifier
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(backgroundSemanticsModifier),
            ) {
                WalletTopBar(
                    isDemoMode = isDemoMode,
                    onExitDemo = {
                        inspection = null
                        isDemoMode = false
                    },
                )

                if (displayedCards.isEmpty()) {
                    EmptyWalletContent(
                        onPreviewDemo = { isDemoMode = true },
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    if (isDemoMode) {
                        Text(
                            text = stringResource(R.string.demo_notice),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(horizontal = HorizontalScreenPadding)
                                .padding(bottom = 16.dp),
                        )
                    }

                    CardStack(
                        cards = displayedCards,
                        visibility = visibility,
                        activeCardId = inspection?.cardId,
                        stackTransitionProgress = progress,
                        onSlotPositioned = { id, rect -> slotRectsInRoot[id] = rect },
                        onCardTap = { card ->
                            if (inspection == null) {
                                inspection = CardInspectionState(
                                    cardId = card.id,
                                    startSlotRect = slotRectsInRoot[card.id],
                                )
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                }
            }

            if (activeCard != null) {
                val scrimDescription = stringResource(R.string.scrim_close_description)
                val centeredStateDescription = stringResource(R.string.centered_card_state_description)

                val startRect = inspection?.startSlotRect ?: Rect(
                    offset = Offset(
                        x = rootOrigin.x + with(density) { HorizontalScreenPadding.toPx() },
                        y = rootOrigin.y + with(density) { 120.dp.toPx() },
                    ),
                    size = with(density) {
                        androidx.compose.ui.geometry.Size(
                            centeredCardWidth.toPx(),
                            centeredCardHeight.toPx(),
                        )
                    },
                )

                val startLeftDp = with(density) { (startRect.left - rootOrigin.x).toDp() }
                val startTopDp = with(density) { (startRect.top - rootOrigin.y).toDp() }
                val startWidthDp = with(density) { startRect.width.toDp() }
                val startHeightDp = with(density) { startRect.height.toDp() }

                val targetLeftDp = (containerWidth - centeredCardWidth) / 2f
                val targetTopDp = ((containerHeight - CenteredHintReservedHeight - centeredCardHeight) / 2f)
                    .coerceAtLeast(16.dp)

                val currentLeftDp = lerp(startLeftDp, targetLeftDp, progress)
                val currentTopDp = lerp(startTopDp, targetTopDp, progress)
                val currentWidthDp = lerp(startWidthDp, centeredCardWidth, progress)
                val currentHeightDp = lerp(startHeightDp, centeredCardHeight, progress)
                val currentElevationDp = lerp(8.dp, 24.dp, progress)

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.68f * progress))
                        .testTag("centered_card_scrim")
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { closeActiveCard() }
                        .semantics {
                            contentDescription = scrimDescription
                            onClick(label = scrimDescription) {
                                closeActiveCard()
                                true
                            }
                        },
                )

                CardFrontView(
                    card = activeCard,
                    visibility = visibility,
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = with(density) { currentLeftDp.toPx() }.roundToInt(),
                                y = with(density) { currentTopDp.toPx() }.roundToInt(),
                            )
                        }
                        .size(width = currentWidthDp, height = currentHeightDp)
                        .shadow(
                            elevation = currentElevationDp,
                            shape = RoundedCornerShape(CardCornerRadius),
                            clip = false,
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .testTag("centered_card_front")
                        .semantics {
                            stateDescription = centeredStateDescription
                        },
                )

                val hintAlpha = ((progress - 0.45f) / 0.55f).coerceIn(0f, 1f)
                if (hintAlpha > 0f) {
                    Text(
                        text = stringResource(R.string.centered_card_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.88f * hintAlpha),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .offset {
                                IntOffset(
                                    x = 0,
                                    y = with(density) {
                                        (targetTopDp + centeredCardHeight + CenteredHintSpacing).toPx()
                                    }.roundToInt(),
                                )
                            }
                            .padding(horizontal = 32.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun WalletTopBar(
    isDemoMode: Boolean,
    onExitDemo: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = HorizontalScreenPadding, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WalletMark(
                modifier = Modifier
                    .size(28.dp)
                    .clearAndSetSemantics {},
            )
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
            if (isDemoMode) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.testTag("demo_badge"),
                ) {
                    Text(
                        text = stringResource(R.string.demo_badge),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
        }

        if (isDemoMode) {
            TextButton(
                onClick = onExitDemo,
                modifier = Modifier.testTag("demo_exit_button"),
            ) {
                Text(
                    text = stringResource(R.string.action_exit_demo),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun EmptyWalletContent(
    onPreviewDemo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp)
            .testTag("wallet_empty_state"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.size(96.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                WalletMark(
                    modifier = Modifier
                        .size(64.dp)
                        .clearAndSetSemantics {},
                )
            }
        }
        Spacer(Modifier.height(24.dp))
        Text(
            text = stringResource(R.string.empty_wallet_title),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.empty_wallet_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Button(
            onClick = onPreviewDemo,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
            modifier = Modifier.testTag("demo_open_button"),
        ) {
            Text(text = stringResource(R.string.action_preview_demo))
        }
    }
}

@Composable
private fun CardStack(
    cards: List<CardFront>,
    visibility: CardFrontVisibility,
    activeCardId: String?,
    stackTransitionProgress: Float,
    onSlotPositioned: (String, Rect) -> Unit,
    onCardTap: (CardFront) -> Unit,
    modifier: Modifier = Modifier,
) {
    val inspectLabel = stringResource(R.string.card_accessibility_action_inspect)

    BoxWithConstraints(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = HorizontalScreenPadding)
            .padding(top = 4.dp, bottom = 32.dp)
            .testTag("card_stack"),
    ) {
        val cardWidth = maxWidth
        val cardHeight = cardWidth / CARD_ASPECT_RATIO
        val totalHeight = if (cards.isEmpty()) {
            0.dp
        } else {
            cardHeight + CardPeekHeight * (cards.size - 1)
        }

        Box(
            modifier = Modifier
                .width(cardWidth)
                .height(totalHeight),
        ) {
            cards.forEachIndexed { index, card ->
                val isFloating = card.id == activeCardId
                val slotAlpha = if (isFloating) 0f else lerp(1f, 0.35f, stackTransitionProgress)
                val slotScale = if (isFloating) 1f else lerp(1f, 0.95f, stackTransitionProgress)
                val slotTop = CardPeekHeight * index

                CardFrontView(
                    card = card,
                    visibility = visibility,
                    modifier = Modifier
                        .fillMaxWidth()
                        .offset(y = slotTop)
                        .zIndex(index.toFloat())
                        .onGloballyPositioned { coordinates ->
                            onSlotPositioned(
                                card.id,
                                Rect(
                                    offset = coordinates.positionInRoot(),
                                    size = coordinates.size.toSize(),
                                ),
                            )
                        }
                        .graphicsLayer {
                            alpha = slotAlpha
                            scaleX = slotScale
                            scaleY = slotScale
                        }
                        .shadow(
                            elevation = (4 + index * 2).dp,
                            shape = RoundedCornerShape(CardCornerRadius),
                            clip = false,
                        )
                        .clickable(
                            enabled = activeCardId == null,
                            role = Role.Button,
                            onClickLabel = inspectLabel,
                        ) {
                            onCardTap(card)
                        }
                        .testTag("card_front_${card.id}"),
                )
            }
        }
    }
}
