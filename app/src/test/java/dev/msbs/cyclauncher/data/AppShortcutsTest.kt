package dev.msbs.cyclauncher.data

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.LauncherApps.ShortcutQuery
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.os.Bundle
import android.os.UserHandle
import dev.msbs.cyclauncher.model.AppInfo
import dev.msbs.cyclauncher.model.FavoriteItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [ShortcutHost::class])
class AppShortcutsTest {
    private val context = RuntimeEnvironment.getApplication().createDeviceProtectedStorageContext()
    private val host = Shadow.extract<ShortcutHost>(context.getSystemService(LauncherApps::class.java))
    private val app = AppInfo("Mail", context.packageName, "Inbox", "icon")
    private val work = app.copy(userHandle = UserHandle.getUserHandleForUid(1_000_000), userSerialNumber = 42)
    private val manager = AppActionsManager(context)

    @After
    fun close() = manager.shutdown()

    private fun shortcut(id: String, rank: Int = 0, activity: String = app.activityName) =
        ShortcutInfo.Builder(context, id)
            .setActivity(ComponentName(app.packageName, activity))
            .setShortLabel(id)
            .setIntent(Intent(Intent.ACTION_VIEW))
            .setRank(rank)
            .build()

    @Test
    fun menuQueriesTheSelectedActivityAndOrdersByRank() = runBlocking {
        host.published = listOf(shortcut("reply", 2), shortcut("other", activity = "Other"), shortcut("compose"))
        val entries = manager.shortcuts.observe(app).first()
        assertEquals(listOf("compose", "reply"), entries.map { it.id })
        assertEquals(ShortcutQuery.FLAG_MATCH_MANIFEST or ShortcutQuery.FLAG_MATCH_DYNAMIC or
            ShortcutQuery.FLAG_MATCH_PINNED, host.flags)
        assertEquals(listOf("reply"), manager.shortcuts.observe(app, "reply").first().map { it.id })
    }

    @Test
    @Config(sdk = [24])
    fun androidSevenDoesNotCallTheShortcutApis() = runBlocking {
        assertTrue(manager.shortcuts.observe(app).first().isEmpty())
        assertFalse(manager.shortcuts.start(app, "compose"))
        assertFalse(manager.shortcuts.setPinned(FavoriteItem.Shortcut(app, "compose"), true))
        assertEquals(0, host.queries)
        assertNull(host.launch)
    }

    @Test
    fun refreshesOnlyForTheObservedOwnerAndDropsEntriesWhenTheHomeRoleIsLost() = runBlocking {
        val source = manager.shortcuts.observe(app)
        assertEquals(0, host.queries)
        withTimeout(5_000) {
            val updates = source.produceIn(this)
            try {
                assertTrue(updates.receive().isEmpty())
                manager.shortcuts.invalidate("other.package", app.userHandle)
                manager.shortcuts.invalidate(app.packageName, work.userHandle)
                host.published = listOf(shortcut("compose"))
                manager.shortcuts.invalidate(app.packageName, app.userHandle)
                assertEquals("compose", updates.receive().single().id)
                assertEquals(2, host.queries)
                host.allowed = false
                manager.shortcuts.invalidateAll()
                assertTrue(updates.receive().isEmpty())
            } finally {
                updates.cancel()
            }
        }
    }

    @Test
    fun missingHostPermissionLeavesTheOrdinaryMenuAndFavoritesAlone() = runBlocking {
        host.allowed = false
        assertTrue(manager.shortcuts.observe(app).first().isEmpty())
        assertFalse(manager.shortcuts.start(app, "compose"))
        manager.setShortcutFavorite(FavoriteItem.Shortcut(app, "compose"), "Compose", true)
        assertTrue(manager.favorites.value.isEmpty())
        assertEquals(0, host.queries)
        assertNull(host.launch)
    }

    @Test
    fun launchUsesTheSelectedProfileAndReportsStaleShortcuts() {
        assertTrue(manager.shortcuts.start(work, "reply"))
        assertEquals(Triple(app.packageName, "reply", work.userHandle), host.launch)
        host.failure = ActivityNotFoundException()
        assertFalse(manager.shortcuts.start(app, "gone"))
        host.failure = SecurityException()
        assertFalse(manager.shortcuts.start(app, "revoked"))
        host.failure = IllegalStateException()
        assertFalse(manager.shortcuts.start(work, "locked"))
    }

    @Test
    fun idRoundTripsWithoutCrossingProfilesOrCollidingWithAppsAndTags() {
        val item = FavoriteItem.Shortcut(work, "chat/#42:+% 📬")
        val apps = listOf(app, work).associateBy { it.componentKey }
        assertTrue(item.key.endsWith("#42"))
        assertEquals(item, FavoriteItem.Shortcut.fromKey(item.key, apps))
        assertNull(FavoriteItem.Shortcut.fromKey(item.key, mapOf(app.componentKey to app)))
        assertNull(FavoriteItem.Shortcut.fromKey(app.componentKey, apps))
        assertNull(FavoriteItem.Shortcut.fromKey("tag:mail", apps))
        assertNull(FavoriteItem.Shortcut.fromKey("${app.componentKey}:shortcut:%xx", apps))
    }

    @Test
    fun pinReorderReloadAndRemovePreserveSiblingPinsAndOrdinaryFavorites() {
        val compose = FavoriteItem.Shortcut(app, "compose")
        val reply = FavoriteItem.Shortcut(app, "reply")
        host.published = listOf(shortcut("compose"), shortcut("reply"), shortcut("other", activity = "Other"))
        host.pins = listOf("other")
        manager.toggleFavorite(app.componentKey)
        manager.setShortcutFavorite(compose, "Compose", true)
        manager.setShortcutFavorite(reply, "Reply", true)
        manager.setShortcutFavorite(reply, "Reply", true)
        assertEquals(listOf("compose", "other", "reply"), host.pins.sorted())
        manager.reorderFavoritesByKeys(reply.key, app.componentKey)
        manager.flushPendingWrites()
        manager.reloadFromPrefs()
        assertEquals(listOf(reply.key, app.componentKey, compose.key), manager.favorites.value)
        manager.setShortcutFavorite(compose, "Compose", false)
        assertEquals(listOf("other", "reply"), host.pins.sorted())
        assertEquals(listOf(reply.key, app.componentKey), manager.favorites.value)
        host.allowed = false
        manager.setShortcutFavorite(reply, "Reply", false)
        assertEquals(listOf(app.componentKey), manager.favorites.value)
    }

    @Test
    fun vanishedShortcutAndFullFavoritesCannotCreatePhantomPins() {
        val item = FavoriteItem.Shortcut(app, "compose")
        manager.setShortcutFavorite(item, "Compose", true)
        assertTrue(manager.favorites.value.isEmpty())
        host.published = listOf(shortcut(item.id))
        manager.importFavorites(List(13) { "pkg/activity$it" })
        manager.setShortcutFavorite(item, "Compose", true)
        assertTrue(host.pins.isEmpty())
        assertEquals(13, manager.favorites.value.size)
    }
}

/** Robolectric's default LauncherApps shadow lacks startShortcut and pinned-only queries. */
@Implements(LauncherApps::class)
class ShortcutHost {
    var allowed = true
    var published = emptyList<ShortcutInfo>()
    var pins = emptyList<String>()
    var flags = 0
    var queries = 0
    var launch: Triple<String, String, UserHandle>? = null
    var failure: RuntimeException? = null

    @Implementation
    fun hasShortcutHostPermission() = allowed

    @Implementation
    fun getShortcuts(query: ShortcutQuery, user: UserHandle): List<ShortcutInfo> {
        queries++
        flags = ReflectionHelpers.getField(query, "mQueryFlags")
        val pkg = ReflectionHelpers.getField<String>(query, "mPackage")
        val activity = ReflectionHelpers.getField<ComponentName?>(query, "mActivity")
        val ids = ReflectionHelpers.getField<List<String>?>(query, "mShortcutIds")
        return published.filter {
            it.`package` == pkg && it.userHandle == user &&
                (activity == null || it.activity == activity) && (ids == null || it.id in ids) &&
                (flags != ShortcutQuery.FLAG_MATCH_PINNED || it.id in pins)
        }
    }

    @Implementation
    fun pinShortcuts(pkg: String, ids: List<String>, user: UserHandle) {
        pins = ids.filter { id -> published.any { it.`package` == pkg && it.userHandle == user && it.id == id } }
    }

    @Implementation
    fun startShortcut(pkg: String, id: String, bounds: Rect?, options: Bundle?, user: UserHandle) {
        failure?.let { throw it }
        launch = Triple(pkg, id, user)
    }
}
