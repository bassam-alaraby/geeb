package dev.geeb.wallet.ui.motion

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

/**
 * Optional override for reduced/disabled motion (used by tests and previews).
 * When null, reads the system `ANIMATOR_DURATION_SCALE` setting live.
 */
val LocalReduceMotion = staticCompositionLocalOf<Boolean?> { null }

@Composable
fun rememberReduceMotion(): Boolean {
    val override = LocalReduceMotion.current
    if (override != null) return override

    val context = LocalContext.current
    val contentResolver = context.contentResolver
    fun readDisabled(): Boolean = runCatching {
        Settings.Global.getFloat(
            contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) <= 0f
    }.getOrDefault(false)

    var reduceMotion by remember(contentResolver) { mutableStateOf(readDisabled()) }

    DisposableEffect(contentResolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduceMotion = readDisabled()
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val registered = if (uri != null) {
            runCatching {
                contentResolver.registerContentObserver(uri, false, observer)
                true
            }.getOrDefault(false)
        } else {
            false
        }
        reduceMotion = readDisabled()
        onDispose {
            if (registered) {
                runCatching { contentResolver.unregisterContentObserver(observer) }
            }
        }
    }

    return reduceMotion
}
