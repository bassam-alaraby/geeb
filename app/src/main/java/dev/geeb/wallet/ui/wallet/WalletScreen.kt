package dev.geeb.wallet.ui.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import dev.geeb.wallet.R
import dev.geeb.wallet.data.RenameTagResult
import dev.geeb.wallet.model.AppThemeMode
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.model.CardPaymentDetails
import dev.geeb.wallet.model.NewCardInput
import dev.geeb.wallet.model.collectUniqueTags
import dev.geeb.wallet.model.filterCardsByTag
import dev.geeb.wallet.model.isExpired
import dev.geeb.wallet.model.tagKey
import dev.geeb.wallet.security.CardCopyField
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.security.RevealStatusNotice
import dev.geeb.wallet.security.VisibilityStatusNotice
import dev.geeb.wallet.security.valueForCopy
import dev.geeb.wallet.ui.components.CARD_ASPECT_RATIO
import dev.geeb.wallet.ui.components.CardBackView
import dev.geeb.wallet.ui.components.CardCornerRadius
import dev.geeb.wallet.ui.components.CardFrontView
import dev.geeb.wallet.ui.components.WalletMark
import kotlinx.coroutines.delay
import java.time.YearMonth
import kotlin.math.roundToInt

private const val TRANSITION_DURATION_MS = 260
private const val FLIP_DURATION_MS = 320
private const val COPY_CONFIRMATION_DURATION_MS = 2_500L
private val HorizontalScreenPadding = 20.dp
private val CardPeekHeight = 80.dp
private val CenteredActionSpacing = 24.dp
private val CenteredActionReservedHeight = 128.dp

private data class CopyFeedbackState(
    val field: CardCopyField? = null,
    val failed: Boolean = false,
    val version: Long = 0L,
)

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
    walletLoadError: Boolean = false,
    onAddCard: ((NewCardInput) -> Unit)? = null,
    onUpdateCard: ((cardId: String, input: NewCardInput) -> Unit)? = null,
    revealController: RevealSessionController = remember { RevealSessionController() },
    onRequestFlipCard: ((CardFront) -> Unit)? = null,
    onCopyField: ((CardCopyField, String) -> Boolean)? = null,
    onRequestDeleteCard: ((CardFront) -> Unit)? = null,
    onRenameTag: ((oldName: String, newName: String) -> RenameTagResult)? = null,
    onDeleteTag: ((tagName: String) -> Boolean)? = null,
    onRequestVisibilityChange: ((
        requested: CardFrontVisibility,
        onResult: (VisibilityStatusNotice?) -> Unit,
    ) -> Unit)? = null,
    onReorderCards: ((orderedIds: List<String>) -> Unit)? = null,
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    onThemeModeChange: ((AppThemeMode) -> Unit)? = null,
    onOpenSupport: (() -> Unit)? = null,
    onOpenSourceCode: (() -> Unit)? = null,
    installedVersion: String? = null,
    updateStatus: String? = null,
    hasUpdateIndicator: Boolean = false,
    onOpenUpdates: (() -> Unit)? = null,
    currentMonth: YearMonth = YearMonth.now(),
    modifier: Modifier = Modifier,
) {
    var isDemoMode by remember { mutableStateOf(false) }
    var isAddingCard by remember { mutableStateOf(false) }
    var isSettingsOpen by remember { mutableStateOf(false) }
    var selectedTag by remember { mutableStateOf<String?>(null) }
    var inspection by remember { mutableStateOf<CardInspectionState?>(null) }
    var copyFeedback by remember { mutableStateOf<CopyFeedbackState?>(null) }
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    val slotRectsInRoot = remember { mutableStateMapOf<String, Rect>() }
    val transition = remember { Animatable(0f) }
    val flipAngle = remember { Animatable(0f) }

    val revealState = revealController.state
    val displayedCards = if (isDemoMode) demoCards else ownerCards
    val availableTags = remember(displayedCards) { collectUniqueTags(displayedCards) }
    val ownerTags = remember(ownerCards) { collectUniqueTags(ownerCards) }
    val visibleCards = remember(displayedCards, selectedTag) {
        filterCardsByTag(displayedCards, selectedTag)
    }
    val activeCard = inspection?.let { state -> visibleCards.firstOrNull { it.id == state.cardId } }

    LaunchedEffect(availableTags, selectedTag) {
        val current = selectedTag ?: return@LaunchedEffect
        val key = tagKey(current)
        val match = availableTags.firstOrNull { tagKey(it) == key }
        if (match == null) {
            selectedTag = null
        } else if (match != current) {
            selectedTag = match
        }
    }

    fun closeActiveCard() {
        val current = inspection ?: return
        if (current.isClosing) return
        revealController.closeCard()
        inspection = current.copy(
            startSlotRect = slotRectsInRoot[current.cardId] ?: current.startSlotRect,
            isClosing = true,
        )
    }

    LaunchedEffect(inspection?.cardId, visibleCards) {
        val current = inspection ?: return@LaunchedEffect
        if (visibleCards.none { it.id == current.cardId }) {
            revealController.closeCard()
            inspection = null
        }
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

    LaunchedEffect(revealState.isRevealed, revealState.resumedFromBackground) {
        if (revealState.isRevealed) {
            if (revealState.resumedFromBackground) {
                flipAngle.snapTo(180f)
            } else {
                flipAngle.snapTo(0f)
                flipAngle.animateTo(
                    targetValue = 180f,
                    animationSpec = tween(
                        durationMillis = FLIP_DURATION_MS,
                        easing = FastOutSlowInEasing,
                    ),
                )
            }
        } else {
            flipAngle.snapTo(0f)
        }
    }

    LaunchedEffect(revealState.isRevealed, revealState.interactionVersion) {
        while (revealController.state.isRevealed) {
            val remainingMs = revealController.remainingInactivityMs() ?: break
            if (remainingMs <= 0L) {
                revealController.checkInactivity()
                break
            }
            delay(remainingMs)
            revealController.checkInactivity()
        }
    }

    LaunchedEffect(copyFeedback?.version) {
        if (copyFeedback != null) {
            delay(COPY_CONFIRMATION_DURATION_MS)
            copyFeedback = null
        }
    }

    LaunchedEffect(inspection?.cardId, revealState.isRevealed) {
        if (inspection == null || !revealState.isRevealed) {
            copyFeedback = null
        }
    }

    val editingDetails = revealState.revealedDetails?.takeIf { revealState.isEditing }
    val editingCard = editingDetails?.let { details -> ownerCards.find { it.id == details.cardId } }
    if ((isAddingCard && onAddCard != null) ||
        (editingCard != null && onUpdateCard != null)
    ) {
        fun closeEditor() {
            isAddingCard = false
            revealController.closeCard()
        }
        AddCardScreen(
            onSaveCard = { input ->
                if (editingCard == null) {
                    onAddCard?.invoke(input)
                } else {
                    if (!revealController.recordUserInteraction()) return@AddCardScreen
                    onUpdateCard?.invoke(editingCard.id, input)
                }
                closeEditor()
            },
            onClose = ::closeEditor,
            onInput = { if (editingCard != null) revealController.recordUserInteraction() },
            initialInput = if (editingCard != null) {
                editingCard.toEditableInput(editingDetails)
            } else null,
            existingTags = ownerTags,
            visibility = visibility,
            modifier = modifier,
        )
        return
    }

    val canOpenSettings = !isDemoMode && onRenameTag != null && onDeleteTag != null
    if (isSettingsOpen && canOpenSettings) {
        SettingsScreen(
            ownerCards = ownerCards,
            visibility = visibility,
            onRequestVisibilityChange = onRequestVisibilityChange,
            onRenameTag = { oldName, newName ->
                val result = onRenameTag(oldName, newName)
                val activeTag = selectedTag
                if (result is RenameTagResult.Renamed &&
                    activeTag != null &&
                    tagKey(activeTag) == tagKey(result.oldName)
                ) {
                    selectedTag = result.newName
                }
                result
            },
            onDeleteTag = { tagName ->
                val deleted = onDeleteTag(tagName)
                val activeTag = selectedTag
                if (deleted && activeTag != null && tagKey(activeTag) == tagKey(tagName)) {
                    selectedTag = null
                }
                deleted
            },
            onClose = { isSettingsOpen = false },
            themeMode = themeMode,
            onThemeModeChange = onThemeModeChange,
            onOpenSupport = onOpenSupport,
            onOpenSourceCode = onOpenSourceCode,
            installedVersion = installedVersion,
            updateStatus = updateStatus,
            hasUpdateIndicator = hasUpdateIndicator,
            onOpenUpdates = onOpenUpdates,
            modifier = modifier,
        )
        return
    }

    BackHandler(enabled = activeCard != null && inspection?.isClosing == false) {
        closeActiveCard()
    }

    val progress = transition.value
    val density = LocalDensity.current
    val canFlipActiveCard = activeCard != null && !isDemoMode && onRequestFlipCard != null
    val canDeleteActiveCard = canFlipActiveCard && onRequestDeleteCard != null
    val canEditActiveCard = canFlipActiveCard && onUpdateCard != null
    val hasActiveCardActions = canDeleteActiveCard || canEditActiveCard
    val activeRevealedDetails = if (
        canFlipActiveCard &&
        revealState.revealedDetails?.cardId == activeCard?.id
    ) {
        revealState.revealedDetails
    } else {
        null
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .pointerInput(revealState.isRevealed) {
                    if (!revealState.isRevealed) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val hasInteraction = event.type == PointerEventType.Press ||
                                event.type == PointerEventType.Scroll ||
                                event.changes.any { it.pressed != it.previousPressed }
                            if (hasInteraction) {
                                revealController.recordUserInteraction()
                            }
                        }
                    }
                }
                .onPreviewKeyEvent { keyEvent ->
                    if (revealState.isRevealed && keyEvent.type == KeyEventType.KeyDown) {
                        revealController.recordUserInteraction()
                    }
                    false
                }
                .onGloballyPositioned { rootOrigin = it.positionInRoot() },
        ) {
            val containerWidth = maxWidth
            val containerHeight = maxHeight
            val maxCardWidth = (containerWidth - HorizontalScreenPadding * 2).coerceAtLeast(160.dp)
            val maxCardHeight = (containerHeight - CenteredActionReservedHeight - 32.dp).coerceAtLeast(100.dp)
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
                    hasUpdateIndicator = hasUpdateIndicator,
                    onExitDemo = {
                        revealController.closeCard()
                        inspection = null
                        selectedTag = null
                        isDemoMode = false
                    },
                    onOpenSettings = if (canOpenSettings) {
                        {
                            revealController.closeCard()
                            inspection = null
                            isSettingsOpen = true
                        }
                    } else {
                        null
                    },
                )

                if (walletLoadError && !isDemoMode) {
                    WalletErrorContent(
                        modifier = Modifier.weight(1f),
                    )
                } else if (displayedCards.isEmpty()) {
                    EmptyWalletContent(
                        onPreviewDemo = {
                            selectedTag = null
                            isDemoMode = true
                        },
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
                                .padding(bottom = 12.dp),
                        )
                    }

                    if (availableTags.isNotEmpty()) {
                        TagFilterBar(
                            tags = availableTags,
                            selectedTag = selectedTag,
                            onSelectTag = { selectedTag = it },
                        )
                    }

                    CardStack(
                        cards = visibleCards,
                        visibility = visibility,
                        activeCardId = inspection?.cardId,
                        stackTransitionProgress = progress,
                        reorderEnabled = !isDemoMode &&
                            selectedTag == null &&
                            onReorderCards != null &&
                            visibleCards.size > 1,
                        onReorderCards = onReorderCards,
                        onSlotPositioned = { id, rect -> slotRectsInRoot[id] = rect },
                        onCardTap = { card ->
                            if (inspection == null) {
                                if (!isDemoMode) {
                                    revealController.openCard(card.id)
                                }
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

            if (activeCard == null && !isDemoMode && onAddCard != null && !walletLoadError) {
                val addCardLabel = stringResource(R.string.action_add_card)
                FloatingActionButton(
                    onClick = { isAddingCard = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = 20.dp, vertical = 24.dp)
                        .testTag("add_card_fab")
                        .semantics { contentDescription = addCardLabel },
                ) {
                    PlusIcon(
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .size(24.dp)
                            .clearAndSetSemantics {},
                    )
                }
            }

            if (activeCard != null) {
                val scrimDescription = stringResource(R.string.scrim_close_description)
                val activeCardRevealed = activeRevealedDetails != null &&
                    (revealState.resumedFromBackground || flipAngle.value > 90f)
                val centeredStateDescription = stringResource(
                    if (activeCardRevealed) {
                        R.string.revealed_card_state_description
                    } else {
                        R.string.centered_card_state_description
                    },
                )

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
                val targetTopDp = ((containerHeight - CenteredActionReservedHeight - centeredCardHeight) / 2f)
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

                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = with(density) { currentLeftDp.toPx() }.roundToInt(),
                                y = with(density) { currentTopDp.toPx() }.roundToInt(),
                            )
                        }
                        .size(width = currentWidthDp, height = currentHeightDp)
                        .graphicsLayer {
                            rotationY = when {
                                activeRevealedDetails == null -> 0f
                                revealState.resumedFromBackground -> 180f
                                else -> flipAngle.value
                            }
                            cameraDistance = 12f * density.density
                        }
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
                ) {
                    if (activeCardRevealed) {
                        val handleCopyField: ((CardCopyField) -> Unit)? = onCopyField?.let { copy ->
                            { field ->
                                if (revealController.recordUserInteraction()) {
                                    val value = activeRevealedDetails.valueForCopy(field)
                                    if (value != null) {
                                        val copied = copy(field, value)
                                        copyFeedback = CopyFeedbackState(
                                            field = if (copied) field else null,
                                            failed = !copied,
                                            version = (copyFeedback?.version ?: 0L) + 1L,
                                        )
                                    }
                                }
                            }
                        }
                        CardBackView(
                            card = activeCard,
                            details = activeRevealedDetails,
                            onCopyField = handleCopyField,
                            onEditClick = if (canEditActiveCard) {
                                {
                                    if (revealController.beginEditing(activeCard.id)) {
                                        inspection = null
                                    }
                                }
                            } else {
                                null
                            },
                            onDeleteClick = if (canDeleteActiveCard) {
                                { revealController.requestDeleteConfirmation(activeCard.id) }
                            } else {
                                null
                            },
                            onMenuExpandedChange = if (hasActiveCardActions) {
                                revealController::setOverflowMenuOpen
                            } else {
                                null
                            },
                            isExpired = activeRevealedDetails.isExpired(currentMonth),
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { rotationY = 180f },
                        )
                    } else {
                        CardFrontView(
                            card = activeCard,
                            visibility = visibility,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                val controlsAlpha = ((progress - 0.45f) / 0.55f).coerceIn(0f, 1f)
                if (controlsAlpha > 0f) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .offset {
                                IntOffset(
                                    x = 0,
                                    y = with(density) {
                                        (targetTopDp + centeredCardHeight + CenteredActionSpacing).toPx()
                                    }.roundToInt(),
                                )
                            }
                            .graphicsLayer { alpha = controlsAlpha }
                            .padding(horizontal = 32.dp),
                    ) {
                        if (canFlipActiveCard && activeRevealedDetails == null && inspection?.isClosing == false) {
                            Button(
                                onClick = { onRequestFlipCard?.invoke(activeCard) },
                                enabled = !revealState.isAuthenticating && !revealState.isAuthenticatingForDelete,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                                modifier = Modifier.testTag("flip_card_button"),
                            ) {
                                Text(text = stringResource(R.string.action_flip_card))
                            }

                            revealState.statusNotice?.let { notice ->
                                Text(
                                    text = stringResource(notice.messageRes()),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = Color.White.copy(alpha = 0.92f),
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.testTag("reveal_status_notice"),
                                )
                            }
                        }

                        if (activeCardRevealed) {
                            copyFeedback?.let { feedback ->
                                val messageRes = if (feedback.failed) {
                                    R.string.copy_failed
                                } else {
                                    feedback.field?.confirmedMessageRes
                                }
                                if (messageRes != null) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = Color.Black.copy(alpha = 0.72f),
                                        modifier = Modifier
                                            .testTag("copy_confirmation")
                                            .semantics {
                                                liveRegion = LiveRegionMode.Polite
                                            },
                                    ) {
                                        Text(
                                            text = stringResource(messageRes),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = Color.White,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = stringResource(R.string.centered_card_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.88f),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                val deleteTargetCard = revealState.deleteConfirmationCardId?.let { id ->
                    if (!isDemoMode && onRequestDeleteCard != null) {
                        ownerCards.firstOrNull { it.id == id }
                    } else {
                        null
                    }
                }
                if (deleteTargetCard != null) {
                    AlertDialog(
                        onDismissRequest = { revealController.cancelDeleteConfirmation() },
                        title = {
                            Text(text = stringResource(R.string.delete_card_dialog_title, deleteTargetCard.label))
                        },
                        text = {
                            Text(text = stringResource(R.string.delete_card_dialog_body, deleteTargetCard.label))
                        },
                        confirmButton = {
                            TextButton(
                                onClick = { onRequestDeleteCard?.invoke(deleteTargetCard) },
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error,
                                ),
                                modifier = Modifier.testTag("delete_card_confirm_button"),
                            ) {
                                Text(text = stringResource(R.string.action_delete))
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = { revealController.cancelDeleteConfirmation() },
                                modifier = Modifier.testTag("delete_card_cancel_button"),
                            ) {
                                Text(text = stringResource(R.string.action_cancel))
                            }
                        },
                        modifier = Modifier.testTag("delete_card_confirmation_dialog"),
                    )
                }
            }
        }
    }
}

private fun CardFront.toEditableInput(details: CardPaymentDetails): NewCardInput = NewCardInput(
    label = label,
    number = details.number,
    expiryMonth = details.expiryMonth,
    expiryYear = details.expiryYear,
    network = network,
    colorArgb = colorArgb,
    cardholderName = details.cardholderName,
    cvv = details.cvv,
    tags = tags,
)

private fun RevealStatusNotice.messageRes(): Int = when (this) {
    RevealStatusNotice.AUTH_CANCELLED -> R.string.reveal_notice_cancelled
    RevealStatusNotice.AUTH_FAILED -> R.string.reveal_notice_failed
    RevealStatusNotice.DELETE_CANCELLED -> R.string.delete_notice_cancelled
    RevealStatusNotice.DELETE_FAILED -> R.string.delete_notice_failed
    RevealStatusNotice.SECURE_AUTH_UNAVAILABLE -> R.string.reveal_notice_auth_unavailable
    RevealStatusNotice.KEY_INVALIDATED -> R.string.reveal_notice_key_invalidated
    RevealStatusNotice.KEY_UNAVAILABLE -> R.string.reveal_notice_key_unavailable
    RevealStatusNotice.DATA_ERROR -> R.string.reveal_notice_data_error
}

@Composable
private fun WalletTopBar(
    isDemoMode: Boolean,
    hasUpdateIndicator: Boolean = false,
    onExitDemo: () -> Unit,
    onOpenSettings: (() -> Unit)? = null,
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
        } else if (onOpenSettings != null) {
            val settingsLabel = stringResource(
                if (hasUpdateIndicator) {
                    R.string.action_settings_update_available
                } else {
                    R.string.action_settings
                },
            )
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier
                    .testTag("settings_button")
                    .semantics { contentDescription = settingsLabel },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    SettingsSlidersIcon(
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier
                            .size(22.dp)
                            .clearAndSetSemantics {},
                    )
                    if (hasUpdateIndicator) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 3.dp, y = (-2).dp)
                                .size(8.dp)
                                .background(
                                    color = MaterialTheme.colorScheme.primary,
                                    shape = CircleShape,
                                )
                                .testTag("settings_update_indicator")
                                .clearAndSetSemantics {},
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TagFilterBar(
    tags: List<String>,
    selectedTag: String?,
    onSelectTag: (String?) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = HorizontalScreenPadding)
            .padding(bottom = 10.dp)
            .testTag("tag_filter_row"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = selectedTag == null,
            onClick = { onSelectTag(null) },
            label = { Text(text = stringResource(R.string.tag_filter_all)) },
            modifier = Modifier.testTag("tag_filter_all"),
        )
        tags.forEach { tag ->
            val key = tagKey(tag)
            val isSelected = selectedTag != null && tagKey(selectedTag) == key
            FilterChip(
                selected = isSelected,
                onClick = { onSelectTag(if (isSelected) null else tag) },
                label = { Text(text = tag) },
                modifier = Modifier.testTag("tag_filter_$key"),
            )
        }
    }
}

@Composable
private fun SettingsSlidersIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.9.dp.toPx()
        val left = size.width * 0.14f
        val right = size.width * 0.86f
        val knobRadius = 2.6.dp.toPx()
        val rows = listOf(0.24f to 0.36f, 0.50f to 0.66f, 0.76f to 0.42f)
        rows.forEach { (yFraction, knobFraction) ->
            val y = size.height * yFraction
            val knobX = size.width * knobFraction
            drawLine(
                color = color,
                start = Offset(left, y),
                end = Offset((knobX - knobRadius - 1.dp.toPx()).coerceAtLeast(left), y),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = Offset((knobX + knobRadius + 1.dp.toPx()).coerceAtMost(right), y),
                end = Offset(right, y),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = color,
                radius = knobRadius,
                center = Offset(knobX, y),
                style = Stroke(width = stroke),
            )
        }
    }
}

@Composable
private fun WalletErrorContent(
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp)
            .testTag("wallet_error_state"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.error_wallet_load_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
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
    reorderEnabled: Boolean,
    onReorderCards: ((List<String>) -> Unit)?,
    onSlotPositioned: (String, Rect) -> Unit,
    onCardTap: (CardFront) -> Unit,
    modifier: Modifier = Modifier,
) {
    val inspectLabel = stringResource(R.string.card_accessibility_action_inspect)
    val density = LocalDensity.current
    val hapticFeedback = LocalHapticFeedback.current
    val peekPx = with(density) { CardPeekHeight.toPx() }
    val canDrag = reorderEnabled && activeCardId == null

    var draggingCardId by remember { mutableStateOf<String?>(null) }
    var dragStartIndex by remember { mutableIntStateOf(0) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var workingOrder by remember { mutableStateOf<List<String>?>(null) }

    val currentCards by rememberUpdatedState(cards)
    val currentOnReorder by rememberUpdatedState(onReorderCards)

    LaunchedEffect(canDrag) {
        if (!canDrag) {
            draggingCardId = null
            workingOrder = null
            dragOffsetY = 0f
        }
    }

    val displayedCards = remember(cards, workingOrder, draggingCardId) {
        val activeOrder = if (draggingCardId != null) workingOrder else null
        if (activeOrder == null) {
            cards
        } else {
            val byId = cards.associateBy { it.id }
            activeOrder.mapNotNull { byId[it] }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .verticalScroll(rememberScrollState(), enabled = draggingCardId == null)
            .padding(horizontal = HorizontalScreenPadding)
            .padding(top = 4.dp, bottom = 96.dp)
            .testTag("card_stack"),
    ) {
        val cardWidth = maxWidth
        val cardHeight = cardWidth / CARD_ASPECT_RATIO
        val totalHeight = if (displayedCards.isEmpty()) {
            0.dp
        } else {
            cardHeight + CardPeekHeight * (displayedCards.size - 1)
        }

        Box(
            modifier = Modifier
                .width(cardWidth)
                .height(totalHeight),
        ) {
            displayedCards.forEachIndexed { index, card ->
                key(card.id) {
                    val isFloating = card.id == activeCardId
                    val isDragged = card.id == draggingCardId
                    val slotAlpha = if (isFloating) 0f else lerp(1f, 0.35f, stackTransitionProgress)
                    val slotScale = when {
                        isDragged -> 1.03f
                        isFloating -> 1f
                        else -> lerp(1f, 0.95f, stackTransitionProgress)
                    }
                    val targetSlotTop = CardPeekHeight * index
                    val animatedSlotTop by animateDpAsState(
                        targetValue = targetSlotTop,
                        label = "card_slot_top",
                    )
                    val visualOffsetYPx = if (isDragged) {
                        (dragStartIndex * peekPx).roundToInt()
                    } else {
                        with(density) { animatedSlotTop.roundToPx() }
                    }
                    val dragModifier = if (canDrag) {
                        Modifier.pointerInput(card.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    val initialOrder = currentCards.map { it.id }
                                    val startIdx = initialOrder.indexOf(card.id)
                                    if (startIdx >= 0) {
                                        draggingCardId = card.id
                                        dragStartIndex = startIdx
                                        dragOffsetY = 0f
                                        workingOrder = initialOrder
                                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val order = workingOrder ?: return@detectDragGesturesAfterLongPress
                                    val maxOffsetPx = (order.lastIndex.coerceAtLeast(0)) * peekPx
                                    val clampedY = (dragStartIndex * peekPx + dragOffsetY + dragAmount.y)
                                        .coerceIn(0f, maxOffsetPx)
                                    dragOffsetY = clampedY - dragStartIndex * peekPx
                                    val targetIndex = (clampedY / peekPx)
                                        .roundToInt()
                                        .coerceIn(0, order.lastIndex)
                                    val currentIndex = order.indexOf(card.id)
                                    if (currentIndex >= 0 && targetIndex != currentIndex) {
                                        val nextOrder = order.toMutableList()
                                        nextOrder.removeAt(currentIndex)
                                        nextOrder.add(targetIndex, card.id)
                                        workingOrder = nextOrder
                                    }
                                },
                                onDragEnd = {
                                    val finalOrder = workingOrder
                                    val originalOrder = currentCards.map { it.id }
                                    draggingCardId = null
                                    workingOrder = null
                                    dragOffsetY = 0f
                                    if (finalOrder != null && finalOrder != originalOrder) {
                                        currentOnReorder?.invoke(finalOrder)
                                    }
                                },
                                onDragCancel = {
                                    draggingCardId = null
                                    workingOrder = null
                                    dragOffsetY = 0f
                                },
                            )
                        }
                    } else {
                        Modifier
                    }

                    // Keep the gesture anchor fixed at its starting slot so pointer deltas never oscillate.
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset { IntOffset(x = 0, y = visualOffsetYPx) }
                            .zIndex(if (isDragged) displayedCards.size.toFloat() + 1f else index.toFloat())
                            .then(dragModifier),
                    ) {
                        CardFrontView(
                            card = card,
                            visibility = visibility,
                            modifier = Modifier
                                .fillMaxWidth()
                                .offset {
                                    IntOffset(
                                        x = 0,
                                        y = if (isDragged) dragOffsetY.roundToInt() else 0,
                                    )
                                }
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
                                    elevation = if (isDragged) 16.dp else (4 + index * 2).dp,
                                    shape = RoundedCornerShape(CardCornerRadius),
                                    clip = false,
                                )
                                .clickable(
                                    enabled = activeCardId == null && draggingCardId == null,
                                    role = Role.Button,
                                    onClickLabel = inspectLabel,
                                ) {
                                    if (draggingCardId == null) {
                                        onCardTap(card)
                                    }
                                }
                                .testTag("card_front_${card.id}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlusIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 2.4.dp.toPx()
        val inset = 4.dp.toPx()
        drawLine(
            color = color,
            start = Offset(size.width / 2f, inset),
            end = Offset(size.width / 2f, size.height - inset),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        drawLine(
            color = color,
            start = Offset(inset, size.height / 2f),
            end = Offset(size.width - inset, size.height / 2f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
