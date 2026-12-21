// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.content.SharedPreferences
import androidx.core.content.edit
import helium314.keyboard.latin.common.StringUtils
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.pow

@Serializable
internal data class EmojiUsageEntry(
    val score: Double,
    val lastUsed: Long
)

// Manages recently used and most-frequently used (frecency) emojis.
object RecentEmojis {
    private val lock = Any()
    private var loaded = false
    private var cachedRecents = mutableListOf<String>()
    private var cachedUsage = mutableMapOf<String, EmojiUsageEntry>()
    private var prefsOverride: SharedPreferences? = null

    private fun getPrefs(): SharedPreferences? =
        prefsOverride ?: Settings.getCurrentContext()?.prefs()

    internal fun setPrefsForTesting(prefs: SharedPreferences?) {
        synchronized(lock) {
            prefsOverride = prefs
            loaded = false
            cachedRecents = mutableListOf()
            cachedUsage = mutableMapOf()
        }
    }

    @JvmStatic
    fun reload() {
        synchronized(lock) {
            loaded = false
            cachedRecents = mutableListOf()
            cachedUsage = mutableMapOf()
        }
    }

    private fun ensureLoadedLocked(now: Long) {
        if (loaded) return
        val prefs = getPrefs()
        if (prefs == null) {
            cachedRecents = mutableListOf()
            cachedUsage = mutableMapOf()
            loaded = true
            return
        }
        val recentsRaw = prefs.getString(Settings.PREF_RECENT_EMOJIS, Defaults.PREF_RECENT_EMOJIS)
        cachedRecents = if (recentsRaw.isNullOrEmpty()) {
            mutableListOf()
        } else {
            runCatching { Json.decodeFromString<MutableList<String>>(recentsRaw) }
                .getOrNull() ?: mutableListOf()
        }

        val usageRaw = prefs.getString(Settings.PREF_RECENT_EMOJIS_USAGE, Defaults.PREF_RECENT_EMOJIS_USAGE)
        cachedUsage = if (usageRaw.isNullOrEmpty()) {
            mutableMapOf()
        } else {
            runCatching { Json.decodeFromString<MutableMap<String, EmojiUsageEntry>>(usageRaw) }
                .getOrNull() ?: mutableMapOf()
        }

        // Migrate legacy recents list into usage map on first load so existing users keep their emojis.
        if (cachedUsage.isEmpty() && cachedRecents.isNotEmpty()) {
            val total = cachedRecents.size
            cachedRecents.forEachIndexed { index, emoji ->
                if (emoji.isNotEmpty()) {
                    cachedUsage[emoji] = EmojiUsageEntry(
                        score = 1.0 + (total - index) * 0.01,
                        lastUsed = now - index
                    )
                }
            }
        }
        loaded = true
    }

    private fun persistLocked() {
        val prefs = getPrefs() ?: return
        val recentsJson = Json.encodeToString(cachedRecents)
        val usageJson = Json.encodeToString(cachedUsage)
        prefs.edit {
            putString(Settings.PREF_RECENT_EMOJIS, recentsJson)
            putString(Settings.PREF_RECENT_EMOJIS_USAGE, usageJson)
        }
    }

    private fun effectiveScore(entry: EmojiUsageEntry, now: Long): Double {
        val elapsed = (now - entry.lastUsed).coerceAtLeast(0L)
        if (elapsed == 0L) return entry.score
        return entry.score * 0.5.pow(elapsed.toDouble() / HALF_LIFE_MS)
    }

    fun set(emojis: List<String>) {
        set(emojis, System.currentTimeMillis())
    }

    internal fun set(emojis: List<String>, now: Long) {
        synchronized(lock) {
            val cleaned = emojis.filter { it.isNotEmpty() }.distinct().take(MAX_COUNT)
            cachedRecents = cleaned.toMutableList()
            cachedUsage = mutableMapOf()
            val total = cleaned.size
            cleaned.forEachIndexed { index, emoji ->
                cachedUsage[emoji] = EmojiUsageEntry(
                    score = 1.0 + (total - index) * 0.01,
                    lastUsed = now - index
                )
            }
            loaded = true
            persistLocked()
        }
    }

    @JvmStatic
    fun add(emoji: String) {
        add(emoji, System.currentTimeMillis())
    }

    internal fun add(emoji: String, now: Long) {
        if (emoji.isEmpty()) return
        synchronized(lock) {
            ensureLoadedLocked(now)
            cachedRecents.removeAll { it == emoji }
            cachedRecents.add(0, emoji)
            if (cachedRecents.size > MAX_COUNT) {
                cachedRecents = cachedRecents.take(MAX_COUNT).toMutableList()
            }

            val existing = cachedUsage[emoji]
            val decayed = if (existing != null) effectiveScore(existing, now) else 0.0
            cachedUsage[emoji] = EmojiUsageEntry(score = decayed + 1.0, lastUsed = now)

            if (cachedUsage.size > MAX_TRACKED) {
                val keep = cachedUsage.entries
                    .sortedWith(
                        compareByDescending<Map.Entry<String, EmojiUsageEntry>> { effectiveScore(it.value, now) }
                            .thenByDescending { it.value.lastUsed }
                    )
                    .take(MAX_TRACKED)
                cachedUsage = LinkedHashMap<String, EmojiUsageEntry>(keep.size).apply {
                    for ((k, v) in keep) put(k, v)
                }
            }
            persistLocked()
        }
    }

    @JvmStatic
    fun addCodepoint(emoji: Int) {
        if (emoji > 0) add(StringUtils.newSingleCodePointString(emoji))
    }

    @JvmStatic
    fun remove(emoji: String) {
        if (emoji.isEmpty()) return
        synchronized(lock) {
            ensureLoadedLocked(System.currentTimeMillis())
            val removedRecent = cachedRecents.removeAll { it == emoji }
            val removedUsage = cachedUsage.remove(emoji) != null
            if (removedRecent || removedUsage) persistLocked()
        }
    }

    @JvmStatic
    fun removeCodepoint(emoji: Int) {
        if (emoji > 0) remove(StringUtils.newSingleCodePointString(emoji))
    }

    @JvmStatic
    fun clear() {
        synchronized(lock) {
            cachedRecents = mutableListOf()
            cachedUsage = mutableMapOf()
            loaded = true
            persistLocked()
        }
    }

    @JvmStatic
    fun get(): MutableList<String> = get(System.currentTimeMillis())

    internal fun get(now: Long): MutableList<String> {
        synchronized(lock) {
            ensureLoadedLocked(now)
            val useMostUsed = getPrefs()?.getBoolean(Settings.PREF_EMOJI_MOST_USED, Defaults.PREF_EMOJI_MOST_USED)
                ?: Defaults.PREF_EMOJI_MOST_USED
            if (!useMostUsed) {
                return cachedRecents.take(MAX_COUNT).toMutableList()
            }
            if (cachedUsage.isEmpty()) {
                return cachedRecents.take(MAX_COUNT).toMutableList()
            }
            return cachedUsage.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, EmojiUsageEntry>> { effectiveScore(it.value, now) }
                        .thenByDescending { it.value.lastUsed }
                )
                .take(MAX_COUNT)
                .mapTo(mutableListOf()) { it.key }
        }
    }

    private const val MAX_COUNT = 80 // config_emoji_keyboard_max_recents_key_count
    private const val MAX_TRACKED = 160
    internal const val HALF_LIFE_MS = 14L * 24 * 60 * 60 * 1000 // 14 days
}
