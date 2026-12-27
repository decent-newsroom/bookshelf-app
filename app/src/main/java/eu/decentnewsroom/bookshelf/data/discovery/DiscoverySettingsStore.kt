package eu.decentnewsroom.bookshelf.data.discovery

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DiscoverySettings(
    val showDefaultShelves: Boolean = true,
    val loadCommunityShelves: Boolean = true,
    val followRelayHints: Boolean = true,
)

class DiscoverySettingsStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("bookshelf_discovery_settings", Context.MODE_PRIVATE)
    private val mutableSettings = MutableStateFlow(DiscoverySettings(
        showDefaultShelves = preferences.getBoolean("show_default_shelves", true),
        loadCommunityShelves = preferences.getBoolean("load_community_shelves", true),
        followRelayHints = preferences.getBoolean("follow_relay_hints", true),
    ))
    val settings: StateFlow<DiscoverySettings> = mutableSettings.asStateFlow()

    fun setShowDefaultShelves(value: Boolean) = update("show_default_shelves", value) { it.copy(showDefaultShelves = value) }
    fun setLoadCommunityShelves(value: Boolean) = update("load_community_shelves", value) { it.copy(loadCommunityShelves = value) }
    fun setFollowRelayHints(value: Boolean) = update("follow_relay_hints", value) { it.copy(followRelayHints = value) }

    private fun update(key: String, value: Boolean, transform: (DiscoverySettings) -> DiscoverySettings) {
        preferences.edit().putBoolean(key, value).apply()
        mutableSettings.value = transform(mutableSettings.value)
    }
}
