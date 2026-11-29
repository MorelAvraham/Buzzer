package il.ac.huji.buzzer.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.storage.StorageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.content.FileProvider
import java.io.File

/**
 * Keeps the screen on while [enabled]. During a recording the screen must not turn off,
 * because Android then stops the camera.
 */
@Composable
fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}

/** Opens the Android share sheet with [files], for example to Google Drive. */
fun shareFiles(context: Context, files: List<File>, title: String) {
    if (files.isEmpty()) return
    val authority = "${context.packageName}.files"
    val uris = ArrayList<Uri>(files.map { FileProvider.getUriForFile(context, authority, it) })
    val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
        .setType("*/*")
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(intent, title))
}

/**
 * Space the app can use in [dir], in bytes. This includes cache that Android can clear on its own,
 * which the plain free space of the folder does not count.
 */
fun freeBytes(context: Context, dir: File): Long = try {
    val storage = context.getSystemService(StorageManager::class.java)
    storage.getAllocatableBytes(storage.getUuidForPath(dir))
} catch (e: Exception) {
    @Suppress("UsableSpace")
    dir.usableSpace
}
