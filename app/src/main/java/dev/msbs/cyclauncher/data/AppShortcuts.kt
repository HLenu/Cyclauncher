package dev.msbs.cyclauncher.data

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.LauncherApps.ShortcutQuery
import android.content.pm.ShortcutInfo
import android.os.Build
import android.os.UserHandle
import androidx.annotation.RequiresApi
import dev.msbs.cyclauncher.model.AppInfo
import dev.msbs.cyclauncher.model.FavoriteItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onSubscription

/** Uses the launcher's existing package callback. Only visible menus and favorites collect queries. */
internal class AppShortcuts(private val context: Context) {
    private val changes = MutableSharedFlow<Pair<String, UserHandle>?>()

    suspend fun invalidate(packageName: String, user: UserHandle) {
        changes.emit(packageName to user)
    }

    suspend fun invalidateAll() {
        changes.emit(null)
    }

    /** A menu belongs to one launcher activity. A pinned ID is unique within a package and user. */
    fun observe(app: AppInfo, id: String? = null): Flow<List<ShortcutInfo>> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return flowOf(emptyList())
        return changes.onSubscription { emit(null) }
            .filter { it == null || (it.first == app.packageName && it.second == app.userHandle) }
            .conflate()
            .map { query(app, id) }
            .flowOn(Dispatchers.IO)
    }

    @RequiresApi(Build.VERSION_CODES.N_MR1)
    private fun query(app: AppInfo, id: String?): List<ShortcutInfo> = withHost {
        val flags = ShortcutQuery.FLAG_MATCH_MANIFEST or ShortcutQuery.FLAG_MATCH_DYNAMIC or
            ShortcutQuery.FLAG_MATCH_PINNED
        val query = ShortcutQuery().setPackage(app.packageName).setQueryFlags(flags)
        if (id == null) {
            query.setActivity(ComponentName(app.packageName, app.activityName))
        } else {
            query.setShortcutIds(listOf(id))
        }
        getShortcuts(query, app.userHandle).orEmpty()
            .filter { it.isEnabled && !it.shortLabel.isNullOrBlank() }
            .sortedWith(compareByDescending<ShortcutInfo> { it.isDeclaredInManifest }.thenBy { it.rank })
    }.orEmpty()

    fun start(app: AppInfo, id: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return false
        return withHost { startShortcut(app.packageName, id, null, null, app.userHandle) } != null
    }

    /** pinShortcuts replaces all pins for this package, including pins from its other activities. */
    fun setPinned(item: FavoriteItem.Shortcut, pinned: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return false
        val app = item.appInfo
        return withHost {
            val query = ShortcutQuery().setPackage(app.packageName).setQueryFlags(ShortcutQuery.FLAG_MATCH_PINNED)
            val ids = getShortcuts(query, app.userHandle)?.map { it.id } ?: return@withHost false
            if ((item.id in ids) == pinned) return@withHost true
            pinShortcuts(app.packageName, if (pinned) ids + item.id else ids - item.id, app.userHandle)
            // Android can silently ignore a shortcut that disappeared between opening the menu and pinning.
            !pinned || getShortcuts(query, app.userHandle)?.any { it.id == item.id } == true
        } == true
    }

    /** The home role, profile state and published shortcuts can change between Binder calls. */
    @RequiresApi(Build.VERSION_CODES.N_MR1)
    private inline fun <T> withHost(action: LauncherApps.() -> T): T? {
        val launcher = context.getSystemService(LauncherApps::class.java) ?: return null
        return try {
            if (launcher.hasShortcutHostPermission()) launcher.action() else null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalStateException) {
            null
        } catch (_: ActivityNotFoundException) {
            null
        }
    }
}
