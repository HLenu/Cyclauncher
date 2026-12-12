package dev.msbs.cyclauncher.ui.components

import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.rememberAsyncImagePainter
import dev.msbs.cyclauncher.R
import dev.msbs.cyclauncher.data.AppShortcuts
import dev.msbs.cyclauncher.model.AppInfo
import dev.msbs.cyclauncher.model.FavoriteItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Drop the previous owner's results immediately when the menu switches apps or profiles. */
@Composable
internal fun rememberAppShortcuts(shortcuts: AppShortcuts, app: AppInfo, id: String? = null): List<ShortcutInfo> =
    key(app.componentKey, id) {
        val entries by remember(shortcuts) { shortcuts.observe(app, id) }
            .collectAsStateWithLifecycle(initialValue = emptyList())
        entries
    }

/** The owning app remains identifiable even when the publisher only supplies a label. */
@Composable
internal fun ShortcutFavoriteIcon(
    item: FavoriteItem.Shortcut,
    shortcuts: AppShortcuts,
    isReorderMode: Boolean,
    colorFilter: ColorFilter?,
    onClick: () -> Unit,
    onLongClick: (Offset) -> Unit
) {
    val app = item.appInfo
    val entries = rememberAppShortcuts(shortcuts, app, item.id)
    var anchor by remember { mutableStateOf(Offset.Zero) }
    val actions = if (isReorderMode) Modifier else Modifier
        .onGloballyPositioned { anchor = it.positionInRoot() }
        .combinedClickable(onClick = onClick, onLongClick = { onLongClick(anchor) })
    Box(Modifier.size(48.dp).then(actions)) {
        val label = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1 && entries.isNotEmpty()) {
            val shortcut = entries.first()
            ShortcutIcon(shortcut, Modifier.size(48.dp), colorFilter)
            shortcut.shortLabel
        } else {
            Image(rememberAppIconPainter(app.iconKey), null, Modifier.size(48.dp), alpha = 0.5f)
            stringResource(R.string.toast_shortcut_unavailable)
        }
        Image(
            painter = rememberAppIconPainter(app.iconKey, 18),
            contentDescription = "${app.label}, $label",
            colorFilter = colorFilter,
            modifier = Modifier.size(18.dp).align(Alignment.BottomEnd)
        )
    }
}

/** Load the profile-badged icon off the UI thread, with a monogram for iconless shortcuts. */
@RequiresApi(Build.VERSION_CODES.N_MR1)
@Composable
internal fun ShortcutIcon(
    shortcut: ShortcutInfo,
    modifier: Modifier,
    colorFilter: ColorFilter? = null
) {
    val context = LocalContext.current
    val icon by key(shortcut) {
        produceState<Drawable?>(null) {
            value = withContext(Dispatchers.IO) {
                try {
                    context.getSystemService(LauncherApps::class.java)
                        ?.getShortcutBadgedIconDrawable(shortcut, context.resources.displayMetrics.densityDpi)
                } catch (_: SecurityException) {
                    null
                } catch (_: IllegalStateException) {
                    null
                }
            }
        }
    }
    if (icon != null) {
        Image(rememberAsyncImagePainter(icon), null, modifier, colorFilter = colorFilter)
    } else {
        val label = shortcut.shortLabel.toString().trim()
        Box(
            modifier.background(MaterialTheme.colorScheme.primaryContainer, CircleShape).clearAndSetSemantics {},
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label.substring(0, label.offsetByCodePoints(0, 1)),
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
        }
    }
}
