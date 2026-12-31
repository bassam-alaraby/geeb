package dev.geeb.wallet

import dev.geeb.wallet.update.AppVersion
import dev.geeb.wallet.update.ReleaseInfo
import dev.geeb.wallet.update.ReleaseSource
import dev.geeb.wallet.update.ReleaseSourceResult
import dev.geeb.wallet.update.UpdateController
import dev.geeb.wallet.update.UpdateFailureReason
import dev.geeb.wallet.update.UpdateUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class UpdateControllerTest {

    private val installed = AppVersion(versionCode = 2L, versionName = "1.0.0")
    private val sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"

    private fun release(versionCode: Long, versionName: String, summary: String? = null) = ReleaseInfo(
        versionCode = versionCode,
        versionName = versionName,
        tagName = "v$versionName",
        downloadUrl = "https://github.com/bassam-alaraby/geeb/releases/download/v$versionName/geeb.apk",
        sizeBytes = 2_000_000L,
        sha256 = sha256,
        summary = summary,
    )

    @Test
    fun startsIdleAndNeverClaimsUpToDateBeforeASuccessfulCheck() = runBlocking {
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { ReleaseSourceResult.Failure(UpdateFailureReason.OFFLINE) },
        )
        assertEquals(UpdateUiState.Idle, controller.state)

        controller.checkForUpdates()
        assertEquals(UpdateUiState.Failed(UpdateFailureReason.OFFLINE), controller.state)
    }

    @Test
    fun reportsNewerAsAvailableAndCurrentOrOlderAsUpToDateWithoutDowngrade() = runBlocking {
        val responses = ArrayDeque<ReleaseSourceResult>(
            listOf(
                ReleaseSourceResult.Found(release(3L, "1.1.0", "New features")),
                ReleaseSourceResult.Found(release(2L, "1.0.0")),
                ReleaseSourceResult.Found(release(1L, "0.1.0")),
            ),
        )
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource { responses.removeFirst() },
        )

        controller.checkForUpdates()
        val available = controller.state as UpdateUiState.UpdateAvailable
        assertEquals(3L, available.release.versionCode)
        assertEquals("1.1.0", available.release.versionName)
        assertEquals("New features", available.release.summary)

        controller.checkForUpdates()
        assertEquals(UpdateUiState.UpToDate(installed), controller.state)

        controller.checkForUpdates()
        assertEquals(UpdateUiState.UpToDate(installed), controller.state)
    }

    @Test
    fun deduplicatesOverlappingChecksAndAllowsSubsequentRetry() = runBlocking {
        val calls = AtomicInteger(0)
        val gate = CompletableDeferred<ReleaseSourceResult>()
        val controller = UpdateController(
            installedVersion = installed,
            releaseSource = ReleaseSource {
                val n = calls.incrementAndGet()
                if (n == 1) gate.await() else ReleaseSourceResult.Found(release(2L, "1.0.0"))
            },
        )

        val first = async { controller.checkForUpdates() }
        // Yield until the first request enters the gate.
        while (calls.get() == 0) kotlinx.coroutines.yield()
        assertEquals(UpdateUiState.Checking, controller.state)

        val second = async { controller.checkForUpdates() }
        val third = async { controller.checkForUpdates() }
        kotlinx.coroutines.yield()
        assertEquals("Overlapping checks must share one request", 1, calls.get())

        gate.complete(ReleaseSourceResult.Failure(UpdateFailureReason.RATE_LIMITED))
        first.await()
        second.await()
        third.await()
        assertEquals(UpdateUiState.Failed(UpdateFailureReason.RATE_LIMITED), controller.state)

        // Subsequent explicit retry issues a fresh request.
        controller.checkForUpdates()
        assertEquals(2, calls.get())
        assertEquals(UpdateUiState.UpToDate(installed), controller.state)
    }
}
