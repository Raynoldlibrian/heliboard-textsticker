// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.keyboard.emoji

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import helium314.keyboard.latin.settings.Settings
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class EmojiHabitsTest {
    private lateinit var prefs: SharedPreferences

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        prefs = context.getSharedPreferences("emoji_habits_test", Context.MODE_PRIVATE)
        prefs.edit { clear() }
        RecentEmojis.setPrefsForTesting(prefs)
        WordEmojiHistory.setPrefsForTesting(prefs)
    }

    @After
    fun tearDown() {
        RecentEmojis.setPrefsForTesting(null)
        WordEmojiHistory.setPrefsForTesting(null)
    }

    @Test
    fun recentEmojis_mostUsedRanksByFrequencyNotJustRecency() {
        val t0 = 1_700_000_000_000L
        repeat(5) { i -> RecentEmojis.add("😂", t0 + i * 1000L) }
        repeat(3) { i -> RecentEmojis.add("🙏", t0 + 10_000L + i * 1000L) }
        // Tap a one-off emoji most recently; it must NOT hijack position #1.
        RecentEmojis.add("🥔", t0 + 20_000L)

        val ordered = RecentEmojis.get(t0 + 21_000L)
        assertEquals(listOf("😂", "🙏", "🥔"), ordered)
    }

    @Test
    fun recentEmojis_tieBreaksByMostRecent() {
        val t0 = 1_700_000_000_000L
        RecentEmojis.add("👍", t0)
        RecentEmojis.add("🔥", t0 + 1000L)
        RecentEmojis.add("❤️", t0 + 2000L)

        val ordered = RecentEmojis.get(t0 + 3000L)
        assertEquals(listOf("❤️", "🔥", "👍"), ordered)
    }

    @Test
    fun recentEmojis_decaysOldUsageSoNewHabitTakesOver() {
        val t0 = 1_700_000_000_000L
        repeat(4) { i -> RecentEmojis.add("😂", t0 + i * 1000L) }

        // 28 days later (2 half-lives -> score ~1.0), use 😭 3 times.
        val tLater = t0 + RecentEmojis.HALF_LIFE_MS * 2
        repeat(3) { i -> RecentEmojis.add("😭", tLater + i * 1000L) }

        val ordered = RecentEmojis.get(tLater + 5000L)
        assertEquals(listOf("😭", "😂"), ordered)
    }

    @Test
    fun recentEmojis_toggleOffFallsBackToPureRecentsOrder() {
        val t0 = 1_700_000_000_000L
        repeat(5) { i -> RecentEmojis.add("😂", t0 + i * 1000L) }
        RecentEmojis.add("🥔", t0 + 10_000L)

        prefs.edit { putBoolean(Settings.PREF_EMOJI_MOST_USED, false) }
        assertEquals(listOf("🥔", "😂"), RecentEmojis.get(t0 + 11_000L))

        prefs.edit { putBoolean(Settings.PREF_EMOJI_MOST_USED, true) }
        assertEquals(listOf("😂", "🥔"), RecentEmojis.get(t0 + 11_000L))
    }

    @Test
    fun recentEmojis_migratesLegacyListAndPersistsAcrossReload() {
        prefs.edit {
            putString(Settings.PREF_RECENT_EMOJIS, """["😀","😎","🎉"]""")
        }
        RecentEmojis.reload()
        val t0 = 1_700_000_000_000L
        assertEquals(listOf("😀", "😎", "🎉"), RecentEmojis.get(t0))

        // Using 🎉 twice promotes it to #1 and survives reload.
        RecentEmojis.add("🎉", t0 + 1000L)
        RecentEmojis.add("🎉", t0 + 2000L)
        RecentEmojis.reload()
        assertEquals("🎉", RecentEmojis.get(t0 + 3000L).first())

        RecentEmojis.remove("🎉")
        assertEquals(listOf("😀", "😎"), RecentEmojis.get(t0 + 4000L))

        RecentEmojis.clear()
        assertTrue(RecentEmojis.get(t0 + 5000L).isEmpty())
    }

    @Test
    fun wordEmojiHistory_learnsAndRanksEmojisForWordCaseInsensitive() {
        val t0 = 1_700_000_000_000L
        WordEmojiHistory.record("Makasih", null, "🙏", t0)
        WordEmojiHistory.record("makasih", null, "🙏", t0 + 1000L)
        WordEmojiHistory.record("MAKASIH", null, "😊", t0 + 2000L)

        assertEquals(listOf("🙏", "😊"), WordEmojiHistory.getEmojisForWord("makasih", null, 3, t0 + 3000L))
        assertEquals(listOf("🙏", "😊"), WordEmojiHistory.getEmojisForWord("Makasih", null, 3, t0 + 3000L))

        // Persists across reload.
        WordEmojiHistory.reload()
        assertEquals(listOf("🙏", "😊"), WordEmojiHistory.getEmojisForWord("makasih", null, 3, t0 + 4000L))
    }

    @Test
    fun wordEmojiHistory_prefersPhraseAssociationOverGenericWord() {
        val t0 = 1_700_000_000_000L
        // Generic "kasih" used with ❤️ twice, but "terima kasih" used with 🙏 twice.
        WordEmojiHistory.record("kasih", "aku", "❤️", t0)
        WordEmojiHistory.record("kasih", "aku", "❤️", t0 + 1000L)
        WordEmojiHistory.record("kasih", "terima", "🙏", t0 + 2000L)
        WordEmojiHistory.record("kasih", "terima", "🙏", t0 + 3000L)

        val forTerimaKasih = WordEmojiHistory.getEmojisForWord("kasih", "terima", 3, t0 + 4000L)
        assertEquals("🙏", forTerimaKasih.first())

        val forAkuKasih = WordEmojiHistory.getEmojisForWord("kasih", "aku", 3, t0 + 4000L)
        assertEquals("❤️", forAkuKasih.first())
    }

    @Test
    fun wordEmojiHistory_extractContextWordsHandlesChatPatternsAndBoundaries() {
        assertEquals("makasih" to null, WordEmojiHistory.extractContextWords("makasih "))
        assertEquals("kasih" to "terima", WordEmojiHistory.extractContextWords("terima kasih "))
        assertEquals("makasih" to "banyak", WordEmojiHistory.extractContextWords("banyak makasih! "))
        assertEquals("serius" to null, WordEmojiHistory.extractContextWords("serius?"))
        assertEquals("wkwk" to null, WordEmojiHistory.extractContextWords("halo\nwkwk "))

        // Do NOT learn consecutive emojis, sentence-ending periods, or newlines.
        assertNull(WordEmojiHistory.extractContextWords("wkwk 😂"))
        assertNull(WordEmojiHistory.extractContextWords("wkwk 😂 "))
        assertNull(WordEmojiHistory.extractContextWords("halo. "))
        assertNull(WordEmojiHistory.extractContextWords("halo\n"))
        assertNull(WordEmojiHistory.extractContextWords(""))
    }

    @Test
    fun wordEmojiHistory_removeAndClear() {
        val t0 = 1_700_000_000_000L
        WordEmojiHistory.record("maaf", null, "😂", t0)
        WordEmojiHistory.record("maaf", null, "🙏", t0 + 1000L)
        WordEmojiHistory.record("wkwk", null, "😂", t0 + 2000L)

        WordEmojiHistory.remove("maaf", null, "😂")
        assertEquals(listOf("🙏"), WordEmojiHistory.getEmojisForWord("maaf", null, 3, t0 + 3000L))
        // Removing from "maaf" must not erase "wkwk" -> 😂.
        assertEquals(listOf("😂"), WordEmojiHistory.getEmojisForWord("wkwk", null, 3, t0 + 3000L))

        WordEmojiHistory.clear()
        assertTrue(WordEmojiHistory.getEmojisForWord("wkwk", null, 3, t0 + 4000L).isEmpty())
    }
}
