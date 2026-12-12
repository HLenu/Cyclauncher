package dev.msbs.cyclauncher.ui.components

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.msbs.cyclauncher.R
import dev.msbs.cyclauncher.data.AppShortcuts
import dev.msbs.cyclauncher.data.ShortcutHost
import dev.msbs.cyclauncher.model.AppInfo
import dev.msbs.cyclauncher.model.FavoriteItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [ShortcutHost::class], qualifiers = "w320dp-h400dp")
class AppActionMenuTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun publishShortcut(activity: ComponentActivity): AppInfo {
        val app = AppInfo("Mail", activity.packageName, "Inbox", "icon")
        val host = Shadow.extract<ShortcutHost>(activity.getSystemService(LauncherApps::class.java))
        host.published = listOf(
            ShortcutInfo.Builder(activity, "compose")
                .setActivity(ComponentName(app.packageName, app.activityName))
                .setShortLabel("New mail")
                .setIntent(Intent(Intent.ACTION_VIEW))
                .build()
        )
        return app
    }

    @Test
    fun favoriteHasAnAccessibleLabelAndClickIsDisabledDuringReordering() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val item = FavoriteItem.Shortcut(publishShortcut(activity), "compose")
            val shortcuts = AppShortcuts(activity)
            val reordering = mutableStateOf(false)
            var clicked = false
            activity.setContent {
                ShortcutFavoriteIcon(item, shortcuts, reordering.value, null, { clicked = true }, {})
            }
            val description = "Mail, New mail"
            compose.waitUntil(5_000) {
                compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription(description).performClick()
            assertTrue(clicked)
            reordering.value = true
            compose.onNodeWithContentDescription(description).assertHasNoClickAction()
        }
    }

    @Test
    fun shortcutStarPinsWithoutLaunchingAndLabelLaunchesAndDismisses() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val app = publishShortcut(activity)
            val shortcuts = AppShortcuts(activity)
            val favorites = mutableStateOf(emptyList<String>())
            var launched: String? = null
            var dismissed = false
            activity.setContent {
                AppActionMenu(
                    app = app,
                    favorites = favorites.value,
                    shortcuts = shortcuts,
                    onOpenShortcut = { launched = it },
                    onPinShortcut = { item, _, pinned ->
                        favorites.value = if (pinned) listOf(item.key) else emptyList()
                    },
                    offset = Offset(300f, 390f),
                    onDismiss = { dismissed = true },
                    onToggleFavorite = {},
                    onUninstall = {},
                    onInfo = {},
                    onRename = {},
                    onTagsClick = {}
                )
            }
            compose.waitUntil(5_000) { compose.onAllNodesWithText("New mail").fetchSemanticsNodes().isNotEmpty() }
            val add = activity.getString(R.string.action_menu_add_favorite)
            val remove = activity.getString(R.string.action_menu_remove_favorite)
            compose.onNodeWithContentDescription("$add, New mail").performScrollTo().performClick()
            compose.onNodeWithContentDescription("$remove, New mail").assertIsOn()
            assertNull(launched)
            assertFalse(dismissed)
            compose.onNodeWithText("New mail").performScrollTo().assertIsDisplayed().performClick()
            assertEquals("compose", launched)
            assertTrue(dismissed)
        }
    }
}
