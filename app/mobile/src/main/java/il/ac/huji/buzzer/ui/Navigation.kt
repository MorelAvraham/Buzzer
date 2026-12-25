package il.ac.huji.buzzer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import il.ac.huji.buzzer.ui.theme.Court

/** The places in the bottom bar. */
enum class Tab(val title: String, val icon: ImageVector) {
    HOME("Home", Icons.Home),
    SLEEVE("Sleeve", Icons.Bluetooth),
    RECORD("Record", Icons.Record),
    SESSIONS("Sessions", Icons.Sessions),
    TOOLS("Tools", Icons.Tools),
}

/**
 * Which screen is open. Still no navigation library: a screen is a short text, and the open screens are a
 * list with the current one last. The list survives rotation.
 */
class Navigator(start: List<String>) {
    // Never empty, also if a saved list comes back empty.
    private val stack = mutableStateListOf<String>().also { it.addAll(start.ifEmpty { listOf(Tab.HOME.name) }) }

    val current: String get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1
    val tab: Tab
        get() {
            val place = stack.lastOrNull { s -> Tab.entries.any { it.name == s } }
            return Tab.entries.firstOrNull { it.name == place } ?: Tab.HOME
        }

    /** Opens a place of the bottom bar. Back always leads home. */
    fun open(tab: Tab) {
        stack.clear()
        stack.add(Tab.HOME.name)
        if (tab != Tab.HOME) stack.add(tab.name)
    }

    fun open(screen: String) {
        if (current != screen) stack.add(screen)
    }

    fun back() {
        if (canGoBack) stack.removeAt(stack.lastIndex)
    }

    fun save(): List<String> = stack.toList()

    companion object {
        const val VIDEO_TEST = "video-test"
        const val CAMERA_INFO = "camera-info"
        const val FAKE_SLEEVE = "fake-sleeve"
        const val SESSION = "session/"
        const val SHOT = "shot/"

        fun session(name: String) = SESSION + name
        fun shot(session: String, number: Int) = "$SHOT$session/$number"

        /** The session and shot number of a shot screen, or null if [screen] is not one. A saved list can be old. */
        fun parseShot(screen: String): Pair<String, Int>? {
            if (!screen.startsWith(SHOT)) return null
            val rest = screen.removePrefix(SHOT)
            val number = rest.substringAfterLast('/', "").toIntOrNull() ?: return null
            val session = rest.substringBeforeLast('/')
            return if (session.isEmpty()) null else session to number
        }
    }
}

@Composable
fun rememberNavigator(): Navigator =
    rememberSaveable(saver = listSaver(save = { it.save() }, restore = { Navigator(it) })) {
        Navigator(listOf(Tab.HOME.name))
    }

@Composable
fun BottomBar(selected: Tab, onSelect: (Tab) -> Unit) {
    val c = Court.colors
    Row(
        // Clear of the gesture bar below and of a camera cutout at the side when the phone lies on its side.
        Modifier.fillMaxWidth().background(c.panel)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .height(68.dp).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (t in Tab.entries) {
            val on = t == selected
            Column(
                Modifier.weight(1f).height(68.dp)
                    .selectable(selected = on, role = Role.Tab) { onSelect(t) }
                    .padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // A filled shape behind the icon shows where you are. Colour alone is hard to see in the sun.
                Box(
                    Modifier.size(width = 56.dp, height = 30.dp).clip(CircleShape)
                        .background(if (on) c.chalk else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        t.icon,
                        contentDescription = null,
                        tint = if (on) c.floor else if (t == Tab.RECORD) c.ball else c.muted,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    t.title,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (on) c.chalk else c.muted,
                    maxLines = 1,
                )
            }
        }
    }
}
