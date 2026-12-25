package il.ac.huji.buzzer.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.os.storage.StorageManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.app.ActivityCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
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

/** A short message at the bottom of the screen, for things that need no answer. */
fun say(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

/** Opens another app or a settings page. Returns false and says so if the phone has nothing for it. */
fun open(context: Context, intent: Intent, failed: String = "This phone cannot open that page."): Boolean = try {
    context.startActivity(intent)
    true
} catch (e: Exception) {
    say(context, failed)
    false
}

/** The page of this app in the phone settings, where permissions are changed. */
fun appSettings(context: Context): Intent =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

/** Opens the Android share sheet with [files], for example to Google Drive. */
fun shareFiles(context: Context, files: List<File>, title: String) {
    val there = files.filter { it.isFile }
    if (there.isEmpty()) return say(context, "There are no files to share.")
    try {
        val authority = "${context.packageName}.files"
        val uris = ArrayList<Uri>(there.map { FileProvider.getUriForFile(context, authority, it) })
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
            .setType("*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, title))
    } catch (e: Exception) {
        say(context, "The files could not be shared.")
    }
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

fun Context.activity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** What the screen needs to know about a permission, and the two ways to get it. */
class Permission(
    val granted: Boolean,
    /** Android no longer shows its question, so only the settings page helps. */
    val blocked: Boolean,
    val ask: () -> Unit,
    val openSettings: () -> Unit,
)

/**
 * After "Don't allow" twice, Android answers a request at once without asking the person. A button
 * that asks again then does nothing. [answerMs] is how long the answer took: a person needs longer
 * than [NO_QUESTION_MS], Android alone does not. [canExplain] is Android's own hint that it will still ask.
 */
fun permissionIsBlocked(granted: Boolean, canExplain: Boolean, answerMs: Long): Boolean =
    !granted && !canExplain && answerMs < NO_QUESTION_MS

const val NO_QUESTION_MS = 400L

/** Asks for [permissions] together, and notices when asking no longer works. The state is read again on return. */
@Composable
fun rememberPermission(permissions: Array<String>): Permission {
    val context = LocalContext.current
    fun has() = permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    var granted by remember { mutableStateOf(has()) }
    var blocked by remember { mutableStateOf(false) }
    var askedAt by remember { mutableLongStateOf(0L) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = has()
        val activity = context.activity()
        val canExplain = activity != null && permissions.any { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) }
        blocked = permissionIsBlocked(granted, canExplain, SystemClock.elapsedRealtime() - askedAt)
    }
    // The person may have changed it in the settings.
    LifecycleResumeEffect(Unit) {
        granted = has()
        if (granted) blocked = false
        onPauseOrDispose {}
    }
    return Permission(
        granted = granted,
        blocked = blocked,
        ask = {
            askedAt = SystemClock.elapsedRealtime()
            launcher.launch(permissions)
        },
        openSettings = { open(context, appSettings(context)) },
    )
}
