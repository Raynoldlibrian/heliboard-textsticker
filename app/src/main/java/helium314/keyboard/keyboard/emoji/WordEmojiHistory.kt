// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.content.SharedPreferences
import androidx.core.content.edit
import helium314.keyboard.latin.common.isEmoji
import helium314.keyboard.latin.settings.Defaults
import helium314.keyboard.latin.settings.Settings
import helium314.keyboard.latin.utils.prefs
import kotlinx.serialization.json.Json
import java.util.Locale
import kotlin.math.pow

/**
 * Tracks habitual word-to-emoji (and 2-word phrase-to-emoji) associations learned from user typing,
 * so the keyboard automatically suggests emojis the user frequently enters after specific words.
 */
object WordEmojiHistory {
    private val lock = Any()
    private var loaded = false
    private var history = mutableMapOf<String, MutableMap<String, EmojiUsageEntry>>()
    private var prefsOverride: SharedPreferences? = null

    private fun getPrefs(): SharedPreferences? =
        prefsOverride ?: Settings.getCurrentContext()?.prefs()

    internal fun setPrefsForTesting(prefs: SharedPreferences?) {
        synchronized(lock) {
            prefsOverride = prefs
            loaded = false
            history = mutableMapOf()
        }
    }

    @JvmStatic
    fun reload() {
        synchronized(lock) {
            loaded = false
            history = mutableMapOf()
        }
    }

    @JvmStatic
    fun clear() {
        synchronized(lock) {
            history = mutableMapOf()
            loaded = true
            getPrefs()?.edit { putString(Settings.PREF_WORD_EMOJI_HISTORY, "") }
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        val prefs = getPrefs()
        if (prefs == null) {
            history = mutableMapOf()
            loaded = true
            return
        }
        val raw = prefs.getString(Settings.PREF_WORD_EMOJI_HISTORY, Defaults.PREF_WORD_EMOJI_HISTORY)
        history = if (raw.isNullOrEmpty()) {
            mutableMapOf()
        } else {
            runCatching {
                Json.decodeFromString<Map<String, Map<String, EmojiUsageEntry>>>(raw)
                    .mapValuesTo(mutableMapOf()) { (_, v) -> v.toMutableMap() }
            }.getOrNull() ?: mutableMapOf()
        }
        loaded = true
    }

    private fun persistLocked() {
        val prefs = getPrefs() ?: return
        val encoded = Json.encodeToString(history)
        prefs.edit { putString(Settings.PREF_WORD_EMOJI_HISTORY, encoded) }
    }

    private fun effectiveScore(entry: EmojiUsageEntry, now: Long): Double {
        val elapsed = (now - entry.lastUsed).coerceAtLeast(0L)
        if (elapsed == 0L) return entry.score
        return entry.score * 0.5.pow(elapsed.toDouble() / HALF_LIFE_MS)
    }

    @JvmStatic
    fun normalizeWord(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim().trim('\'', '"', '\u2018', '\u2019', '\u201C', '\u201D')
        if (trimmed.isEmpty() || trimmed.length > MAX_WORD_LENGTH) return null
        if (trimmed.any { it.isWhitespace() }) return null
        if (isEmoji(trimmed)) return null
        if (!trimmed.any { Character.isLetterOrDigit(it) }) return null
        return trimmed.lowercase(Locale.ROOT)
    }

    /**
     * Extracts (lastWord, previousWord) immediately before the cursor, ignoring trailing horizontal
     * spaces and optional light chat punctuation (!, ?, ,). Returns null if the cursor is right
     * after an emoji, newline, sentence-ending period, or empty text.
     */
    @JvmStatic
    fun extractContextWords(textBeforeCursor: CharSequence?): Pair<String, String?>? {
        if (textBeforeCursor.isNullOrEmpty()) return null
        var idx = textBeforeCursor.length

        // Skip trailing horizontal spaces (never cross newlines).
        while (idx > 0) {
            val ch = textBeforeCursor[idx - 1]
            if (ch == ' ' || ch == '\t' || ch == '\u00A0') idx-- else break
        }
        // Skip optional trailing expressive chat punctuation like "makasih!" or "serius?".
        while (idx > 0) {
            val ch = textBeforeCursor[idx - 1]
            if (ch == '!' || ch == '?' || ch == ',') idx-- else break
        }
        if (idx <= 0) return null

        val lastWordEnd = idx
        while (idx > 0) {
            val cp = Character.codePointBefore(textBeforeCursor, idx)
            if (isWordChar(cp)) {
                idx -= Character.charCount(cp)
            } else {
                break
            }
        }
        val lastWordRaw = textBeforeCursor.subSequence(idx, lastWordEnd).toString()
        val lastWord = normalizeWord(lastWordRaw) ?: return null

        // Optionally extract one preceding word separated only by horizontal whitespace.
        var prevEnd = idx
        var sawSpace = false
        while (prevEnd > 0) {
            val ch = textBeforeCursor[prevEnd - 1]
            if (ch == ' ' || ch == '\t' || ch == '\u00A0') {
                sawSpace = true
                prevEnd--
            } else {
                break
            }
        }
        if (!sawSpace || prevEnd <= 0) {
            return lastWord to null
        }

        var prevStart = prevEnd
        while (prevStart > 0) {
            val cp = Character.codePointBefore(textBeforeCursor, prevStart)
            if (isWordChar(cp)) {
                prevStart -= Character.charCount(cp)
            } else {
                break
            }
        }
        val prevWord = normalizeWord(textBeforeCursor.subSequence(prevStart, prevEnd).toString())
        return lastWord to prevWord
    }

    private fun isWordChar(cp: Int): Boolean =
        Character.isLetterOrDigit(cp) || cp == '\''.code || cp == '-'.code || cp == '_'.code

    @JvmStatic
    fun recordFromTextBeforeCursor(textBeforeCursor: CharSequence?, emoji: String) {
        val context = extractContextWords(textBeforeCursor) ?: return
        record(context.first, context.second, emoji)
    }

    @JvmStatic
    @JvmOverloads
    fun record(word: String?, prevWord: String? = null, emoji: String, now: Long = System.currentTimeMillis()) {
        if (emoji.isEmpty() || !isEmoji(emoji)) return
        val normWord = normalizeWord(word) ?: return
        val normPrev = normalizeWord(prevWord)
        synchronized(lock) {
            ensureLoadedLocked()
            updateKeyLocked(normWord, emoji, now)
            if (normPrev != null) {
                updateKeyLocked("$normPrev $normWord", emoji, now)
            }
            pruneHistoryLocked(now)
            persistLocked()
        }
    }

    private fun updateKeyLocked(key: String, emoji: String, now: Long) {
        val emojiMap = history.getOrPut(key) { mutableMapOf() }
        val existing = emojiMap[emoji]
        val decayed = if (existing != null) effectiveScore(existing, now) else 0.0
        emojiMap[emoji] = EmojiUsageEntry(score = decayed + 1.0, lastUsed = now)

        if (emojiMap.size > MAX_EMOJIS_PER_WORD) {
            val keep = emojiMap.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, EmojiUsageEntry>> { effectiveScore(it.value, now) }
                        .thenByDescending { it.value.lastUsed }
                )
                .take(MAX_EMOJIS_PER_WORD)
            emojiMap.clear()
            for ((k, v) in keep) emojiMap[k] = v
        }
    }

    private fun pruneHistoryLocked(now: Long) {
        if (history.size <= MAX_KEYS) return
        val keep = history.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, MutableMap<String, EmojiUsageEntry>>> { entry ->
                    entry.value.values.maxOfOrNull { effectiveScore(it, now) } ?: 0.0
                }.thenByDescending { entry ->
                    entry.value.values.maxOfOrNull { it.lastUsed } ?: 0L
                }
            )
            .take(MAX_KEYS)
        history = LinkedHashMap<String, MutableMap<String, EmojiUsageEntry>>(keep.size).apply {
            for ((k, v) in keep) put(k, v)
        }
    }

    @JvmStatic
    @JvmOverloads
    fun getEmojisForWord(
        word: String?,
        prevWord: String? = null,
        maxResults: Int = DEFAULT_MAX_RESULTS,
        now: Long = System.currentTimeMillis()
    ): List<String> {
        val normWord = normalizeWord(word) ?: return emptyList()
        val normPrev = normalizeWord(prevWord)
        synchronized(lock) {
            ensureLoadedLocked()
            val singleMap = history[normWord]
            val phraseMap = if (normPrev != null) history["$normPrev $normWord"] else null
            if (singleMap.isNullOrEmpty() && phraseMap.isNullOrEmpty()) return emptyList()

            val combinedScores = mutableMapOf<String, Double>()
            val combinedLastUsed = mutableMapOf<String, Long>()

            singleMap?.forEach { (emoji, entry) ->
                if (!isEmojiUnsupportedSafe(emoji)) {
                    val s = effectiveScore(entry, now)
                    combinedScores[emoji] = (combinedScores[emoji] ?: 0.0) + s
                    combinedLastUsed[emoji] = maxOf(combinedLastUsed[emoji] ?: 0L, entry.lastUsed)
                }
            }
            phraseMap?.forEach { (emoji, entry) ->
                if (!isEmojiUnsupportedSafe(emoji)) {
                    val s = effectiveScore(entry, now) * PHRASE_WEIGHT
                    combinedScores[emoji] = (combinedScores[emoji] ?: 0.0) + s
                    combinedLastUsed[emoji] = maxOf(combinedLastUsed[emoji] ?: 0L, entry.lastUsed)
                }
            }

            return combinedScores.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Double>> { it.value }
                        .thenByDescending { combinedLastUsed[it.key] ?: 0L }
                )
                .take(maxResults)
                .map { it.key }
        }
    }

    @JvmStatic
    fun remove(word: String?, prevWord: String?, emoji: String) {
        if (emoji.isEmpty()) return
        val normWord = normalizeWord(word) ?: return
        val normPrev = normalizeWord(prevWord)
        synchronized(lock) {
            ensureLoadedLocked()
            var changed = false
            history[normWord]?.let { map ->
                if (map.remove(emoji) != null) {
                    changed = true
                    if (map.isEmpty()) history.remove(normWord)
                }
            }
            if (normPrev != null) {
                val phraseKey = "$normPrev $normWord"
                history[phraseKey]?.let { map ->
                    if (map.remove(emoji) != null) {
                        changed = true
                        if (map.isEmpty()) history.remove(phraseKey)
                    }
                }
            }
            if (changed) persistLocked()
        }
    }

    private fun isEmojiUnsupportedSafe(emoji: String): Boolean =
        runCatching { SupportedEmojis.isUnsupported(emoji) }.getOrDefault(false)

    private const val MAX_WORD_LENGTH = 40
    private const val MAX_EMOJIS_PER_WORD = 5
    private const val MAX_KEYS = 500
    private const val DEFAULT_MAX_RESULTS = 3
    private const val PHRASE_WEIGHT = 1.5
    internal const val HALF_LIFE_MS = 30L * 24 * 60 * 60 * 1000 // 30 days
}
