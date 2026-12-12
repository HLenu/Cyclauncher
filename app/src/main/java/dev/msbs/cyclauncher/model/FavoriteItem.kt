package dev.msbs.cyclauncher.model

import androidx.compose.runtime.Immutable
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Represents an item that can be stored and displayed in the launcher's Favorites list.
 * Apps, their shortcuts and tag folders share one ordered list.
 */
@Immutable
sealed class FavoriteItem {
    /** The unique persistence key identifying this favorite entry. */
    abstract val key: String

    /** An individual application in favorites. */
    @Immutable
    data class App(val appInfo: AppInfo) : FavoriteItem() {
        override val key: String = appInfo.componentKey
    }

    /** Only persist the opaque ID. Keep the package prefix and profile suffix for removal and migration. */
    @Immutable
    data class Shortcut(val appInfo: AppInfo, val id: String) : FavoriteItem() {
        override val key: String = appInfo.baseComponentKey + MARKER + URLEncoder.encode(id, "UTF-8") +
            appInfo.componentKey.removePrefix(appInfo.baseComponentKey)

        companion object {
            private const val MARKER = ":shortcut:"

            /** Resolve only against visible apps, including the exact profile of the original owner. */
            fun fromKey(key: String, apps: Map<String, AppInfo>): Shortcut? {
                val marker = key.indexOf(MARKER)
                if (marker < 0) return null
                val end = key.indexOf('#', marker).let { if (it < 0) key.length else it }
                val owner = apps[key.substring(0, marker) + key.substring(end)] ?: return null
                val id = try {
                    URLDecoder.decode(key.substring(marker + MARKER.length, end), "UTF-8")
                } catch (_: IllegalArgumentException) {
                    return null
                }
                return Shortcut(owner, id).takeIf { id.isNotEmpty() && it.key == key }
            }
        }
    }

    /** A categorized tag folder in favorites containing assigned apps. */
    @Immutable
    data class TagFolder(val tag: Tag, val apps: List<AppInfo>) : FavoriteItem() {
        override val key: String = "tag:${tag.id}"
    }
}
