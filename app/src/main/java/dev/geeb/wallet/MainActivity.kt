package dev.geeb.wallet

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import dev.geeb.wallet.data.CardVisibilityStore
import dev.geeb.wallet.data.RenameTagResult
import dev.geeb.wallet.data.ThemePreferencesStore
import dev.geeb.wallet.data.WalletRepository
import dev.geeb.wallet.data.WalletStorageException
import dev.geeb.wallet.demo.DemoCards
import dev.geeb.wallet.model.AppThemeMode
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.security.AndroidBiometricCardAuthenticator
import dev.geeb.wallet.security.AndroidKeystoreFrontCipher
import dev.geeb.wallet.security.AndroidKeystorePaymentKeyProtector
import dev.geeb.wallet.security.AndroidSecureClipboardBackend
import dev.geeb.wallet.security.CardAuthenticator
import dev.geeb.wallet.security.CardCopyField
import dev.geeb.wallet.security.CardVisibilityCoordinator
import dev.geeb.wallet.security.DeviceAuthResult
import dev.geeb.wallet.security.MainLooperCleanupScheduler
import dev.geeb.wallet.security.RevealSessionController
import dev.geeb.wallet.security.RevealStatusNotice
import dev.geeb.wallet.security.SecureClipboardController
import dev.geeb.wallet.security.VisibilityPromptText
import dev.geeb.wallet.ui.theme.GeebTheme
import dev.geeb.wallet.ui.wallet.UpdatesScreen
import dev.geeb.wallet.ui.wallet.WalletScreen
import dev.geeb.wallet.ui.wallet.settingsUpdateStatusText
import dev.geeb.wallet.update.AndroidApkInstaller
import dev.geeb.wallet.update.AndroidUpdateNotifier
import dev.geeb.wallet.update.UpdateController
import dev.geeb.wallet.update.UpdateRuntime
import dev.geeb.wallet.update.hasAvailableUpdate
import kotlinx.coroutines.launch
import java.io.IOException

private const val SUPPORT_URL = "https://paypal.me/BsamAlAraby"
private const val SOURCE_CODE_URL = "https://github.com/bassam-alaraby/geeb"

class MainActivity : FragmentActivity() {

    private lateinit var repository: WalletRepository
    private lateinit var visibilityStore: CardVisibilityStore
    private lateinit var visibilityCoordinator: CardVisibilityCoordinator
    private lateinit var themePreferences: ThemePreferencesStore
    private lateinit var authenticator: CardAuthenticator
    private lateinit var clipboardController: SecureClipboardController
    private lateinit var updateController: UpdateController
    private lateinit var apkInstaller: AndroidApkInstaller
    private val revealController = RevealSessionController(
        elapsedRealtimeMs = SystemClock::elapsedRealtime,
    )
    private var ownerCards by mutableStateOf<List<CardFront>>(emptyList())
    private var cardVisibility by mutableStateOf(CardFrontVisibility())
    private var themeMode by mutableStateOf(AppThemeMode.SYSTEM)
    private var walletLoadError by mutableStateOf(false)
    private var isUpdatesOpen by mutableStateOf(false)
    private var showNotificationRationale by mutableStateOf(false)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        showNotificationRationale = false
    }

    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (::updateController.isInitialized) {
            updateController.onPermissionSettingsReturned()
        }
    }

    private val installApkLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (::updateController.isInitialized) {
            updateController.onInstallerReturned(cancelled = result.resultCode == RESULT_CANCELED)
        }
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                revealController.onScreenOff()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Protect sensitive screens from screenshots and Recents thumbnails.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()

        val paymentKeyProtector = AndroidKeystorePaymentKeyProtector(this)
        repository = WalletRepository(
            storageDir = noBackupFilesDir,
            frontCipher = AndroidKeystoreFrontCipher(),
            paymentKeyProtector = paymentKeyProtector,
        )
        visibilityStore = CardVisibilityStore(noBackupFilesDir)
        cardVisibility = visibilityStore.load()
        themePreferences = ThemePreferencesStore(noBackupFilesDir)
        themeMode = themePreferences.load()
        authenticator = AndroidBiometricCardAuthenticator(this)
        visibilityCoordinator = CardVisibilityCoordinator(
            visibilityStore = visibilityStore,
            isSecureAuthAvailable = paymentKeyProtector::isSecureAuthAvailable,
            authenticator = authenticator,
            prompts = VisibilityPromptText(
                title = getString(R.string.visibility_auth_prompt_title),
                subtitleGeneral = getString(R.string.visibility_auth_prompt_subtitle),
            ),
            onStateApplied = { updatedVisibility, updatedFronts ->
                cardVisibility = updatedVisibility
                if (updatedFronts != null) {
                    ownerCards = updatedFronts
                }
            },
        )
        val appContext = applicationContext
        clipboardController = SecureClipboardController(
            backend = AndroidSecureClipboardBackend(appContext),
            scheduler = MainLooperCleanupScheduler(),
            labelProvider = { field -> appContext.getString(field.labelRes) },
        )
        updateController = UpdateRuntime.get(appContext).controller
        apkInstaller = AndroidApkInstaller(
            context = appContext,
            startPermissionSettings = { intent -> installPermissionLauncher.launch(intent) },
            startInstaller = { intent -> installApkLauncher.launch(intent) },
        )
        updateController.attachInstaller(apkInstaller)

        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        loadOwnerFronts()
        handleUpdateNavigationIntent(intent)
        lifecycleScope.launch {
            updateController.reconcileWithInstalledVersion()
        }

        setContent {
            val useDarkTheme = themeMode.isDark(isSystemInDarkTheme())
            LaunchedEffect(useDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (useDarkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (useDarkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                )
            }
            GeebTheme(themeMode = themeMode, darkTheme = useDarkTheme) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WalletScreen(
                    ownerCards = ownerCards,
                    demoCards = DemoCards.entries,
                    visibility = cardVisibility,
                    walletLoadError = walletLoadError,
                    onAddCard = { input ->
                        val saved = repository.saveCard(input = input)
                        ownerCards = ownerCards + saved
                    },
                    onUpdateCard = { cardId, input ->
                        val updated = repository.updateCard(
                            cardId = cardId,
                            input = input,
                        ) ?: throw WalletStorageException.PaymentRecordMissing(cardId)
                        ownerCards = ownerCards.map { card -> if (card.id == updated.id) updated else card }
                    },
                    revealController = revealController,
                    onRequestFlipCard = ::requestFlipCard,
                    onCopyField = { field, value -> clipboardController.copy(field, value) },
                    onRequestDeleteCard = ::requestDeleteCard,
                    onRenameTag = { oldName, newName ->
                        val result = repository.renameTag(oldName, newName)
                        if (result is RenameTagResult.Renamed) {
                            ownerCards = result.updatedFronts
                        }
                        result
                    },
                    onDeleteTag = { tagName ->
                        val deleted = repository.deleteTag(tagName)
                        if (deleted) {
                            ownerCards = repository.loadFronts()
                        }
                        deleted
                    },
                    onRequestVisibilityChange = { requested, onResult ->
                        visibilityCoordinator.requestVisibilityChange(
                            current = cardVisibility,
                            requested = requested,
                            cards = ownerCards,
                            onResult = onResult,
                        )
                    },
                    onReorderCards = { orderedIds ->
                        try {
                            ownerCards = repository.reorderCards(orderedIds)
                        } catch (_: WalletStorageException) {
                            // Keep the last persisted order when front storage cannot be updated.
                        }
                    },
                    themeMode = themeMode,
                    onThemeModeChange = { nextMode ->
                        try {
                            themePreferences.save(nextMode)
                            themeMode = nextMode
                        } catch (_: IOException) {
                            // Keep the previous themeMode if storage cannot be updated.
                        }
                    },
                    onOpenSupport = {
                        openExternalUrl(SUPPORT_URL)
                    },
                    onOpenSourceCode = {
                        openExternalUrl(SOURCE_CODE_URL)
                    },
                    installedVersion = updateController.installedVersion.versionName,
                    updateStatus = settingsUpdateStatusText(updateController.state),
                    hasUpdateIndicator = updateController.state.hasAvailableUpdate,
                    onOpenUpdates = ::openUpdatesScreen,
                    modifier = if (isUpdatesOpen) Modifier.clearAndSetSemantics {} else Modifier,
                )
                    if (isUpdatesOpen) {
                        UpdatesScreen(
                            installedVersion = updateController.installedVersion,
                            updateState = updateController.state,
                            onCheckForUpdates = {
                                lifecycleScope.launch {
                                    updateController.checkForUpdates()
                                }
                            },
                            onDownloadUpdate = {
                                lifecycleScope.launch {
                                    updateController.downloadUpdate()
                                }
                            },
                            onInstallUpdate = {
                                lifecycleScope.launch {
                                    updateController.installUpdate(
                                        canLaunch = {
                                            lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) &&
                                                !isFinishing &&
                                                !isDestroyed
                                        },
                                    )
                                }
                            },
                            onAllowInstallSource = {
                                updateController.openInstallPermissionSettings()
                            },
                            autoCheckEnabled = updateController.preferences.autoCheckEnabled,
                            autoDownloadOnWifiEnabled = updateController.preferences.autoDownloadOnWifiEnabled,
                            onAutoCheckEnabledChange = { enabled ->
                                updateController.setAutoCheckEnabled(enabled)
                            },
                            onAutoDownloadOnWifiEnabledChange = { enabled ->
                                updateController.setAutoDownloadOnWifiEnabled(enabled)
                            },
                            preferencesSaveError = updateController.preferencesSaveError,
                            isVerifyingInstall = updateController.isVerifyingInstall,
                            showNotificationRationale = showNotificationRationale,
                            onAllowNotifications = {
                                updateController.markNotificationPermissionPromptShown()
                                showNotificationRationale = false
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onDismissNotificationRationale = {
                                updateController.markNotificationPermissionPromptShown()
                                showNotificationRationale = false
                            },
                            onClose = {
                                showNotificationRationale = false
                                isUpdatesOpen = false
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateNavigationIntent(intent)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        if (revealController.state.isEditing) revealController.recordUserInteraction()
    }

    override fun onResume() {
        super.onResume()
        revealController.onAppResumed()
        if (::updateController.isInitialized) {
            updateController.syncWithInstalledVersion()
            lifecycleScope.launch {
                updateController.reconcileWithInstalledVersion()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        revealController.onAppBackgrounded()
    }

    override fun onStop() {
        super.onStop()
        revealController.onAppBackgrounded()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            revealController.onWindowFocusLost()
        } else if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            revealController.onAppResumed()
        }
    }

    override fun onDestroy() {
        revealController.closeCard()
        if (::updateController.isInitialized && ::apkInstaller.isInitialized) {
            updateController.detachInstaller(apkInstaller)
        }
        unregisterReceiver(screenOffReceiver)
        super.onDestroy()
    }

    private fun handleUpdateNavigationIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(AndroidUpdateNotifier.EXTRA_OPEN_UPDATES, false) == true) {
            intent.removeExtra(AndroidUpdateNotifier.EXTRA_OPEN_UPDATES)
            revealController.closeCard()
            openUpdatesScreen()
        }
    }

    private fun openUpdatesScreen() {
        isUpdatesOpen = true
        if (AndroidUpdateNotifier.needsRuntimePermission(this) &&
            !updateController.preferences.notificationPermissionPromptShown
        ) {
            showNotificationRationale = true
        }
    }

    private fun loadOwnerFronts() {
        try {
            ownerCards = repository.loadFronts()
            walletLoadError = false
        } catch (_: WalletStorageException) {
            ownerCards = emptyList()
            walletLoadError = true
        }
    }

    private fun withPreparedAuthCipher(
        fallbackNotice: RevealStatusNotice,
        onReady: (javax.crypto.Cipher?) -> Unit,
    ) {
        val cipher = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                repository.prepareRevealCipher()
            } catch (e: WalletStorageException) {
                revealController.showNotice(e.toRevealNotice())
                return
            } catch (_: Throwable) {
                revealController.showNotice(fallbackNotice)
                return
            }
        } else {
            null
        }
        onReady(cipher)
    }

    private fun requestFlipCard(card: CardFront) {
        withPreparedAuthCipher(fallbackNotice = RevealStatusNotice.DATA_ERROR) { cipher ->
            val generation = revealController.beginAuthentication(card.id) ?: return@withPreparedAuthCipher
            authenticator.authenticate(
                title = getString(R.string.auth_prompt_title),
                subtitle = getString(R.string.auth_prompt_subtitle),
                decryptCipher = cipher,
            ) { result ->
                when (result) {
                    is DeviceAuthResult.Cancelled -> {
                        revealController.onAuthenticationCancelled(generation)
                    }

                    is DeviceAuthResult.Failed -> {
                        revealController.onAuthenticationFailed(generation, result.notice)
                    }

                    is DeviceAuthResult.Succeeded -> {
                        try {
                            val unlockedCipher = result.unlockedCipher ?: repository.prepareRevealCipher()
                            val details = repository.decryptPaymentDetails(card.id, unlockedCipher)
                            revealController.onAuthenticationSucceeded(generation, details)
                            backfillCardholderNameIfNeeded(card, details.cardholderName)
                        } catch (e: WalletStorageException) {
                            revealController.onAuthenticationFailed(generation, e.toRevealNotice())
                        } catch (_: Throwable) {
                            revealController.onAuthenticationFailed(generation, RevealStatusNotice.DATA_ERROR)
                        }
                    }
                }
            }
        }
    }

    private fun requestDeleteCard(card: CardFront) {
        withPreparedAuthCipher(fallbackNotice = RevealStatusNotice.DELETE_FAILED) { cipher ->
            val generation = revealController.beginDeleteAuthentication(card.id) ?: return@withPreparedAuthCipher
            authenticator.authenticate(
                title = getString(R.string.delete_auth_prompt_title),
                subtitle = getString(R.string.delete_auth_prompt_subtitle, card.label),
                decryptCipher = cipher,
            ) { result ->
                when (result) {
                    is DeviceAuthResult.Cancelled -> {
                        revealController.onDeleteAuthenticationCancelled(generation)
                    }

                    is DeviceAuthResult.Failed -> {
                        val notice = if (result.notice == RevealStatusNotice.AUTH_FAILED) {
                            RevealStatusNotice.DELETE_FAILED
                        } else {
                            result.notice
                        }
                        revealController.onDeleteAuthenticationFailed(generation, notice)
                    }

                    is DeviceAuthResult.Succeeded -> {
                        if (!revealController.completeDeleteAuthentication(generation, card.id)) {
                            return@authenticate
                        }
                        try {
                            repository.deleteCard(card.id)
                            ownerCards = ownerCards.filterNot { it.id == card.id }
                            revealController.closeCard()
                        } catch (e: WalletStorageException) {
                            revealController.showNotice(e.toRevealNotice())
                        } catch (_: Throwable) {
                            revealController.showNotice(RevealStatusNotice.DELETE_FAILED)
                        }
                    }
                }
            }
        }
    }

    private fun backfillCardholderNameIfNeeded(card: CardFront, rawCardholderName: String?) {
        val normalized = rawCardholderName?.trim()?.takeIf { it.isNotEmpty() }
        if (card.cardholderName == normalized) return
        runCatching {
            repository.applyCardholderNamesOnFronts(mapOf(card.id to normalized))
        }.onSuccess { updatedFronts ->
            ownerCards = updatedFronts
        }
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            // Fail safely when no browser handles the external link.
        }
    }

    private fun WalletStorageException.toRevealNotice(): RevealStatusNotice = when (this) {
        is WalletStorageException.SecureAuthUnavailable -> RevealStatusNotice.SECURE_AUTH_UNAVAILABLE
        is WalletStorageException.KeyInvalidated -> RevealStatusNotice.KEY_INVALIDATED
        is WalletStorageException.KeyUnavailable -> RevealStatusNotice.KEY_UNAVAILABLE
        is WalletStorageException.PaymentRecordMissing,
        is WalletStorageException.CorruptedData,
        -> RevealStatusNotice.DATA_ERROR
    }
}
