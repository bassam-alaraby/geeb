package dev.geeb.wallet.update

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred

/**
 * Coordinates manual stable-release discovery from Settings → Updates.
 * Deduplicates overlapping check requests and never claims the app is current before success.
 */
class UpdateController(
    val installedVersion: AppVersion,
    private val releaseSource: ReleaseSource,
) {
    var state by mutableStateOf<UpdateUiState>(UpdateUiState.Idle)
        private set

    private val lock = Any()
    private var inFlightCheck: CompletableDeferred<Unit>? = null

    suspend fun checkForUpdates() {
        val existing: CompletableDeferred<Unit>?
        val owned: CompletableDeferred<Unit>?
        synchronized(lock) {
            val active = inFlightCheck
            if (active != null) {
                existing = active
                owned = null
            } else {
                val created = CompletableDeferred<Unit>()
                inFlightCheck = created
                existing = null
                owned = created
                state = UpdateUiState.Checking
            }
        }

        if (existing != null) {
            existing.await()
            return
        }

        try {
            val result = releaseSource.fetchLatestStableRelease()
            state = when (result) {
                is ReleaseSourceResult.Found -> {
                    if (result.release.versionCode > installedVersion.versionCode) {
                        UpdateUiState.UpdateAvailable(result.release)
                    } else {
                        UpdateUiState.UpToDate(installedVersion)
                    }
                }
                is ReleaseSourceResult.Failure -> UpdateUiState.Failed(result.reason)
            }
        } finally {
            synchronized(lock) {
                inFlightCheck = null
            }
            owned!!.complete(Unit)
        }
    }
}
